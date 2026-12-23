package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.data.api.dto.DeviceDto
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.DeviceTypeRepository
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import timber.log.Timber

/** One (endpoint, id) node in a [TargetedSyncEngine] traversal. */
internal data class SyncNode(
    val endpointPath: String,
    val id: Int,
    val expandReverse: Boolean,
    /**
     * The object's JSON when the parent's child listing already returned it (NBC-504): the node is
     * then only walked, not requested again.
     */
    val fetchedJson: String? = null,
)

/**
 * A parent -> children relation not discoverable from an object's own JSON (unlike a forward
 * reference) - requires a real, live-verified NetBox API filter param. See [TargetedSyncEngine]'s
 * doc comment for why guessing this is unsafe.
 */
internal data class ReverseRelation(
    val childEndpointPath: String,
    val filterQueryParam: String,
    val relationKey: String,
)

/**
 * Declarative, live-verified (against a real NetBox instance) parent -> children relations.
 * Deliberately small: NetBox silently ignores an unrecognized filter param and returns the
 * endpoint's full unfiltered contents instead of erroring (confirmed live with
 * `?bogus_filter_xyz=1` on `/api/dcim/devices/`), so a wrong guess here would silently turn a
 * targeted sync into an accidental full sync of that endpoint with no error signal. Every entry's
 * filter param was checked live to actually narrow the result count before being added here.
 */
internal val REVERSE_RELATIONS: Map<String, List<ReverseRelation>> =
    mapOf(
        NetBoxRef.RACKS_ENDPOINT_PATH to
            listOf(ReverseRelation(NetBoxRef.DEVICES_ENDPOINT_PATH, "rack_id", "rack")),
        NetBoxRef.SITES_ENDPOINT_PATH to
            listOf(
                ReverseRelation(NetBoxRef.RACKS_ENDPOINT_PATH, "site_id", "site"),
                ReverseRelation(NetBoxRef.DEVICES_ENDPOINT_PATH, "site_id", "site"),
            ),
        NetBoxRef.LOCATIONS_ENDPOINT_PATH to
            listOf(
                ReverseRelation(NetBoxRef.RACKS_ENDPOINT_PATH, "location_id", "location"),
                ReverseRelation(NetBoxRef.DEVICES_ENDPOINT_PATH, "location_id", "location"),
            ),
        NetBoxRef.DEVICES_ENDPOINT_PATH to
            listOf(
                ReverseRelation(NetBoxRef.INTERFACES_ENDPOINT_PATH, "device_id", "device"),
                ReverseRelation("api/dcim/front-ports/", "device_id", "device"),
                ReverseRelation("api/dcim/rear-ports/", "device_id", "device"),
                ReverseRelation("api/dcim/power-ports/", "device_id", "device"),
                ReverseRelation("api/dcim/console-ports/", "device_id", "device"),
                ReverseRelation("api/dcim/power-outlets/", "device_id", "device"),
                ReverseRelation("api/dcim/module-bays/", "device_id", "device"),
                ReverseRelation(NetBoxRef.IP_ADDRESSES_ENDPOINT_PATH, "device_id", "device"),
            ),
    )

/**
 * Every nested `{id, url, ...}` object anywhere in [json] is a forward reference to another NetBox
 * object - NetBox's DRF nested serializers always shape a related object this way (confirmed live
 * for site/rack/location/cable/termination `device`). Resolving these needs no per-endpoint code,
 * unlike a [ReverseRelation].
 */
internal fun forwardReferences(json: JsonObject): List<Pair<String, Int>> {
    val found = mutableListOf<Pair<String, Int>>()

    fun visit(element: JsonElement) {
        when (element) {
            is JsonObject -> {
                val id = (element["id"] as? JsonPrimitive)?.intOrNull
                val url = (element["url"] as? JsonPrimitive)?.contentOrNull
                if (id != null && url != null) {
                    NetBoxRef.endpointFromDetailUrl(url)?.let { found.add(it to id) }
                }
                element.values.forEach(::visit)
            }
            is JsonArray -> element.forEach(::visit)
            else -> Unit
        }
    }

    json.values.forEach(::visit)
    return found
}

data class TargetedSyncResult(val rootSucceeded: Boolean, val otherFailureCount: Int)

/**
 * Recursively refreshes a NetBox object and everything it's meaningfully linked to, for
 * pull-to-refresh: a rack's devices, their device types/interfaces/ports/IP addresses, the cables
 * on those interfaces, and the device on the other end of each cable - uniformly, for any root
 * object type, with no per-screen fan-out list.
 *
 * Safety property: a node discovered via a *reverse* relation ([REVERSE_RELATIONS]) from an
 * already-expandable node stays expandable, continuing the containment chain (rack -> devices ->
 * interfaces). A node discovered via a *forward* reference ([forwardReferences] - any nested `{id,
 * url}` in an object's own JSON) is refreshed for its own sake but never itself reverse-expanded.
 * This is what bounds a cable's far-end device to being refreshed once (with its own device
 * type/site/rack context) without re-exploding into that device's other interfaces or its site's
 * other devices - and, symmetrically, what stops a device's own `site`/`rack` pointers from
 * re-triggering that site/rack's full device list. There is deliberately no numeric node-count cap;
 * this forward/reverse rule is what bounds the graph instead.
 */
