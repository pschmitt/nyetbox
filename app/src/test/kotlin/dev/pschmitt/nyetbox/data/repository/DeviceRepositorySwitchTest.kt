package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.NetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.api.dto.DeviceDto
import dev.pschmitt.nyetbox.data.api.dto.DeviceTypeDto
import dev.pschmitt.nyetbox.data.api.dto.ImageAttachmentDto
import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.ConnectedDeviceRow
import dev.pschmitt.nyetbox.data.db.DeviceDao
import dev.pschmitt.nyetbox.data.db.DeviceEntity
import dev.pschmitt.nyetbox.data.db.DeviceLookup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** NBC-493: a device refresh started on server A must land in A's cache, whatever happens next. */
class DeviceRepositorySwitchTest {
    private class ServerDaos(val devices: RecordingDeviceDao) : CacheDaos by NoDaos {
        override fun deviceDao(): DeviceDao = devices
    }

    private class SwitchableGuard(var active: ServerDaos, var pin: ServerPin) : ActiveServerGuard {
        var epoch = 0L

        override fun currentEpoch(): Long = epoch

        override fun capture(): ActiveServerToken = ActiveServerToken(epoch, active, pin)

        fun switchTo(next: ServerDaos, nextPin: ServerPin) {
            epoch++
            active = next
            pin = nextPin
        }
    }

    private class RecordingApi(val onGetDevice: () -> Unit) : NetBoxApi {
        var pinsSeen = mutableListOf<ServerPin?>()

        override suspend fun getDevice(id: Int, server: ServerPin?): DeviceDto {
            pinsSeen += server
            onGetDevice()
            return DeviceDto(id = id, name = "device-$id")
        }

        override suspend fun listDevices(
            limit: Int,
            offset: Int,
            search: String?,
            lastUpdatedGte: String?,
            server: ServerPin?,
        ): PagedResponseDto<DeviceDto> = error("unused")

        override suspend fun getDeviceType(id: Int, server: ServerPin?): DeviceTypeDto =
            error("unused")

        override suspend fun listImageAttachments(
            objectType: String,
            objectId: Int?,
            limit: Int,
            offset: Int,
            server: ServerPin?,
        ): PagedResponseDto<ImageAttachmentDto> = error("unused")
    }

    @Test
    fun `refreshDevice tags the request and writes to the server it was started for`() = runTest {
        val a = ServerDaos(RecordingDeviceDao())
        val b = ServerDaos(RecordingDeviceDao())
        val guard = SwitchableGuard(a, ServerPin("a"))
        val api = RecordingApi { guard.switchTo(b, ServerPin("b")) }
        // The injected DAO stands in for DynamicDaoProxy, which resolves to the now-active B.
        val repository = DeviceRepository(api, b.devices, guard)

        val result = repository.refreshDevice(5)

        assertTrue(result.isSuccess)
        assertEquals(listOf(ServerPin("a")), api.pinsSeen)
        assertEquals(listOf(5), a.devices.upserted.map { it.id })
        assertEquals(emptyList<Int>(), b.devices.upserted.map { it.id })
    }

    @Test
    fun `refreshDevice drops cleanly when the original database was closed`() = runTest {
        val a = ServerDaos(RecordingDeviceDao())
        val b = ServerDaos(RecordingDeviceDao())
        val guard = SwitchableGuard(a, ServerPin("a"))
        val api = RecordingApi {
            guard.switchTo(b, ServerPin("b"))
            a.devices.closed = true
        }
        val repository = DeviceRepository(api, b.devices, guard)

        val result = repository.refreshDevice(5)

        assertTrue(result.isSuccess)
        assertEquals(emptyList<Int>(), a.devices.upserted.map { it.id })
        assertEquals(emptyList<Int>(), b.devices.upserted.map { it.id })
    }
}

private class RecordingDeviceDao : DeviceDao {
    val upserted = mutableListOf<DeviceEntity>()
    var closed = false

    override suspend fun upsert(device: DeviceEntity) {
        check(!closed) { "Cannot perform this operation because the database is closed" }
        upserted += device
    }

    override suspend fun upsertAll(devices: List<DeviceEntity>) = devices.forEach { upsert(it) }

    override fun observeAll(): Flow<List<DeviceEntity>> = flowOf(upserted)

    override fun observeLookup(): Flow<List<DeviceLookup>> = flowOf(emptyList())

    override fun search(query: String): Flow<List<DeviceEntity>> = flowOf(emptyList())

    override fun observeById(id: Int): Flow<DeviceEntity?> = flowOf(null)

    override suspend fun getById(id: Int): DeviceEntity? = upserted.lastOrNull { it.id == id }

    override suspend fun getByAssetTag(
        assetTag: String,
        assetTagWithoutPrefix: String,
    ): DeviceEntity? = null

    override suspend fun getBySerial(serial: String): List<DeviceEntity> = emptyList()

    override fun observeInRack(rackId: Int): Flow<List<DeviceEntity>> =
        flowOf(upserted.filter { it.rackId == rackId })

    override suspend fun getAll(): List<DeviceEntity> = upserted

    override suspend fun deleteById(id: Int) = error("unused")

    override suspend fun clear() = error("unused")

    override suspend fun count(): Int = upserted.size

    override fun observeCount(): Flow<Int> = flowOf(upserted.size)

    override suspend fun pendingDeviceIds(): List<Int> = emptyList()

    override suspend fun pruneStale(cutoff: Long) = error("unused")

    override fun observeByNames(
        names: List<String>,
        lowerNames: List<String>,
    ): Flow<List<ConnectedDeviceRow>> = flowOf(emptyList())

    override suspend fun countChangedInRack(rackId: Int, cutoff: Long): Int = 0
}

/** A [CacheDaos] whose accessors all fail; tests override only the DAO they exercise. */
private object NoDaos : CacheDaos {
    override fun deviceDao() = error("unused")

    override fun netBoxModelDao() = error("unused")

    override fun netBoxObjectDao() = error("unused")

    override fun deviceTypeDao() = error("unused")

    override fun imageAttachmentDao() = error("unused")

    override fun bookmarkDao() = error("unused")

    override fun objectChangeDao() = error("unused")

    override fun dashboardStatDao() = error("unused")

    override fun customFieldDao() = error("unused")

    override fun pendingEditDao() = error("unused")

    override fun recentVisitDao() = error("unused")

    override fun rackElevationDao() = error("unused")

    override fun newsDao() = error("unused")

    override fun cableTraceDao() = error("unused")

    override fun syncStateDao() = error("unused")
}
