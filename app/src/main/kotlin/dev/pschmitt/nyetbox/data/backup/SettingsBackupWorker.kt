package dev.pschmitt.nyetbox.data.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.ui.common.UserFacingException
import dev.pschmitt.nyetbox.ui.common.displayMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

@HiltWorker
class SettingsBackupWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backupManager: SettingsBackupManager,
    private val settingsRepository: SettingsRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val folder =
                settingsRepository.scheduledBackupFolderUri.value?.let(Uri::parse)
                    ?: return@withContext Result.failure()
            try {
                val fileUri =
                    DocumentsContract.createDocument(
                        applicationContext.contentResolver,
                        folder,
                        "application/octet-stream",
                        settingsBackupFileName(),
                    )
                        ?: throw UserFacingException(
                            R.string.backup_error_cannot_create_file,
                            "Could not create a backup file in the selected directory",
                        )
                backupManager.write(fileUri, settingsRepository.scheduledBackupPassword())
                settingsRepository.recordBackupSuccess()
                Result.success()
            } catch (error: Exception) {
                Timber.e(error, "Scheduled settings backup failed")
                settingsRepository.recordBackupError(
                    error.displayMessage(applicationContext)?.takeIf { it.isNotBlank() }
                        ?: applicationContext.getString(R.string.backup_error_create_fallback)
                )
                Result.retry()
            }
        }
}
