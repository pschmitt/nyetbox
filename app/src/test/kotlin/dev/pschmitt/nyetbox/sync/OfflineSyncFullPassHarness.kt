package dev.pschmitt.nyetbox.sync

import android.content.Context
import android.content.ContextWrapper
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.NetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.api.TopologyApi
import dev.pschmitt.nyetbox.data.api.dto.DeviceDto
import dev.pschmitt.nyetbox.data.api.dto.DeviceTypeDto
import dev.pschmitt.nyetbox.data.api.dto.DeviceTypeRefDto
import dev.pschmitt.nyetbox.data.api.dto.ImageAttachmentDto
import dev.pschmitt.nyetbox.data.api.dto.NestedRefDto
import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import dev.pschmitt.nyetbox.data.db.ActiveServerLock
import dev.pschmitt.nyetbox.data.db.BookmarkDao
import dev.pschmitt.nyetbox.data.db.BookmarkEntity
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.ConnectedDeviceRow
import dev.pschmitt.nyetbox.data.db.CustomFieldDao
import dev.pschmitt.nyetbox.data.db.CustomFieldEntity
import dev.pschmitt.nyetbox.data.db.DashboardStatDao
import dev.pschmitt.nyetbox.data.db.DashboardStatEntity
import dev.pschmitt.nyetbox.data.db.DeviceDao
import dev.pschmitt.nyetbox.data.db.DeviceEntity
import dev.pschmitt.nyetbox.data.db.DeviceLookup
import dev.pschmitt.nyetbox.data.db.DeviceTypeDao
import dev.pschmitt.nyetbox.data.db.DeviceTypeEntity
import dev.pschmitt.nyetbox.data.db.ImageAttachmentDao
import dev.pschmitt.nyetbox.data.db.ImageAttachmentEntity
import dev.pschmitt.nyetbox.data.db.MediaCandidateRow
import dev.pschmitt.nyetbox.data.db.NetBoxModelDao
import dev.pschmitt.nyetbox.data.db.NetBoxModelEntity
import dev.pschmitt.nyetbox.data.db.NetBoxObjectDao
import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.db.NewsDao
import dev.pschmitt.nyetbox.data.db.ObjectChangeDao
import dev.pschmitt.nyetbox.data.db.ObjectChangeEntity
import dev.pschmitt.nyetbox.data.db.ObjectFingerprintRow
import dev.pschmitt.nyetbox.data.db.ObjectLastUpdated
import dev.pschmitt.nyetbox.data.db.ObjectStamp
import dev.pschmitt.nyetbox.data.db.ObjectThumbnail
import dev.pschmitt.nyetbox.data.db.PendingEditDao
import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import dev.pschmitt.nyetbox.data.db.RackElevationDao
import dev.pschmitt.nyetbox.data.db.RackElevationEntity
import dev.pschmitt.nyetbox.data.db.RelatedJsonRow
import dev.pschmitt.nyetbox.data.db.SyncStateDao
import dev.pschmitt.nyetbox.data.db.SyncStateEntity
import dev.pschmitt.nyetbox.data.repository.ChangeNotificationRepository
import dev.pschmitt.nyetbox.data.repository.ChangeNotificationSettings
import dev.pschmitt.nyetbox.data.repository.ChangeNotificationSink
import dev.pschmitt.nyetbox.data.repository.CustomFieldRepository
import dev.pschmitt.nyetbox.data.repository.DashboardRepository
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.DeviceTypeRepository
import dev.pschmitt.nyetbox.data.repository.DirectoryRepository
import dev.pschmitt.nyetbox.data.repository.FakePendingEditDao
import dev.pschmitt.nyetbox.data.repository.FakeSharedPreferences
import dev.pschmitt.nyetbox.data.repository.FileDownloadRepository
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.ImageAttachmentRepository
import dev.pschmitt.nyetbox.data.repository.NewsRepository
import dev.pschmitt.nyetbox.data.repository.PendingEditRepository
import dev.pschmitt.nyetbox.data.repository.RackElevationRepository
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.repository.SettingsStorage
import dev.pschmitt.nyetbox.data.repository.SvgDiagramRepository
import dev.pschmitt.nyetbox.data.repository.SwitchableServerGuard
import dev.pschmitt.nyetbox.data.repository.TopologyRepository
import dev.pschmitt.nyetbox.data.repository.toEntity
import dev.pschmitt.nyetbox.data.repository.unusedStub
import dev.pschmitt.nyetbox.ui.common.TestText
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.security.MessageDigest
import java.util.Collections
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody

// NBC-500: the pieces to drive a REAL full OfflineSyncRepository pass (every step, real
// repositories) against fakes: recording fake APIs, one in-memory cache per fake server and fake
// namespace directories. No mocking library, no Robolectric.

/** One request the pass made, with the pin it carried (`pin` is the `@Tag ServerPin`). */
internal data class ApiCall(
    val kind: String,
    val url: String,
    val query: Map<String, String>,
    val pin: ServerPin?,
)

/** Every request of every fake API, in order, plus a hook a test uses to switch servers. */
internal class CallLog {
    val calls: MutableList<ApiCall> = Collections.synchronizedList(mutableListOf())

