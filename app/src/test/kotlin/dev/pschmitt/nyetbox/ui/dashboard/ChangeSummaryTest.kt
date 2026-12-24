package dev.pschmitt.nyetbox.ui.dashboard

import dev.pschmitt.nyetbox.data.db.ObjectChangeEntity
import dev.pschmitt.nyetbox.ui.generic.RefTarget
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChangeSummaryTest {
    private val labels = DiffLabels("Enabled", "Disabled", "Custom fields")

    @Test
    fun `the status wins over other fields and bookkeeping fields do not count`() = runTest {
        assertEquals(
            ChangeSummary(
                field = "status",
                before = "Active",
                after = "Offline",
                toOffline = true,
                otherFields = 1,
            ),
            summarize(
                """{"comments":"a","status":"active","last_updated":"1"}""",
                """{"comments":"b","status":"offline","last_updated":"2"}""",
            ),
        )
    }

    @Test
    fun `linked objects show their cached name and unknown ones their id`() = runTest {
        assertEquals(
            ChangeSummary(field = "rack", before = "Rack A1", after = "9"),
            summarize("""{"rack":4}""", """{"rack":9}"""),
        )
    }

    @Test
    fun `a rack position loses its decimal`() = runTest {
        assertEquals(
            ChangeSummary(field = "position", before = "40", after = "40.5"),
            summarize("""{"position":"40.0"}""", """{"position":"40.5"}"""),
        )
    }

    @Test
    fun `created and unchanged objects have no summary`() = runTest {
        assertNull(summarize(null, """{"name":"x"}"""))
        assertNull(summarize("""{"last_updated":"1"}""", """{"last_updated":"2"}"""))
    }

    @Test
    fun `an empty snapshot also means created or deleted`() = runTest {
        assertNull(summarize("{}", """{"status":"active","name":"a"}"""))
        assertNull(summarize("""{"status":"active","name":"a"}""", "{}"))
    }

    @Test
    fun `a new journal entry shows its object and text`() = runTest {
        fun entry(action: String) =
            Json.parseToJsonElement(
                    """{"changed_object_type":"extras.journalentry","changed_object_id":7,
                    "action":{"value":"$action"},"prechange_data":{},
                    "postchange_data":{"comments":"Location confirmed:\n rack B04"}}"""
                )
                .jsonObject
        suspend fun line(action: String, name: String?) =
            summarizeChange(
                entry(action),
                labels,
                resolveJournalObject = { id ->
                    name
                        ?.takeIf { id == 7 }
                        ?.let {
                            Json.parseToJsonElement(
                                    """{"id":1,"display":"$it",
                                    "url":"https://netbox.invalid/api/dcim/devices/1/"}"""
                                )
                                .jsonObject
                        }
                },
            ) { _, _ ->
                null
            }
        assertEquals(
            JournalNote(
                RefTarget("core-sw-01", "api/dcim/devices/", 1),
                "Location confirmed: rack B04",
            ),
            line("create", "core-sw-01"),
        )
        assertEquals(JournalNote(null, "Location confirmed: rack B04"), line("create", null))
        assertNull(line("delete", "core-sw-01"))
    }

    @Test
    fun `consecutive changes by one person to one object become one row`() {
        fun change(id: Int, user: String, target: Int?, path: String = "api/dcim/devices/") =
            ObjectChangeEntity(
                id = id,
                time = "",
                userDisplay = user,
                actionValue = "update",
                actionLabel = "Updated",
                objectRepr = "x",
                targetEndpointPath = target?.let { path },
                targetId = target,
                syncedAt = 0,
            )
        val note = JournalNote(RefTarget("a", "api/dcim/devices/", 1), "Location confirmed")
        val changes =
            listOf(
                change(9, "mara", 70, "api/extras/journal-entries/"),
                change(8, "mara", 71, "api/extras/journal-entries/"),
                change(7, "mara", 1),
                change(6, "jon", 1),
                change(5, "jon", 2),
                change(4, "jon", 1),
                change(3, "jon", null),
                change(2, "jon", null),
            )
        assertEquals(
            listOf(9 to 3, 6 to 1, 5 to 1, 4 to 1, 3 to 1, 2 to 1),
            groupChanges(changes, mapOf(9 to note, 8 to note)).map { it.newest.id to it.count },
        )
    }

    @Test
    fun `times get shorter the closer they are`() {
        val now = Instant.parse("2026-01-15T12:00:00Z")
        fun label(iso: String) = changeTimeLabel(iso, now, ZoneId.of("UTC"), Locale.GERMANY)

        assertEquals("09:12", label("2026-01-15T09:12:33.123456Z"))
        assertEquals("Di", label("2026-01-13T09:12:33Z").removeSuffix("."))
        assertEquals("02.01.2026", label("2026-01-02T09:12:33Z"))
        assertEquals("soon", label("soon"))
    }

    private suspend fun summarize(pre: String?, post: String): ChangeLine? =
        summarizeChange(
            Json.parseToJsonElement(
                    """{"changed_object_type":"dcim.device",
                        "prechange_data":${pre ?: "null"},"postchange_data":$post}"""
                )
                .jsonObject,
            labels,
        ) { endpointPath, id ->
            if (endpointPath == "api/dcim/racks/" && id == 4) "Rack A1" else null
        }
}
