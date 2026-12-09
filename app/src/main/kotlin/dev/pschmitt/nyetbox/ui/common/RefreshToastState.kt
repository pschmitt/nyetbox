package dev.pschmitt.nyetbox.ui.common

import dev.pschmitt.nyetbox.R

internal val REFRESH_QUEUED_TOAST = UiText.Resource(R.string.refresh_toast_sync_queued)

internal fun shouldShowRefreshQueuedToast(
    showConfirmation: Boolean,
    offlineMode: Boolean,
): Boolean = showConfirmation && !offlineMode

/**
 * Terminal toast for a targeted refresh - [primarySucceeded] is the main object's own fetch,
 * [failureCount] the number of linked-object syncs (device type, interfaces, IP addresses, ...)
 * that failed alongside it. A failed primary fetch always wins, since nothing else was meaningfully
 * scoped without it.
 */
internal fun targetedSyncToast(primarySucceeded: Boolean, failureCount: Int): UiText =
    when {
        !primarySucceeded -> UiText.Resource(R.string.refresh_toast_sync_failed)
        failureCount == 0 -> UiText.Resource(R.string.refresh_toast_sync_complete)
        else ->
            UiText.Plural(
                R.plurals.refresh_toast_synced_with_issues,
                failureCount,
                listOf(failureCount),
            )
    }

internal val OFFLINE_REFRESH_MESSAGE = UiText.Resource(R.string.refresh_offline_showing_cached)
