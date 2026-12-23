package dev.pschmitt.nyetbox.ui.common

import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The most recognisable name in an object's JSON, or null when it has none. */
internal fun JsonObject.objectName(): String? =
    sequenceOf("name", "model", "label", "serial", "asset_tag", "display")
        .mapNotNull { key -> (this[key] as? JsonPrimitive)?.contentOrNull }
        .firstOrNull { it.isNotBlank() }

/** The name of the object this local change belongs to, or null when nothing names it. */
internal fun PendingEditEntity.objectName(json: Json): String? =
    sequenceOf(localJson, baseJson, serverJson)
        .filterNotNull()
        .mapNotNull { raw ->
            runCatching { json.decodeFromString(JsonObject.serializer(), raw) }.getOrNull()
        }
        .firstNotNullOfOrNull { it.objectName() }

/** A readable object type such as "Front Port", never an API path. */
internal fun PendingEditEntity.objectType(): String = objectTypeLabel(null, endpointPath, "")
