package dev.pschmitt.nyetbox.ui.rack

import dev.pschmitt.nyetbox.data.db.RackElevationEntity

/** One device or one run of free space in a rack face, ordered from the top of the rack down. */
data class RackBlock(
    val deviceId: Int?,
    val name: String?,
    val state: RackBlockState,
    /** The highest and lowest slot names, e.g. "U36" and "U35". */
    val topSlot: String,
    val bottomSlot: String,
    /** The lowest unit the block covers, which is where NetBox positions a device. */
    val bottomPosition: Double,
    val units: Double,
)

enum class RackBlockState {
    Free,
    Used,
    Offline,
}

/**
 * Merges the slots NetBox returns for one rack face into blocks. NetBox 3.x and later returns half
 * units, older versions whole ones; both work.
 */
internal fun rackBlocks(
    slots: List<RackElevationEntity>,
    offlineDeviceIds: Set<Int> = emptySet(),
): List<RackBlock> {
    val sorted = slots.sortedByDescending { it.position }
    val slotUnits = if (sorted.any { it.position % 1.0 != 0.0 }) 0.5 else 1.0
    val blocks = mutableListOf<RackBlock>()
    sorted.forEach { slot ->
        val state =
            when {
                !slot.occupied && slot.deviceId == null -> RackBlockState.Free
                slot.deviceId in offlineDeviceIds -> RackBlockState.Offline
                else -> RackBlockState.Used
            }
        val last = blocks.lastOrNull()
        if (last != null && last.state == state && last.deviceId == slot.deviceId) {
            blocks[blocks.lastIndex] =
                last.copy(
                    bottomSlot = slot.slotName,
                    bottomPosition = slot.position,
                    units = last.units + slotUnits,
                )
        } else {
            blocks +=
                RackBlock(
                    deviceId = slot.deviceId,
                    name = slot.deviceDisplay,
                    state = state,
                    topSlot = slot.slotName,
                    bottomSlot = slot.slotName,
                    bottomPosition = slot.position,
                    units = slotUnits,
                )
        }
    }
    return blocks
}

/** Whole free units; a leftover half unit cannot take a device. */
internal fun List<RackBlock>.freeUnits(): Int =
    filter { it.state == RackBlockState.Free }.sumOf { it.units }.toInt()
