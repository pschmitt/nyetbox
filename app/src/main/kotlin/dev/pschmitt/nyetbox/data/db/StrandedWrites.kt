package dev.pschmitt.nyetbox.data.db

import dev.pschmitt.nyetbox.data.repository.ServerProfile
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/*
 * Until NBC-511 the first process after a login kept using the database of the unconfigured app,
 * and every later start opened the profile's own one. Changes queued in that first run stayed
 * behind in a file no profile owns. Restoring a backup without the server they were made for, or
 * logging out, leaves such files as well (NBC-517). The functions here find their owner and move
 * them over.
 */

/**
 * The one profile the unsent changes in [source] belong to, or `null` if there are none or their
 * owner is unclear. NetBox puts the object's own address into everything it returns; all addresses
 * found have to point at the same, single profile. Queued creates have no address yet, so with one
 * of those among the changes, everything cached next to them has to agree as well.
 */
internal suspend fun strandedWritesOwner(
    source: CacheDaos,
    profiles: List<ServerProfile>,
): ServerProfile? {
    val writes = source.unsentWrites()
    if (writes.isEmpty()) return null
    val ownAddresses = writes.map { it.addresses() }
    val addresses = buildSet {
        ownAddresses.forEach(::addAll)
        if (ownAddresses.any { it.isEmpty() }) {
            source.deviceDao().getAll().mapNotNullTo(this) { it.url.ifBlank { null } }
            source.netBoxObjectDao().getAll().mapNotNullTo(this) { objectAddress(it.json) }
        }
    }
    if (addresses.isEmpty()) return null
    return profiles.singleOrNull { profile -> addresses.all { isOnServer(it, profile.baseUrl) } }
}

/**
 * Moves the unsent changes from [source] to [target] and returns how many. A row is only removed
 * from [source] once [target] holds it, so an interrupted move is finished by the next one. A
 * change [target] already has for the same object is newer and stays; the old one is kept where it
 * is.
 */
internal suspend fun moveStrandedWrites(source: CacheDaos, target: CacheDaos): Int {
    val from = source.pendingEditDao()
    val to = target.pendingEditDao()
    var moved = 0
    for (row in source.unsentWrites()) {
        val existing = to.get(row.endpointPath, row.id)
        if (existing != null && existing != row) continue
        if (existing == null) {
            // An edit needs no cached copy: the next sync fetches the object. A create exists
            // nowhere else, and a deleted object must not reappear.
            val placeholder =
                if (row.id < 0) source.netBoxObjectDao().getById(row.endpointPath, row.id) else null
            when {
                placeholder != null -> to.putPendingAndCache(row, placeholder)
                row.state == PendingEditEntity.DELETE_QUEUED -> to.putPendingRemoveCache(row)
                else -> to.upsert(row)
            }
            moved++
        }
        from.delete(row.endpointPath, row.id)
    }
    return moved
}

/**
 * Whether anything in this cache is from another address than [baseUrl], or might be: a queued
 * create has no address, so it needs cached objects next to it that agree.
 */
internal suspend fun CacheDaos.holdsOtherServer(baseUrl: String): Boolean {
    val writes = unsentWrites().map { it.addresses() }
    val unclear = writes.any { it.isEmpty() }
    val cached = buildList {
        deviceDao().getAll().mapNotNullTo(this) { it.url.ifBlank { null } }
        if (unclear) netBoxObjectDao().getAll().mapNotNullTo(this) { objectAddress(it.json) }
    }
    return (writes.flatten() + cached).any { !isOnServer(it, baseUrl) } ||
        (unclear && cached.isEmpty())
}

private fun PendingEditEntity.addresses(): List<String> =
    listOfNotNull(baseJson, localJson, serverJson).mapNotNull(::objectAddress)

internal suspend fun CacheDaos.unsentWrites(): List<PendingEditEntity> =
    (pendingEditDao().getQueuedAndRejected() + pendingEditDao().observeConflicts().first())
        .sortedBy { it.createdAt }

private fun objectAddress(json: String): String? =
    runCatching { Json.parseToJsonElement(json) as? JsonObject }
        .getOrNull()
        ?.let { it["url"] as? JsonPrimitive }
        ?.contentOrNull
        ?.takeIf { it.isNotBlank() }

/** Ignores the scheme: behind a proxy, NetBox often reports `http` for an `https` address. */
private fun isOnServer(address: String, baseUrl: String): Boolean {
    val server = withoutScheme(baseUrl).trimEnd('/')
    return server.isNotEmpty() && withoutScheme(address).startsWith("$server/api/")
}

private val DEFAULT_PORT = Regex("^([^/]*):(?:80|443)(?=/|$)")

private fun withoutScheme(url: String): String =
    url.trim().substringAfter("://").lowercase().replace(DEFAULT_PORT, "$1")
