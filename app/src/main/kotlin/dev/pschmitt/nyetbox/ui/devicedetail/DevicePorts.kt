package dev.pschmitt.nyetbox.ui.devicedetail

import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.repository.naturalCompare
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** One socket on the front of a device, as drawn in the port grid. */
internal data class DevicePort(
    val id: Int,
    val endpointPath: String,
    val name: String,
    /** Short enough for a small square: the port's number, or the start of its name. */
    val shortLabel: String,
    val cableId: Int?,
    /** Where the cable ends: device name if known, and the port there. */
    val farDevice: String?,
    val farPort: String?,
    val enabled: Boolean,
)

private val portJson = Json { ignoreUnknownKeys = true }

private val TRAILING_NUMBER = Regex("""(\d+)\D*$""")

/** Interface types that have no socket. Wireless ones all start with `ieee802.11`. */
private val TYPES_WITHOUT_SOCKET = setOf("virtual", "bridge", "lag")

internal fun NetBoxObjectEntity.toDevicePort(): DevicePort? {
    val port = runCatching { portJson.parseToJsonElement(json).jsonObject }.getOrNull()
    val type = (port?.get("type") as? JsonObject)?.text("value").orEmpty()
    if (type in TYPES_WITHOUT_SOCKET || type.startsWith("ieee802.11")) return null
    val name = port?.text("name") ?: display
    val farEnd =
        listOf("connected_endpoints", "link_peers").firstNotNullOfOrNull { key ->
            (port?.get(key) as? JsonArray)?.firstOrNull() as? JsonObject
        }
    return DevicePort(
        id = id,
        endpointPath = endpointPath,
        name = name,
        shortLabel = TRAILING_NUMBER.find(name)?.groupValues?.get(1)?.takeLast(3) ?: name.take(4),
        cableId = ((port?.get("cable") as? JsonObject)?.get("id") as? JsonPrimitive)?.intOrNull,
        farDevice =
            (farEnd?.get("device") as? JsonObject)?.let { it.text("display") ?: it.text("name") },
        farPort = farEnd?.let { it.text("display") ?: it.text("name") },
        enabled = (port?.get("enabled") as? JsonPrimitive)?.booleanOrNull ?: true,
    )
}

/** Ports drawn together. [title] is only set where numbers alone would be ambiguous. */
internal data class PortGroup(val title: String?, val ports: List<DevicePort>)

/**
 * One group for a plain device. Two sockets that would both read "1" split the grid by what comes
 * before the number, "GigabitEthernet1/0/" and "TenGigabitEthernet1/1/".
 */
internal fun groupPorts(ports: List<DevicePort>): List<PortGroup> {
    if (ports.isEmpty()) return emptyList()
    if (ports.distinctBy { it.shortLabel }.size == ports.size) return listOf(PortGroup(null, ports))
    return ports
        .groupBy { it.name.replace(TRAILING_NUMBER, "").trim(' ', '/', '-', '.', ':') }
        .map { (title, members) -> PortGroup(title.ifEmpty { null }, members) }
}

/** The device's own sockets. A patch panel has no interfaces, its front ports take their place. */
internal fun devicePorts(
    interfaces: List<NetBoxObjectEntity>,
    frontPorts: List<NetBoxObjectEntity>,
): List<DevicePort> =
    interfaces
        .mapNotNull { it.toDevicePort() }
        .ifEmpty { frontPorts.mapNotNull { it.toDevicePort() } }
        .sortedWith { a, b -> naturalCompare(a.name, b.name) }

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
