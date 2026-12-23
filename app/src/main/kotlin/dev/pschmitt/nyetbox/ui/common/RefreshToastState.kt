package dev.pschmitt.nyetbox.ui.common

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.sync.ListRefreshOutcome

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

/** The message shown when a list's own pull-to-refresh ended (NBC-502). */
internal fun ListRefreshOutcome.message(): UiText =
    UiText.Resource(
        when (this) {
            ListRefreshOutcome.UpToDate -> R.string.sync_result_up_to_date
            ListRefreshOutcome.Updated -> R.string.refresh_list_updated
            ListRefreshOutcome.NotKeptOffline -> R.string.refresh_list_not_kept_offline
            ListRefreshOutcome.NeedsWifi -> R.string.refresh_list_needs_wifi
        }
    )

internal val OFFLINE_REFRESH_MESSAGE = UiText.Resource(R.string.refresh_offline_showing_cached)
