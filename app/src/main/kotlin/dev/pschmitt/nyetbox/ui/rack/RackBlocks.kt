package dev.pschmitt.nyetbox.ui.rack

import dev.pschmitt.nyetbox.data.db.RackElevationEntity
import kotlin.math.ceil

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

/** Long runs of free space are drawn this high, so that a nearly empty rack stays short. */
private const val MAX_FREE_UNITS_DRAWN = 3.0

/** The height of the block in the full drawing, in rack units. A device always gets a whole one. */
internal val RackBlock.drawnUnits: Double
    get() =
        if (state == RackBlockState.Free) units.coerceAtMost(MAX_FREE_UNITS_DRAWN)
        else units.coerceAtLeast(1.0)

/** The whole units of the block from the top down; only the outer two if it is drawn shorter. */
internal fun RackBlock.unitLabels(): List<Int> {
    val top = ceil(bottomPosition + units).toInt() - 1
    val bottom = ceil(bottomPosition).toInt()
    if (bottom > top) return emptyList()
    return if (drawnUnits < units) listOf(top, bottom) else (top downTo bottom).toList()
}

/** The name of a block of at most one unit: half-unit slots of a whole unit go by its number. */
internal fun RackBlock.unitName(): String =
    unitLabels().singleOrNull()?.takeIf { units >= 1.0 }?.let { "U$it" } ?: topSlot

/**
 * Where a point of the full drawing lies in the true-to-scale miniature, from 0 (top) to 1. The two
 * differ because the full drawing shortens free space.
 */
internal fun List<RackBlock>.miniatureFraction(drawnUnitsFromTop: Double): Float {
    val total = sumOf { it.units }
    if (total <= 0.0) return 0f
    var drawn = 0.0
    var real = 0.0
    forEach { block ->
        val height = block.drawnUnits
        if (drawnUnitsFromTop < drawn + height) {
            val inside = ((drawnUnitsFromTop - drawn) / height).coerceIn(0.0, 1.0)
            return ((real + inside * block.units) / total).toFloat()
        }
        drawn += height
        real += block.units
    }
    return 1f
}
