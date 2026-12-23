package dev.pschmitt.nyetbox.ui.pending

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import dev.pschmitt.nyetbox.data.repository.PendingEditRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.sync.SyncScheduler
import dev.pschmitt.nyetbox.ui.common.objectName
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

@HiltViewModel
class PendingChangesViewModel
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val repository: PendingEditRepository,
    private val json: Json,
    private val settingsRepository: SettingsRepository,
    private val syncScheduler: SyncScheduler,
) : ViewModel() {
    val changes: StateFlow<List<PendingEditEntity>> =
        repository
            .observeQueuedAndRejected()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val count: StateFlow<Int> =
        changes
            .map { it.size }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000),
                0,
            )

    private val _message = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun display(edit: PendingEditEntity): String =
        edit.objectName(json) ?: context.getString(R.string.pending_netbox_item, edit.id)

    fun kind(edit: PendingEditEntity): String =
        when (edit.state) {
            PendingEditEntity.CREATE_QUEUED -> context.getString(R.string.pending_created_offline)
            PendingEditEntity.DELETE_QUEUED -> context.getString(R.string.pending_deleted_offline)
            PendingEditEntity.REJECTED ->
                when (edit.originalKind) {
                    PendingEditEntity.CREATE_QUEUED ->
                        context.getString(R.string.pending_create_rejected_by_netbox)
                    PendingEditEntity.DELETE_QUEUED ->
                        context.getString(R.string.pending_delete_rejected_by_netbox)
                    else -> context.getString(R.string.pending_edit_rejected_by_netbox)
                }
            else -> context.getString(R.string.pending_edited_offline)
        }

    /** Sends a rejected change again, or keeps it queued while offline mode is on. */
    fun retry(edit: PendingEditEntity) {
        viewModelScope.launch {
            if (!repository.retryRejected(edit)) return@launch
            val offline = settingsRepository.offlineMode.value
            if (!offline) syncScheduler.scheduleOutboxFlush()
            _message.value =
                context.getString(
                    if (offline) R.string.pending_retry_when_online else R.string.pending_retrying
                )
        }
    }

    fun revert(edit: PendingEditEntity) {
        viewModelScope.launch {
            repository.revertPending(edit)
            _message.value = context.getString(R.string.pending_local_change_reverted)
        }
    }

    fun revertAll() {
        viewModelScope.launch {
            val total = changes.value.size
            repository.revertAllPending()
            _message.value = "$total local change${if (total == 1) "" else "s"} reverted"
        }
    }

    fun messageShown() {
        _message.value = null
    }
}
