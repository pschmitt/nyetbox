package dev.pschmitt.nyetbox.ui.scanner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pschmitt.nyetbox.data.db.CacheDatabaseManager
import dev.pschmitt.nyetbox.data.db.DeviceDao
import dev.pschmitt.nyetbox.data.db.RecentVisitEntity
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.RecentVisitRepository
import dev.pschmitt.nyetbox.data.repository.ScannerLens
import dev.pschmitt.nyetbox.data.repository.ScannerRearLens
import dev.pschmitt.nyetbox.data.repository.ScannerResolution
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.scanner.KnownServer
import dev.pschmitt.nyetbox.scanner.NetBoxTarget
import dev.pschmitt.nyetbox.scanner.NetBoxUrlParser
import dev.pschmitt.nyetbox.scanner.ScanClassification
import dev.pschmitt.nyetbox.sync.SyncScheduler
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface ScanResultState {
    data object Scanning : ScanResultState

    data object Resolving : ScanResultState

    data class Found(val target: NetBoxTarget) : ScanResultState

    data class NotRecognized(val raw: String) : ScanResultState

    data class NotFound(val assetTag: String) : ScanResultState

    /** The code is a NetBox URL of another configured server; offer to switch to it. */
    data class OtherServer(val serverId: String, val serverName: String, val raw: String) :
        ScanResultState

    /** The code is a URL whose host matches none of the configured servers. */
    data class UnknownServer(val host: String) : ScanResultState
}

@HiltViewModel
class ScannerViewModel
@Inject
constructor(
    private val deviceRepository: DeviceRepository,
    private val deviceDao: DeviceDao,
    private val genericObjectRepository: GenericObjectRepository,
    private val settingsRepository: SettingsRepository,
    private val syncScheduler: SyncScheduler,
    private val cacheDatabaseManager: CacheDatabaseManager,
    recentVisitRepository: RecentVisitRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<ScanResultState>(ScanResultState.Scanning)
    val state: StateFlow<ScanResultState> = _state.asStateFlow()

    val scannerLens: StateFlow<ScannerLens> = settingsRepository.scannerLens
    val scannerRearLens: StateFlow<ScannerRearLens> = settingsRepository.scannerRearLens
    val scannerResolution: StateFlow<ScannerResolution> = settingsRepository.scannerResolution

    /** What was opened last, for the tab's "Last handled". */
    val recentVisits: StateFlow<List<RecentVisitEntity>> =
        recentVisitRepository
            .observeRecent()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var handled = false
    private var lastRaw: String? = null
    private var ignoredRaw: String? = null
    private var ignoredUntilMs = 0L

    fun onCodeScanned(raw: String) {
        if (handled) return
        // A code that stays in view after an error overlay was dismissed would otherwise
        // immediately re-trigger the same error in a flash loop.
        if (raw == ignoredRaw && System.currentTimeMillis() < ignoredUntilMs) return
        lastRaw = raw
        val servers =
            settingsRepository.serverProfiles.value.map {
                KnownServer(it.id, it.displayName, it.baseUrl)
            }
        when (
            val classified =
                NetBoxUrlParser.classifyScan(raw, servers, settingsRepository.activeServerId.value)
        ) {
            is ScanClassification.Target -> resolve(classified.target)
            is ScanClassification.OtherServer -> {
                handled = true
                _state.value =
                    ScanResultState.OtherServer(classified.server.id, classified.server.name, raw)
            }
            is ScanClassification.UnknownServer -> {
                handled = true
                _state.value = ScanResultState.UnknownServer(classified.host)
            }
            ScanClassification.NotRecognized -> {
                val assetTag = NetBoxUrlParser.parseAssetTag(raw)
                if (assetTag == null) {
                    handled = true
                    _state.value = ScanResultState.NotRecognized(raw)
                } else {
                    resolveAssetTag(assetTag)
                }
            }
        }
    }

    private fun resolve(target: NetBoxTarget) {
        handled = true
        when (target) {
            is NetBoxTarget.DeviceAssetTag -> resolveAssetTag(target.assetTag)
            is NetBoxTarget.Device -> {
                // Cache-first: open the detail screen immediately, refresh in the background.
                _state.value = ScanResultState.Found(target)
                refreshInBackground { deviceRepository.refreshDevice(target.id) }
            }
            is NetBoxTarget.Object -> {
                _state.value = ScanResultState.Found(target)
                refreshInBackground {
                    genericObjectRepository.refreshObject(target.endpointPath, target.id)
                }
            }
            is NetBoxTarget.Setup -> _state.value = ScanResultState.Found(target)
        }
    }

    private fun resolveAssetTag(assetTag: String) {
        handled = true
        _state.value = ScanResultState.Resolving
        viewModelScope.launch {
            val trimmed = assetTag.trim()
            var device = deviceDao.getByAssetTag(trimmed, trimmed.removePrefix("#"))
            if (device == null && !settingsRepository.offlineMode.value) {
                // Cache miss: a live lookup is fine, but never let it hang the scanner.
                device =
                    withTimeoutOrNull(LIVE_LOOKUP_TIMEOUT_MS) {
                        deviceRepository.findByAssetTag(assetTag)
                    }
            }
            _state.value =
                device?.let { ScanResultState.Found(NetBoxTarget.Device(it.id)) }
                    ?: ScanResultState.NotFound(assetTag)
        }
    }

    private fun refreshInBackground(block: suspend () -> Unit) {
        if (settingsRepository.offlineMode.value) return
        viewModelScope.launch { runCatching { block() } }
    }

    /**
     * Switches to the server of a scanned [ScanResultState.OtherServer] code and re-resolves it.
     */
    fun switchToServerAndResolve(state: ScanResultState.OtherServer) {
        val profile =
            settingsRepository.serverProfiles.value.firstOrNull { it.id == state.serverId }
                ?: return
        _state.value = ScanResultState.Resolving
        viewModelScope.launch {
            syncScheduler.cancelForServerSwitch()
            cacheDatabaseManager.switchTo(profile)
            settingsRepository.switchServer(profile.id)
            if (!settingsRepository.offlineMode.value) {
                syncScheduler.schedulePeriodic()
                syncScheduler.syncNow()
            }
            handled = false
            onCodeScanned(state.raw)
        }
    }

    /** The detail screen has been opened for a [ScanResultState.Found]; stop re-emitting it. */
    fun onFoundConsumed() {
        _state.value = ScanResultState.Scanning
    }

    /** Scans on without leaving the page, but not the same code again while it is in view. */
    fun scanNext() {
        ignoredRaw = lastRaw
        ignoredUntilMs = System.currentTimeMillis() + IGNORE_SAME_CODE_MS
        handled = false
        _state.value = ScanResultState.Scanning
    }

    fun reset() {
        if (_state.value is ScanResultState.Scanning && !handled) return
        if (_state.value !is ScanResultState.Found && _state.value !is ScanResultState.Scanning) {
            ignoredRaw = lastRaw
            ignoredUntilMs = System.currentTimeMillis() + IGNORE_SAME_CODE_MS
        }
        handled = false
        _state.value = ScanResultState.Scanning
    }

    fun setScannerLens(lens: ScannerLens) {
        settingsRepository.setScannerLens(lens)
    }

    private companion object {
        const val LIVE_LOOKUP_TIMEOUT_MS = 3_000L
        const val IGNORE_SAME_CODE_MS = 4_000L
    }
}
