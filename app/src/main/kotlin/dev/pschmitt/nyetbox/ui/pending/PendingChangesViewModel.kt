package dev.pschmitt.nyetbox.ui.pending

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import dev.pschmitt.nyetbox.data.repository.PendingEditRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@HiltViewModel
class PendingChangesViewModel
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val repository: PendingEditRepository,
    private val json: Json,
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

    fun display(edit: PendingEditEntity): String {
        val objectJson = decode(edit.localJson)
        return sequenceOf("name", "model", "label", "serial", "asset_tag", "display")
            .mapNotNull { key -> (objectJson[key] as? JsonPrimitive)?.contentOrNull }
            .firstOrNull { it.isNotBlank() }
            ?: context.getString(R.string.pending_netbox_item, edit.id)
    }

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

    private fun decode(raw: String): JsonObject =
        runCatching {
                json.decodeFromString(JsonObject.serializer(), raw)
            }
            .getOrDefault(JsonObject(emptyMap()))
}
