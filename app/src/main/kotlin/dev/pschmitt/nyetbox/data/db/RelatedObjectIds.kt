package dev.pschmitt.nyetbox.data.db

import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.data.schema.jsonInt
import dev.pschmitt.nyetbox.data.schema.jsonString
import kotlinx.serialization.json.JsonObject

/** Endpoints whose rows are always scoped to one owning device via a `device` reference. */
internal val DEVICE_SCOPED_ENDPOINTS =
    setOf(
        NetBoxRef.INTERFACES_ENDPOINT_PATH,
        "api/dcim/front-ports/",
        "api/dcim/rear-ports/",
        "api/dcim/power-ports/",
        "api/dcim/console-ports/",
        "api/dcim/power-outlets/",
        "api/dcim/module-bays/",
    )

internal const val JOURNAL_ENDPOINT_PATH = "api/extras/journal-entries/"

/** The NetBox Documents plugin's `documents` list endpoint, whatever the plugin app label is. */
internal fun isDocumentsEndpointPath(endpointPath: String): Boolean =
    endpointPath.startsWith("api/plugins/") &&
        endpointPath.endsWith("/documents/") &&
        endpointPath.removePrefix("api/plugins/").substringBefore('/').contains("document", true)

/**
 * Precomputes this object's single "parent" relation id at sync/write time (NBC-390 pattern), so
 * the relation can be answered by an index lookup on `(endpointPath, relatedObjectId)` instead of
 * decoding every cached row of the endpoint on each screen open:
 * - device components (interfaces, ports, module bays): the owning device id
 * - devices: the rack id (`null` for rackless devices - never matched by a rack lookup)
 * - journal entries: `assigned_object_id`
 * - IP addresses: the interface id, only when assigned to a `dcim.interface` (NBC-477)
 * - Documents plugin documents: the assigned object id (NBC-480); the assigned object *type* is
 *   still verified by the caller against the (now tiny) candidate set
 *
 * Shared by the sync write path and the schema 20 -> 21 backfill so both always agree.
 */
internal fun JsonObject.precomputedRelatedObjectId(endpointPath: String): Int? =
    when {
        endpointPath in DEVICE_SCOPED_ENDPOINTS -> (this["device"] as? JsonObject)?.jsonInt("id")
        endpointPath == NetBoxRef.DEVICES_ENDPOINT_PATH ->
            (this["rack"] as? JsonObject)?.jsonInt("id")
        endpointPath == JOURNAL_ENDPOINT_PATH -> jsonInt("assigned_object_id")
        endpointPath == NetBoxRef.IP_ADDRESSES_ENDPOINT_PATH ->
            if (jsonString("assigned_object_type") == "dcim.interface") {
                jsonInt("assigned_object_id")
            } else {
                null
            }
        isDocumentsEndpointPath(endpointPath) ->
            (this["assigned_object"] as? JsonObject)?.jsonInt("id") ?: jsonInt("assigned_object_id")
        else -> null
    }
