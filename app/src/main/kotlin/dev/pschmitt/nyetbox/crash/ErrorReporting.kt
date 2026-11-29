package dev.pschmitt.nyetbox.crash

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.BuildConfig
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.android.core.SentryAndroid
import io.sentry.transport.ITransportGate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Controls crash reporting independently of the local crash report. */
@Singleton
class ErrorReporting
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
) {
    private val prefs = context.getSharedPreferences("error-reporting", Context.MODE_PRIVATE)
    private val enabledState = MutableStateFlow(prefs.getBoolean("enabled", true))
    val enabled = enabledState.asStateFlow()
    private var running = false

    @Synchronized
    fun start() {
        if (!enabledState.value || running) return
        SentryAndroid.init(context) { options ->
            options.dsn =
                "https://c84f8be89b3fcd90485f5ec97db578e3@o4510765664501760.ingest.de.sentry.io/4512515409772624"
            options.environment = if (BuildConfig.DEBUG) "debug" else "production"
            options.isSendDefaultPii = false
            options.isEnableNdk = false
            options.isAttachScreenshot = false
            options.isAttachViewHierarchy = false
            options.isEnableAutoSessionTracking = false
            options.isEnableUserInteractionBreadcrumbs = false
            options.isEnableActivityLifecycleBreadcrumbs = false
            options.isEnableAppComponentBreadcrumbs = false
            options.isEnableSystemEventBreadcrumbs = false
            options.isEnableNetworkEventBreadcrumbs = false
            options.isEnableAppLifecycleBreadcrumbs = false
            options.maxBreadcrumbs = 0
            options.tracesSampleRate = null
            options.shutdownTimeoutMillis = 0
            val networkGate = options.transportGate
            options.setTransportGate(
                ITransportGate {
                    enabledState.value && !settings.offlineMode.value && networkGate.isConnected
                }
            )
            options.setBeforeSend { event, _ ->
                if (enabledState.value && !settings.offlineMode.value) scrubErrorEvent(event)
                else null
            }
            options.setBeforeBreadcrumb { _, _ -> null }
        }
        running = true
    }

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        prefs.edit { putBoolean("enabled", enabled) }
        enabledState.value = enabled
        if (enabled) start()
        else if (running) {
            Sentry.close()
            running = false
        }
    }
}

/** Keep exception types and stack frames; discard free text that may contain NetBox data. */
internal fun scrubErrorEvent(event: SentryEvent): SentryEvent {
    event.user = null
    event.request = null
    event.serverName = null
    event.breadcrumbs = null
    event.message = null
    event.setExtras(emptyMap())
    event.exceptions?.forEach { exception ->
        exception.value = null
        exception.stacktrace?.frames?.forEach { frame ->
            frame.vars = null
        }
    }
    event.threads?.forEach { thread ->
        thread.name = null
        thread.stacktrace?.frames?.forEach { frame -> frame.vars = null }
    }
    return event
}
