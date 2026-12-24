package dev.pschmitt.nyetbox.ui.common

import androidx.compose.runtime.saveable.Saver
import dev.pschmitt.nyetbox.data.db.ImageAttachmentEntity
import dev.pschmitt.nyetbox.ui.generic.JournalEntryUi

/**
 * Savers for the small non-Parcelable payloads the detail screens keep in UI state (open dialog
 * targets), so a rotation/process death doesn't silently turn "edit this entry" into "new entry". A
 * null value is simply not saved and restores as null.
 */
private fun <T : Any> nullableListSaver(
    save: (T) -> List<Any?>,
    restore: (List<Any?>) -> T,
): Saver<T?, Any> =
    Saver(
        save = { value -> value?.let { ArrayList(save(it)) } },
        restore = {
            @Suppress("UNCHECKED_CAST") restore(it as List<Any?>)
        },
    )

val PrintLabelRequestSaver: Saver<PrintLabelRequest?, Any> =
    nullableListSaver(
        save = { listOf(it.objectUrl, it.labelText, it.longLabelText, it.copies) },
        restore = {
            PrintLabelRequest(
                objectUrl = it[0] as String,
                labelText = it[1] as String,
                longLabelText = it[2] as String?,
                copies = it[3] as Int?,
            )
        },
    )

val JournalEntryUiSaver: Saver<JournalEntryUi?, Any> =
    nullableListSaver(
        save = { listOf(it.id, it.created, it.kind, it.kindLabel, it.comments, it.baseJson) },
        restore = {
            JournalEntryUi(
                id = it[0] as Int,
                created = it[1] as String,
                kind = it[2] as String,
                kindLabel = it[3] as String,
                comments = it[4] as String,
                baseJson = it[5] as String,
            )
        },
    )

val ImageAttachmentEntitySaver: Saver<ImageAttachmentEntity?, Any> =
    nullableListSaver(
        save = {
            listOf(
                it.id,
                it.objectType,
                it.objectId,
                it.name,
                it.display,
                it.imageUrl,
                it.description,
                it.imageHeight,
                it.imageWidth,
                it.created,
                it.lastUpdated,
                it.syncedAt,
            )
        },
        restore = {
            ImageAttachmentEntity(
                id = it[0] as Int,
                objectType = it[1] as String,
                objectId = it[2] as Int,
                name = it[3] as String?,
                display = it[4] as String?,
                imageUrl = it[5] as String?,
                description = it[6] as String?,
                imageHeight = it[7] as Int?,
                imageWidth = it[8] as Int?,
                created = it[9] as String?,
                lastUpdated = it[10] as String?,
                syncedAt = it[11] as Long,
            )
        },
    )