    @Volatile var onCall: (ApiCall) -> Unit = {}

    fun record(call: ApiCall) {
        calls += call
        onCall(call)
    }
}

internal const val NB = "https://netbox.test/"
internal const val DEVICES_PATH = "api/dcim/devices/"
internal const val RACKS_PATH = "api/dcim/racks/"
internal const val CABLES_PATH = "api/dcim/cables/"
internal const val SITES_PATH = "api/dcim/sites/"
internal const val CHANGES_PATH = "api/core/object-changes/"
internal const val NODES_PATH = "api/plugins/netbox_topology_views/nodes/"
internal const val SITE_MEDIA = "${NB}media/site-1.png"
internal const val IMAGE_MEDIA = "${NB}media/image-attachments/photo.png"
internal const val TYPE_10_FRONT = "${NB}media/devicetype-images/10-front.png"
internal const val TYPE_11_FRONT = "${NB}media/devicetype-images/11-front.png"

/** The queued edit both fake servers start with (its JSON is [PassApi.deviceServerJson]). */
internal fun queuedDeviceEdit(): PendingEditEntity {
    val base = PassApi.deviceServerJson.toString()
    return PendingEditEntity(
        endpointPath = DEVICES_PATH,
        id = 1,
        baseJson = base,
        localJson = base,
        patchJson = """{"name":"renamed"}""",
        state = PendingEditEntity.QUEUED,
        serverJson = null,
        createdAt = 1L,
    )
}

/**
 * One fake NetBox server for every collaborator of a pass: the generic, typed and topology APIs.
 * Small fixture data; every request is recorded with its pin in the [CallLog].
 */
internal class PassApi(private val log: CallLog) : GenericNetBoxApi, NetBoxApi, TopologyApi {
    /** Extra objects by endpoint for tests outside the full pass; they win over the fixtures. */
    val extraObjects = mutableMapOf<String, List<JsonObject>>()

