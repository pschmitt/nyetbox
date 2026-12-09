package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.data.db.staleOrNull
import dev.pschmitt.nyetbox.sync.SyncNotifier
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

/** Turns the cached changelog refresh into optional, background-only user notifications. */
@Singleton
class ChangeNotificationRepository
@Inject
constructor(
    private val settingsRepository: SettingsRepository,
    private val syncNotifier: SyncNotifier,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {
    /**
     * [server] is the token the changelog page was fetched with (NBC-497). The notification cursor
     * is stored per *active* server and the notification names the active server's changes, so a
     * page fetched for a server that is no longer active is dropped instead of advancing (or
     * reading) another server's cursor. This is a synchronous check immediately before the cursor
     * access; the settings store has no per-server write API, so a switch landing between that
     * check and the write remains a (microsecond) window.
     */
    fun process(rawChanges: List<JsonObject>, server: ActiveServerToken) {
        if (serverGuard.staleOrNull(server.epoch, "change notification processing") != null) return
        val events = rawChanges.mapNotNull { it.toChangeNotificationEvent() }
        val newestId = events.maxOfOrNull { it.id }
        val cursor = settingsRepository.changeNotificationCursor
        // The first refresh is a baseline. Users enabling the option later should only receive
        // notifications for changes that happen after the app has observed the current server.
        val freshEvents = if (cursor == 0) emptyList() else events.filter { it.id > cursor }
        newestId?.let(settingsRepository::recordChangeNotificationCursor)
        if (!settingsRepository.changeNotificationsEnabled.value || freshEvents.isEmpty()) return

        val filters =
            settingsRepository.changeNotificationFilters.value
                .mapNotNull { ChangeNotificationFilter.fromStorage(it) }
                .toSet()
        val matching = matchingChangeNotificationEvents(freshEvents, filters)
        runCatching { syncNotifier.notifyNetBoxChanges(matching) }
            .onFailure { Timber.w(it, "Couldn't post NetBox change notification") }
    }
}
