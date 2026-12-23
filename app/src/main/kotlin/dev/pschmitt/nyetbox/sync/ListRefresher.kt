package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.PendingEditRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/** What a list's own pull-to-refresh found. */
enum class ListRefreshOutcome {
    /** The server had nothing the cache did not already have. */
    UpToDate,
    Updated,
    /** This collection is deliberately not kept in the cache, see [isSyncExcluded]. */
    NotKeptOffline,
    /** Only a metered network is available and sync may not use it. */
    NeedsWifi,
}

/**
 * Refreshes just one list for its pull-to-refresh (NBC-502), instead of asking for a whole sync
 * pass that may be skipped as fresh. Always contacts the server: local changes go out first, then
 * the list's changes come in, and a differing object count triggers a full walk that also removes
 * deleted rows.
 */
@Singleton
class ListRefresher
@Inject
constructor(
    private val endpointSyncer: EndpointSyncer,
    private val genericObjectRepository: GenericObjectRepository,
    private val deviceRepository: DeviceRepository,
    private val pendingEditRepository: PendingEditRepository,
    private val serverGuard: ActiveServerGuard,
    private val settingsRepository: SettingsRepository,
    private val networkMeter: NetworkMeter,
) {
    suspend fun refresh(endpointPath: String): Result<ListRefreshOutcome> {
        if (isSyncExcluded(endpointPath)) return Result.success(ListRefreshOutcome.NotKeptOffline)
        if (
            !SyncNetworkPolicy.mayUseNetwork(
                settingsRepository.useMobileData.value,
                networkMeter.isUnmetered(),
            )
        ) {
            return Result.success(ListRefreshOutcome.NeedsWifi)
        }
        return try {
            Result.success(refreshFromServer(endpointPath))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun refreshFromServer(endpointPath: String): ListRefreshOutcome {
        val server = serverGuard.capture()
        if (pendingEditRepository.hasQueuedMutations(server)) {
            pendingEditRepository.syncPending(server).retryableFailure?.let { throw it }
        }
        val serverCount = genericObjectRepository.fetchCount(endpointPath, server).getOrThrow()

        val objects = endpointSyncer.fetchObjects(endpointPath, full = false, server, serverCount)
        var updated = objects.result.getOrThrow().upserted > 0
        if (objects.canPrune) {
            val before = genericObjectRepository.cachedServerSideCount(endpointPath, server)
            genericObjectRepository.pruneStale(endpointPath, objects.startedAt, server)
            updated =
                updated ||
                    genericObjectRepository.cachedServerSideCount(endpointPath, server) != before
        }

        // Devices are cached twice: generically, and in the typed table the device list reads.
        if (endpointPath == NetBoxRef.DEVICES_ENDPOINT_PATH) {
            val devices = endpointSyncer.fetchDevices(full = false, server, serverCount)
            updated = devices.result.getOrThrow().upserted > 0 || updated
            if (devices.canPrune) deviceRepository.pruneStale(devices.startedAt, server)
        }
        return if (updated) ListRefreshOutcome.Updated else ListRefreshOutcome.UpToDate
    }
}
