package dev.pschmitt.nyetbox.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** NBC-505 */
class SyncProgressScaleTest {
    private val all = SyncStep.entries.toSet()

    @Test
    fun `the bar moves while the models are fetched`() {
        val scale = SyncProgressScale(all)
        val fractions = (0..10).map { scale.fraction(SyncStep.Models, it, 10) }

        assertEquals(fractions.sorted(), fractions)
        assertEquals(fractions.size, fractions.distinct().size)
        assertTrue("models are the longest step", fractions.last() - fractions.first() > 0.3f)
    }

    @Test
    fun `a pass goes from zero to one without going back`() {
        val scale = SyncProgressScale(all)
        val starts = SyncStep.entries.map { scale.fraction(it) }

        assertEquals(0f, starts.first(), 0f)
        assertEquals(starts.sorted(), starts)
        assertEquals(1f, scale.fraction(SyncStep.entries.last(), 5, 5), 0.001f)
    }

    @Test
    fun `out-of-order items and a longer plan never move the bar back`() {
        val scale = SyncProgressScale(all - SyncStep.Topology)
        val high = scale.fraction(SyncStep.Models, 8, 10)

        assertEquals(high, scale.fraction(SyncStep.Models, 7, 10), 0f)
        scale.updatePlan(all)
        assertTrue(scale.fraction(SyncStep.Models, 8, 10) >= high)
    }

    @Test
    fun `progress without a fraction falls back to counting steps`() {
        assertEquals(0.5f, SyncProgress("x", step = 2, totalSteps = 4).barFraction(), 0f)
        assertEquals(
            0.7f,
            SyncProgress("x", step = 2, totalSteps = 4, fraction = 0.7f).barFraction(),
            0f,
        )
    }
}
