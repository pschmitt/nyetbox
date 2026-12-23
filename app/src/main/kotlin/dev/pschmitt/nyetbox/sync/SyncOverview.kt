package dev.pschmitt.nyetbox.sync

import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.WorkInfo
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.ui.common.UiText

/**
 * Everything the UI needs to tell the user what sync is doing (NBC-455): the run in progress, how
 * the last run ended, why sync is waiting, when the next automatic sync is due, and the raw state
 * of every scheduled sync request for the diagnostics screen.
 */
data class SyncOverview(
    val isSyncing: Boolean = false,
    val progress: SyncProgress? = null,
    /** The history entry of the run in progress, if any. */
    val currentRun: SyncRunRecord? = null,
    /** The newest run that actually ran to an end (not running, not deferred). */
    val lastRun: SyncRunRecord? = null,
    /** Set while the newest history entry is a deferral, i.e. sync is currently waiting. */
    val waitingReason: String? = null,
    val waitingSince: Long? = null,
    val nextAutomaticSyncAt: Long? = null,
    val scheduled: List<ScheduledSync> = emptyList(),
    val history: List<SyncRunRecord> = emptyList(),
)

/** One unique WorkManager sync request and its current state, for the diagnostics screen. */
data class ScheduledSync(
    val label: UiText,
    val state: WorkInfo.State,
    val nextRunAt: Long?,
    val attempts: Int,
    val requirements: List<UiText>,
    val lastStopReason: UiText?,
)

/** Pure assembly of [SyncOverview], kept separate from Flow plumbing so it is unit-testable. */
internal fun buildSyncOverview(
    isSyncing: Boolean,
    progress: SyncProgress?,
    history: List<SyncRunRecord>,
    periodic: List<WorkInfo>,
    manual: List<WorkInfo>,
    startup: List<WorkInfo>,
    files: List<WorkInfo> = emptyList(),
): SyncOverview {
    val currentRun =
        history.firstOrNull { it.outcome == SyncRunOutcome.Running }.takeIf { isSyncing }
    val lastRun = history.firstOrNull {
        it.outcome != SyncRunOutcome.Running && it.outcome != SyncRunOutcome.Deferred
    }
    val newest = history.firstOrNull()
    val waiting = newest?.takeIf { it.outcome == SyncRunOutcome.Deferred && !isSyncing }
    val nextAutomatic =
        periodic
            .firstOrNull { it.state == WorkInfo.State.ENQUEUED }
            ?.nextScheduleTimeMillis
            ?.takeIf { it != Long.MAX_VALUE }
    val scheduled = buildList {
        periodic.lastOrNull()?.let {
            add(it.toScheduledSync(UiText.Resource(SyncTrigger.Periodic.labelRes)))
        }
        startup.lastOrNull()?.let {
            add(it.toScheduledSync(UiText.Resource(SyncTrigger.Startup.labelRes)))
        }
        files.lastOrNull()?.let {
            add(it.toScheduledSync(UiText.Resource(SyncTrigger.Files.labelRes)))
        }
        manual.lastOrNull()?.let {
            add(it.toScheduledSync(UiText.Resource(R.string.sync_scheduled_sync_now_refresh)))
        }
    }
    return SyncOverview(
        isSyncing = isSyncing,
        progress = progress,
        currentRun = currentRun,
        lastRun = lastRun,
        waitingReason = waiting?.message,
        waitingSince = waiting?.startedAt,
        nextAutomaticSyncAt = nextAutomatic,
        scheduled = scheduled,
        history = history,
    )
}

private fun WorkInfo.toScheduledSync(label: UiText): ScheduledSync =
    ScheduledSync(
        label = label,
        state = state,
        nextRunAt =
            nextScheduleTimeMillis.takeIf {
                state == WorkInfo.State.ENQUEUED && it != Long.MAX_VALUE
            },
        attempts = runAttemptCount,
        requirements = constraints.requirementLabels(),
        lastStopReason =
            stopReason
                .takeIf { it != WorkInfo.STOP_REASON_NOT_STOPPED }
                ?.let(::syncStopReasonLabel),
    )

internal fun Constraints.requirementLabels(): List<UiText> = buildList {
    when (requiredNetworkType) {
        NetworkType.CONNECTED -> add(UiText.Resource(R.string.sync_requirement_any_network))
        NetworkType.UNMETERED -> add(UiText.Resource(R.string.sync_requirement_unmetered_network))
        NetworkType.NOT_ROAMING -> add(UiText.Resource(R.string.sync_requirement_not_roaming))
        NetworkType.METERED -> add(UiText.Resource(R.string.sync_requirement_metered_network))
        NetworkType.NOT_REQUIRED -> Unit
        // TEMPORARILY_UNMETERED is API 30+; this app never requests it.
        else -> add(UiText.Resource(R.string.sync_requirement_network))
    }
    if (requiresCharging()) add(UiText.Resource(R.string.sync_requirement_charging))
    if (requiresBatteryNotLow()) add(UiText.Resource(R.string.sync_requirement_battery_not_low))
    if (requiresDeviceIdle()) add(UiText.Resource(R.string.sync_requirement_device_idle))
    if (requiresStorageNotLow()) add(UiText.Resource(R.string.sync_requirement_storage_not_low))
}

/** Plain-language label for a WorkManager stop reason. */
internal fun syncStopReasonLabel(stopReason: Int): UiText =
    UiText.Resource(
        when (stopReason) {
            WorkInfo.STOP_REASON_CANCELLED_BY_APP -> R.string.sync_stop_cancelled_by_app
            WorkInfo.STOP_REASON_PREEMPT -> R.string.sync_stop_preempted
            WorkInfo.STOP_REASON_TIMEOUT -> R.string.sync_stop_timeout
            WorkInfo.STOP_REASON_DEVICE_STATE -> R.string.sync_stop_device_state
            WorkInfo.STOP_REASON_CONSTRAINT_BATTERY_NOT_LOW -> R.string.sync_stop_battery_low
            WorkInfo.STOP_REASON_CONSTRAINT_CHARGING -> R.string.sync_stop_stopped_charging
            WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY -> R.string.sync_stop_network_unavailable
            WorkInfo.STOP_REASON_CONSTRAINT_DEVICE_IDLE -> R.string.sync_stop_left_idle
            WorkInfo.STOP_REASON_CONSTRAINT_STORAGE_NOT_LOW -> R.string.sync_stop_storage_low
            WorkInfo.STOP_REASON_QUOTA -> R.string.sync_stop_quota
            WorkInfo.STOP_REASON_BACKGROUND_RESTRICTION -> R.string.sync_stop_background_restricted
            WorkInfo.STOP_REASON_APP_STANDBY -> R.string.sync_stop_app_standby
            WorkInfo.STOP_REASON_USER -> R.string.sync_stop_user
            WorkInfo.STOP_REASON_SYSTEM_PROCESSING -> R.string.sync_stop_system
            WorkInfo.STOP_REASON_ESTIMATED_APP_LAUNCH_TIME_CHANGED -> R.string.sync_stop_rescheduled
            else -> R.string.sync_stop_unfinished
        }
    )
