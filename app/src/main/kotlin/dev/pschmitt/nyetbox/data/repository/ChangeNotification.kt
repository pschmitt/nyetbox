package dev.pschmitt.nyetbox.data.repository

import androidx.annotation.StringRes
import dev.pschmitt.nyetbox.R
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

data class ChangeNotificationEvent(
    val id: Int,
    val actionValue: String,
    val actionLabel: String,
    val objectType: String,
    val objectRepr: String,
)

/** Notification filters exposed in Settings. The raw object type is NetBox's app.model key. */
enum class ChangeNotificationFilter(
    val storageKey: String,
    @StringRes val labelRes: Int,
    val actionValue: String? = null,
    val objectType: String? = null,
) {
    All("all", R.string.change_filter_all),
    Created("create", R.string.change_filter_created, actionValue = "create"),
    Updated("update", R.string.change_filter_updated, actionValue = "update"),
    Deleted("delete", R.string.change_filter_deleted, actionValue = "delete"),
    DeviceCreated(
        "create:dcim.device",
        R.string.change_filter_device_created,
        "create",
        "dcim.device",
    ),
    DeviceDeleted(
        "delete:dcim.device",
        R.string.change_filter_device_deleted,
        "delete",
        "dcim.device",
    ),
    CableCreated("create:dcim.cable", R.string.change_filter_cable_created, "create", "dcim.cable"),
    CableDeleted("delete:dcim.cable", R.string.change_filter_cable_deleted, "delete", "dcim.cable");

    fun matches(event: ChangeNotificationEvent): Boolean =
        (actionValue == null || actionValue == event.actionValue) &&
            (objectType == null || objectType == event.objectType)

    companion object {
        fun fromStorage(value: String): ChangeNotificationFilter? = entries.firstOrNull {
            it.storageKey == value
        }
    }
}

fun JsonObject.toChangeNotificationEvent(): ChangeNotificationEvent? {
    val id = this["id"]?.jsonPrimitive?.intOrNull ?: return null
    val action = this["action"] as? JsonObject
    val actionValue = action?.get("value")?.jsonPrimitive?.contentOrNull ?: return null
    val actionLabel = action["label"]?.jsonPrimitive?.contentOrNull ?: actionValue
    val objectType = this["changed_object_type"]?.jsonPrimitive?.contentOrNull ?: return null
    val objectRepr = this["object_repr"]?.jsonPrimitive?.contentOrNull ?: "#$id"
    return ChangeNotificationEvent(id, actionValue, actionLabel, objectType, objectRepr)
}

fun matchingChangeNotificationEvents(
    events: List<ChangeNotificationEvent>,
    filters: Set<ChangeNotificationFilter>,
): List<ChangeNotificationEvent> = events.filter { event -> filters.any { it.matches(event) } }
