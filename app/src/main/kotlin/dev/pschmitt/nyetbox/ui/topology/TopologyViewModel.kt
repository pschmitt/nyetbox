package dev.pschmitt.nyetbox.ui.topology

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.DeviceEntity
import dev.pschmitt.nyetbox.data.db.DeviceTypeEntity
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.DeviceTypeRepository
import dev.pschmitt.nyetbox.data.repository.FileDownloadRepository
import dev.pschmitt.nyetbox.data.repository.GlobalSearchRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.repository.TopologyRepository
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.data.topology.TopologyGraph
import dev.pschmitt.nyetbox.data.topology.TopologyPosition
import dev.pschmitt.nyetbox.data.topology.withPositions
import dev.pschmitt.nyetbox.ui.common.CacheFirstRefreshState
import dev.pschmitt.nyetbox.ui.common.displayMessage
import dev.pschmitt.nyetbox.ui.common.runCacheFirstRefresh
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TopologyUiState(
    val graph: TopologyGraph? = null,
    val nodeInfo: Map<String, TopologyNodeInfo> = emptyMap(),
    val focusedNodeId: String? = null,
    val showDeviceTypeImages: Boolean = true,
    val deviceSearchResults: List<TopologyNodeInfo> = emptyList(),
    val cachedAt: Long? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
)

data class TopologyNodeInfo(
    val nodeId: String,
    val deviceId: Int?,
    val displayName: String,
    val deviceTypeModel: String?,
    val statusLabel: String?,
    val frontImageUrl: String?,
    val localImageFile: java.io.File?,
    val matchHint: String? = null,
    val searchValues: Map<String, String> = emptyMap(),
)

@HiltViewModel
class TopologyViewModel
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val repository: TopologyRepository,
    private val deviceRepository: DeviceRepository,
    private val deviceTypeRepository: DeviceTypeRepository,
    private val fileDownloadRepository: FileDownloadRepository,
    private val settingsRepository: SettingsRepository,
    private val globalSearchRepository: GlobalSearchRepository,
) : ViewModel() {
    private val _contentState = MutableStateFlow(TopologyUiState())
    private val _refreshState = MutableStateFlow(CacheFirstRefreshState())
    private val rawGraphFlow = MutableStateFlow<TopologyGraph?>(null)
    @Volatile private var devices: List<DeviceEntity> = emptyList()
    private var requestedFocusDeviceId: Int? = null
    private var deviceSearchQuery = ""
    private var deviceSearchJob: Job? = null
    val state: StateFlow<TopologyUiState> =
        combine(_contentState, _refreshState) { content, refresh ->
                content.copy(
                    isRefreshing = refresh.isRefreshing,
                    errorMessage = refresh.errorMessage ?: content.errorMessage,
                )
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, TopologyUiState())

    init {
        // NBC-485: nothing below runs its heavy part on the main thread. The graph with the user's
        // node positions and the per-node device info are two independent pipelines - a dragged
        // node only changes positions, so it no longer re-resolves every node's device, type and
        // image file.
        viewModelScope.launch {
            combine(rawGraphFlow, settingsRepository.topologyNodePositions) { raw, positions ->
                    raw?.withPositions(positions)
                }
                .flowOn(Dispatchers.Default)
                .collect { graph ->
                    if (graph != null) {
                        _contentState.update {
                            it.copy(
                                graph = graph,
                                focusedNodeId = findDeviceNodeId(requestedFocusDeviceId, graph),
                            )
                        }
                    }
                }
        }
        viewModelScope.launch {
            combine(
                    rawGraphFlow.filterNotNull(),
                    deviceRepository.observeDevices(""),
                    deviceTypeRepository.observeAll(),
                ) { raw, cachedDevices, cachedTypes ->
                    cachedDevices to
                        buildTopologyNodeInfo(
                            raw,
                            cachedDevices,
                            cachedTypes,
                            fileDownloadRepository::persistentFile,
                        )
                }
                .flowOn(Dispatchers.Default)
                .collect { (cachedDevices, info) ->
                    devices = cachedDevices
                    _contentState.update {
                        it.copy(
                            nodeInfo = info,
                            focusedNodeId = findDeviceNodeId(requestedFocusDeviceId, it.graph),
                        )
                    }
                    searchDevices(deviceSearchQuery)
                }
        }
        viewModelScope.launch {
            settingsRepository.showTopologyDeviceTypeImages.collect { showImages ->
                _contentState.update { it.copy(showDeviceTypeImages = showImages) }
            }
        }
        viewModelScope.launch {
            repository
                .cached()
                .fold(
                    onSuccess = { cached ->
                        rawGraphFlow.value = cached?.graph
                        _contentState.update {
                            it.copy(cachedAt = cached?.cachedAt, isLoading = false)
                        }
                        if (cached == null) refresh()
                    },
                    onFailure = { error ->
                        _contentState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage =
                                    error.displayMessage(context)
                                        ?: context.getString(
                                            R.string.topology_couldn_t_read_the_cached
                                        ),
                            )
                        }
                        refresh()
                    },
                )
        }
    }

    fun refresh() {
        if (_refreshState.value.isRefreshing) return
        viewModelScope.launch {
            _contentState.update { it.copy(errorMessage = null) }
            _refreshState
                .runCacheFirstRefresh(
                    operation = { repository.refresh() },
                    errorMessage = {
                        it.displayMessage(context)
                            ?: context.getString(R.string.topology_couldn_t_refresh_topology)
                    },
                )
                ?.onSuccess { snapshot ->
                    rawGraphFlow.value = snapshot.graph
                    _contentState.update {
                        it.copy(cachedAt = snapshot.cachedAt, isLoading = false)
                    }
                }
        }
    }

    fun focusDevice(deviceId: Int?) {
        requestedFocusDeviceId = deviceId
        _contentState.update { it.copy(focusedNodeId = findDeviceNodeId(deviceId, it.graph)) }
    }

    fun searchDevices(query: String) {
        deviceSearchQuery = query
        deviceSearchJob?.cancel()
        deviceSearchJob = viewModelScope.launch {
            val hits =
                if (query.isBlank()) {
                    emptyList()
                } else {
                    globalSearchRepository
                        .observeCached(query, NetBoxRef.DEVICES_ENDPOINT_PATH, limitPerSource = 100)
                        .first()
                }
            val info = _contentState.value.nodeInfo
            _contentState.update {
                it.copy(
                    deviceSearchResults =
                        if (query.isBlank()) info.values.filter { node -> node.deviceId != null }
                        else
                            hits
                                .mapNotNull { hit ->
                                    info.values
                                        .firstOrNull { it.deviceId == hit.id }
                                        ?.copy(matchHint = hit.matchHint)
                                }
                                .distinctBy { it.nodeId }
                )
            }
        }
    }

    fun moveNode(nodeId: String, delta: TopologyPosition) {
        val graph = _contentState.value.graph ?: return
        val node = graph.nodes.firstOrNull { it.id == nodeId } ?: return
        val position = TopologyPosition(node.x + delta.x, node.y + delta.y)
        settingsRepository.setTopologyNodePosition(nodeId, position)
        _contentState.update { it.copy(graph = graph.withPositions(mapOf(nodeId to position))) }
    }

    private fun findDeviceNodeId(deviceId: Int?, graph: TopologyGraph?): String? {
        if (deviceId == null || graph == null) return null
        val name = devices.firstOrNull { it.id == deviceId }?.name ?: return null
        return graph.nodes
            .firstOrNull {
                it.label.lineSequence().firstOrNull()?.trim().equals(name, ignoreCase = true)
            }
            ?.id
    }
}

