package dev.pschmitt.nyetbox.ui.sync

import dev.pschmitt.nyetbox.sync.SyncOverview
import dev.pschmitt.nyetbox.sync.SyncRunOutcome
import dev.pschmitt.nyetbox.sync.SyncRunRecord
import dev.pschmitt.nyetbox.sync.SyncTrigger
import dev.pschmitt.nyetbox.ui.common.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncFormattingTest {
    private val minute = 60_000L
    private val now = 1_000_000_000L

    @Test
    fun `durations`() {
        assertEquals("0s", formatSyncDuration(0).text())
        assertEquals("42s", formatSyncDuration(42_000).text())
        assertEquals("3m 12s", formatSyncDuration(192_000).text())
        assertEquals("5m", formatSyncDuration(300_000).text())
        assertEquals("1h 5m", formatSyncDuration(3_900_000).text())
    }

    @Test
    fun `relative times in both directions`() {
        assertEquals("just now", formatSyncRelativeTime(now - 10_000, now).text())
        assertEquals("5m ago", formatSyncRelativeTime(now - 5 * minute, now).text())
        assertEquals("in 3h", formatSyncRelativeTime(now + 180 * minute, now).text())
        assertEquals("2d ago", formatSyncRelativeTime(now - 2 * 24 * 60 * minute, now).text())
    }

    @Test
    fun `summary line names pass type, duration, items and warnings`() {
        val run =
            SyncRunRecord(
                id = "a",
                trigger = SyncTrigger.Manual,
                startedAt = now,
                finishedAt = now + 42_000,
                outcome = SyncRunOutcome.SucceededWithWarnings,
                isFullSync = true,
                itemsRefreshed = 1234,
                warnings = listOf("x", "y"),
            )

        assertEquals(
            "Full sync · 42s · 1,234 items refreshed · 2 warnings",
            run.summaryLine().text(),
        )
    }

    @Test
    fun `waiting overview explains why and still shows the last run`() {
        val lastRun =
            SyncRunRecord(
                id = "b",
                trigger = SyncTrigger.Periodic,
                startedAt = now - 65 * minute,
                finishedAt = now - 60 * minute,
                outcome = SyncRunOutcome.Failed,
                isFullSync = false,
                message = "HTTP 502",
            )
        val overview =
            SyncOverview(
                lastRun = lastRun,
                waitingReason = "Battery Saver is on",
                waitingSince = now - 10 * minute,
                nextAutomaticSyncAt = now + 120 * minute,
            )

        assertEquals("Waiting to sync", overview.headline(now - 600 * minute).text())
        val lines =
            overview.detailLines(lastSuccessfulSyncAt = now - 600 * minute, now, false).map {
                it.text()
            }
        assertEquals("Battery Saver is on (since 10m ago)", lines[0])
        assertTrue(lines[1].startsWith("Background sync 1h ago · Quick check"))
        assertEquals("HTTP 502", lines[2])
        assertEquals("Last complete sync 10h ago", lines[3])
        assertEquals("Next background sync in 2h", lines[4])
    }

    @Test
    fun `offline mode replaces every other detail`() {
        assertEquals(
            listOf("Offline mode is on, sync is paused"),
            SyncOverview(waitingReason = "x").detailLines(null, now, offlineMode = true).map {
                it.text()
            },
        )
    }

    @Test
    fun `compact line keeps the card to one quiet line`() {
        val succeeded =
            SyncRunRecord(
                id = "c",
                trigger = SyncTrigger.Periodic,
                startedAt = now - 6 * minute,
                finishedAt = now - 5 * minute,
                outcome = SyncRunOutcome.SucceededWithWarnings,
                warnings = listOf("a", "b"),
            )
        val failed = succeeded.copy(outcome = SyncRunOutcome.Failed, message = "HTTP 502")

        assertEquals(
            "5m ago · 2 warnings",
            SyncOverview(lastRun = succeeded).compactLine(null, now, false)?.text(),
        )
        assertEquals(
            "HTTP 502",
            SyncOverview(lastRun = failed).compactLine(null, now, false)?.text(),
        )
        assertEquals(
            "Battery Saver is on",
            SyncOverview(lastRun = failed, waitingReason = "Battery Saver is on")
                .compactLine(null, now, false)
                ?.text(),
        )
        assertEquals("Never synced yet", SyncOverview().compactLine(null, now, false)?.text())
        assertEquals(null, SyncOverview(isSyncing = true).compactLine(null, now, false)?.text())
    }

    private fun run(outcome: SyncRunOutcome, finishedAt: Long = now) =
        SyncRunRecord(
            id = "d",
            trigger = SyncTrigger.Startup,
            startedAt = finishedAt,
            finishedAt = finishedAt,
            outcome = outcome,
        )

    // NBC-511
    @Test
    fun `a skipped run does not count as a sync that just happened`() {
        val overview = SyncOverview(lastRun = run(SyncRunOutcome.UpToDate))

        assertEquals("Synced", overview.headline(now - 4 * minute).text())
        assertEquals("4m ago", overview.compactLine(now - 4 * minute, now, false)?.text())
        assertEquals("Not synced yet", overview.headline(null).text())
        assertEquals("Never synced yet", overview.compactLine(null, now, false)?.text())
    }

    @Test
    fun `an unreachable server is not reported as synced`() {
        val overview =
            SyncOverview(lastRun = run(SyncRunOutcome.Retrying).copy(message = "No connection"))

        assertEquals("Last sync failed, retrying", overview.headline(null).text())
        assertEquals("No connection", overview.compactLine(null, now, false)?.text())
    }

    @Test
    fun `the last sync is never in the future`() {
        // The status clock ticks every few seconds, so a run can end after it.
        val justFinished = SyncOverview(lastRun = run(SyncRunOutcome.Succeeded, now + 3_000))
        assertEquals("Just now", justFinished.compactLine(now + 3_000, now, false)?.text())
        assertTrue(
            justFinished.detailLines(now + 3_000, now, false).none { it.text().contains("in ") }
        )

        // The device clock was set back by two hours: neither "in 2h" nor "just now" is true.
        val later = now + 120 * minute
        assertEquals(formatSyncTimestamp(later), formatSyncPastTime(later, now).text())
    }
}
