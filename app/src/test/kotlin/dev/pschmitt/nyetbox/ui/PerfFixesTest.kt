package dev.pschmitt.nyetbox.ui

import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.db.RelatedJsonRow
import dev.pschmitt.nyetbox.data.db.precomputedRelatedObjectId
import dev.pschmitt.nyetbox.data.repository.ProgressThrottle
import dev.pschmitt.nyetbox.data.repository.shouldCacheSearchResult
import dev.pschmitt.nyetbox.ui.devicedetail.buildInterfaceIpAddressMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfFixesTest {
    private fun related(path: String, json: String) =
        Json.parseToJsonElement(json).jsonObject.precomputedRelatedObjectId(path)

    @Test
    fun `device components relate to their device`() {
        assertEquals(7, related("api/dcim/interfaces/", """{"id":1,"device":{"id":7}}"""))
    }

    @Test
    fun `devices relate to their rack and rackless devices to nothing`() {
        assertEquals(4, related("api/dcim/devices/", """{"id":1,"rack":{"id":4}}"""))
        assertNull(related("api/dcim/devices/", """{"id":1,"rack":null}"""))
    }

    @Test
    fun `ip addresses relate to an interface only`() {
        assertEquals(
            9,
            related(
                "api/ipam/ip-addresses/",
                """{"assigned_object_type":"dcim.interface","assigned_object_id":9}""",
            ),
        )
        assertNull(
            related(
                "api/ipam/ip-addresses/",
                """{"assigned_object_type":"virtualization.vminterface","assigned_object_id":9}""",
            ),
        )
    }

    @Test
    fun `documents relate to their assigned object`() {
        assertEquals(
            5,
            related("api/plugins/netbox-documents/documents/", """{"assigned_object":{"id":5}}"""),
        )
    }

    @Test
    fun `search results with an unchanged last_updated are not rewritten`() {
        val entity =
            NetBoxObjectEntity(
                endpointPath = "api/dcim/sites/",
                id = 1,
                display = "x",
                secondaryLine = null,
                json = "{}",
                syncedAt = 0L,
                lastUpdated = "2026-01-01",
            )
        assertFalse(shouldCacheSearchResult(mapOf(1 to "2026-01-01"), entity))
        assertTrue(shouldCacheSearchResult(mapOf(1 to "2025-01-01"), entity))
        assertTrue(shouldCacheSearchResult(emptyMap(), entity))
    }

    @Test
    fun `progress throttle skips bursts`() {
        var now = 0L
        val throttle = ProgressThrottle(intervalNanos = 100, nanoTime = { now })
        assertTrue(throttle.shouldEmit())
        now = 50
        assertFalse(throttle.shouldEmit())
        now = 150
        assertTrue(throttle.shouldEmit())
    }

    @Test
    fun `interface ip rows are grouped per interface and sorted`() {
        fun row(id: Int, iface: Int, addr: String) =
            RelatedJsonRow(
                id,
                iface,
                """{"assigned_object_type":"dcim.interface","assigned_object_id":$iface,"address":"$addr"}""",
            )
        val map =
            buildInterfaceIpAddressMap(listOf(row(1, 3, "10.0.0.2/24"), row(2, 3, "10.0.0.1/24")))
        assertEquals(listOf("10.0.0.1/24", "10.0.0.2/24"), map.getValue(3).map { it.address })
    }
}
