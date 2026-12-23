package dev.pschmitt.nyetbox.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.pschmitt.nyetbox.data.repository.PendingEditRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository

/**
 * Uploads the queued local changes and nothing else (NBC-503), as soon as the network allows. Sync
 * passes still flush the outbox first; this only spares an edit from having to wait for one, or
 * from causing one.
 */
@HiltWorker
class OutboxFlushWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val pendingEditRepository: PendingEditRepository,
    private val editedObjectRefresher: EditedObjectRefresher,
    private val settingsRepository: SettingsRepository,
    private val syncNotifier: SyncNotifier,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Leaving offline mode starts a sync pass, which uploads the queue.
        if (!settingsRepository.isConfigured || settingsRepository.offlineMode.value) {
            return Result.success()
        }
        val result = pendingEditRepository.syncPending()
        editedObjectRefresher.refresh(result.reconciliation)
        syncNotifier.notifyChangesUploaded(result.reconciliation)
        return if (result.retryableFailure == null) Result.success() else Result.retry()
    }
}
