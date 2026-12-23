package dev.pschmitt.nyetbox.ui.generic

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.schema.AssetTagState
import dev.pschmitt.nyetbox.data.schema.assetTagStateFromRawJson
import dev.pschmitt.nyetbox.sync.ListRefresher
import dev.pschmitt.nyetbox.sync.SyncStatusRepository
import dev.pschmitt.nyetbox.ui.common.OFFLINE_REFRESH_MESSAGE
import dev.pschmitt.nyetbox.ui.common.displayMessage
import dev.pschmitt.nyetbox.ui.common.message
import dev.pschmitt.nyetbox.ui.navigation.Route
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

/** A list row together with its asset-tag state, decoded off the main thread (NBC-483). */
data class GenericListRow(val entity: NetBoxObjectEntity, val assetTag: AssetTagState) {
    val id: Int
        get() = entity.id
}

private val NO_ASSET_TAG = AssetTagState(hasField = false, value = null)

/**
 * The asset-tag state of [entity]'s JSON. Rows whose JSON never mentions `asset_tag` (most object
 * types) skip the decode altogether.
 */
internal fun assetTagStateOf(entity: NetBoxObjectEntity): AssetTagState =
    if ("\"asset_tag\"" in entity.json) assetTagStateFromRawJson(entity.json) else NO_ASSET_TAG

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class GenericListViewModel
@Inject
constructor(
    @ApplicationContext private val context: Context,
    savedStateHandle: SavedStateHandle,
    private val repository: GenericObjectRepository,
    private val settingsRepository: SettingsRepository,
    private val listRefresher: ListRefresher,
    syncStatusRepository: SyncStatusRepository,
) : ViewModel() {

    val route: Route.GenericList = savedStateHandle.toRoute()

    val objectTypeAccent =
        settingsRepository.objectTypeAccents
            .map { accents -> accents[route.endpointPath.trim('/')] }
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

    // Decoded asset-tag states by (id, syncedAt): a sync that rewrites a few rows of a long list
    // only
    // re-decodes those rows instead of the whole list.
    private val assetTagCache = HashMap<Pair<Int, Long>, AssetTagState>()

    val objects: StateFlow<List<GenericListRow>> =
        _query
            .debounce(300)
            .flatMapLatest {
                repository.observeObjects(
                    route.endpointPath,
                    it,
                    route.filterKey,
                    route.filterValue,
                )
            }
            .map { entities ->
                val rows = entities.map { entity ->
                    GenericListRow(
                        entity,
                        assetTagCache.getOrPut(entity.id to entity.syncedAt) {
                            assetTagStateOf(entity)
                        },
                    )
                }
                val live = rows.mapTo(HashSet()) { it.entity.id to it.entity.syncedAt }
                assetTagCache.keys.retainAll(live)
                rows
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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
                        .refresh(route.endpointPath)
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
