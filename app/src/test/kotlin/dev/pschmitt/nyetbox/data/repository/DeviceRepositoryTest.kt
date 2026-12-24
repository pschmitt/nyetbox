package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.NetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.api.dto.DeviceDto
import dev.pschmitt.nyetbox.data.api.dto.DeviceTypeDto
import dev.pschmitt.nyetbox.data.api.dto.ImageAttachmentDto
import dev.pschmitt.nyetbox.data.api.dto.IpAddressRefDto
import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import dev.pschmitt.nyetbox.data.db.ConnectedDeviceRow
import dev.pschmitt.nyetbox.data.db.DeviceDao
import dev.pschmitt.nyetbox.data.db.DeviceEntity
import dev.pschmitt.nyetbox.data.db.DeviceLookup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceRepositoryTest {
    @Test
    fun `preserves IPv6 primary address and prefix in the typed cache`() {
        val entity =
            DeviceDto(
                    id = 17,
                    primaryIp =
                        IpAddressRefDto(
                            id = 42,
                            address = "2001:db8:1::17/64",
                        ),
                )
                .toEntity()

        assertEquals("2001:db8:1::17/64", entity.primaryIp)
        assertEquals(42, entity.primaryIpId)
    }

    // NBC-372: DeviceListScreen's search bar now understands the same `key:value` structured
    // filter syntax as NBC-13's Global Search.

    @Test
    fun `structured filters narrow by field instead of matching any column`() = runTest {
        val dao =
            FakeDeviceDao(
                listOf(
                    device(id = 1, name = "Router1", statusLabel = "Active", siteName = "HQ"),
                    device(id = 2, name = "Router2", statusLabel = "Active", siteName = "Branch"),
                    device(id = 3, name = "Router3", statusLabel = "Offline", siteName = "HQ"),
                )
            )
        val repository = DeviceRepository(FakeNetBoxApi(), dao)

        val result = repository.observeDevices("status:active site:hq").first()

        assertEquals(listOf(1), result.map { it.id })
    }

    @Test
    fun `combines free text with a structured filter`() = runTest {
        val dao =
            FakeDeviceDao(
                listOf(
                    device(id = 1, name = "Edge Switch", statusLabel = "Active", siteName = "HQ"),
                    device(id = 2, name = "Core Router", statusLabel = "Active", siteName = "HQ"),
                )
            )
        val repository = DeviceRepository(FakeNetBoxApi(), dao)

        val result = repository.observeDevices("site:hq switch").first()

        assertEquals(listOf(1), result.map { it.id })
    }

    @Test
    fun `a lone type filter is a no-op since the list is already scoped to devices`() = runTest {
        val dao =
            FakeDeviceDao(
                listOf(
                    device(id = 1, name = "Router1", statusLabel = "Active", siteName = "HQ"),
                    device(id = 2, name = "Router2", statusLabel = "Offline", siteName = "Branch"),
                )
            )
        val repository = DeviceRepository(FakeNetBoxApi(), dao)

        val withTypeFilter = repository.observeDevices("type:dev").first()
        val withoutQuery = repository.observeDevices("").first()

        assertEquals(withoutQuery.map { it.id }, withTypeFilter.map { it.id })
        assertEquals(listOf(1, 2), withTypeFilter.map { it.id })
    }

    private val racks =
        listOf(
            device(id = 1, name = "sw-1", assetTag = "ACME-1", serial = "FOC1234X0AB"),
            device(id = 2, name = "sw-2", assetTag = "ACME-2", serial = " foc9999x0zz "),
            // Its serial number is the asset tag of another device.
            device(id = 3, name = "sw-3", serial = "ACME-1"),
            device(id = 4, name = "psu-1", serial = "SHARED-7"),
            device(id = 5, name = "psu-2", serial = "shared-7"),
        )

    private suspend fun cached(code: String): List<Int> {
        val api = FakeNetBoxApi()
        val found = DeviceRepository(api, FakeDeviceDao(racks)).findByCode(code, live = false)
        assertEquals("offline, so NetBox must not be asked", emptyList<String>(), api.searches)
        return found.map { it.id }
    }

    @Test
    fun `an asset tag wins over the same serial number of another device`() = runTest {
        assertEquals(listOf(1), cached("ACME-1"))
        assertEquals(listOf(1), cached("#acme-1"))
    }

    @Test
    fun `offline, a serial number is found whatever its case and surrounding spaces`() = runTest {
        assertEquals(listOf(1), cached("FOC1234X0AB"))
        assertEquals(listOf(1), cached(" foc1234x0ab "))
        assertEquals(listOf(2), cached("FOC9999X0ZZ"))
    }

    @Test
    fun `a part of a serial number is no match`() = runTest {
        assertEquals(emptyList<Int>(), cached("FOC1234"))
        assertEquals(emptyList<Int>(), cached("SFOC1234X0AB"))
        assertEquals(emptyList<Int>(), cached(" "))
    }

    @Test
    fun `all devices with the same serial number are reported`() = runTest {
        assertEquals(listOf(4, 5), cached("Shared-7"))
    }

    @Test
    fun `NetBox is only asked about a code the cache does not know`() = runTest {
        val api = FakeNetBoxApi(emptyList())
        val repository = DeviceRepository(api, FakeDeviceDao(racks))

        assertEquals(listOf(1), repository.findByCode("FOC1234X0AB", live = true).map { it.id })
        assertEquals(emptyList<String>(), api.searches)

        assertEquals(emptyList<DeviceEntity>(), repository.findByCode("UNKNOWN", live = true))
        assertEquals(listOf("UNKNOWN"), api.searches)
    }

    @Test
    fun `of what NetBox finds, only whole asset tags and serial numbers count`() = runTest {
        val live =
            listOf(
                DeviceDto(id = 11, name = "comment only"),
                DeviceDto(id = 12, name = "longer", serial = "NEW-10"),
                DeviceDto(id = 13, name = "serial", serial = "new-1"),
                DeviceDto(id = 14, name = "serial too", serial = "NEW-1 "),
            )
        val dao = FakeDeviceDao(emptyList())
        val bySerial = DeviceRepository(FakeNetBoxApi(live), dao).findByCode("NEW-1", live = true)
        assertEquals(listOf(13, 14), bySerial.map { it.id })
        assertEquals(listOf(13, 14), dao.upserted.map { it.id })

        val tagged = live + DeviceDto(id = 15, name = "tag", assetTag = "New-1")
        val byTag =
            DeviceRepository(FakeNetBoxApi(tagged), FakeDeviceDao(emptyList()))
                .findByCode("NEW-1", live = true)
        assertEquals(listOf(15), byTag.map { it.id })
    }

    @Test
    fun `a server that fails is no match`() = runTest {
        val repository = DeviceRepository(FakeNetBoxApi(), FakeDeviceDao(racks))

        assertEquals(emptyList<DeviceEntity>(), repository.findByCode("UNKNOWN", live = true))
    }

    private fun device(
        id: Int,
        name: String,
        statusLabel: String? = null,
        siteName: String? = null,
        assetTag: String? = null,
        serial: String? = null,
    ) =
        DeviceEntity(
            id = id,
            name = name,
            url = "https://netbox.example/dcim/devices/$id/",
            statusValue = statusLabel?.lowercase(),
            statusLabel = statusLabel,
            siteName = siteName,
            siteId = null,
            rackName = null,
            rackId = null,
            position = null,
            roleName = null,
            manufacturerName = null,
            deviceTypeModel = null,
            deviceTypeId = null,
            serial = serial,
            assetTag = assetTag,
            primaryIp = null,
            comments = null,
            lastUpdated = null,
            syncedAt = 0,
        )
}

