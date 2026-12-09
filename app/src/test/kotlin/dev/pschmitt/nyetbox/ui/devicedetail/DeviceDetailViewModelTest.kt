package dev.pschmitt.nyetbox.ui.devicedetail

import dev.pschmitt.nyetbox.data.db.ConnectedDeviceRow
import dev.pschmitt.nyetbox.data.repository.TopologySnapshot
import dev.pschmitt.nyetbox.data.topology.TopologyEdge
import dev.pschmitt.nyetbox.data.topology.TopologyGraph
import dev.pschmitt.nyetbox.data.topology.TopologyNode
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceDetailViewModelTest {
    @Test
    fun `preserves IPv6 interface address and prefix from cached JSON`() {
        val result =
            parseInterfaceIpAddress(
                objectId = 91,
                rawJson =
                    """{
                        "assigned_object_type":"dcim.interface",
                        "assigned_object_id":17,
                        "address":"2001:db8:2::91/64"
                    }""",
            )

        assertEquals(
            ParsedInterfaceIpAddress(
                interfaceId = 17,
                ipAddress = InterfaceIpAddress(91, "2001:db8:2::91/64"),
            ),
            result,
        )
    }

    @Test
    fun `resolves manufacturer id from cached device type JSON`() {
        assertEquals(
            42,
            parseManufacturerId(
                "{\"id\":7,\"model\":\"Example\",\"manufacturer\":{\"id\":42,\"name\":\"Example Corp\"}}"
            ),
        )
    }

    @Test
    fun `does not invent manufacturer id when the cached relation is absent`() {
        assertEquals(null, parseManufacturerId("{\"id\":7,\"model\":\"Example\"}"))
    }

    @Test
    fun `resolves cached topology neighbors to device rows`() {
        val graph =
            TopologyGraph(
                nodes = listOf(node("router"), node("switch"), node("server")),
                edges = listOf(TopologyEdge("router-node", "switch-node", "#808080")),
            )
        val names = TopologySnapshot(graph, cachedAt = 0L).neighborNamesOf("router")
        assertEquals(setOf("switch"), names)

        // The DAO returns only rows matching the neighbor names; the current device is dropped.
        val rows = listOf(row(2, "switch"), row(1, "router"))
        assertEquals(listOf(row(2, "switch")), connectedDevicesFor(1, rows))
    }

    private fun row(id: Int, name: String) =
        ConnectedDeviceRow(
            id = id,
            name = name,
            deviceTypeId = null,
            deviceTypeModel = null,
            statusLabel = "Active",
        )

    private fun node(name: String) =
        TopologyNode(
            id = "$name-node",
            label = name,
            x = 0f,
            y = 0f,
            width = 50f,
            height = 50f,
        )
}
