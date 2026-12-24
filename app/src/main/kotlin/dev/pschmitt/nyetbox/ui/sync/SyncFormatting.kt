package dev.pschmitt.nyetbox.ui.sync

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.ui.graphics.vector.ImageVector
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.sync.SyncOverview
import dev.pschmitt.nyetbox.sync.SyncRunOutcome
import dev.pschmitt.nyetbox.sync.SyncRunPolicy
import dev.pschmitt.nyetbox.sync.SyncRunRecord
import dev.pschmitt.nyetbox.ui.common.TextResolver
import dev.pschmitt.nyetbox.ui.common.UiText
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.TimeUnit

/** "42s", "3m 12s", "1h 5m". */
internal fun formatSyncDuration(millis: Long): UiText {
    val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(millis.coerceAtLeast(0))
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 0 -> UiText.Resource(R.string.sync_duration_hours_minutes, listOf(hours, minutes))
        minutes > 0 ->
            if (seconds > 0) {
                UiText.Resource(R.string.sync_duration_minutes_seconds, listOf(minutes, seconds))
            } else {
                UiText.Resource(R.string.sync_duration_minutes, listOf(minutes))
            }
        else -> UiText.Resource(R.string.sync_duration_seconds, listOf(seconds))
    }
}

/** "just now", "5m ago", "3h ago", "2d ago" - or "in 5m" etc. for a future [timestamp]. */
internal fun formatSyncRelativeTime(timestamp: Long, nowMillis: Long): UiText {
    val delta = timestamp - nowMillis
    val future = delta > 0
    val absolute = kotlin.math.abs(delta)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(absolute)
    val hours = TimeUnit.MILLISECONDS.toHours(absolute)
    val days = TimeUnit.MILLISECONDS.toDays(absolute)
    return when {
        minutes < 1 ->
            UiText.Resource(
                if (future) R.string.sync_relative_in_under_a_minute
                else R.string.sync_relative_just_now
            )
        minutes < 60 ->
            UiText.Resource(
                if (future) R.string.sync_relative_in_minutes
                else R.string.sync_relative_minutes_ago,
                listOf(minutes),
            )
        hours < 24 ->
            UiText.Resource(
                if (future) R.string.sync_relative_in_hours else R.string.sync_relative_hours_ago,
                listOf(hours),
            )
        else ->
            UiText.Resource(
                if (future) R.string.sync_relative_in_days else R.string.sync_relative_days_ago,
                listOf(days),
            )
    }
}

/**
 * When something that already happened took place. The status clock only ticks every few seconds,
 * so [timestamp] can be slightly ahead of [nowMillis]; that is "just now", never "in under a
 * minute". Further ahead, the device clock was changed and only the date itself is still true
 * (NBC-511).
 */
internal fun formatSyncPastTime(timestamp: Long, nowMillis: Long): UiText =
    if (timestamp - nowMillis >= TimeUnit.MINUTES.toMillis(1)) {
        UiText.Raw(formatSyncTimestamp(timestamp))
    } else {
        formatSyncRelativeTime(minOf(timestamp, nowMillis), nowMillis)
    }

/** Absolute local date and time, for history entries. */
internal fun formatSyncTimestamp(timestamp: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(timestamp))

internal fun SyncRunOutcome.label(): UiText =
    UiText.Resource(
        when (this) {
            SyncRunOutcome.Running -> R.string.sync_outcome_running
            SyncRunOutcome.Succeeded -> R.string.sync_outcome_succeeded
            SyncRunOutcome.SucceededWithWarnings -> R.string.sync_outcome_succeeded_with_warnings
            SyncRunOutcome.UpToDate -> R.string.sync_outcome_already_up_to_date
            SyncRunOutcome.Retrying -> R.string.sync_outcome_failed_will_retry
            SyncRunOutcome.Failed -> R.string.sync_outcome_failed
            SyncRunOutcome.Deferred -> R.string.sync_outcome_waiting
            SyncRunOutcome.Stopped -> R.string.sync_outcome_stopped
        }
    )

internal fun SyncRunOutcome.icon(): ImageVector =
    when (this) {
        SyncRunOutcome.Running -> Icons.Default.Sync
        SyncRunOutcome.Succeeded -> Icons.Default.CheckCircle
        SyncRunOutcome.SucceededWithWarnings -> Icons.Default.WarningAmber
        SyncRunOutcome.UpToDate -> Icons.Default.CloudDone
        SyncRunOutcome.Retrying -> Icons.Default.Replay
        SyncRunOutcome.Failed -> Icons.Default.ErrorOutline
        SyncRunOutcome.Deferred -> Icons.Default.HourglassTop
        SyncRunOutcome.Stopped -> Icons.Default.PauseCircle
    }

internal fun SyncRunOutcome.isProblem(): Boolean =
    this == SyncRunOutcome.Failed ||
        this == SyncRunOutcome.Retrying ||
        this == SyncRunOutcome.SucceededWithWarnings

