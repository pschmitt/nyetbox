package dev.pschmitt.nyetbox.data.api

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.ui.common.UiText
import dev.pschmitt.nyetbox.ui.common.UserFacingError
import java.io.IOException
import javax.inject.Inject
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Raised for a request blocked by offline mode. The English [message] is the technical text for
 * logs; screens resolve [userText] with `displayMessage`.
 */
class OfflineModeException : IOException("Offline mode is enabled"), UserFacingError {
    override val userText: UiText = UiText.of(R.string.error_offline_mode_enabled)
}

/** Stops absolute media/document requests from bypassing the app's cached-only mode. */
class OfflineModeInterceptor
@Inject
constructor(private val settingsRepository: SettingsRepository) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        if (settingsRepository.offlineMode.value) {
            throw OfflineModeException()
        }
        return chain.proceed(chain.request())
    }
}