/**
 * Approximates `DeviceDao.search`'s Room `LIKE` query (same column list, case-insensitive
 * substring) purely in-memory, so [DeviceRepository.observeDevices]'s free-text + structured-filter
 * split can be exercised without a real Room database.
 */
private class FakeDeviceDao(private val devices: List<DeviceEntity>) : DeviceDao {
    val upserted = mutableListOf<DeviceEntity>()

    override fun observeAll(): Flow<List<DeviceEntity>> = flowOf(devices)

    override fun observeLookup(): Flow<List<DeviceLookup>> =
        flowOf(
            devices.map {
                DeviceLookup(
                    id = it.id,
                    deviceTypeId = it.deviceTypeId,
                    assetTag = it.assetTag,
                    statusLabel = it.statusLabel,
                )
            }
        )

    override fun search(query: String): Flow<List<DeviceEntity>> =
        flowOf(
            devices.filter { device ->
                listOfNotNull(
                        device.name,
                        device.serial,
                        device.assetTag,
                        device.primaryIp,
                        device.statusLabel,
                        device.siteName,
                        device.rackName,
                        device.roleName,
                        device.manufacturerName,
                        device.deviceTypeModel,
                        device.comments,
                    )
                    .any { it.contains(query, ignoreCase = true) }
            }
        )