/** "Full sync · 42s · 1,234 items refreshed · 3 warnings". */
internal fun SyncRunRecord.summaryLine(): UiText.Joined =
    UiText.Joined(
        buildList {
            when {
                outcome == SyncRunOutcome.UpToDate ->
                    add(UiText.Resource(R.string.sync_summary_nothing_to_fetch))
                isFullSync == true -> add(UiText.Resource(R.string.sync_summary_full_sync))
                isFullSync == false -> add(UiText.Resource(R.string.sync_summary_quick_check))
            }
            if (outcome != SyncRunOutcome.Deferred)
                durationMillis?.let { add(formatSyncDuration(it)) }
            itemsRefreshed
                ?.takeIf { outcome != SyncRunOutcome.UpToDate }
                ?.let {
                    add(
                        UiText.Plural(
                            R.plurals.sync_summary_items_refreshed,
                            it,
                            listOf(NumberFormat.getIntegerInstance().format(it)),
                        )
                    )
                }
            if (warnings.isNotEmpty()) {
                add(syncWarningCount(warnings.size))
            }
            if (outcome == SyncRunOutcome.Deferred && repeatCount > 1)
                add(UiText.Resource(R.string.sync_summary_times, listOf(repeatCount)))
        },
        " · ",
    )

private fun syncWarningCount(count: Int): UiText =
    UiText.Plural(R.plurals.sync_summary_warnings, count, listOf(count))

/**
 * Whether the last run claims an up-to-date cache. [SyncRunOutcome.UpToDate] is a run that was
 * skipped, so when it ended says nothing: `lastSuccessfulSyncAt` does (NBC-511).
 */
private fun SyncRunRecord.claimsSynced(): Boolean =
    outcome == SyncRunOutcome.Succeeded || outcome == SyncRunOutcome.UpToDate

private fun SyncOverview.neverSynced(lastSuccessfulSyncAt: Long?): Boolean =
    lastSuccessfulSyncAt == null && (lastRun == null || lastRun.claimsSynced())

/** Headline for the status card: what sync is doing or how it last went. */
internal fun SyncOverview.headline(lastSuccessfulSyncAt: Long?): UiText =
    when {
        isSyncing ->
            progress?.message?.let(UiText::Raw) ?: UiText.Resource(R.string.sync_headline_syncing)
        waitingReason != null -> UiText.Resource(R.string.sync_headline_waiting_to_sync)
        neverSynced(lastSuccessfulSyncAt) -> UiText.Resource(R.string.sync_headline_not_synced_yet)
        else ->
            UiText.Resource(
                when (lastRun?.outcome) {
                    SyncRunOutcome.Failed -> R.string.sync_headline_last_sync_failed
                    SyncRunOutcome.Retrying -> R.string.sync_headline_last_sync_failed_retrying
                    SyncRunOutcome.SucceededWithWarnings ->
                        R.string.sync_headline_synced_with_warnings
                    SyncRunOutcome.Stopped -> R.string.sync_headline_last_sync_interrupted
                    else -> R.string.sync_headline_synced
                }
            )
    }

/** Icon matching [headline]. */
internal fun SyncOverview.headlineIcon(lastSuccessfulSyncAt: Long?): ImageVector =
    when {
        isSyncing -> Icons.Default.Sync
        waitingReason != null -> Icons.Default.HourglassTop
        neverSynced(lastSuccessfulSyncAt) -> Icons.Default.Sync
        else -> (lastRun?.outcome ?: SyncRunOutcome.Succeeded).icon()
    }

/**
 * Up to three detail lines for the status card below the headline, most important first: the live
 * step, why sync is waiting, how and when the last run went, and when the next automatic sync is
 * due.
 */
internal fun SyncOverview.detailLines(
    lastSuccessfulSyncAt: Long?,
    nowMillis: Long,
    offlineMode: Boolean,
): List<UiText> = buildList {
    if (offlineMode) {
        add(UiText.Resource(R.string.sync_detail_offline_paused))
        return@buildList
    }
    if (isSyncing) {
        currentRun?.let { run ->
            add(
                UiText.Resource(
                    R.string.sync_detail_running_for,
                    listOf(
                        UiText.Resource(run.trigger.labelRes),
                        formatSyncDuration(nowMillis - run.startedAt),
                    ),
                )
            )
        }
        return@buildList
    }
    waitingReason?.let { reason ->
        val since = waitingSince?.let {
            UiText.Resource(
                R.string.sync_detail_since,
                listOf(formatSyncPastTime(it, nowMillis)),
            )
        }
        add(
            if (since == null) UiText.Raw(reason)
            else UiText.Joined(listOf(UiText.Raw(reason), since), " ")
        )
    }
    lastRun?.let { run ->
        val whenText = formatSyncPastTime(run.finishedAt ?: run.startedAt, nowMillis)
        val head = UiText.Joined(listOf(UiText.Resource(run.trigger.labelRes), whenText), " ")
        val detail = run.summaryLine().takeIf { it.parts.isNotEmpty() }
        add(if (detail == null) head else UiText.Joined(listOf(head, detail), " · "))
        if (run.outcome == SyncRunOutcome.Failed || run.outcome == SyncRunOutcome.Retrying) {
            run.message?.let { add(UiText.Raw(it)) }
        }
    }
    if (lastRun == null || lastRun.outcome != SyncRunOutcome.Succeeded) {
        lastSuccessfulSyncAt?.let {
            add(
                UiText.Resource(
                    R.string.sync_detail_last_complete_sync,
                    listOf(formatSyncPastTime(it, nowMillis)),
                )
            )
        }
    }
    nextAutomaticSyncAt?.let {
        add(
            UiText.Resource(
                R.string.sync_detail_next_background_sync,
                listOf(formatSyncRelativeTime(it, nowMillis)),
            )
        )
    }
}

