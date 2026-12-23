package dev.pschmitt.nyetbox.ui.devices

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.DeviceEntity
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.sync.ListRefresher
import dev.pschmitt.nyetbox.sync.SyncStatusRepository
import dev.pschmitt.nyetbox.ui.common.OFFLINE_REFRESH_MESSAGE
import dev.pschmitt.nyetbox.ui.common.displayMessage
import dev.pschmitt.nyetbox.ui.common.message
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class DeviceListViewModel
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val deviceRepository: DeviceRepository,
    private val genericObjectRepository: GenericObjectRepository,
    private val settingsRepository: SettingsRepository,
    private val listRefresher: ListRefresher,
    syncStatusRepository: SyncStatusRepository,
) : ViewModel() {

    val objectTypeAccent =
        settingsRepository.objectTypeAccents
            .map { accents -> accents["api/dcim/devices"] }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _isRefreshingList = MutableStateFlow(false)

    /** This list's own pull-to-refresh is running. */
    val isRefreshingList: StateFlow<Boolean> = _isRefreshingList.asStateFlow()

    /** Anything that may still fill this list is running: its own refresh or a sync pass. */
    val isRefreshing: StateFlow<Boolean> =
        combine(syncStatusRepository.isSyncing, _isRefreshingList) { syncing, list ->
                syncing || list
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val devices: StateFlow<List<DeviceEntity>> =
        _query
            .debounce(300)
            .flatMapLatest { deviceRepository.observeDevices(it) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Device-type id -> front stock-photo URL for list-row thumbnails, from the narrow precomputed
     * thumbnail projection (NBC-483) rather than every cached device type row.
     */
    val deviceTypeImages: StateFlow<Map<Int, String>> =
        genericObjectRepository
            .observeThumbnails(NetBoxRef.DEVICE_TYPES_ENDPOINT_PATH)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun onQueryChange(newQuery: String) {
        _query.value = newQuery
    }

    fun refresh() {
        if (settingsRepository.offlineMode.value) {
            _errorMessage.value = OFFLINE_REFRESH_MESSAGE.resolve(context)
            return
        }
        if (_isRefreshingList.value) return
        viewModelScope.launch {
            _isRefreshingList.value = true
            try {
                _errorMessage.value =
                    listRefresher
                        .refresh(NetBoxRef.DEVICES_ENDPOINT_PATH)
                        .fold(
                            onSuccess = { it.message().resolve(context) },
                            onFailure = {
                                it.displayMessage(context)
                                    ?: context.getString(R.string.refresh_toast_sync_failed)
                            },
                        )
            } finally {
                _isRefreshingList.value = false
            }
        }
    }

    fun errorShown() {
        _errorMessage.value = null
    }
}
