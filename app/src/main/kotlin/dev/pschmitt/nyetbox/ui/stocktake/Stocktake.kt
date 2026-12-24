package dev.pschmitt.nyetbox.ui.stocktake

import dev.pschmitt.nyetbox.data.db.DeviceEntity

/** One device NetBox expects in the rack. */
internal data class StocktakeRow(
    val deviceId: Int,
    val name: String,
    val position: Double?,
    val found: Boolean,
)

/** A scanned device that NetBox has somewhere else. */
internal data class MisplacedDevice(val deviceId: Int, val name: String, val place: String?)

/** From the top of the rack down, like walking along it; devices without a unit come last. */
internal fun stocktakeRows(devices: List<DeviceEntity>, found: Set<Int>): List<StocktakeRow> =
    devices
        .sortedWith(
            compareByDescending<DeviceEntity> { it.position ?: Double.NEGATIVE_INFINITY }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        )
        .map { StocktakeRow(it.id, it.name, it.position, it.id in found) }

internal sealed interface StocktakeScan {
    data class Expected(val deviceId: Int, val name: String) : StocktakeScan

    data class Misplaced(val device: MisplacedDevice) : StocktakeScan
}

/** What a scanned [device] means for the stocktake of [rackId]. */
internal fun classifyStocktakeScan(device: DeviceEntity, rackId: Int): StocktakeScan =
    if (device.rackId == rackId) StocktakeScan.Expected(device.id, device.name)
    else
        StocktakeScan.Misplaced(
            MisplacedDevice(
                device.id,
                device.name,
                listOfNotNull(device.siteName, device.rackName)
                    .filter(String::isNotBlank)
                    .joinToString(", ")
                    .ifEmpty { null },
            )
        )