    private fun json(vararg entries: Pair<String, Any>): JsonObject = buildJsonObject {
        entries.forEach { (key, value) ->
            when (value) {
                is Int -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }

    private val cableTerminations: (Int) -> JsonObject = { id ->
        buildJsonObject {
            put("id", id)
            put("display", "cable-$id")
            put("last_updated", "2026-12-01T00:00:00Z")
            putJsonArray("a_terminations") {
                addJsonObject {
                    put("object_type", "dcim.interface")
                    putJsonObject("object") {
                        put("id", 4 + id)
                        put("url", "${NB}api/dcim/interfaces/${4 + id}/")
                    }
                }
            }
            putJsonArray("b_terminations") {}
        }
    }

    private val fixtures: Map<String, List<JsonObject>> =
        mapOf(
            "api/extras/bookmarks/" to
                listOf(
                    buildJsonObject {
                        put("id", 1)
                        put("display", "bookmark-1")
                        put("object_type", "dcim.device")
                        put("created", "2026-12-01")
                        putJsonObject("object") {
                            put("id", 1)
                            put("url", "${NB}api/dcim/devices/1/")
                            put("display", "dev1")
                        }
                    }
                ),
            CHANGES_PATH to
                listOf(
                    buildJsonObject {
                        put("id", 7)
                        put("time", "2026-12-01T00:00:00Z")
                        put("object_repr", "dev1")
                        put("changed_object_type", "dcim.device")
                        putJsonObject("action") {
                            put("value", "update")
                            put("label", "Updated")
                        }
                        putJsonObject("changed_object") {
                            put("id", 1)
                            put("url", "${NB}api/dcim/devices/1/")
                            put("display", "dev1")
                        }
                        putJsonObject("postchange_data") {}
                    }
                ),
            "api/extras/custom-fields/" to
                listOf(
                    buildJsonObject {
                        put("id", 1)
                        put("name", "cf1")
                        put("label", "CF 1")
                        put("weight", 100)
                        putJsonObject("type") {
                            put("value", "text")
                            put("label", "Text")
                        }
                    }
                ),
            RACKS_PATH to
                listOf(1, 2).map {
                    json(
                        "id" to it,
                        "display" to "rack-$it",
                        "last_updated" to "2026-12-01T00:00:00Z",
                    )
                },
            CABLES_PATH to listOf(1, 2).map(cableTerminations),
            SITES_PATH to
                listOf(
                    buildJsonObject {
                        put("id", 1)
                        put("display", "site-1")
                        put("image", SITE_MEDIA)
                        put("last_updated", "2026-12-01T00:00:00Z")
                    }
                ),
            NODES_PATH to emptyList(),
        )

    private val urlMaps: Map<String, Map<String, String>> =
        mapOf(
            "api/dcim/" to
                mapOf(
                    "racks" to "$NB$RACKS_PATH",
                    "cables" to "$NB$CABLES_PATH",
                    "sites" to "$NB$SITES_PATH",
                ),
            "api/core/" to mapOf("object-changes" to "$NB$CHANGES_PATH"),
            "api/plugins/" to
                mapOf("netbox_topology_views" to "${NB}api/plugins/netbox_topology_views/"),
            "api/plugins/netbox_topology_views/" to mapOf("nodes" to "$NB$NODES_PATH"),
        )

    private fun record(
        kind: String,
        url: String,
        pin: ServerPin?,
        query: Map<String, String> = emptyMap(),
    ) = log.record(ApiCall(kind, url, query, pin))

    override suspend fun getAuthenticationCheck(server: ServerPin?): JsonObject = error("unused")

    override suspend fun getApiRoot(server: ServerPin?): Map<String, String> {
        record("getApiRoot", "api/", server)
        return mapOf(
            "dcim" to "${NB}api/dcim/",
            "core" to "${NB}api/core/",
            "plugins" to "${NB}api/plugins/",
            "status" to "${NB}api/status/",
        )
    }

    override suspend fun getUrlMap(url: String, server: ServerPin?): Map<String, String> {
        record("getUrlMap", url, server)
        return urlMaps[url] ?: error("Unexpected URL map request: $url")
    }

    override suspend fun listObjects(
        url: String,
        query: Map<String, String>,
        server: ServerPin?,
    ): PagedResponseDto<JsonObject> {
        record("list", url, server, query)
        if ("/elevation/" in url) {
            return PagedResponseDto(
                count = 1,
                results =
                    listOf(
                        buildJsonObject {
                            put("id", 1)
                            put("name", "U1")
                            put("occupied", false)
                        }
                    ),
            )
        }
        val changedSince = query["last_updated__gte"]
        val all =
            (extraObjects[url] ?: fixtures[url] ?: return PagedResponseDto(count = 3)).filter {
                changedSince == null ||
                    (it["last_updated"] as JsonPrimitive).content >= changedSince
            }
        val limit = query["limit"]?.toIntOrNull() ?: Int.MAX_VALUE
        val offset = query["offset"]?.toIntOrNull() ?: 0
        return PagedResponseDto(count = all.size, results = all.drop(offset).take(limit))
    }

    override suspend fun getObject(url: String, server: ServerPin?): JsonObject {
        record("getObject", url, server)
        extraObjects.forEach { (path, objects) ->
            objects
                .firstOrNull { "$path${it["id"]}/" == url }
                ?.let {
                    return it
                }
        }
        check(url == DEVICES_PATH + "1/") { "Unexpected getObject: $url" }
        return deviceServerJson
    }

    override suspend fun getObjectOptions(url: String, server: ServerPin?): JsonObject =
        error("unused")

    override suspend fun patchObject(
        url: String,
        body: JsonObject,
        server: ServerPin?,
    ): JsonObject {
        record("patchObject", url, server)
        return JsonObject(deviceServerJson + body)
    }

    override suspend fun createObject(url: String, body: JsonObject, server: ServerPin?) =
        error("unused")

    override suspend fun deleteObject(url: String, server: ServerPin?) = error("unused")

    override suspend fun getJournalEntryOptions(server: ServerPin?): JsonObject = error("unused")

    override suspend fun getJsonArray(url: String, server: ServerPin?): JsonArray = error("unused")

    override suspend fun getSvg(url: String, server: ServerPin?): ResponseBody {
        record("getSvg", url, server)
        return "<svg>$url</svg>".toResponseBody("image/svg+xml".toMediaType())
    }

    override suspend fun listDevices(
        limit: Int,
        offset: Int,
        search: String?,
        lastUpdatedGte: String?,
        server: ServerPin?,
    ): PagedResponseDto<DeviceDto> {
        record("listDevices", DEVICES_PATH, server)
        val devices =
            listOf(1, 2).map {
                DeviceDto(
                    id = it,
                    url = "$NB$DEVICES_PATH$it/",
                    display = "dev$it",
                    name = "dev$it",
                    rack = NestedRefDto(id = it),
                    deviceType = DeviceTypeRefDto(id = 9 + it, model = "model-${9 + it}"),
                    lastUpdated = "2026-12-01T00:00:00Z",
                )
            }
        return PagedResponseDto(count = devices.size, results = devices)
    }

    override suspend fun getDevice(id: Int, server: ServerPin?): DeviceDto {
        record("getDevice", "$DEVICES_PATH$id/", server)
        return DeviceDto(id = id, url = "$NB$DEVICES_PATH$id/", display = "dev$id", name = "dev$id")
    }

    override suspend fun getDeviceType(id: Int, server: ServerPin?): DeviceTypeDto {
        record("getDeviceType", "api/dcim/device-types/$id/", server)
        return DeviceTypeDto(
            id = id,
            model = "model-$id",
            frontImage = "${NB}media/devicetype-images/$id-front.png",
        )
    }

    override suspend fun listImageAttachments(
        objectType: String,
        objectId: Int?,
        limit: Int,
        offset: Int,
        server: ServerPin?,
    ): PagedResponseDto<ImageAttachmentDto> {
        record("listImageAttachments", "api/extras/image-attachments/", server)
        val attachment =
            ImageAttachmentDto(
                id = 1,
                name = "photo.png",
                image = IMAGE_MEDIA,
                objectType = objectType,
                objectId = 1,
            )
        return PagedResponseDto(count = 1, results = listOf(attachment))
    }

    override suspend fun export(url: String, server: ServerPin?): ResponseBody {
        record("export", url, server)
        return TOPOLOGY_XML.toResponseBody("application/xml".toMediaType())
    }

    companion object {
        val deviceServerJson: JsonObject = buildJsonObject {
            put("id", 1)
            put("display", "device")
            put("name", "device")
            put("last_updated", "v1")
        }

        const val TOPOLOGY_XML =
            "<mxfile><diagram><mxGraphModel><root><mxCell id=\"0\"/>" +
                "<mxCell id=\"node_1\" value=\"dev1\" vertex=\"1\">" +
                "<mxGeometry x=\"0\" y=\"0\" width=\"10\" height=\"10\"/></mxCell>" +
                "</root></mxGraphModel></diagram></mxfile>"
    }
}

// -- in-memory DAOs, one set per fake server ---------------------------------------------------

internal class MemObjectDao : NetBoxObjectDao {
    private val rows = LinkedHashMap<Pair<String, Int>, NetBoxObjectEntity>()
    private val rowIds = HashMap<Pair<String, Int>, Long>()
    private var nextRowId = 1L

    fun tokens(): Set<String> = rows.keys.mapTo(linkedSetOf()) { "object:${it.first}:${it.second}" }

    private fun put(obj: NetBoxObjectEntity) {
        val key = obj.endpointPath to obj.id
        rows[key] = obj
        rowIds.getOrPut(key) { nextRowId++ }
    }

    override fun observeAll(endpointPath: String): Flow<List<NetBoxObjectEntity>> =
        flowOf(emptyList())

    override fun search(endpointPath: String, query: String): Flow<List<NetBoxObjectEntity>> =
        flowOf(emptyList())

    override fun searchAllInEndpoint(
        endpointPath: String,
        query: String,
        limit: Int,
    ): Flow<List<NetBoxObjectEntity>> = flowOf(emptyList())

    override fun observeByRelatedObjectId(
        endpointPath: String,
        relatedObjectId: Int,
    ): Flow<List<NetBoxObjectEntity>> = flowOf(emptyList())

    override suspend fun getByRelatedObjectId(
        endpointPath: String,
        relatedObjectId: Int,
    ): List<NetBoxObjectEntity> =
        getAll(endpointPath).filter { it.relatedObjectId == relatedObjectId }

    override fun observeById(endpointPath: String, id: Int): Flow<NetBoxObjectEntity?> =
        flowOf(rows[endpointPath to id])

    override fun observeAllObjects(): Flow<List<NetBoxObjectEntity>> = flowOf(rows.values.toList())

    override fun observeAllEndpointPaths(): Flow<List<String>> =
        flowOf(rows.keys.map { it.first }.distinct())

    override fun observeThumbnails(endpointPath: String): Flow<List<ObjectThumbnail>> =
        flowOf(emptyList())

    override suspend fun getById(endpointPath: String, id: Int): NetBoxObjectEntity? =
        rows[endpointPath to id]

    override fun searchAll(query: String, limit: Int): Flow<List<NetBoxObjectEntity>> =
        flowOf(emptyList())

    override suspend fun upsertAll(objects: List<NetBoxObjectEntity>) = objects.forEach { put(it) }

    override suspend fun upsert(obj: NetBoxObjectEntity) = put(obj)

    override suspend fun delete(endpointPath: String, id: Int) {
        rows.remove(endpointPath to id)
    }

    override suspend fun count(endpointPath: String): Int =
        rows.keys.count { it.first == endpointPath }

    override suspend fun countAll(): Int = rows.size

    override suspend fun getAll(endpointPath: String): List<NetBoxObjectEntity> =
        rows.values.filter { it.endpointPath == endpointPath }

    override suspend fun getAll(): List<NetBoxObjectEntity> = rows.values.toList()

    override suspend fun pendingIds(endpointPath: String): List<Int> = emptyList()

    override fun observeInterfaceIpAddressRows(
        ipEndpointPath: String,
        interfaceEndpointPath: String,
        deviceId: Int,
    ): Flow<List<RelatedJsonRow>> = flowOf(emptyList())

    override fun observeFingerprints(): Flow<List<ObjectFingerprintRow>> = flowOf(emptyList())

    override suspend fun stamps(endpointPath: String): List<ObjectStamp> =
        getAll(endpointPath).map { ObjectStamp(it.id, it.syncedAt) }

    override suspend fun getByIds(endpointPath: String, ids: List<Int>): List<NetBoxObjectEntity> =
        emptyList()

    override suspend fun lastUpdatedFor(
        endpointPath: String,
        ids: List<Int>,
    ): List<ObjectLastUpdated> = emptyList()

    override suspend fun mediaCandidatePage(
        afterRowId: Long,
        limit: Int,
    ): List<MediaCandidateRow> =
        rows
            .filter { (key, value) -> "/media/" in value.json && rowIds.getValue(key) > afterRowId }
            .map { (key, value) -> MediaCandidateRow(rowIds.getValue(key), value.json) }
            .sortedBy { it.rowId }
            .take(limit)

    override suspend fun pruneStale(endpointPath: String, cutoff: Long) {
        rows.entries.removeAll { it.key.first == endpointPath && it.value.syncedAt < cutoff }
    }
}

internal class MemDeviceDao : DeviceDao {
    private val rows = LinkedHashMap<Int, DeviceEntity>()

    fun tokens(): Set<String> = rows.keys.mapTo(linkedSetOf()) { "device:$it" }

    override fun observeAll(): Flow<List<DeviceEntity>> = flowOf(rows.values.toList())

    override fun observeLookup(): Flow<List<DeviceLookup>> = flowOf(emptyList())

    override fun observeByNames(
        names: List<String>,
        lowerNames: List<String>,
    ): Flow<List<ConnectedDeviceRow>> = flowOf(emptyList())

    override fun search(query: String): Flow<List<DeviceEntity>> = flowOf(emptyList())

    override fun observeById(id: Int): Flow<DeviceEntity?> = flowOf(rows[id])

    override suspend fun getById(id: Int): DeviceEntity? = rows[id]

    override suspend fun getByAssetTag(
        assetTag: String,
        assetTagWithoutPrefix: String,
    ): DeviceEntity? = null

    override suspend fun getBySerial(serial: String): List<DeviceEntity> = emptyList()

    override fun observeInRack(rackId: Int): Flow<List<DeviceEntity>> =
        flowOf(rows.values.filter { it.rackId == rackId })

    override suspend fun getAll(): List<DeviceEntity> = rows.values.toList()

    override suspend fun deleteById(id: Int) {
        rows.remove(id)
    }

    override suspend fun upsertAll(devices: List<DeviceEntity>) = devices.forEach { upsert(it) }

    override suspend fun upsert(device: DeviceEntity) {
        rows[device.id] = device
    }

    override suspend fun clear() = rows.clear()

    override suspend fun count(): Int = rows.size

    override fun observeCount(): Flow<Int> = flowOf(rows.size)

    override suspend fun pruneStale(cutoff: Long) {
        rows.values.removeAll { it.syncedAt < cutoff }
    }

    override suspend fun pendingDeviceIds(): List<Int> = emptyList()

    override suspend fun countChangedInRack(rackId: Int, cutoff: Long): Int =
        rows.values.count { it.rackId == rackId && it.syncedAt >= cutoff }
}

internal class MemDeviceTypeDao : DeviceTypeDao {
    private val rows = LinkedHashMap<Int, DeviceTypeEntity>()

    fun tokens(): Set<String> = rows.keys.mapTo(linkedSetOf()) { "deviceType:$it" }

    override fun observeAll(): Flow<List<DeviceTypeEntity>> = flowOf(rows.values.toList())

    override fun observeById(id: Int): Flow<DeviceTypeEntity?> = flowOf(rows[id])

    override suspend fun getById(id: Int): DeviceTypeEntity? = rows[id]

    override suspend fun getAll(): List<DeviceTypeEntity> = rows.values.toList()

    override suspend fun countWithImages(): Int = rows.size

    override suspend fun upsert(deviceType: DeviceTypeEntity) {
        rows[deviceType.id] = deviceType
    }
}

internal class MemImageAttachmentDao : ImageAttachmentDao {
    private val rows = LinkedHashMap<Int, ImageAttachmentEntity>()

    fun tokens(): Set<String> = rows.keys.mapTo(linkedSetOf()) { "imageAttachment:$it" }

    override fun observeFor(objectType: String, objectId: Int): Flow<List<ImageAttachmentEntity>> =
        flowOf(emptyList())

    override suspend fun upsertAll(attachments: List<ImageAttachmentEntity>) {
        attachments.forEach { rows[it.id] = it }
    }

    override suspend fun getAll(): List<ImageAttachmentEntity> = rows.values.toList()

    override suspend fun count(): Int = rows.size

    override suspend fun clearFor(objectType: String, objectId: Int) {
        rows.values.removeAll { it.objectType == objectType && it.objectId == objectId }
    }

    override suspend fun clearForObjectType(objectType: String) {
        rows.values.removeAll { it.objectType == objectType }
    }
}

internal class MemModelDao : NetBoxModelDao {
    private val rows = LinkedHashMap<String, NetBoxModelEntity>()

    fun tokens(): Set<String> = rows.keys.mapTo(linkedSetOf()) { "model:$it" }

    override fun observeAll(): Flow<List<NetBoxModelEntity>> = flowOf(rows.values.toList())

    override fun observeByPaths(endpointPaths: Set<String>): Flow<List<NetBoxModelEntity>> =
        flowOf(emptyList())

    override suspend fun count(): Int = rows.size

    override suspend fun getAll(): List<NetBoxModelEntity> = rows.values.toList()

    override suspend fun upsertAll(models: List<NetBoxModelEntity>) {
        models.forEach { rows[it.endpointPath] = it }
    }

    override suspend fun clear() = rows.clear()
}

internal class MemRackElevationDao : RackElevationDao {
    private val rows = LinkedHashMap<Triple<Int, String, String>, RackElevationEntity>()

    fun tokens(): Set<String> =
        rows.keys.mapTo(linkedSetOf()) { "elevation:${it.first}:${it.second}" }

    override fun observe(rackId: Int, face: String): Flow<List<RackElevationEntity>> =
        flowOf(emptyList())

    override suspend fun upsertAll(slots: List<RackElevationEntity>) {
        slots.forEach { rows[Triple(it.rackId, it.face, it.slotName)] = it }
    }

    override suspend fun clear(rackId: Int, face: String) {
        rows.keys.removeAll { it.first == rackId && it.second == face }
    }

    override suspend fun count(rackId: Int): Int = rows.keys.count { it.first == rackId }
}

internal class MemCustomFieldDao : CustomFieldDao {
    private val rows = LinkedHashMap<String, CustomFieldEntity>()

    fun tokens(): Set<String> = rows.keys.mapTo(linkedSetOf()) { "customField:$it" }

    override fun observeAll(): Flow<List<CustomFieldEntity>> = flowOf(rows.values.toList())

    override fun observeMarkdownNames(): Flow<List<String>> = flowOf(emptyList())

    override suspend fun delete(name: String) {
        rows.remove(name)
    }

    override suspend fun upsertAll(fields: List<CustomFieldEntity>) {
        fields.forEach { rows[it.name] = it }
    }

    override suspend fun deleteAll() = rows.clear()
}

internal class MemBookmarkDao : BookmarkDao {
    private val rows = LinkedHashMap<Int, BookmarkEntity>()

    fun tokens(): Set<String> = rows.keys.mapTo(linkedSetOf()) { "bookmark:$it" }

    override fun observeAll(): Flow<List<BookmarkEntity>> = flowOf(rows.values.toList())

    override suspend fun upsertAll(bookmarks: List<BookmarkEntity>) {
        bookmarks.forEach { rows[it.id] = it }
    }

    override suspend fun upsert(bookmark: BookmarkEntity) {
        rows[bookmark.id] = bookmark
    }

    override suspend fun clear() = rows.clear()

    override suspend fun delete(id: Int) {
        rows.remove(id)
    }
}

internal class MemObjectChangeDao : ObjectChangeDao {
    private val rows = LinkedHashMap<Int, ObjectChangeEntity>()

    fun tokens(): Set<String> = rows.keys.mapTo(linkedSetOf()) { "change:$it" }

    override fun observeAll(): Flow<List<ObjectChangeEntity>> = flowOf(rows.values.toList())

    override fun observeForTarget(endpointPath: String, id: Int): Flow<List<ObjectChangeEntity>> =
        flowOf(emptyList())

    override suspend fun upsertAll(changes: List<ObjectChangeEntity>) {
        changes.forEach { rows[it.id] = it }
    }

    override suspend fun clear() = rows.clear()
}

internal class MemDashboardStatDao : DashboardStatDao {
    private val rows = LinkedHashMap<String, DashboardStatEntity>()

    fun tokens(): Set<String> = rows.keys.mapTo(linkedSetOf()) { "stat:$it" }

    override fun observeAll(): Flow<List<DashboardStatEntity>> = flowOf(rows.values.toList())

    override suspend fun upsertAll(stats: List<DashboardStatEntity>) {
        stats.forEach { rows[it.endpointPath] = it }
    }
}

internal class MemSyncStateDao : SyncStateDao {
    private val rows = LinkedHashMap<String, SyncStateEntity>()

    fun tokens(): Set<String> =
        rows.values
            .filter { it.watermark != null }
            .mapTo(linkedSetOf()) { "syncState:${it.endpointPath}" }

    override suspend fun get(endpointPath: String): SyncStateEntity? = rows[endpointPath]

    override suspend fun getAll(): List<SyncStateEntity> = rows.values.toList()

    override suspend fun upsert(state: SyncStateEntity) {
        rows[state.endpointPath] = state
    }

    override suspend fun clear() = rows.clear()
}

/** One fake server's whole cache database. */
internal class ServerSide : CacheDaos {
    val devices = MemDeviceDao()
    val models = MemModelDao()
    val objects = MemObjectDao()
    val deviceTypes = MemDeviceTypeDao()
    val imageAttachments = MemImageAttachmentDao()
    val bookmarks = MemBookmarkDao()
    val changes = MemObjectChangeDao()
    val stats = MemDashboardStatDao()
    val customFields = MemCustomFieldDao()
    val pending = FakePendingEditDao().also { it.cacheSink = objects }
    val elevations = MemRackElevationDao()
    val syncState = MemSyncStateDao()

    override fun deviceDao(): DeviceDao = devices

    override fun netBoxModelDao(): NetBoxModelDao = models

    override fun netBoxObjectDao(): NetBoxObjectDao = objects

    override fun deviceTypeDao(): DeviceTypeDao = deviceTypes

    override fun imageAttachmentDao(): ImageAttachmentDao = imageAttachments

    override fun bookmarkDao(): BookmarkDao = bookmarks

    override fun objectChangeDao(): ObjectChangeDao = changes

    override fun dashboardStatDao(): DashboardStatDao = stats

    override fun customFieldDao(): CustomFieldDao = customFields

    override fun pendingEditDao(): PendingEditDao = pending

    override fun recentVisitDao() = error("unused")

    override fun rackElevationDao(): RackElevationDao = elevations

    override fun newsDao(): NewsDao = error("unused")

    override fun cableTraceDao() = error("unused")

    override fun syncStateDao(): SyncStateDao = syncState

    /** The rows a pass could have touched, one token per row, to compare as sets. */
    suspend fun inventory(): Set<String> = buildSet {
        addAll(devices.tokens())
        addAll(models.tokens())
        addAll(objects.tokens())
        addAll(deviceTypes.tokens())
        addAll(imageAttachments.tokens())
        addAll(bookmarks.tokens())
        addAll(changes.tokens())
        addAll(stats.tokens())
        addAll(customFields.tokens())
        addAll(elevations.tokens())
        addAll(syncState.tokens())
        pending.getQueuedAndRejected().forEach {
            add("pending:${it.endpointPath}:${it.id}:${it.state}")
        }
    }

    /** Rows older than any pass (so pruning removes them) plus a queued edit. */
    suspend fun seed() {
        devices.upsert(DeviceDto(id = 99, name = "stale").toEntity().copy(syncedAt = 0L))
        listOf(RACKS_PATH, CHANGES_PATH).forEach {
            objects.upsert(NetBoxObjectEntity(it, 99, "stale", null, "{}", 0L))
        }
        pending.upsert(queuedDeviceEdit())
    }
}

/** Rows only server B has, to prove a decision is made from the pass's server, not from B. */
internal suspend fun ServerSide.seedDistinct() {
    val now = System.currentTimeMillis()
    devices.upsert(
        DeviceDto(id = 55, name = "b-only", rack = NestedRefDto(id = 1))
            .toEntity()
            .copy(syncedAt = now)
    )
    deviceTypes.upsert(DeviceTypeEntity(66, "b-model", "${NB}media/b-front.png", null, now))
    objects.upsert(NetBoxObjectEntity(RACKS_PATH, 77, "b-rack", null, "{}", now))
    objects.upsert(
        NetBoxObjectEntity(
            SITES_PATH,
            78,
            "b-site",
            null,
            """{"image":"${NB}media/b-site.png"}""",
            now,
        )
    )
    imageAttachments.upsertAll(
        listOf(
            ImageAttachmentEntity(
                id = 5,
                objectType = "dcim.device",
                objectId = 55,
                name = "b.png",
                display = null,
                imageUrl = "${NB}media/b-photo.png",
                description = null,
                imageHeight = null,
                imageWidth = null,
                created = null,
                lastUpdated = null,
                syncedAt = now,
            )
        )
    )
    elevations.upsertAll(listOf(RackElevationEntity(1, "front", "U1", 1.0, null, null, false, now)))
}

internal val SEED_TOKENS =
    setOf(
        "device:99",
        "object:$RACKS_PATH:99",
        "object:$CHANGES_PATH:99",
        "pending:$DEVICES_PATH:1:${PendingEditEntity.QUEUED}",
    )

internal fun hashedName(key: String, extension: String): String =
    MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") {
        "%02x".format(it)
    } + extension

/** A real full pass over fakes: see [OfflineSyncFullPassTest]. */
internal class FullPassHarness(val root: File) {
    val a = ServerPin("a")
    val b = ServerPin("b")
    val sideA = ServerSide()
    val sideB = ServerSide()
    val guard = SwitchableServerGuard(sideA, a)
    val log = CallLog()
    val api = PassApi(log)
    val cursorRecords = mutableListOf<Int>()
    var lockEntries = 0

