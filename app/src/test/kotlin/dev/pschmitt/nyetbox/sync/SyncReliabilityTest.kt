package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.data.db.SyncStateEntity
import dev.pschmitt.nyetbox.data.repository.ListSyncStats
import dev.pschmitt.nyetbox.data.repository.fullSyncTimestampKeys
import dev.pschmitt.nyetbox.ui.settings.serverHostChanged
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** NBC-457/462/463/466: pure decisions behind the sync-reliability fixes. */
class SyncReliabilityTest {
    @Test
    fun `watermark is the pass start minus the safety margin, in whole seconds`() {
        val start = 1_800_000_000_123L // 2027-01-15T08:00:00.123Z
        assertEquals("2027-01-15T07:58:00Z", watermarkFor(start))
    }

    @Test
    fun `only a complete full walk may prune`() {
        val complete = ListSyncStats(upserted = 10, fetched = 10, reportedCount = 10)
        val partial = ListSyncStats(upserted = 6, fetched = 6, reportedCount = 10)
        assertTrue(shouldPruneAfterFetch(wasFullFetch = true, stats = complete))
        assertFalse(shouldPruneAfterFetch(wasFullFetch = true, stats = partial))
        assertFalse(shouldPruneAfterFetch(wasFullFetch = false, stats = complete))
        // More rows than reported (server grew mid-walk) still counts as complete.
        assertTrue(
            shouldPruneAfterFetch(
                true,
                ListSyncStats(upserted = 12, fetched = 12, reportedCount = 10),
            )
        )
    }

    @Test
    fun `a permanently failed endpoint is skipped for one full-sync interval unless forced`() {
        val now = TimeUnit.DAYS.toMillis(100)
        val failed = SyncStateEntity("api/x/", failureCode = 403, failureAt = now - 1_000)
        val old =
            SyncStateEntity(
                "api/x/",
                failureCode = 403,
                failureAt = now - TimeUnit.HOURS.toMillis(25),
            )
        assertTrue(shouldSkipPermanentlyFailedEndpoint(failed, now, forceFullSync = false))
        assertFalse(shouldSkipPermanentlyFailedEndpoint(failed, now, forceFullSync = true))
        assertFalse(shouldSkipPermanentlyFailedEndpoint(old, now, forceFullSync = false))
        assertFalse(shouldSkipPermanentlyFailedEndpoint(null, now, forceFullSync = false))
        assertFalse(
            shouldSkipPermanentlyFailedEndpoint(
                SyncStateEntity("api/x/", watermark = "w"),
                now,
                forceFullSync = false,
            )
        )
    }

    @Test
    fun `every profile's full-sync timestamp key is selected for the schema 20 reset`() {
        val keys =
            setOf(
                "last_full_sync_at",
                "last_full_sync_at:abc",
                "last_full_sync_at:def",
                "last_successful_sync:abc",
                "something_last_full_sync_at",
            )
        assertEquals(
            setOf("last_full_sync_at", "last_full_sync_at:abc", "last_full_sync_at:def"),
            fullSyncTimestampKeys(keys).toSet(),
        )
    }

    @Test
    fun `only a different host counts as a different server`() {
        assertFalse(serverHostChanged("https://netbox.example.com", "https://netbox.example.com/"))
        assertFalse(serverHostChanged("https://Netbox.example.com", "http://netbox.example.com/x"))
        assertTrue(serverHostChanged("https://netbox.example.com", "https://other.example.com"))
        assertTrue(serverHostChanged("https://a.example.com:8443", "https://a.example.com"))
    }
}
