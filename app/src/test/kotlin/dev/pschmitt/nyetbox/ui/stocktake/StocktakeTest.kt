package dev.pschmitt.nyetbox.ui.stocktake

import dev.pschmitt.nyetbox.data.db.DeviceEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class StocktakeTest {
    private fun device(
        id: Int,
        name: String,
        position: Double? = null,
        rackId: Int? = 4,
        rackName: String? = "Rack B04",
        siteName: String? = "Lab",
    ) =
        DeviceEntity(
            id = id,
            name = name,
            url = "",
            statusValue = null,
            statusLabel = null,
            siteName = siteName,
            siteId = null,
            rackName = rackName,
            rackId = rackId,
            position = position,
            roleName = null,
            manufacturerName = null,
            deviceTypeModel = null,
            deviceTypeId = null,
            serial = null,
            assetTag = null,
            primaryIp = null,
            comments = null,
            lastUpdated = null,
            syncedAt = 0,
        )

    @Test
    fun `the list follows the rack from top to bottom, devices without a unit last`() {
        val devices =
            listOf(
                device(1, "shelf"),
                device(2, "ups", 3.0),
                device(3, "switch", 41.0),
                device(4, "Blade 2"),
            )

        val rows = stocktakeRows(devices, found = setOf(3))

        assertEquals(listOf("switch", "ups", "Blade 2", "shelf"), rows.map { it.name })
        assertEquals(listOf(true, false, false, false), rows.map { it.found })
    }

    @Test
    fun `a device of this rack counts as found`() {
        assertEquals(
            StocktakeScan.Expected(3, "switch"),
            classifyStocktakeScan(device(3, "switch", 41.0), rackId = 4),
        )
    }

    @Test
    fun `a device from elsewhere is named with the place NetBox has for it`() {
        assertEquals(
            StocktakeScan.Misplaced(MisplacedDevice(3, "switch", "Lab, Rack B05")),
            classifyStocktakeScan(device(3, "switch", rackId = 5, rackName = "Rack B05"), 4),
        )
        assertEquals(
            StocktakeScan.Misplaced(MisplacedDevice(3, "switch", null)),
            classifyStocktakeScan(
                device(3, "switch", rackId = null, rackName = null, siteName = null),
                4,
            ),
        )
    }

    @Test
    fun `a shared serial number means the only device of this rack that has it`() {
        val here = device(3, "switch", 41.0)
        val elsewhere = device(8, "spare", rackId = 5, rackName = "Rack B05")

        assertEquals(here, onlyOneInRack(listOf(elsewhere, here), rackId = 4))
    }

    @Test
    fun `a shared serial number is not guessed at`() {
        val first = device(3, "psu-1", 41.0)
        val second = device(4, "psu-2", 40.0)
        val elsewhere = device(8, "psu-3", rackId = 5)
        val nowhere = device(9, "psu-4", rackId = null)

        assertEquals(null, onlyOneInRack(listOf(first, second, elsewhere), rackId = 4))
        assertEquals(null, onlyOneInRack(listOf(elsewhere, nowhere), rackId = 4))
    }
}
