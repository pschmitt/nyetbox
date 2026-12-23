package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.ui.common.UiText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How long an explicitly requested sync may take to start before the user is told it is waiting.
 */
internal const val MANUAL_SYNC_START_GRACE_MILLIS = 4_000L

/**
 * Follows a sync the user just asked for and reports its result through [onMessage] (NBC-502), so a
 * pull always ends in something visible: also when nothing changed, and when the sync cannot start
 * yet because it waits for a network that the sync settings allow.
 *
 * [runs] is the sync history. A manual run already under way at [requestedAt] answers the request
 * too, because [SyncScheduler.syncNow] keeps it instead of starting another one; it is recognised
 * by [runningAtRequest].
 */
internal suspend fun reportManualSync(
    runs: Flow<List<SyncRunRecord>>,
    requestedAt: Long,
    runningAtRequest: String?,
    onMessage: (UiText) -> Unit,
) {
    val requestedRun = runs.mapNotNull { history ->
        history.firstOrNull {
            it.trigger == SyncTrigger.Manual &&
                (it.startedAt >= requestedAt || it.id == runningAtRequest)
        }
    }
    val started = withTimeoutOrNull(MANUAL_SYNC_START_GRACE_MILLIS) { requestedRun.first() }
    if (started == null) onMessage(UiText.Resource(R.string.sync_result_waiting))
    onMessage(requestedRun.first { it.outcome != SyncRunOutcome.Running }.resultMessage())
}

internal fun SyncRunRecord.resultMessage(): UiText {
    val items = itemsRefreshed ?: 0
    return when (outcome) {
        SyncRunOutcome.Running -> UiText.Resource(R.string.sync_result_waiting)
        SyncRunOutcome.Succeeded ->
            if (items > 0) UiText.Plural(R.plurals.sync_result_updated, items, listOf(items))
            else UiText.Resource(R.string.sync_result_up_to_date)
        SyncRunOutcome.UpToDate -> UiText.Resource(R.string.sync_result_up_to_date)
        SyncRunOutcome.SucceededWithWarnings -> UiText.Resource(R.string.sync_result_with_warnings)
        SyncRunOutcome.Retrying -> UiText.Resource(R.string.sync_result_retrying)
        SyncRunOutcome.Failed -> UiText.Resource(R.string.refresh_toast_sync_failed)
        SyncRunOutcome.Deferred,
        SyncRunOutcome.Stopped -> UiText.Resource(R.string.sync_result_postponed)
    }
}