    override fun observeById(id: Int): Flow<DeviceEntity?> =
        flowOf(devices.firstOrNull { it.id == id })

    override suspend fun getById(id: Int): DeviceEntity? = devices.firstOrNull { it.id == id }

    override suspend fun getByAssetTag(
        assetTag: String,
        assetTagWithoutPrefix: String,
    ): DeviceEntity? = devices.firstOrNull {
        it.assetTag.equals(assetTag, ignoreCase = true) ||
            it.assetTag.equals(assetTagWithoutPrefix, ignoreCase = true)
    }

    override suspend fun getBySerial(serial: String): List<DeviceEntity> = devices.filter {
        it.serial.orEmpty().trim().equals(serial.trim(), ignoreCase = true)
    }

    override fun observeInRack(rackId: Int): Flow<List<DeviceEntity>> =
        flowOf(devices.filter { it.rackId == rackId })

    override suspend fun getAll(): List<DeviceEntity> = devices

    override suspend fun deleteById(id: Int) = error("unused")

    override suspend fun upsertAll(devices: List<DeviceEntity>) = error("unused")

    override suspend fun upsert(device: DeviceEntity) {
        upserted += device
    }

    override suspend fun clear() = error("unused")

    override suspend fun count(): Int = devices.size

    override fun observeCount(): Flow<Int> = flowOf(devices.size)

    override suspend fun pendingDeviceIds(): List<Int> = emptyList()

    override suspend fun pruneStale(cutoff: Long) = error("unused")

    override fun observeByNames(
        names: List<String>,
        lowerNames: List<String>,
    ): Flow<List<ConnectedDeviceRow>> = flowOf(emptyList())

    override suspend fun countChangedInRack(rackId: Int, cutoff: Long): Int = devices.count {
        it.rackId == rackId && it.syncedAt >= cutoff
    }
}

/** Answers searches with [devices], or fails without them. */
private class FakeNetBoxApi(private val devices: List<DeviceDto>? = null) : NetBoxApi {
    val searches = mutableListOf<String>()

    override suspend fun listDevices(
        limit: Int,
        offset: Int,
        search: String?,
        lastUpdatedGte: String?,
        server: ServerPin?,
    ): PagedResponseDto<DeviceDto> {
        searches += search.orEmpty()
        val results = devices ?: error("no connection")
        return PagedResponseDto(count = results.size, results = results)
    }

    override suspend fun getDevice(id: Int, server: ServerPin?): DeviceDto = error("unused")

    override suspend fun getDeviceType(id: Int, server: ServerPin?): DeviceTypeDto = error("unused")

    override suspend fun listImageAttachments(
        objectType: String,
        objectId: Int?,
        limit: Int,
        offset: Int,
        server: ServerPin?,
    ): PagedResponseDto<ImageAttachmentDto> = error("unused")
}