    /** Whether the fake network is Wi-Fi rather than mobile data. */
    var unmetered = true
    val settings: SettingsRepository
    val files: FileDownloadRepository
    val repository: OfflineSyncRepository

    // The collaborators of the pass, for tests of one gating read.
    lateinit var deviceRepository: DeviceRepository
    lateinit var genericObjectRepository: GenericObjectRepository
    lateinit var deviceTypeRepository: DeviceTypeRepository
    lateinit var imageAttachmentRepository: ImageAttachmentRepository
    lateinit var rackElevationRepository: RackElevationRepository
    lateinit var svgDiagramRepository: SvgDiagramRepository
    lateinit var pendingEditRepository: PendingEditRepository

    private val profiles =
        listOf(
            ServerProfile("a", "A", "https://a.test/", "token-a", "cache-a", "ns-a"),
            ServerProfile("b", "B", "https://b.test/", "token-b", "cache-b", "ns-b"),
        )

    /** The injected DAOs stand in for `DynamicDaoProxy`: each call resolves to the active side. */
    private fun <T : Any> active(type: Class<T>, pick: (ServerSide) -> T): T {
        @Suppress("UNCHECKED_CAST")
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            try {
                method.invoke(pick(guard.active as ServerSide), *(args ?: emptyArray<Any?>()))
            } catch (error: InvocationTargetException) {
                throw error.targetException
            }
        } as T
    }

