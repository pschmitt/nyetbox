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
}
