package dev.pschmitt.nyetbox

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import dev.pschmitt.nyetbox.crash.CrashReportInstaller
import dev.pschmitt.nyetbox.crash.ErrorReporting
import dev.pschmitt.nyetbox.data.backup.BackupScheduler
import dev.pschmitt.nyetbox.data.db.CacheDatabaseManager
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.sync.SyncHistoryRepository
import dev.pschmitt.nyetbox.sync.SyncNotifier
import dev.pschmitt.nyetbox.sync.SyncScheduler
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

@HiltAndroidApp
class NyetboxApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var syncNotifier: SyncNotifier
    @Inject lateinit var syncHistoryRepository: SyncHistoryRepository

    // NBC-486: everything below depends (directly or through the authenticated HTTP client) on
    // SettingsRepository, whose construction opens the Keystore-backed EncryptedSharedPreferences
    // and reads ~60 keys. Injected as Lazy so Hilt's field injection in super.onCreate() does not
    // build it on the main thread; the background startup job below pays that cost instead, in
    // parallel with the main thread's own startup work.
    @Inject lateinit var syncScheduler: Lazy<SyncScheduler>
    @Inject lateinit var backupScheduler: Lazy<BackupScheduler>
    @Inject lateinit var imageLoader: Lazy<ImageLoader>
    @Inject lateinit var errorReporting: Lazy<ErrorReporting>
    @Inject lateinit var settingsRepository: Lazy<SettingsRepository>
    @Inject lateinit var cacheDatabaseManager: Lazy<CacheDatabaseManager>

    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // NBC-491/496: the secret store is Keystore bound, so it is warmed on the IO dispatcher.
    private val warmUpScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        instance = this
        super.onCreate()
        // NBC-491/496: build SettingsRepository (plain preferences, plus the one-time migration on
        // the first launch of an upgraded install) and open the Keystore-backed secret store off
        // the
        // main thread, as early as possible. A main-thread consumer that arrives before the
        // construction finishes blocks on the singleton's lock; steady state needs no Keystore.
        warmUpScope.launch {
            // NBC-496: the repository itself only needs the plain preferences; this is where the
            // Keystore-backed secret store (API tokens, backup passphrase) is opened and decrypted,
            // so the first network request or backup does not pay for it.
            runCatching { settingsRepository.get().warmUp() }
                .onFailure { Timber.w(it, "Settings warm-up failed") }
        }
        // Local crash capture stays first and synchronous: it is cheap and the only reporter that
        // sees a crash during the first moments of the process.
        CrashReportInstaller.install(this)
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        // Channel creation is idempotent/cheap - safe to call unconditionally on every launch
        // rather than tracking whether it's already been done.
        syncNotifier.createChannel()
        // No worker can be running yet in a process that is only starting up, so any history entry
        // still marked as running belongs to a run that died with its process (NBC-455). This must
        // stay synchronous: a worker started right after onCreate (e.g. the very job that spawned
        // this process) would otherwise be marked as interrupted by a late background call. It only
        // touches a small SharedPreferences file and does not depend on SettingsRepository.
        syncHistoryRepository.markInterruptedRuns(System.currentTimeMillis())
        startupScope.launch { startInBackground() }
    }

    /**
     * Sentry initialization and (re)scheduling of the periodic work, off the main thread (NBC-486).
     *
     * Trade-off: Sentry's uncaught-exception handler is now installed a few hundred milliseconds
     * after process start instead of before the first line of `onCreate` completes, so a crash in
     * that window is not sent to Sentry. It is still captured by the local crash reporter installed
     * above, which is unchanged.
     */
    private suspend fun startInBackground() {
        runCatching { errorReporting.get().start() }
            .onFailure { Timber.w(it, "Error reporting failed to start") }
        // Before the startup sync is scheduled, which then sends what was recovered (NBC-511).
        runCatching { cacheDatabaseManager.get().recoverStrandedWrites() }
            .onSuccess { if (it > 0) Timber.i("Recovered %d unsent changes of the first run", it) }
            .onFailure { Timber.w(it, "Couldn't recover unsent changes of the first run") }
        runCatching {
                syncScheduler.get().apply {
                    schedulePeriodic()
                    scheduleStartup()
                }
                backupScheduler.get().schedule()
            }
            .onFailure { Timber.w(it, "Couldn't schedule background work") }
    }

    // Wires AsyncImage/rememberAsyncImagePainter app-wide to the Hilt-provided ImageLoader (the
    // one backed by the authenticated OkHttp client), instead of Coil's unauthenticated default.
    override fun newImageLoader(context: PlatformContext): ImageLoader = imageLoader.get()

    companion object {
        /**
         * The running application, for the few framework-instantiated classes that Hilt can't
         * inject (Glance widget receivers created by `updateAll()`, see
         * [dev.pschmitt.nyetbox.widget.WidgetEntryPoint]).
         */
        lateinit var instance: NyetboxApp
            private set
    }
}