    // The settings only touch the Context lazily (strings for sync issues).
    private fun stubContext(): Context {
        val field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null) as sun.misc.Unsafe
        return unsafe.allocateInstance(ContextWrapper::class.java) as Context
    }

    init {
        val reporter = SyncIssueReporter()
        val offline =
            OkHttpClient.Builder().addInterceptor { throw IOException("no network") }.build()
        val downloads =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    log.record(
                        ApiCall(
                            "download",
                            request.url.toString(),
                            emptyMap(),
                            request.tag(ServerPin::class.java),
                        )
                    )
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("bytes of ${request.url}".toResponseBody("image/png".toMediaType()))
                        .build()
                }
                .build()
        settings =
            SettingsRepository(
                stubContext(),
                SettingsStorage(
                    plain = FakeSharedPreferences(),
                    secureProvider = { FakeSharedPreferences() },
                    legacyStoreExists = { false },
                    isMainThread = { true },
                ),
                TestText,
            )
        settings.setSyncAttachmentsToDisk(true)
        files =
            FileDownloadRepository(
                okHttpClient = downloads,
                filesDir = { File(root, "files") },
                cacheDir = { File(root, "cache") },
                serverProfiles = { profiles },
                activeServer = { profiles.first { it.id == guard.pin.serverId } },
                text = TestText,
                serverGuard = guard,
            )
        val objectDao = active(NetBoxObjectDao::class.java) { it.objects }
        val pendingDao = active(PendingEditDao::class.java) { it.pending }
        val genericObjects = GenericObjectRepository(api, objectDao, Json, reporter, guard)
        val changeSettings =
            object : ChangeNotificationSettings {
                override val cursor: Int
                    get() = cursorRecords.lastOrNull() ?: 0

                override fun recordCursor(id: Int) {
                    cursorRecords += id
                }

                override val enabled: Boolean = false
                override val filters: Set<String> = emptySet()
            }
        repository =
            OfflineSyncRepository(
                deviceRepository =
                    DeviceRepository(api, active(DeviceDao::class.java) { it.devices }, guard)
                        .also {
                            deviceRepository = it
                        },
                dashboardRepository =
                    DashboardRepository(
                        api,
                        active(BookmarkDao::class.java) { it.bookmarks },
                        active(ObjectChangeDao::class.java) { it.changes },
                        objectDao,
                        active(DashboardStatDao::class.java) { it.stats },
                        ChangeNotificationRepository(
                            changeSettings,
                            ChangeNotificationSink {},
                            guard,
                        ),
                        // The news feed is unpinned by design (public RSS, no NetBox URL).
                        NewsRepository(unusedStub<NewsDao>(), offline),
                        settings,
                        Json,
                        guard,
                    ),
                customFieldRepository =
                    CustomFieldRepository(
                        api,
                        active(CustomFieldDao::class.java) { it.customFields },
                        guard,
                    ),
                directoryRepository =
                    DirectoryRepository(
                        api,
                        active(NetBoxModelDao::class.java) { it.models },
                        reporter,
                        guard,
                    ),
                genericObjectRepository = genericObjects.also { genericObjectRepository = it },
                deviceTypeRepository =
                    DeviceTypeRepository(
                            api,
                            active(DeviceTypeDao::class.java) { it.deviceTypes },
                            guard,
                        )
                        .also { deviceTypeRepository = it },
                imageAttachmentRepository =
                    ImageAttachmentRepository(
                            api,
                            active(ImageAttachmentDao::class.java) { it.imageAttachments },
                            guard,
                        )
                        .also { imageAttachmentRepository = it },
                rackElevationRepository =
                    RackElevationRepository(
                            api,
                            active(RackElevationDao::class.java) { it.elevations },
                            guard,
                        )
                        .also { rackElevationRepository = it },
                svgDiagramRepository =
                    SvgDiagramRepository(api, files, guard).also { svgDiagramRepository = it },
                fileDownloadRepository = files,
                settingsRepository = settings,
                pendingEditRepository =
                    PendingEditRepository(
                            api,
                            pendingDao,
                            genericObjects,
                            Json,
                            reporter,
                            TestText,
                            guard,
                        )
                        .also { pendingEditRepository = it },
                topologyRepository = TopologyRepository(api, files, guard),
                syncIssueReporter = reporter,
                serverGuard = guard,
                serverLock =
                    object : ActiveServerLock {
                        override suspend fun <T> withActiveServer(block: suspend () -> T): T {
                            lockEntries++
                            return block()
                        }
                    },
                syncStateDao = active(SyncStateDao::class.java) { it.syncState },
                text = TestText,
                networkMeter = { unmetered },
            )
        // One item at a time, so "the in-flight item" is exactly one item per step.
        repository.concurrency = 1
    }

    suspend fun seedBothServers() {
        sideA.seed()
        sideB.seed()
    }

    fun switchToB() = guard.switchTo(sideB, b)

    suspend fun runPass(): Result<OfflineSyncSummary> = repository.syncAll(forceFullSync = true)

    /** The names of the files of one server's persistent attachment namespace directory. */
    fun filesOf(namespace: String): Set<String> =
        File(root, "files/offline-attachments/$namespace")
            .listFiles()
            .orEmpty()
            .filter { it.isFile }
            .mapTo(linkedSetOf()) { it.name }

    /** Every file the pass wrote anywhere under the fake app directories. */
    fun allFiles(): List<File> = root.walkTopDown().filter { it.isFile }.toList()
}
