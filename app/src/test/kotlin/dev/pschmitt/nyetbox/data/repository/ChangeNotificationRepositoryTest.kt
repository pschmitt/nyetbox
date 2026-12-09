package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.ServerPin
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NBC-497/NBC-499: a changelog page belongs to the server it was fetched for; processing it after a
 * switch must neither read nor advance the (per active server) notification cursor.
 */
class ChangeNotificationRepositoryTest {
    private val a = ServerPin("a")
    private val b = ServerPin("b")

    private class FakeSettings : ChangeNotificationSettings {
        override var cursor = 0
        val recorded = mutableListOf<Int>()
        override var enabled = true
        override var filters: Set<String> = setOf("all")

        override fun recordCursor(id: Int) {
            recorded += id
            cursor = id
        }
    }

    private fun change(id: Int) =
        JsonObject(
            mapOf(
                "id" to JsonPrimitive(id),
                "action" to
                    JsonObject(
                        mapOf(
                            "value" to JsonPrimitive("update"),
                            "label" to JsonPrimitive("Updated"),
                        )
                    ),
                "changed_object_type" to JsonPrimitive("dcim.device"),
                "object_repr" to JsonPrimitive("device-$id"),
            )
        )

    private val posted = mutableListOf<List<ChangeNotificationEvent>>()
    private val settings = FakeSettings()
    private val guard = SwitchableServerGuard(FakeServerDaos(), a)
    private val repository =
        ChangeNotificationRepository(settings, ChangeNotificationSink { posted += it }, guard)

    @Test
    fun `a page for the active server records the cursor and notifies about newer changes`() {
        // The first page is the baseline: it moves the cursor but notifies nothing.
        repository.process(listOf(change(5), change(7)), guard.capture())
        assertEquals(listOf(7), settings.recorded)
        assertTrue(posted.isEmpty())

        repository.process(listOf(change(9), change(8), change(7)), guard.capture())

        assertEquals(listOf(7, 9), settings.recorded)
        assertEquals(listOf(listOf(8, 9)), posted.map { events -> events.map { it.id }.sorted() })
    }

    @Test
    fun `a page fetched for a server that is no longer active is dropped untouched`() {
        settings.cursor = 7
        val token = guard.capture()
        assertEquals(a, token.server)
        guard.switchTo(FakeServerDaos(), b)

        repository.process(listOf(change(20), change(21)), token)

        // B's cursor was neither read to filter A's page nor advanced by it, nothing was posted.
        assertTrue(settings.recorded.isEmpty())
        assertEquals(7, settings.cursor)
        assertTrue(posted.isEmpty())

        // A page fetched for B afterwards is processed normally.
        repository.process(listOf(change(21)), guard.capture())
        assertEquals(listOf(21), settings.recorded)
        assertEquals(1, posted.size)
    }

    @Test
    fun `notifications stay off when disabled but the cursor still advances`() {
        settings.cursor = 1
        settings.enabled = false

        repository.process(listOf(change(2)), guard.capture())

        assertEquals(listOf(2), settings.recorded)
        assertTrue(posted.isEmpty())
    }
}