/**
 * The single line under the card headline on the dashboard and in settings - the one thing worth
 * knowing right now. While syncing the live step text is shown instead (by the card itself), so
 * this returns null then. Everything else lives on the diagnostics screen.
 */
internal fun SyncOverview.compactLine(
    lastSuccessfulSyncAt: Long?,
    nowMillis: Long,
    offlineMode: Boolean,
): UiText? {
    if (offlineMode) return UiText.Resource(R.string.sync_compact_offline_mode_on)
    if (isSyncing) return null
    waitingReason?.let {
        return UiText.Raw(it)
    }
    val run = lastRun
    if (
        run != null &&
            (run.outcome == SyncRunOutcome.Failed || run.outcome == SyncRunOutcome.Retrying)
    ) {
        return run.message?.let(UiText::Raw)
            ?: formatSyncPastTime(run.finishedAt ?: run.startedAt, nowMillis)
    }
    val lastSyncedAt =
        run?.takeUnless { it.claimsSynced() }?.finishedAt
            ?: lastSuccessfulSyncAt
            ?: return UiText.Resource(R.string.sync_compact_never_synced_yet)
    val warnings =
        run?.warnings?.size?.takeIf {
            run.outcome == SyncRunOutcome.SucceededWithWarnings && it > 0
        }
    val relative = UiText.Capitalized(formatSyncPastTime(lastSyncedAt, nowMillis))
    return if (warnings == null) relative
    else UiText.Joined(listOf(relative, syncWarningCount(warnings)), " · ")
}

/** Plain-text report for sharing/copying from the diagnostics screen. */
internal fun SyncOverview.report(
    text: TextResolver,
    appVersion: String,
    lastSuccessfulSyncAt: Long?,
    nowMillis: Long,
): String = buildString {
    appendLine(text.string(R.string.sync_report_title))
    appendLine(text.string(R.string.sync_report_app_version, appVersion))
    appendLine(text.string(R.string.sync_report_generated, formatSyncTimestamp(nowMillis)))
    appendLine(
        text.string(R.string.sync_report_status, headline(lastSuccessfulSyncAt).resolve(text))
    )
    detailLines(lastSuccessfulSyncAt, nowMillis, offlineMode = false).forEach {
        appendLine("  ${it.resolve(text)}")
    }
    appendLine()
    appendLine(text.string(R.string.sync_report_policy))
    SyncRunPolicy.summary.forEach { appendLine("  - ${text.string(it)}") }
    appendLine()
    appendLine(text.string(R.string.sync_report_scheduled_syncs))
    if (scheduled.isEmpty()) appendLine("  ${text.string(R.string.sync_report_none)}")
    scheduled.forEach { sync ->
        append("  ${sync.label.resolve(text)}: ${sync.state}")
        sync.nextRunAt?.let {
            append(", ${text.string(R.string.sync_report_next, formatSyncTimestamp(it))}")
        }
        if (sync.attempts > 0)
            append(", ${text.string(R.string.sync_report_attempts, sync.attempts)}")
        if (sync.requirements.isNotEmpty()) {
            append(
                ", ${text.string(R.string.sync_report_needs, sync.requirements.joinToString { it.resolve(text) })}"
            )
        }
        sync.lastStopReason?.let {
            append(", ${text.string(R.string.sync_report_last_stop, it.resolve(text))}")
        }
        appendLine()
    }
    appendLine()
    appendLine(text.string(R.string.sync_report_history))
    if (history.isEmpty()) appendLine("  ${text.string(R.string.sync_report_empty)}")
    history.forEach { run ->
        append(
            "  ${formatSyncTimestamp(run.startedAt)} ${UiText.Resource(run.trigger.labelRes).resolve(text)}: ${run.outcome.label().resolve(text)}"
        )
        run.summaryLine().takeIf { it.parts.isNotEmpty() }?.let { append(" (${it.resolve(text)})") }
        if (run.attempt > 1) append(" [${text.string(R.string.sync_report_attempt, run.attempt)}]")
        appendLine()
        run.message?.let { appendLine("      $it") }
        run.warnings.forEach { appendLine("      - $it") }
    }
}
