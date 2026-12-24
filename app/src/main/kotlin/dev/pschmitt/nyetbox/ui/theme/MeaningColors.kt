package dev.pschmitt.nyetbox.ui.theme

import androidx.compose.ui.graphics.Color

/** Orange means "offline" and nothing else, in every colour scheme. */
val OfflineOrange = Color(0xFFC75B12)
val OnOfflineOrange = Color.White

/** NetBox's status value for a device that is down on purpose or by accident. */
fun isOfflineStatus(value: String?): Boolean = value?.trim().equals("offline", ignoreCase = true)

/**
 * The colour of an object's sticker. Like the label tape it imitates it does not follow the theme,
 * because the colour tells the object type.
 */
enum class TapeColor(val background: Color) {
    Device(Color(0xFFFFD427)),
    Place(Color.White),
    Address(Color(0xFFA9D8FF)),
    Cable(Color(0xFFBDECC3)),
    Other(Color(0xFFDDE3E8)),
}

/** Text and codes on every [TapeColor]. */
val OnTape = Color(0xFF111111)

fun tapeColorForEndpointPath(endpointPath: String): TapeColor =
    when (endpointPath.trim('/')) {
        "api/dcim/devices",
        "api/dcim/modules",
        "api/dcim/inventory-items",
        "api/virtualization/virtual-machines" -> TapeColor.Device
        "api/dcim/racks",
        "api/dcim/sites",
        "api/dcim/locations",
        "api/dcim/regions",
        "api/dcim/site-groups" -> TapeColor.Place
        "api/ipam/ip-addresses",
        "api/ipam/prefixes",
        "api/ipam/ip-ranges" -> TapeColor.Address
        "api/dcim/cables" -> TapeColor.Cable
        else -> TapeColor.Other
    }
