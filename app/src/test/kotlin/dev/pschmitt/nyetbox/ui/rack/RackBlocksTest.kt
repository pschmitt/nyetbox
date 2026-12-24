package dev.pschmitt.nyetbox.ui.rack

import dev.pschmitt.nyetbox.data.db.RackElevationEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class RackBlocksTest {
    @Test
    fun `half unit slots merge into devices and free runs`() {
        val blocks =
            rackBlocks(
                listOf(
                    slot(4.5),
                    slot(4.0),
                    slot(3.5, device = 7),
                    slot(3.0, device = 7),
                    slot(2.5, device = 7),
                    slot(2.0, device = 7),
                    slot(1.5, device = 8),
                    slot(1.0, device = 8),
                ),
                offlineDeviceIds = setOf(8),
            )

        assertEquals(listOf(null, 7, 8), blocks.map { it.deviceId })
        assertEquals(listOf(1.0, 2.0, 1.0), blocks.map { it.units })
        assertEquals(listOf(4.0, 2.0, 1.0), blocks.map { it.bottomPosition })
        assertEquals(
            listOf(RackBlockState.Free, RackBlockState.Used, RackBlockState.Offline),
            blocks.map { it.state },
        )
        assertEquals(1, blocks.freeUnits())
    }

    @Test
    fun `whole unit slots of older servers count as one unit each`() {
        val blocks = rackBlocks(listOf(slot(1.0), slot(3.0), slot(2.0, device = 1)))

        assertEquals(listOf(3.0, 2.0, 1.0), blocks.map { it.bottomPosition })
        assertEquals(2, blocks.freeUnits())
    }

    @Test
    fun `a slot taken from the other side is not free although no device is named`() {
        val blocks = rackBlocks(listOf(slot(1.0, occupied = true)))

        assertEquals(RackBlockState.Used, blocks.single().state)
        assertEquals(0, blocks.freeUnits())
    }

    @Test
    fun `a rack without cached slots has no blocks`() {
        assertEquals(emptyList<RackBlock>(), rackBlocks(emptyList()))
    }

    private fun slot(position: Double, device: Int? = null, occupied: Boolean = device != null) =
        RackElevationEntity(
            rackId = 1,
            face = "front",
            slotName = "U$position",
            position = position,
            deviceId = device,
            deviceDisplay = device?.let { "device-$it" },
            occupied = occupied,
            syncedAt = 0,
        )

    private fun block(bottom: Double, units: Double, state: RackBlockState) =
        RackBlock(1, "a", state, "", "", bottom, units)

    @Test
    fun `a single free unit goes by its number and a left-over half by its slot`() {
        val blocks =
            rackBlocks(listOf(slot(31.5), slot(31.0), slot(30.5, 1), slot(30.0, 1), slot(29.5)))
        assertEquals("U31", blocks.first().unitName())
        assertEquals(blocks.last().topSlot, blocks.last().unitName())
    }

    @Test
    fun `long free runs are drawn shorter and keep their outer unit numbers`() {
        val free = block(5.0, 20.0, RackBlockState.Free)
        assertEquals(3.0, free.drawnUnits, 0.0)
        assertEquals(listOf(24, 5), free.unitLabels())
        assertEquals(listOf(6, 5), block(5.0, 2.0, RackBlockState.Free).unitLabels())
        assertEquals(1.0, block(5.0, 0.5, RackBlockState.Used).drawnUnits, 0.0)
        assertEquals(emptyList<Int>(), block(5.5, 0.5, RackBlockState.Free).unitLabels())
    }

    @Test
    fun `the miniature position follows the true scale`() {
        val blocks =
            listOf(
                block(31.0, 10.0, RackBlockState.Used),
                block(11.0, 20.0, RackBlockState.Free),
                block(1.0, 10.0, RackBlockState.Used),
            )
        assertEquals(0f, blocks.miniatureFraction(-4.0), 0.001f)
        assertEquals(0.25f, blocks.miniatureFraction(10.0), 0.001f)
        assertEquals(0.5f, blocks.miniatureFraction(11.5), 0.001f)
        assertEquals(0.75f, blocks.miniatureFraction(13.0), 0.001f)
        assertEquals(1f, blocks.miniatureFraction(99.0), 0.001f)
        assertEquals(0f, emptyList<RackBlock>().miniatureFraction(1.0), 0f)
    }
}
