package dev.pschmitt.nyetbox.ui.devicedetail

import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DevicePortsTest {
    private fun port(id: Int, json: String, path: String = "api/dcim/interfaces/") =
        NetBoxObjectEntity(
            endpointPath = path,
            id = id,
            display = "port $id",
            secondaryLine = null,
            json = json,
            syncedAt = 0,
        )

    @Test
    fun aCabledPortNamesTheFarEnd() {
        val port =
            port(
                    1,
                    """{"name":"Gi1/0/12","type":{"value":"1000base-t"},"cable":{"id":7},
                    "connected_endpoints":[{"display":"eth0","device":{"display":"server-a"}}]}""",
                )
                .toDevicePort()!!
        assertEquals("12", port.shortLabel)
        assertEquals(7, port.cableId)
        assertEquals("server-a", port.farDevice)
        assertEquals("eth0", port.farPort)
    }

    @Test
    fun aPatchPanelInBetweenIsUsedWhenThereIsNoEndpoint() {
        val port =
            port(
                    1,
                    """{"name":"mgmt","cable":{"id":7},"connected_endpoints":null,
                    "link_peers":[{"display":"Port 3","device":{"display":"panel-a"}}]}""",
                )
                .toDevicePort()!!
        assertEquals("mgmt", port.shortLabel)
        assertEquals("panel-a", port.farDevice)
    }

    @Test
    fun aFreePortHasNoCable() {
        val port = port(1, """{"name":"eth0","cable":null,"enabled":false}""").toDevicePort()!!
        assertNull(port.cableId)
        assertNull(port.farPort)
        assertFalse(port.enabled)
    }

    @Test
    fun interfacesWithoutASocketAreLeftOutAndTheRestIsSortedByNumber() {
        val ports =
            devicePorts(
                interfaces =
                    listOf(
                        port(1, """{"name":"Port 10"}"""),
                        port(2, """{"name":"Port 2"}"""),
                        port(3, """{"name":"vlan1","type":{"value":"virtual"}}"""),
                        port(4, """{"name":"wlan0","type":{"value":"ieee802.11ax"}}"""),
                    ),
                frontPorts = listOf(port(5, """{"name":"Front 1"}""", "api/dcim/front-ports/")),
            )
        assertEquals(listOf("Port 2", "Port 10"), ports.map { it.name })
    }

    @Test
    fun aPatchPanelShowsItsFrontPorts() {
        val ports =
            devicePorts(
                interfaces = emptyList(),
                frontPorts = listOf(port(5, """{"name":"Front 1"}""", "api/dcim/front-ports/")),
            )
        assertEquals("api/dcim/front-ports/", ports.single().endpointPath)
    }

    @Test
    fun brokenJsonStillShowsThePort() {
        assertEquals("port 9", port(9, "{").toDevicePort()?.name)
    }

    @Test
    fun portsWithTheSameNumberAreGroupedByWhatComesBeforeIt() {
        val names = listOf("Gi1/0/1", "Gi1/0/2", "Te1/1/1", "mgmt")
        val ports =
            devicePorts(
                names.mapIndexed { i, name -> port(i, """{"name":"$name"}""") },
                emptyList(),
            )
        assertEquals(
            listOf("Gi1/0" to 2, "mgmt" to 1, "Te1/1" to 1),
            groupPorts(ports).map { it.title to it.ports.size },
        )
    }

    @Test
    fun portsWithDifferentNumbersStayTogether() {
        val ports =
            devicePorts(
                listOf(port(1, """{"name":"Port 1"}"""), port(2, """{"name":"mgmt"}""")),
                emptyList(),
            )
        assertEquals(listOf<String?>(null), groupPorts(ports).map { it.title })
        assertEquals(emptyList<PortGroup>(), groupPorts(emptyList()))
    }
}
