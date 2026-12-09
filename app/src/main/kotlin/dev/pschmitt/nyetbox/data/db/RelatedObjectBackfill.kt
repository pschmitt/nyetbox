package dev.pschmitt.nyetbox.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Performance pass (NBC-477/480/483): the precomputed `relatedObjectId` column now also covers IP
 * addresses (the interface id) and Documents plugin documents (the assigned object id), and the `OR
 * relatedObjectId IS NULL` fallback of the relation queries was dropped, so every existing row must
 * be backfilled before the first read. There is no schema change (schema 21 is identical to 20);
 * the version bump exists so this one-off, offline-capable Kotlin backfill runs exactly once per
 * cache database - on the next open, with no network and without waiting for a full sync.
 */
val MIGRATION_20_21 =
    object : Migration(20, 21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            backfillRelatedObjectIds(db)
        }
    }

private const val BACKFILL_PAGE_SIZE = 100

/**
 * Fills `relatedObjectId` for every row that has none yet, using the same
 * [precomputedRelatedObjectId] rule the sync write path uses. Pages by `id` so memory stays
 * bounded, and only ever touches rows whose column is still `NULL` (rows a sync already filled are
 * left alone).
 */
internal fun backfillRelatedObjectIds(db: SupportSQLiteDatabase) {
    val parser = Json { ignoreUnknownKeys = true }
    val endpoints = buildList {
        add(NetBoxRef.DEVICES_ENDPOINT_PATH)
        add(NetBoxRef.IP_ADDRESSES_ENDPOINT_PATH)
        add(JOURNAL_ENDPOINT_PATH)
        addAll(DEVICE_SCOPED_ENDPOINTS)
        db.query(
                "SELECT DISTINCT endpointPath FROM netbox_objects WHERE endpointPath LIKE 'api/plugins/%'"
            )
            .use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0).takeIf(::isDocumentsEndpointPath)?.let(::add)
                }
            }
    }
    for (endpoint in endpoints) {
        var afterId = Int.MIN_VALUE
        while (true) {
            val updates = ArrayList<Pair<Int, Int>>()
            var rows = 0
            var lastId = afterId
            db.query(
                    "SELECT id, json FROM netbox_objects " +
                        "WHERE endpointPath = ? AND relatedObjectId IS NULL AND id > ? " +
                        "ORDER BY id LIMIT $BACKFILL_PAGE_SIZE",
                    arrayOf<Any>(endpoint, afterId),
                )
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        rows++
                        lastId = cursor.getInt(0)
                        val related =
                            runCatching { parser.parseToJsonElement(cursor.getString(1)) }
                                .getOrNull()
                                ?.let { it as? JsonObject }
                                ?.precomputedRelatedObjectId(endpoint)
                        if (related != null) updates += lastId to related
                    }
                }
            updates.forEach { (id, related) ->
                db.execSQL(
                    "UPDATE netbox_objects SET relatedObjectId = ? WHERE endpointPath = ? AND id = ?",
                    arrayOf<Any>(related, endpoint, id),
                )
            }
            if (rows < BACKFILL_PAGE_SIZE) break
            afterId = lastId
        }
    }
}
