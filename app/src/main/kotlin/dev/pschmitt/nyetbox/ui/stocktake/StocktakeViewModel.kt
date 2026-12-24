package dev.pschmitt.nyetbox.ui.stocktake

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.DeviceEntity
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.JournalEntryRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.repository.StocktakeRepository
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.sync.SyncScheduler
import dev.pschmitt.nyetbox.ui.common.displayMessage
import dev.pschmitt.nyetbox.ui.devicedetail.locationConfirmedComment
import dev.pschmitt.nyetbox.ui.navigation.Route
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Ticking off the devices of a rack. Nothing is written before [finish]. */
@HiltViewModel
class StocktakeViewModel
@Inject
constructor(
    savedStateHandle: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
    private val deviceRepository: DeviceRepository,
    private val journalEntryRepository: JournalEntryRepository,
    private val stocktakeRepository: StocktakeRepository,
    private val settingsRepository: SettingsRepository,
    private val syncScheduler: SyncScheduler,
) : ViewModel() {
    val route: Route.Stocktake = savedStateHandle.toRoute()

    private val baseUrl = settingsRepository.activeServer.value?.baseUrl.orEmpty()
    private val found = MutableStateFlow(stocktakeRepository.found(baseUrl, route.rackId))

    /** Null while the devices are being read. */
    internal val rows: StateFlow<List<StocktakeRow>?> =
        combine(deviceRepository.observeDevicesInRack(route.rackId), found, ::stocktakeRows)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _misplaced = MutableStateFlow<List<MisplacedDevice>>(emptyList())
    internal val misplaced: StateFlow<List<MisplacedDevice>> = _misplaced.asStateFlow()

    /** What the last scan did, shown over the camera. */
    private val _lastScan = MutableStateFlow<StocktakeScan?>(null)
    internal val lastScan: StateFlow<StocktakeScan?> = _lastScan.asStateFlow()

    private val _isFinishing = MutableStateFlow(false)
    val isFinishing: StateFlow<Boolean> = _isFinishing.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** The closing message; the page can go once it is set. */
    private val _finished = MutableStateFlow<String?>(null)
    val finished: StateFlow<String?> = _finished.asStateFlow()

    fun toggle(deviceId: Int) = setFound {
        if (deviceId in it) it - deviceId else it + deviceId
    }

    fun startOver() {
        setFound { emptySet() }
        _misplaced.value = emptyList()
        _lastScan.value = null
    }

    fun onDeviceScanned(deviceId: Int) {
        viewModelScope.launch {
            val device =
                withTimeoutOrNull(LOOKUP_TIMEOUT_MS) { deviceRepository.getDevice(deviceId) }
            if (device == null) {
                onNothingFound()
                _message.value = context.getString(R.string.stocktake_unknown_device)
                return@launch
            }
            onScan(classifyStocktakeScan(device, route.rackId))
        }
    }

    fun onAmbiguousSerial(serial: String, devices: List<DeviceEntity>) {
        val device = onlyOneInRack(devices, route.rackId)
        onScan(
            if (device == null) StocktakeScan.Ambiguous(serial)
            else classifyStocktakeScan(device, route.rackId)
        )
    }

    private fun onScan(scan: StocktakeScan) {
        _lastScan.value = scan
        when (scan) {
            is StocktakeScan.Expected -> setFound { it + scan.deviceId }
            is StocktakeScan.Misplaced ->
                _misplaced.update { list ->
                    list.filterNot { it.deviceId == scan.device.deviceId } + scan.device
                }
            is StocktakeScan.Ambiguous -> Unit
        }
    }

    /** The answer to an earlier code must not look like the one to this code. */
    fun onNothingFound() {
        _lastScan.value = null
    }

    fun onOtherCodeScanned() {
        onNothingFound()
        _message.value = context.getString(R.string.stocktake_not_a_device)
    }

    fun dismissMisplaced(deviceId: Int) {
        _misplaced.update { list -> list.filterNot { it.deviceId == deviceId } }
    }

    fun messageShown() {
        _message.value = null
    }

    /**
     * Writes the same journal entry as "It is here" for every ticked device. They all go through
     * the outbox, so finishing takes no longer in a cellar without reception.
     */
    fun finish() {
        if (_isFinishing.value) return
        _isFinishing.value = true
        viewModelScope.launch {
            // Leaving the page must not stop halfway through the rack.
            withContext(NonCancellable) { writeEntries() }
            _isFinishing.value = false
        }
    }

    private suspend fun writeEntries() {
        if (settingsRepository.activeServer.value?.baseUrl.orEmpty() != baseUrl) {
            _message.value = context.getString(R.string.stocktake_other_server)
            return
        }
        val devices =
            deviceRepository.observeDevicesInRack(route.rackId).first().associateBy { it.id }
        stocktakeRepository
            .finish(baseUrl, route.rackId, devices.keys) { id ->
                journalEntryRepository
                    .createJournalEntry(
                        endpointPath = NetBoxRef.DEVICES_ENDPOINT_PATH,
                        objectId = id,
                        kind = "success",
                        comments = locationConfirmedComment(devices.getValue(id)),
                        offline = true,
                    )
                    .map {}
            }
            .onSuccess { count ->
                found.value = emptySet()
                _finished.value =
                    context.resources.getQuantityString(R.plurals.stocktake_done, count, count)
            }
            .onFailure { error ->
                found.value = stocktakeRepository.found(baseUrl, route.rackId)
                _message.value =
                    error.displayMessage(context)
                        ?: context.getString(R.string.device_detail_couldn_t_save_journal_entry)
            }
        // Also after an error: the entries written before it can go out.
        if (!settingsRepository.offlineMode.value) syncScheduler.scheduleOutboxFlush()
    }

    private fun setFound(change: (Set<Int>) -> Set<Int>) {
        if (_isFinishing.value) return
        found.update(change)
        stocktakeRepository.save(baseUrl, route.rackId, found.value)
    }

    private companion object {
        const val LOOKUP_TIMEOUT_MS = 3_000L
    }
}
