package dev.pschmitt.nyetbox.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * NBC-466: Room schema 19 -> 20 (per-endpoint `sync_state`, outbox `errorMessage`/`inFlightAt`),
 * validated against the exported 19.json / 20.json schemas.
 */
@RunWith(AndroidJUnit4::class)
class Migration19To20Test {
    @get:Rule
    val helper =
        MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun migrationKeepsOutboxRowsAndAddsSyncState() {
        helper.createDatabase(DB_NAME, 19).apply {
            execSQL(
                """
                INSERT INTO pending_edits
                    (endpointPath, id, baseJson, localJson, patchJson, state, serverJson, createdAt)
                VALUES ('api/dcim/devices/', 1, '{}', '{"name":"local"}', '{"name":"local"}',
                        'queued', NULL, 1)
                """
                    .trimIndent()
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(DB_NAME, 20, true, MIGRATION_19_20)

        migrated
            .query("SELECT state, errorMessage, inFlightAt FROM pending_edits WHERE id = 1")
            .use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("queued", cursor.getString(0))
                assertTrue(cursor.isNull(1))
                assertTrue(cursor.isNull(2))
            }
        migrated.query("SELECT COUNT(*) FROM sync_state").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        migrated.execSQL(
            "INSERT INTO sync_state(endpointPath, watermark) VALUES ('api/dcim/sites/', '2026-12-09T10:00:00Z')"
        )
        migrated.close()
    }

    private companion object {
        const val DB_NAME = "migration-19-20-test"
    }
}