/**
 * Resolves every graph node to its cached device, device type and durable front-image file. Pure
 * (the file lookup is injected) and meant to run on a background dispatcher: it walks every node
 * and does a file lookup per node with a device-type image.
 */
internal fun buildTopologyNodeInfo(
    graph: TopologyGraph,
    devices: List<DeviceEntity>,
    deviceTypes: List<DeviceTypeEntity>,
    persistentFile: (url: String, filename: String) -> File?,
): Map<String, TopologyNodeInfo> {
    val devicesByName = devices.associateBy { it.name.trim().lowercase() }
    val typesById = deviceTypes.associateBy { it.id }
    return graph.nodes.associate { node ->
        val displayName = node.label.lineSequence().firstOrNull()?.trim().orEmpty()
        val device = devicesByName[displayName.lowercase()]
        val type = device?.deviceTypeId?.let(typesById::get)
        val imageUrl = type?.frontImageUrl
        node.id to
            TopologyNodeInfo(
                nodeId = node.id,
                deviceId = device?.id,
                displayName = device?.name ?: displayName.ifBlank { node.id },
                deviceTypeModel = device?.deviceTypeModel ?: type?.model,
                statusLabel = device?.statusLabel,
                frontImageUrl = imageUrl,
                localImageFile =
                    imageUrl?.let { persistentFile(it, "device-type-${type.id}-front") },
                searchValues =
                    mapOf(
                            "name" to (device?.name ?: displayName),
                            "display" to (device?.name ?: displayName),
                            "asset" to device?.assetTag,
                            "asset_tag" to device?.assetTag,
                            "serial" to device?.serial,
                            "model" to (device?.deviceTypeModel ?: type?.model),
                            "device_type" to (device?.deviceTypeModel ?: type?.model),
                            "manufacturer" to device?.manufacturerName,
                            "site" to device?.siteName,
                            "rack" to device?.rackName,
                            "status" to device?.statusLabel,
                            "ip" to device?.primaryIp,
                            "primary_ip" to device?.primaryIp,
                        )
                        .mapValues { it.value.orEmpty() }
                        .filterValues(String::isNotBlank),
            )
    }
}
