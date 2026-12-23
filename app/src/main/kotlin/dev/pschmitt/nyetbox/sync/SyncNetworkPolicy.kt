package dev.pschmitt.nyetbox.sync

import androidx.work.NetworkType

/**
 * Maps "Use mobile data" to WorkManager's network constraints. Nothing ever syncs while roaming.
 */
object SyncNetworkPolicy {
    fun requiredNetworkType(useMobileData: Boolean): NetworkType =
        if (useMobileData) NetworkType.NOT_ROAMING else NetworkType.UNMETERED

    /**
     * Whether the network that is there right now may be used. Work queued before "Use mobile data"
     * was turned off, or before an upgrade, still carries its old constraint.
     */
    fun mayUseNetwork(useMobileData: Boolean, isUnmetered: Boolean): Boolean =
        useMobileData || isUnmetered
}
