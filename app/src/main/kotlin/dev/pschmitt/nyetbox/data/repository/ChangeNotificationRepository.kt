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
internal constructor(
    private val settings: ChangeNotificationSettings,
    private val notifier: ChangeNotificationSink,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {
    @Inject
    constructor(
        settingsRepository: SettingsRepository,
        syncNotifier: SyncNotifier,
        serverGuard: ActiveServerGuard = NoActiveServerGuard,
    ) : this(
        object : ChangeNotificationSettings {
            override val cursor: Int
                get() = settingsRepository.changeNotificationCursor

            override fun recordCursor(id: Int) =
                settingsRepository.recordChangeNotificationCursor(id)

            override val enabled: Boolean
                get() = settingsRepository.changeNotificationsEnabled.value

            override val filters: Set<String>
                get() = settingsRepository.changeNotificationFilters.value
        },
        ChangeNotificationSink(syncNotifier::notifyNetBoxChanges),
        serverGuard,
    )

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
        val cursor = settings.cursor
        // The first refresh is a baseline. Users enabling the option later should only receive
        // notifications for changes that happen after the app has observed the current server.
        val freshEvents = if (cursor == 0) emptyList() else events.filter { it.id > cursor }
        newestId?.let(settings::recordCursor)
        if (!settings.enabled || freshEvents.isEmpty()) return

        val filters =
            settings.filters.mapNotNull { ChangeNotificationFilter.fromStorage(it) }.toSet()
        val matching = matchingChangeNotificationEvents(freshEvents, filters)
        runCatching { notifier.notify(matching) }
            .onFailure { Timber.w(it, "Couldn't post NetBox change notification") }
    }
}

/** The slice of [SettingsRepository] change-notification processing uses (a test seam). */
internal interface ChangeNotificationSettings {
    val cursor: Int

    fun recordCursor(id: Int)

    val enabled: Boolean

    val filters: Set<String>
}

/** Where matching change events are posted ([SyncNotifier] in the app; a test seam). */
internal fun interface ChangeNotificationSink {
    fun notify(events: List<ChangeNotificationEvent>)
}
