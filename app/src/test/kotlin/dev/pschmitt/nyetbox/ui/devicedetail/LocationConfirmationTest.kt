package dev.pschmitt.nyetbox.ui.devicedetail

import dev.pschmitt.nyetbox.ui.generic.JournalEntryUi
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocationConfirmationTest {
    private fun entry(id: Int, created: String, comments: String) =
        JournalEntryUi(id, created, "success", "Success", comments)

    @Test
    fun otherJournalEntriesDoNotCount() {
        assertNull(
            lastLocationConfirmation(listOf(entry(1, "2026-12-01T10:00:00Z", "Replaced the fan")))
        )
    }

    @Test
    fun theNewestConfirmationWins() {
        val entries =
            listOf(
                entry(1, "2026-11-01T10:00:00Z", "$LOCATION_CONFIRMED_PREFIX: Lab"),
                entry(2, "2026-12-01T10:00:00Z", "$LOCATION_CONFIRMED_PREFIX: Lab, rack A"),
            )
        assertEquals("2026-12-01T10:00:00Z", lastLocationConfirmation(entries)?.created)
    }

    @Test
    fun oneThatIsNotSentYetIsTheNewest() {
        val entries =
            listOf(
                entry(1, "2026-12-01T10:00:00Z", LOCATION_CONFIRMED_PREFIX),
                entry(-1, "", LOCATION_CONFIRMED_PREFIX),
            )
        assertEquals(LocationConfirmation(created = null), lastLocationConfirmation(entries))
    }

    @Test
    fun onlyHalfUnitsShowADecimal() {
        assertEquals("41", formatRackUnit(41.0))
        assertEquals("41.5", formatRackUnit(41.5))
    }

    @Test
    fun aRackThatIsCalledRackIsNotNamedTwice() {
        assertEquals("rack B04", rackInSentence("B04"))
        assertEquals("Rack B04", rackInSentence("Rack B04"))
    }

    @Test
    fun theAgeUsesTheLargestUnitThatFits() {
        val now = Instant.parse("2026-12-24T12:00:00Z").toEpochMilli()
        fun age(created: String) = confirmationAge(created, now)
        assertEquals(ConfirmationAge.JustNow, age("2026-12-24T11:59:30Z"))
        assertEquals(ConfirmationAge.JustNow, age("2026-12-24T12:00:30Z"))
        assertEquals(ConfirmationAge.Past(5, ChronoUnit.MINUTES), age("2026-12-24T11:55:00Z"))
        assertEquals(ConfirmationAge.Past(3, ChronoUnit.HOURS), age("2026-12-24T09:00:00Z"))
        assertEquals(ConfirmationAge.Past(3, ChronoUnit.WEEKS), age("2026-12-02T12:00:00Z"))
        assertEquals(ConfirmationAge.Past(2, ChronoUnit.YEARS), age("2024-12-01T12:00:00Z"))
        assertEquals(ConfirmationAge.Unknown, age("2026-12-25T12:00:00Z"))
        assertEquals(ConfirmationAge.Unknown, age("yesterday"))
    }

    @Test
    fun namesBreakAfterTheirSeparators() {
        assertEquals("core-\u200Bsw_\u200B01.\u200Blab", breakableName("core-sw_01.lab"))
        assertEquals("a--\u200Bb-", breakableName("a--b-"))
    }
}