@Singleton
class TargetedSyncEngine
@Inject
constructor(
    private val genericObjectRepository: GenericObjectRepository,
    private val deviceRepository: DeviceRepository,
    private val deviceTypeRepository: DeviceTypeRepository,
    private val settingsRepository: SettingsRepository,
    private val json: Json,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {

    suspend fun sync(rootEndpointPath: String, rootId: Int): TargetedSyncResult = coroutineScope {
        // NBC-489: this walk is not under the sync lock, so the user can switch servers while it
        // runs. Ids discovered on the old server mean nothing on the new one (the repositories
        // write
        // to the old server's database, NBC-493); stop walking instead of issuing doomed requests.
        val epoch = serverGuard.currentEpoch()
        val visited = mutableSetOf(rootEndpointPath to rootId)
        val semaphore = Semaphore(settingsRepository.syncConcurrency.value.coerceAtLeast(1))

        var rootSucceeded = false
        var otherFailureCount = 0
        var frontier = listOf(SyncNode(rootEndpointPath, rootId, expandReverse = true))
        var isRootLevel = true

        while (frontier.isNotEmpty()) {
            if (!serverGuard.isCurrent(epoch)) {
                Timber.w(
                    "Aborting targeted sync of %s#%d: the active server changed",
                    rootEndpointPath,
                    rootId,
                )
                if (isRootLevel) rootSucceeded = false
                otherFailureCount += frontier.size
                break
            }
            val outcomes =
                frontier
                    .map { node -> async { semaphore.withPermit { processNode(node) } } }
                    .awaitAll()
            if (isRootLevel) {
                rootSucceeded = outcomes.first().succeeded
            } else {
                otherFailureCount += outcomes.count { !it.succeeded }
            }
            // Sequential on purpose: this is the only writer of `visited`, so no lock is needed -
            // the concurrent work above only refreshes objects, it never touches this set.
            frontier =
                outcomes.flatMap { it.discovered }.filter { visited.add(it.endpointPath to it.id) }
            isRootLevel = false
        }
        TargetedSyncResult(rootSucceeded, otherFailureCount)
    }

    private data class NodeOutcome(val succeeded: Boolean, val discovered: List<SyncNode>)

    private suspend fun processNode(node: SyncNode): NodeOutcome {
        val objectJson =
            (node.fetchedJson?.let { decodeFetched(node, it) }
                    ?: refreshAndDecode(node.endpointPath, node.id))
                .getOrNull() ?: return NodeOutcome(succeeded = false, discovered = emptyList())

        val discovered =
            forwardReferences(objectJson)
                .map { (endpointPath, id) -> SyncNode(endpointPath, id, expandReverse = false) }
                .toMutableList()

        if (node.expandReverse) {
            REVERSE_RELATIONS[node.endpointPath]?.forEach { relation ->
                genericObjectRepository
                    .syncAllAndFetchChildren(
                        relation.childEndpointPath,
                        relation.filterQueryParam,
                        node.id,
                        relation.relationKey,
                    )
                    .onSuccess { children ->
                        children.fresh.forEach { child ->
                            discovered.add(
                                SyncNode(
                                    relation.childEndpointPath,
                                    child.id,
                                    expandReverse = true,
                                    fetchedJson = child.json,
                                )
                            )
                        }
                        // Not in the listing any more: ask for each one, which removes it from the
                        // cache when it was deleted, or updates it when it moved.
                        children.unconfirmedIds.forEach { id ->
                            discovered.add(
                                SyncNode(relation.childEndpointPath, id, expandReverse = true)
                            )
                        }
                    }
                    .onFailure {
                        Timber.w(
                            it,
                            "Couldn't sync %s (parent %s#%d) during targeted sync",
                            relation.childEndpointPath,
                            node.endpointPath,
                            node.id,
                        )
                    }
            }
        }
        return NodeOutcome(succeeded = true, discovered = discovered)
    }

    /**
     * The JSON of a child its parent's listing already wrote to the generic cache. A device is also
     * stored in the typed table from the same JSON; if that fails, null makes the caller request
     * the device the usual way.
     */
    private suspend fun decodeFetched(node: SyncNode, raw: String): Result<JsonObject>? =
        try {
            if (node.endpointPath == NetBoxRef.DEVICES_ENDPOINT_PATH) {
                deviceRepository.cacheFetchedDevice(
                    json.decodeFromString(DeviceDto.serializer(), raw)
                )
            }
            Result.success(json.decodeFromString(JsonObject.serializer(), raw))
        } catch (error: SerializationException) {
            Timber.w(error, "Couldn't reuse the listed %s%d", node.endpointPath, node.id)
            null
        }

    /**
     * Refreshes [endpointPath]#[id] and returns its JSON for [forwardReferences] to walk.
     * [NetBoxRef.DEVICES_ENDPOINT_PATH]/[NetBoxRef.DEVICE_TYPES_ENDPOINT_PATH] are the only
     * endpoints this app caches twice - a typed table the device/device-type screens themselves
     * read, plus the generic cache everything else (e.g. rack elevation previews) reads - so both
     * get refreshed; the typed refresh's own failure is logged but doesn't fail the node, since the
     * generic refresh (which also supplies the JSON to walk) is the source of truth here.
     */
    private suspend fun refreshAndDecode(endpointPath: String, id: Int): Result<JsonObject> {
        when (endpointPath) {
            NetBoxRef.DEVICES_ENDPOINT_PATH ->
                deviceRepository.refreshDevice(id).onFailure {
                    Timber.w(it, "Couldn't refresh typed device cache for device %d", id)
                }
            NetBoxRef.DEVICE_TYPES_ENDPOINT_PATH ->
                deviceTypeRepository.refresh(id).onFailure {
                    Timber.w(it, "Couldn't refresh typed device type cache for device type %d", id)
                }
        }
        return genericObjectRepository.refreshObject(endpointPath, id).mapCatching { entity ->
            json.decodeFromString(JsonObject.serializer(), entity.json)
        }
    }
}
