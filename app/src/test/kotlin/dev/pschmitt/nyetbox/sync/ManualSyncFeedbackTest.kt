package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.ui.common.UiText
import dev.pschmitt.nyetbox.ui.common.text
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** NBC-502: a pull on the dashboard always ends in a visible result. */
@OptIn(ExperimentalCoroutinesApi::class)
class ManualSyncFeedbackTest {
    private val runs = MutableStateFlow(emptyList<SyncRunRecord>())
    private val messages = mutableListOf<UiText>()

    private fun run(
        outcome: SyncRunOutcome,
        id: String = "new",
        startedAt: Long = 100L,
        items: Int? = null,
        trigger: SyncTrigger = SyncTrigger.Manual,
    ) =
        SyncRunRecord(
            id = id,
            trigger = trigger,
            startedAt = startedAt,
            outcome = outcome,
            itemsRefreshed = items,
        )

    private fun TestScope.request(runningAtRequest: String? = null) = launch {
        reportManualSync(runs, requestedAt = 100L, runningAtRequest) { messages += it }
    }

    @Test
    fun `reports the result of the requested run only`() = runTest {
        runs.value = listOf(run(SyncRunOutcome.Failed, id = "old", startedAt = 50L))
        request()
        runCurrent()
        runs.value = listOf(run(SyncRunOutcome.Running)) + runs.value
        runCurrent()
        assertTrue(messages.isEmpty())

        runs.value = listOf(run(SyncRunOutcome.Succeeded, items = 0))
        runCurrent()

        assertEquals(listOf("Already up to date"), messages.map { it.text() })
    }

    @Test
    fun `says that it waits when the sync does not start, then reports the result`() = runTest {
        request()
        advanceTimeBy(MANUAL_SYNC_START_GRACE_MILLIS + 1)
        assertEquals(1, messages.size)
        assertTrue(messages.single().text().contains("waiting"))

        runs.value = listOf(run(SyncRunOutcome.Succeeded, items = 3))
        runCurrent()

        assertEquals("Synced, 3 items refreshed", messages.last().text())
    }

    @Test
    fun `a manual run already under way answers the request`() = runTest {
        runs.value = listOf(run(SyncRunOutcome.Running, id = "busy", startedAt = 10L))
        request(runningAtRequest = "busy")
        runCurrent()

        runs.value = listOf(run(SyncRunOutcome.SucceededWithWarnings, id = "busy", startedAt = 10L))
        runCurrent()

        assertEquals("Synced, but some items had problems", messages.single().text())
    }

    @Test
    fun `every finished outcome has a message`() {
        SyncRunOutcome.entries.forEach {
            assertTrue(run(it).resultMessage().text().isNotBlank())
        }
    }
}
