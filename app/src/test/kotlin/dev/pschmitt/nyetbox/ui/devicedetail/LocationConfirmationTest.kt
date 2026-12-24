package dev.pschmitt.nyetbox.ui.devicedetail

import dev.pschmitt.nyetbox.ui.generic.JournalEntryUi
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
}
