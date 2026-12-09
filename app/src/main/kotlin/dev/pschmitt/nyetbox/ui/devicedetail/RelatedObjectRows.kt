package dev.pschmitt.nyetbox.ui.devicedetail

import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.db.RelatedJsonRow
import dev.pschmitt.nyetbox.data.repository.naturalCompare
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

private val rowJson = Json { ignoreUnknownKeys = true }

/**
 * One related-object row (interface, port, ...) of the device screen with everything the list item
 * renders already extracted from the row's JSON (NBC-483). Built by the ViewModel on a background
 * dispatcher; the screen used to decode each interface's JSON while composing its item.
 */
data class RelatedObjectRow(
    val id: Int,
    val display: String,
    /** The secondary line shown when the row has no IP/MAC details of its own. */
    val subtitle: String?,
    /** MAC addresses of an interface row, empty for every other endpoint. */
    val macAddresses: List<String> = emptyList(),
)

/** Maps a cached object to its display row; only interface rows need their JSON decoded. */
internal fun NetBoxObjectEntity.toRelatedObjectRow(isInterface: Boolean): RelatedObjectRow =
    if (isInterface) {
        RelatedObjectRow(
            id = id,
            display = display,
            subtitle = interfaceSubtitle(),
            macAddresses = interfaceMacAddresses(),
        )
    } else {
        RelatedObjectRow(id = id, display = display, subtitle = secondaryLine)
    }

/** Groups cached IP-address rows by the interface they are assigned to (NBC-477). */
internal fun buildInterfaceIpAddressMap(
    rows: List<RelatedJsonRow>
): Map<Int, List<InterfaceIpAddress>> =
    buildMap<Int, MutableList<InterfaceIpAddress>> {
            rows.forEach { row ->
                parseInterfaceIpAddress(row.id, row.json)?.let { assignment ->
                    getOrPut(assignment.interfaceId) { mutableListOf() }.add(assignment.ipAddress)
                }
            }
        }
        .mapValues { (_, addresses) ->
            addresses
                .distinctBy { it.id }
                .sortedWith { a, b -> naturalCompare(a.address, b.address) }
        }

/** Pull the useful network identity into interface list subtitles when NetBox includes it. */
internal fun NetBoxObjectEntity.interfaceMacAddresses(): List<String> {
    val objectJson =
        runCatching { rowJson.parseToJsonElement(json).jsonObject }.getOrNull()
            ?: return emptyList()
    return objectJson.macAddresses()
}

private fun JsonObject.macAddresses(): List<String> {
    val source = this
    return buildList {
            listOf("mac_address", "primary_mac_address").forEach { key ->
                source[key]?.displayValue()?.let(::add)
            }
            (source["mac_addresses"] as? JsonArray).orEmpty().forEach { element ->
                element.displayValue()?.let(::add)
            }
        }
        .distinct()
}

internal fun NetBoxObjectEntity.interfaceSubtitle(
    cachedIpAddresses: List<String> = emptyList()
): String? {
    val objectJson =
        runCatching { rowJson.parseToJsonElement(json).jsonObject }.getOrNull()
            ?: return secondaryLine
    val addresses =
        buildList {
                val ipList = objectJson["ip_addresses"] as? JsonArray
                ipList.orEmpty().forEach { element -> element.displayValue()?.let(::add) }
                listOf("primary_ip4", "primary_ip6", "ip_address").forEach { key ->
                    objectJson[key]?.displayValue()?.let(::add)
                }
                addAll(cachedIpAddresses)
            }
            .distinct()
    val macAddresses = objectJson.macAddresses()
    val networkParts = buildList {
        if (addresses.isNotEmpty()) add("IP: ${addresses.joinToString(", ")}")
        if (macAddresses.isNotEmpty()) add("MAC: ${macAddresses.joinToString(", ")}")
    }
    return networkParts.joinToString(" · ").takeIf { it.isNotBlank() } ?: secondaryLine
}

private fun JsonElement.displayValue(): String? =
    when (this) {
        is JsonPrimitive -> contentOrNull?.takeIf { it.isNotBlank() }
        is JsonObject ->
            listOf("address", "display", "cidr", "value")
                .asSequence()
                .mapNotNull { key -> this[key]?.displayValue() }
                .firstOrNull()
        else -> null
    }
