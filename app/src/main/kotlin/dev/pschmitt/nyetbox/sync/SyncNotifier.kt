package dev.pschmitt.nyetbox.sync

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.MainActivity
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.ChangeNotificationEvent
import dev.pschmitt.nyetbox.data.repository.ReconciliationSummary
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Owns the progress and failure notifications for the background WorkManager sync. */
// Every notification path is guarded by notificationsAllowed(); lint does not infer that helper
// through WorkManager callbacks, so keep this boundary suppression next to the guard contract.
@SuppressLint("MissingPermission")
@Singleton
class SyncNotifier @Inject constructor(@ApplicationContext private val context: Context) {

    private val appInForegroundState = MutableStateFlow(false)
    private var appInForeground: Boolean
        get() = appInForegroundState.value
        set(value) {
            appInForegroundState.value = value
        }

    @Volatile private var syncActive = false
    @Volatile private var lastProgress: SyncProgress? = null

    /**
     * Creates the notification channel once, ahead of time - required on API 26+, cheap/no-op if it
     * already exists. Call from [dev.pschmitt.nyetbox.NyetboxApp.onCreate].
     */
    fun createChannel() {
        val channel =
            NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.sync_notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                )
                .apply {
                    description = context.getString(R.string.sync_notification_channel_description)
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                    setShowBadge(false)
                }
        context.getSystemService(NotificationManager::class.java).apply {
            // The old channel was created at IMPORTANCE_DEFAULT in earlier builds. Remove it so
            // an upgrade cannot leave the noisy channel behind in the user's notification list.
            deleteNotificationChannel(LEGACY_CHANNEL_ID)
            createNotificationChannel(channel)
        }
    }

    /** Called by the single app activity when its UI becomes visible. */
    fun onAppForeground() {
        appInForeground = true
        if (syncActive) NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    /** Whether the app UI is currently visible to the user. */
    fun isAppInForeground(): Boolean = appInForeground

    /**
     * Observable form of [isAppInForeground], so a running [SyncWorker] can promote itself to a
     * foreground service the moment the user leaves the app (NBC-454).
     */
    val appInForegroundFlow: StateFlow<Boolean> = appInForegroundState.asStateFlow()

    /** Called when the app leaves the foreground so active sync progress becomes visible again. */
    fun onAppBackground() {
        appInForeground = false
        if (syncActive) lastProgress?.let(::postProgress)
    }

    /**
     * Builds the foreground notification required for long-running WorkManager syncs. When a sync
     * is already in progress (promotion after the app was backgrounded mid-run), the notification
     * keeps showing its current step instead of resetting to [message].
     */
    fun foregroundInfo(
        message: String = context.getString(R.string.sync_notification_syncing_netbox_data)
    ): ForegroundInfo {
        val progress =
            lastProgress?.takeIf { syncActive } ?: SyncProgress(message, step = 0, totalSteps = 1)
        syncActive = true
        lastProgress = progress
        val notification = progressNotification(progress)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    /**
     * Best-effort: silently does nothing if POST_NOTIFICATIONS (API 33+) hasn't been granted - this
     * is a nice-to-have surface, not something worth crashing the worker over.
     */
    fun notifySyncFailed(message: String?) {
        syncActive = false
        if (appInForeground) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            return
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val openAppIntent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        val contentIntent =
            PendingIntent.getActivity(
                context,
                0,
                openAppIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        val failureText = message ?: context.getString(R.string.sync_notification_couldnt_sync)
        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_sync_problem)
                .setContentTitle(
                    context.getString(R.string.sync_notification_background_sync_failed)
                )
                .setContentText(failureText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(failureText))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .build()

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    /** Shows an ongoing system-level progress notification while any sync attempt is running. */
    fun notifySyncStarted() {
        notifySyncProgress(
            SyncProgress(
                context.getString(R.string.sync_notification_refreshing_cached_data),
                step = 0,
                totalSteps = 1,
            )
        )
    }

    fun notifySyncProgress(progress: SyncProgress) {
        syncActive = true
        lastProgress = progress
        if (!appInForeground) postProgress(progress)
        else NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    /** Keeps the ongoing notification visible while WorkManager waits before retrying. */
    fun notifySyncRetry(attempt: Int) {
        notifySyncProgress(
            SyncProgress(
                context.getString(R.string.sync_notification_retrying, attempt),
                step = 0,
                totalSteps = 1,
            )
        )
    }

    /** Removes progress after a successful sync and records any uploaded local changes. */
    fun notifySyncSucceeded(reconciliation: ReconciliationSummary = ReconciliationSummary()) {
        syncActive = false
        lastProgress = null
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        notifyChangesUploaded(reconciliation)
    }

    /** Tells the user which queued local changes just reached NetBox; silent when none did. */
    fun notifyChangesUploaded(reconciliation: ReconciliationSummary) {
        if (reconciliation.total > 0) postReconciliation(reconciliation)
    }

    /**
     * Clears the progress notification after a run was stopped (cancelled by WorkManager or the OS)
     * without a result. WorkManager reschedules such a run itself, so there is nothing to report to
     * the user (NBC-454).
     */
    fun notifySyncStopped() {
        syncActive = false
        lastProgress = null
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun postProgress(progress: SyncProgress) {
        if (!notificationsAllowed()) return
        NotificationManagerCompat.from(context)
            .notify(
                NOTIFICATION_ID,
                progressNotification(progress),
            )
    }

    private fun postReconciliation(summary: ReconciliationSummary) {
        if (!notificationsAllowed()) return
        val details = summary.details(context)
        val openAppIntent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_RECONCILIATION_SUMMARY, details)
            }
        val contentIntent =
            PendingIntent.getActivity(
                context,
                RECONCILIATION_NOTIFICATION_ID,
                openAppIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_sync_problem)
                .setContentTitle(context.getString(R.string.sync_notification_changes_uploaded))
                .setContentText(summary.shortText(context))
                .setStyle(NotificationCompat.BigTextStyle().bigText(details))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(contentIntent)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        NotificationManagerCompat.from(context).notify(RECONCILIATION_NOTIFICATION_ID, notification)
    }

    /**
     * Posts optional change alerts only while the app is backgrounded, using the silent channel.
     */
    fun notifyNetBoxChanges(events: List<ChangeNotificationEvent>) {
        if (events.isEmpty() || appInForeground || !notificationsAllowed()) return
        val details =
            events.take(MAX_CHANGE_DETAILS).joinToString("\n") {
                context.getString(
                    R.string.sync_notification_change_detail,
                    it.actionLabel,
                    it.objectRepr,
                )
            } +
                if (events.size > MAX_CHANGE_DETAILS) {
                    "\n" +
                        context.getString(
                            R.string.sync_notification_and_more,
                            events.size - MAX_CHANGE_DETAILS,
                        )
                } else {
                    ""
                }
        val countLabel =
            context.resources.getQuantityString(
                R.plurals.sync_notification_matching_changes,
                events.size,
                events.size,
            )
        val openAppIntent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        val contentIntent =
            PendingIntent.getActivity(
                context,
                CHANGE_NOTIFICATION_ID,
                openAppIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_sync_problem)
                .setContentTitle(context.getString(R.string.sync_notification_changes_detected))
                .setContentText(countLabel)
                .setStyle(NotificationCompat.BigTextStyle().bigText(details))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(contentIntent)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        NotificationManagerCompat.from(context).notify(CHANGE_NOTIFICATION_ID, notification)
    }

    private fun notificationsAllowed(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    private fun progressNotification(progress: SyncProgress) =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_sync_problem)
            .setContentTitle(context.getString(R.string.sync_notification_syncing_data))
            .setContentText(progress.notificationText().resolve(context))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(progress.notificationText().resolve(context))
                    .setSummaryText(progress.notificationSubText().resolve(context))
            )
            .apply {
                setProgress(
                    PROGRESS_BAR_MAX,
                    (progress.barFraction() * PROGRESS_BAR_MAX).roundToInt(),
                    false,
                )
                setSubText(progress.notificationSubText().resolve(context))
            }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    companion object {
        const val CHANNEL_ID = "background_sync_silent"
        const val EXTRA_RECONCILIATION_SUMMARY = "extra_reconciliation_summary"
        private const val LEGACY_CHANNEL_ID = "background_sync"
        private const val PROGRESS_BAR_MAX = 100
        private const val NOTIFICATION_ID = 1001
        private const val RECONCILIATION_NOTIFICATION_ID = 1002
        private const val CHANGE_NOTIFICATION_ID = 1003
        private const val MAX_CHANGE_DETAILS = 8
    }
}

private fun ReconciliationSummary.shortText(context: Context): String =
    buildList {
            if (created.isNotEmpty())
                add(context.getString(R.string.sync_notification_items_created, created.size))
            if (edited.isNotEmpty())
                add(context.getString(R.string.sync_notification_items_updated, edited.size))
            if (deleted.isNotEmpty())
                add(context.getString(R.string.sync_notification_items_deleted, deleted.size))
        }
        .joinToString(", ")

private fun ReconciliationSummary.details(context: Context): String =
    buildList {
            created.forEach {
                add(context.getString(R.string.sync_notification_detail_created, it.display, it.id))
            }
            edited.forEach {
                add(context.getString(R.string.sync_notification_detail_updated, it.display, it.id))
            }
            deleted.forEach {
                add(context.getString(R.string.sync_notification_detail_deleted, it.display, it.id))
            }
        }
        .joinToString("\n")
