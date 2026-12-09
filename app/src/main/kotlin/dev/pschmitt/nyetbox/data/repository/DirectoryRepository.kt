package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerChangedIOException
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.db.ActiveServerChangedException
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.NetBoxModelDao
import dev.pschmitt.nyetbox.data.db.NetBoxModelEntity
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.data.db.dropIfClosed
import dev.pschmitt.nyetbox.data.schema.Humanize
import dev.pschmitt.nyetbox.sync.SyncIssueReporter
import dev.pschmitt.nyetbox.ui.common.UiText
import dev.pschmitt.nyetbox.ui.common.UserFacingException
import dev.pschmitt.nyetbox.ui.common.displayText
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import timber.log.Timber

/**
 * Discovers every NetBox object type (including plugin-provided ones) by walking the API's own
 * self-describing root views - `GET api/` lists app namespaces, `GET api/<app>/` lists that app's
 * models - rather than parsing the full OpenAPI schema. This is what drives the sidebar (NBC-6) and
 * the generic list/detail screens.
 */
@Singleton
class DirectoryRepository
@Inject
constructor(
    private val api: GenericNetBoxApi,
    private val dao: NetBoxModelDao,
    private val syncIssueReporter: SyncIssueReporter,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {

    fun observeAll(): Flow<List<NetBoxModelEntity>> = dao.observeAll()

    fun observeCapability(predicate: (NetBoxModelEntity) -> Boolean): Flow<Boolean> =
        observeAll().map { models -> models.any(predicate) }.distinctUntilChanged()

    fun observePinned(endpointPaths: Set<String>): Flow<List<NetBoxModelEntity>> =
        dao.observeByPaths(endpointPaths)

    /** [server]: the database a sync pass is bound to (NBC-500), else the active one. */
    suspend fun cachedModelCount(server: ActiveServerToken = serverGuard.capture()): Int =
        server.dao(CacheDaos::netBoxModelDao, dao).count()

    suspend fun cachedModels(
        server: ActiveServerToken = serverGuard.capture()
    ): List<NetBoxModelEntity> = server.dao(CacheDaos::netBoxModelDao, dao).getAll()

    /**
     * NBC-497: the whole walk (root, app maps, collection probes) is pinned to the server captured
     * here, and the result replaces that server's directory only - never the one active when the
     * walk finishes.
     */
    suspend fun refresh(server: ActiveServerToken = serverGuard.capture()): Result<Int> =
        runCatching {
            val pin = server.server
            val root = api.getApiRoot(pin)
            val models = mutableListOf<NetBoxModelEntity>()
            val failedApps = mutableListOf<String>()
            for ((appKey, appUrl) in root) {
                if (appKey in SKIPPED_ROOT_KEYS) continue
                runCatching { discoverApp(appKey, appUrl, models, pin) }
                    .onFailure {
                        // A stopped sync is not a discovery failure (NBC-454).
                        if (it.mustAbortDiscovery()) throw it
                        Timber.w(it, "Failed to discover NetBox app '%s'", appKey)
                        failedApps += appKey
                        syncIssueReporter.report(
                            UiText.of(
                                R.string.directory_discovery_failed_for_app,
                                appKey,
                                it.displayText(),
                            )
                        )
                    }
            }
            if (failedApps.isNotEmpty()) {
                // Keep the last complete directory available to the cache-first sync. Replacing it
                // with a partial result would silently skip whole model families (notably plugin
                // documents) whenever one app is temporarily unavailable.
                val failed = failedApps.joinToString(", ")
                throw UserFacingException(
                    R.string.directory_discovery_failed_for,
                    "Directory discovery failed for: $failed",
                    failed,
                )
            }
            dropIfClosed("directory refresh") {
                server.dao(CacheDaos::netBoxModelDao, dao).replaceAll(models)
            } ?: throw ActiveServerChangedException("directory refresh")
            models.size
        }

    private suspend fun discoverApp(
        appKey: String,
        appUrl: String,
        into: MutableList<NetBoxModelEntity>,
        pin: ServerPin?,
    ) {
        val appModels = api.getUrlMap(relativePath(appUrl), pin)
        if (appKey == "plugins") {
            // One extra nesting level: api/plugins/ -> {pluginName: url}, then
            // api/plugins/<plugin>/ -> {modelKey: url} - flatten so each plugin reads as its own
            // sidebar group.
            for ((pluginKey, pluginUrl) in appModels) {
                val pluginModels =
                    runCatching { api.getUrlMap(relativePath(pluginUrl), pin) }
                        .onFailure { if (it.mustAbortDiscovery()) throw it }
                        .getOrNull() ?: continue
                for ((modelKey, modelUrl) in pluginModels) {
                    addCollectionModel(
                        into = into,
                        appKey = "plugins/$pluginKey",
                        appLabel = Humanize.label(pluginKey),
                        modelKey = modelKey,
                        modelUrl = modelUrl,
                        pin = pin,
                    )
                }
            }
            return
        }
        val appLabel = if (appKey.length <= 5) appKey.uppercase() else Humanize.label(appKey)
        for ((modelKey, modelUrl) in appModels) {
            addCollectionModel(
                into = into,
                appKey = appKey,
                appLabel = appLabel,
                modelKey = modelKey,
                modelUrl = modelUrl,
                pin = pin,
            )
        }
    }

    private suspend fun addCollectionModel(
        into: MutableList<NetBoxModelEntity>,
        appKey: String,
        appLabel: String,
        modelKey: String,
        modelUrl: String,
        pin: ServerPin?,
    ) {
        val endpointPath = relativePath(modelUrl)
        if (!isPaginatedCollection(endpointPath, pin)) {
            Timber.i("Skipping non-collection NetBox route %s", endpointPath)
            return
        }
        into +=
            NetBoxModelEntity(
                appKey = appKey,
                appLabel = appLabel,
                modelKey = modelKey,
                modelLabel = Humanize.label(modelKey),
                endpointPath = endpointPath,
            )
    }

    /**
     * DRF's API root includes custom actions alongside router collections. A one-row list probe is
     * deliberately used here because it validates the HTTP method, response shape, and numeric
     * object identity; OPTIONS alone cannot distinguish an XML export, an action that happens to
     * allow GET, or an operational summary collection such as background queues.
     */
    private suspend fun isPaginatedCollection(endpointPath: String, pin: ServerPin?): Boolean =
        runCatching {
                val page =
                    api.listObjects(endpointPath, mapOf("limit" to "1", "offset" to "0"), pin)
                page.results.isEmpty() || page.results.any(JsonObject::hasNumericId)
            }
            // A cancelled probe must abort discovery, not mark the model as "not a collection" and
            // leave a partial directory behind (NBC-454).
            .onFailure { if (it.mustAbortDiscovery()) throw it }
            .getOrDefault(false)

    private fun relativePath(url: String): String =
        url.toHttpUrlOrNull()?.encodedPath?.trimStart('/') ?: url.trimStart('/')

    private companion object {
        // "status"/"schema"/docs endpoints aren't object collections - nothing to list/generate a
        // screen for.
        val SKIPPED_ROOT_KEYS = setOf("status", "schema", "graphql", "swagger", "redoc", "docs")
    }
}

internal fun isTopologyPluginModel(model: NetBoxModelEntity): Boolean =
    model.appKey.equals("plugins/netbox_topology_views", ignoreCase = true)

internal fun isDocumentsPluginModel(model: NetBoxModelEntity): Boolean =
    model.appKey.contains("document", ignoreCase = true) &&
        model.modelKey.equals("documents", ignoreCase = true)

/**
 * A stopped sync (NBC-454) or a pinned request whose server is gone (NBC-497) must abort discovery:
 * swallowing either would persist a partial directory.
 */
private fun Throwable.mustAbortDiscovery(): Boolean =
    this is CancellationException || this is ServerChangedIOException

private fun JsonObject.hasNumericId(): Boolean = this["id"]?.jsonPrimitive?.intOrNull != null
