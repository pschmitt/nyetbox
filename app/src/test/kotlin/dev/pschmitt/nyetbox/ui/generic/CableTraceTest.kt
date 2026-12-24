package dev.pschmitt.nyetbox.ui.generic

import dev.pschmitt.nyetbox.ui.navigation.Route
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CableTraceTest {
    private fun node(device: Int, port: Int, name: String) =
        CableTraceNode(
            RefTarget(name, "api/dcim/interfaces/", port),
            RefTarget("dev-$device", "api/dcim/devices/", device),
            name,
        )

    private fun cable(id: Int) =
        CableTraceCableInfo(RefTarget("#$id", "api/dcim/cables/", id), "#$id", null, null)

    @Test
    fun `a patch panel between two cables is one hop`() {
        val a = node(1, 1, "Port 3")
        val panelIn = node(2, 2, "Front 3")
        val panelOut = node(2, 3, "Rear 3")
        val b = node(3, 4, "Port 1")
        val steps =
            cableTraceSteps(
                listOf(
                    CableTraceSegment(0, listOf(a), cable(10), listOf(panelIn)),
                    CableTraceSegment(1, listOf(panelOut), cable(11), listOf(b)),
                )
            )
        assertEquals(
            listOf(
                CableTraceStep.Hop(listOf(a)),
                CableTraceStep.Link(cable(10)),
                CableTraceStep.Hop(listOf(panelIn, panelOut)),
                CableTraceStep.Link(cable(11)),
                CableTraceStep.Hop(listOf(b)),
            ),
            steps,
        )
    }

    @Test
    fun `only a way with more than three stops needs its ends named above it`() {
        fun way(stops: Int) = (1..stops).map { CableTraceStep.Hop(listOf(node(it, it, "Port"))) }
        assertNull(traceTitle(way(3)))
        assertEquals("dev-1" to "dev-4", traceTitle(way(4)))
    }

    @Test
    fun `an unconnected end is said so`() {
        val a = node(1, 1, "Port 3")
        assertEquals(
            listOf(CableTraceStep.Hop(listOf(a)), CableTraceStep.OpenEnd),
            cableTraceSteps(listOf(CableTraceSegment(0, listOf(a), null, emptyList()))),
        )
        assertEquals(emptyList<CableTraceStep>(), cableTraceSteps(emptyList()))
    }

    @Test
    fun `labels name both ends of the cable that is open`() {
        val segments =
            listOf(
                CableTraceSegment(0, listOf(node(1, 1, "A")), cable(10), listOf(node(2, 2, "B"))),
                CableTraceSegment(1, listOf(node(2, 3, "C")), cable(11), listOf(node(3, 4, "D"))),
                CableTraceSegment(2, listOf(node(3, 5, "E")), cable(12), emptyList()),
            )
        assertEquals("dev-2 C" to "dev-3 D", cableEndNames(segments, 11))
        assertNull(cableEndNames(segments, 12))
        assertNull(cableEndNames(segments, 99))
    }

    @Test
    fun `cable facts leave out what NetBox does not know`() {
        fun facts(json: String) = cableFacts(Json.parseToJsonElement(json).jsonObject)
        assertEquals(
            CableFacts("CAT6a", "1.5 m", "C-0113", "2196f3"),
            facts(
                """{"type":{"value":"cat6a","label":"CAT6a"},"length":1.5,
                "length_unit":{"value":"m","label":"Meters"},"label":"C-0113","color":"2196f3"}"""
            ),
        )
        assertEquals("2 m", facts("""{"length":2.0,"length_unit":{"value":"m"}}""").length)
        assertEquals(
            CableFacts(null, null, null, null),
            facts("""{"type":null,"length":null,"length_unit":null,"label":"","color":""}"""),
        )
    }

    @Test
    fun `a free rack slot fills the device form`() {
        val route =
            Route.GenericCreate(
                "api/dcim/devices/",
                "device",
                rackId = 4,
                rackPosition = 39,
                rackFace = "front",
            )
        assertEquals("4", rackSlotValue(route, "rack"))
        assertEquals("39", rackSlotValue(route, "position"))
        assertEquals("front", rackSlotValue(route, "face"))
        assertNull(rackSlotValue(route, "site"))
        assertNull(rackSlotValue(route, "name"))
    }
}
