package dev.pschmitt.nyetbox.data.backup

import dev.pschmitt.nyetbox.data.repository.ServerProfile
import dev.pschmitt.nyetbox.data.repository.isSameServerAddress

/**
 * The server profiles of a backup, fitted to this phone (NBC-516). A profile's id and cache may
 * already stand for another address here, for example because both phones still have the original
 * first profile. Its cache and unsent changes belong to that address, so the restored profile then
 * gets an id and a cache of its own.
 *
 * A server this phone already has keeps the cache it has here, whatever its id in the backup.
 * [holdsOtherServer] looks into a cache left behind by a profile that no longer exists.
 *
 * A server of this phone that is not in the backup stays in the list if it [hasUnsentChanges]:
 * without its profile they could not be sent any more (NBC-517).
 */
internal suspend fun SettingsBackupSettings.withProfilesForThisPhone(
    local: List<ServerProfile>,
    holdsOtherServer: suspend (ServerProfile) -> Boolean,
    hasUnsentChanges: suspend (ServerProfile) -> Boolean,
): SettingsBackupSettings {
    val profiles = serverProfiles.distinctBy { it.id }
    val backupIds = profiles.map { it.id }.toSet()
    val adopted = mutableSetOf<String>()
    val restored = profiles.associate { profile ->
        val sameServer = local.filter {
            it.id !in adopted && isSameServerAddress(it.baseUrl, profile.baseUrl)
        }
        val own =
            sameServer.firstOrNull { it.id == profile.id }
                ?: sameServer.firstOrNull { it.id !in backupIds }
        profile.id to
            when {
                own != null -> {
                    adopted += own.id
                    profile.copy(
                        id = own.id,
                        cacheDatabaseName = own.cacheDatabaseName,
                        cacheNamespace = own.cacheNamespace,
                    )
                }
                local.any { it.sharesCacheWith(profile) } || holdsOtherServer(profile) ->
                    profile.withNewCache()
                else -> profile
            }
    }
    val kept = local.filter { it.id !in adopted && hasUnsentChanges(it) }
    return copy(
        serverProfiles = restored.values + kept,
        activeServerId = activeServerId?.let { restored[it]?.id },
    )
}

private fun ServerProfile.sharesCacheWith(other: ServerProfile): Boolean =
    id == other.id ||
        cacheDatabaseName == other.cacheDatabaseName ||
        cacheNamespace == other.cacheNamespace
