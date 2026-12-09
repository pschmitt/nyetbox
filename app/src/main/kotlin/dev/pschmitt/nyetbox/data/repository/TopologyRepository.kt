package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.TopologyApi
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.data.db.requireStillActive
import dev.pschmitt.nyetbox.data.topology.TopologyGraph
import dev.pschmitt.nyetbox.data.topology.parseTopologyXml
import dev.pschmitt.nyetbox.ui.common.UserFacingException
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class TopologySnapshot(val graph: TopologyGraph, val cachedAt: Long) {
    /**
     * Lowercased device name -> the (original-case) names of the devices wired to a node of that
     * name, computed once per snapshot so a device screen resolves its neighbors with a map lookup
     * instead of re-walking every node and edge of the graph (NBC-479).
     */
    val neighborNamesByName: Map<String, Set<String>> by lazy { graph.neighborNameIndex() }

    fun neighborNamesOf(deviceName: String): Set<String> =
        neighborNamesByName[deviceName.lowercase()].orEmpty()
}

private fun TopologyGraph.neighborNameIndex(): Map<String, Set<String>> {
    val names = nodes.associate { node ->
        node.id to node.label.lineSequence().firstOrNull()?.trim().orEmpty()
    }
    val index = HashMap<String, MutableSet<String>>()
    fun link(from: String?, to: String?) {
        if (from.isNullOrEmpty() || to.isNullOrEmpty()) return
        index.getOrPut(from.lowercase()) { linkedSetOf() }.add(to)
    }
    edges.forEach { edge ->
        link(names[edge.source], names[edge.target])
        link(names[edge.target], names[edge.source])
    }
    return index
}

/** Cache-first access to the optional netbox-topology-views XML export. */
@Singleton
class TopologyRepository
@Inject
constructor(
    private val api: TopologyApi,
    private val fileDownloadRepository: FileDownloadRepository,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {
    /** A parsed snapshot together with the identity of the file it was parsed from. */
    private data class Memo(
        val path: String,
        val lastModified: Long,
        val length: Long,
        val snapshot: TopologySnapshot,
    ) {
        fun matches(file: File) =
            path == file.absolutePath &&
                lastModified == file.lastModified() &&
                length == file.length()
    }

    @Volatile private var memo: Memo? = null
    private val parseLock = Mutex()

    /**
     * The cached topology. The ~4 MB draw.io export is parsed once and the snapshot kept in memory
     * keyed by the cache file's path, size and `lastModified` (NBC-479); a later [refresh] replaces
     * it and a server switch (different cache namespace, so a different file) misses naturally.
     */
    suspend fun cached(): Result<TopologySnapshot?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file =
                    fileDownloadRepository.persistentFile(CACHE_KEY, CACHE_FILENAME)
                        ?: return@runCatching null
                memo?.takeIf { it.matches(file) }?.snapshot
                    ?: parseLock.withLock {
                        memo?.takeIf { it.matches(file) }?.snapshot
                            ?: TopologySnapshot(
                                    parseTopologyXml(file.readText()),
                                    file.lastModified(),
                                )
                                .also {
                                    memo =
                                        Memo(
                                            file.absolutePath,
                                            file.lastModified(),
                                            file.length(),
                                            it,
                                        )
                                }
                    }
            }
        }

    suspend fun refresh(
        server: ActiveServerToken = serverGuard.capture()
    ): Result<TopologySnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                // The token comes first: a switch after it fails the result below instead of
                // returning one server's topology as the other's. Its namespace directory (not the
                // active one) receives the file (NBC-500).
                val directory = fileDownloadRepository.persistentDirectoryFor(server)
                val xml = api.export(EXPORT_URL, server.server).use { it.string() }
                if (!xml.contains("<mxfile")) {
                    throw UserFacingException(
                        R.string.topology_error_invalid_export,
                        "Topology export was not valid draw.io XML",
                    )
                }
                val graph = parseTopologyXml(xml)
                // The file goes to the namespace of the server the export was requested from, even
                // if the user switched meanwhile (NBC-493); only the returned snapshot is withheld.
                val file =
                    fileDownloadRepository
                        .writeToPersistent(CACHE_KEY, CACHE_FILENAME, xml, directory)
                        .getOrThrow()
                val snapshot = TopologySnapshot(graph, file.lastModified())
                memo = Memo(file.absolutePath, file.lastModified(), file.length(), snapshot)
                serverGuard.requireStillActive(server.epoch, "topology refresh")
                snapshot
            }
        }

    companion object {
        const val PLUGIN_APP_KEY = "plugins/netbox_topology_views"

        private const val CACHE_KEY = "netbox-topology-views/xml-export"
        private const val CACHE_FILENAME = "topology.xml"
        private const val EXPORT_URL =
            "api/plugins/netbox_topology_views/xml-export/?" +
                "show_cables=True&show_unconnected=True&show_logical_connections=True&" +
                "show_neighbors=True&show_circuit=True&show_power=True&show_wireless=True&" +
                "draw_termination_labels=True&draw_cable_labels=True&node_label_items=devicename&" +
                "node_label_items=devicetype&node_label_items=site&draw_init=True"
    }
}
