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
 * NBC-477/NBC-480: Room schema 20 -> 21 has no structural change; the migration backfills
 * `netbox_objects.relatedObjectId` for rows cached before the relations were precomputed.
 */
@RunWith(AndroidJUnit4::class)
class Migration20To21Test {
    @get:Rule
    val helper =
        MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun migrationBackfillsRelatedObjectIds() {
        helper.createDatabase(DB_NAME, 20).apply {
            insert("api/dcim/devices/", 1, """{"id":1,"rack":{"id":4}}""")
            insert("api/dcim/devices/", 2, """{"id":2,"rack":null}""")
            insert(
                "api/ipam/ip-addresses/",
                10,
                """{"id":10,"assigned_object_type":"dcim.interface","assigned_object_id":9}""",
            )
            insert(
                "api/plugins/netbox-documents/documents/",
                20,
                """{"id":20,"assigned_object":{"id":1}}""",
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(DB_NAME, 21, true, MIGRATION_20_21)

        assertEquals(4, related(migrated, "api/dcim/devices/", 1))
        assertEquals(null, related(migrated, "api/dcim/devices/", 2))
        assertEquals(9, related(migrated, "api/ipam/ip-addresses/", 10))
        assertEquals(1, related(migrated, "api/plugins/netbox-documents/documents/", 20))
        migrated.close()
    }

    private fun androidx.sqlite.db.SupportSQLiteDatabase.insert(
        endpoint: String,
        id: Int,
        json: String,
    ) {
        execSQL(
            "INSERT INTO netbox_objects (endpointPath, id, display, json, syncedAt) " +
                "VALUES (?, ?, 'x', ?, 1)",
            arrayOf<Any>(endpoint, id, json),
        )
    }

    private fun related(
        db: androidx.sqlite.db.SupportSQLiteDatabase,
        endpoint: String,
        id: Int,
    ): Int? =
        db.query(
                "SELECT relatedObjectId FROM netbox_objects WHERE endpointPath = ? AND id = ?",
                arrayOf<Any>(endpoint, id),
            )
            .use { cursor ->
                assertTrue(cursor.moveToFirst())
                if (cursor.isNull(0)) null else cursor.getInt(0)
            }

    private companion object {
        const val DB_NAME = "migration-20-21-test"
    }
}
