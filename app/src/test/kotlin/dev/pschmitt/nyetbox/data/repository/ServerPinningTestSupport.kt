package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.DeviceDao
import dev.pschmitt.nyetbox.data.db.NetBoxModelDao
import dev.pschmitt.nyetbox.data.db.NetBoxObjectDao
import dev.pschmitt.nyetbox.data.db.PendingEditDao
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.ResponseBody

/**
 * One fake server's cache (NBC-497 tests): the DAOs a test cares about, every other accessor fails.
 */
internal class FakeServerDaos(
    private val models: NetBoxModelDao? = null,
    private val pending: PendingEditDao? = null,
    private val objects: NetBoxObjectDao? = null,
    private val devices: DeviceDao? = null,
) : CacheDaos {
    override fun netBoxModelDao() = models ?: error("unused")

    override fun pendingEditDao() = pending ?: error("unused")

    override fun netBoxObjectDao() = objects ?: error("unused")

    override fun deviceDao() = devices ?: error("unused")

    override fun deviceTypeDao() = error("unused")

    override fun imageAttachmentDao() = error("unused")

    override fun bookmarkDao() = error("unused")

    override fun objectChangeDao() = error("unused")

    override fun dashboardStatDao() = error("unused")

    override fun customFieldDao() = error("unused")

    override fun recentVisitDao() = error("unused")

    override fun rackElevationDao() = error("unused")

    override fun newsDao() = error("unused")

    override fun cableTraceDao() = error("unused")

    override fun syncStateDao() = error("unused")
}

/**
 * An [ActiveServerGuard] a test can switch between fake servers, bumping the epoch like the app.
 */
internal class SwitchableServerGuard(var active: CacheDaos, var pin: ServerPin) :
    ActiveServerGuard {
    private var epoch = 0L

    override fun currentEpoch(): Long = epoch

    override fun capture(): ActiveServerToken = ActiveServerToken(epoch, active, pin)

    fun switchTo(next: CacheDaos, nextPin: ServerPin) {
        epoch++
        active = next
        pin = nextPin
    }
}

/** Records the pin of every request and lets a test run code (e.g. a switch) as one starts. */
internal open class PinRecordingApi : GenericNetBoxApi {
    val pinsSeen = mutableListOf<ServerPin?>()
    var onRequest: () -> Unit = {}
    var apiRoot: Map<String, String> = emptyMap()
    var urlMaps: Map<String, Map<String, String>> = emptyMap()
    var options: JsonObject = JsonObject(emptyMap())
    var onList: (String) -> PagedResponseDto<JsonObject> = { PagedResponseDto() }

    private fun seen(pin: ServerPin?) {
        pinsSeen += pin
        onRequest()
    }

    override suspend fun getAuthenticationCheck(server: ServerPin?): JsonObject {
        seen(server)
        return JsonObject(emptyMap())
    }

    override suspend fun getApiRoot(server: ServerPin?): Map<String, String> {
        seen(server)
        return apiRoot
    }

    override suspend fun getUrlMap(url: String, server: ServerPin?): Map<String, String> {
        seen(server)
        return urlMaps[url] ?: error("Unexpected URL map request: $url")
    }

    override suspend fun listObjects(
        url: String,
        query: Map<String, String>,
        server: ServerPin?,
    ): PagedResponseDto<JsonObject> {
        seen(server)
        return onList(url)
    }

    override suspend fun getObject(url: String, server: ServerPin?): JsonObject = error("unused")

    override suspend fun getObjectOptions(url: String, server: ServerPin?): JsonObject {
        seen(server)
        return options
    }

    override suspend fun patchObject(
        url: String,
        body: JsonObject,
        server: ServerPin?,
    ): JsonObject = error("unused")

    override suspend fun createObject(
        url: String,
        body: JsonObject,
        server: ServerPin?,
    ): JsonObject = error("unused")

    override suspend fun deleteObject(url: String, server: ServerPin?) = error("unused")

    override suspend fun getJournalEntryOptions(server: ServerPin?): JsonObject {
        seen(server)
        return options
    }

    override suspend fun getJsonArray(url: String, server: ServerPin?): JsonArray = error("unused")

    override suspend fun getSvg(url: String, server: ServerPin?): ResponseBody = error("unused")
}
