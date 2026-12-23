package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.DeviceTypeRepository
import dev.pschmitt.nyetbox.data.repository.ReconciliationSummary
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

/**
 * Brings the typed copies of one edited object up to date (NBC-503). The server's answer to the
 * edit is already in the generic cache; only devices and device types are cached a second time, in
 * the tables their own screens read. Best effort: the edit itself has succeeded, and the next sync
 * pass repeats this.
 */
@Singleton
class EditedObjectRefresher
@Inject
constructor(
    private val deviceRepository: DeviceRepository,
    private val deviceTypeRepository: DeviceTypeRepository,
) {
    suspend fun refresh(endpointPath: String, id: Int) {
        when (endpointPath) {
            NetBoxRef.DEVICES_ENDPOINT_PATH -> deviceRepository.refreshDevice(id)
            NetBoxRef.DEVICE_TYPES_ENDPOINT_PATH -> deviceTypeRepository.refresh(id)
            else -> return
        }.onFailure { Timber.w(it, "Couldn't refresh the typed copy of %s%d", endpointPath, id) }
    }

    /** Does the same for everything an outbox upload changed. */
    suspend fun refresh(uploaded: ReconciliationSummary) {
        (uploaded.created + uploaded.edited).forEach { refresh(it.endpointPath, it.id) }
        uploaded.deleted
            .filter { it.endpointPath == NetBoxRef.DEVICES_ENDPOINT_PATH }
            .forEach { deviceRepository.removeCachedDevice(it.id) }
    }
}
