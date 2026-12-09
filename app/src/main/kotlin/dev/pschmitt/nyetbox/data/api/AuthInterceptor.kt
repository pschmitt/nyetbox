package dev.pschmitt.nyetbox.data.api

import dev.pschmitt.nyetbox.data.repository.NetBoxCredentials
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import javax.inject.Inject
import okhttp3.Interceptor
import okhttp3.Response

class AuthInterceptor
internal constructor(
    private val activeCredentials: () -> NetBoxCredentials,
    private val profiles: () -> List<ServerProfile>,
) : Interceptor {
    @Inject
    constructor(
        settingsRepository: SettingsRepository
    ) : this(
        { settingsRepository.credentials.value },
        { settingsRepository.serverProfiles.value },
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = resolveCredentials(request, activeCredentials(), profiles()).token
        val authorized =
            if (token.isBlank()) request
            else {
                // Named NetBox tokens carry a non-secret name and use Bearer auth. Keep the
                // legacy 40-character Token form for older instances and existing connections.
                val scheme =
                    if (token.startsWith("nbp_") || token.startsWith("nbt_")) "Bearer" else "Token"
                request.newBuilder().header("Authorization", "$scheme $token").build()
            }
        return chain.proceed(authorized)
    }
}
