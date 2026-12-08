package dev.pschmitt.nyetbox.data.db

import androidx.room.Entity

/** Durable generic-object mutation outbox and conflict snapshot (NBC-32/NBC-145). */
@Entity(tableName = "pending_edits", primaryKeys = ["endpointPath", "id"])
data class PendingEditEntity(
    val endpointPath: String,
    val id: Int,
    val baseJson: String,
    val localJson: String,
    val patchJson: String,
    val state: String,
    val serverJson: String?,
    val createdAt: Long,
    /**
     * Why the server refused this mutation (HTTP status plus a body excerpt) once it is [REJECTED]
     * (NBC-459). `null` for every other state.
     */
    val errorMessage: String? = null,
    /**
     * Set just before a queued create's POST is sent (NBC-460): a retry that finds it set knows the
     * previous attempt may have reached the server, and reconciles by lookup before re-POSTing.
     */
    val inFlightAt: Long? = null,
) {
    companion object {
        const val QUEUED = "queued"
        const val CONFLICT = "conflict"
        /** A queued POST; [id] is a negative local-only cache ID until reconciliation. */
        const val CREATE_QUEUED = "create_queued"
        /** A queued DELETE; the object is hidden from the local cache until reconciliation. */
        const val DELETE_QUEUED = "delete_queued"
        /**
         * The server permanently refused this mutation with a non-retryable 4xx (NBC-459). It is
         * kept - with [errorMessage] - until the user reverts it, but never retried.
         */
        const val REJECTED = "rejected"
    }

    /**
     * What this row originally was ([CREATE_QUEUED], [DELETE_QUEUED] or [QUEUED] for an edit),
     * recovered from its shape once its state became [REJECTED]: creates carry a negative local id,
     * deletes an empty patch.
     */
    val originalKind: String
        get() =
            when {
                state != REJECTED -> state
                id < 0 -> CREATE_QUEUED
                patchJson == "{}" -> DELETE_QUEUED
                else -> QUEUED
            }
}
