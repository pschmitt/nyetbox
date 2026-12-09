package dev.pschmitt.nyetbox.data.api

import dev.pschmitt.nyetbox.data.repository.NetBoxCredentials
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import java.io.IOException
import javax.inject.Inject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Retrofit is built once against a placeholder host; this interceptor rewrites every request to the
 * user's currently configured NetBox instance so changing it in Settings doesn't require rebuilding
 * the whole Retrofit/OkHttp stack.
 */
class DynamicBaseUrlInterceptor
internal constructor(
    private val offlineMode: () -> Boolean,
    private val activeCredentials: () -> NetBoxCredentials,
    private val profiles: () -> List<ServerProfile>,
) : Interceptor {
    @Inject
    constructor(
        settingsRepository: SettingsRepository
    ) : this(
        { settingsRepository.offlineMode.value },
        { settingsRepository.credentials.value },
        { settingsRepository.serverProfiles.value },
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        if (offlineMode()) {
            throw IOException("Offline mode is enabled")
        }
        val request = chain.request()
        val configured =
            resolveCredentials(request, activeCredentials(), profiles()).baseUrl.toHttpUrlOrNull()
                ?: if (request.tag(ServerPin::class.java) != null) {
                    throw ServerChangedIOException("The pinned server has no valid URL")
                } else {
                    return chain.proceed(request)
                }

        val rewrittenUrl =
            request.url
                .newBuilder()
                .scheme(configured.scheme)
                .host(configured.host)
                .port(configured.port)
                .encodedPath(configured.encodedPath.trimEnd('/') + request.url.encodedPath)
                .build()
        return chain.proceed(request.newBuilder().url(rewrittenUrl).build())
    }
}
