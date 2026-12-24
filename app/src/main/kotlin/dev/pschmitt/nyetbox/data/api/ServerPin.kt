package dev.pschmitt.nyetbox.data.api

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.NetBoxCredentials
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import dev.pschmitt.nyetbox.ui.common.UiText
import dev.pschmitt.nyetbox.ui.common.UserFacingError
import java.io.IOException
import okhttp3.Request

/**
 * Identifies the saved server a request was issued for (NBC-493). Passed to the API methods as a
 * Retrofit `@Tag` and read back from the OkHttp request, so [DynamicBaseUrlInterceptor] and
 * [AuthInterceptor] send the request to exactly that server instead of whichever one is active when
 * the request is finally sent.
 */
data class ServerPin(val serverId: String) {
    /** Set for a connection that is only being tried: used as they are, no profile needed. */
    internal var candidate: NetBoxCredentials? = null
        private set

    companion object {
        /** Tries [credentials] without saving them and without touching the active server. */
        fun candidate(credentials: NetBoxCredentials) =
            ServerPin("candidate").apply { candidate = credentials }
    }
}

/**
 * Thrown for a pinned request whose server no longer exists or has no usable URL. It is an
 * [IOException] so it travels through OkHttp, but callers must treat it like
 * [dev.pschmitt.nyetbox.data.db.ActiveServerChangedException] (drop; never queue it offline).
 */
class ServerChangedIOException(message: String) : IOException(message), UserFacingError {
    override val userText: UiText = UiText.of(R.string.error_active_server_changed)
}

/**
 * The credentials [request] must be sent with: those of the pinned server's profile for a tagged
 * request, the ones being tried for a [ServerPin.candidate], or [active] for an untagged request.
 */
internal fun resolveCredentials(
    request: Request,
    active: NetBoxCredentials,
    profiles: List<ServerProfile>,
): NetBoxCredentials {
    val pin = request.tag(ServerPin::class.java) ?: return active
    pin.candidate?.let {
        return it
    }
    val profile =
        profiles.firstOrNull { it.id == pin.serverId }
            ?: throw ServerChangedIOException("The server this request was issued for was removed")
    if (profile.baseUrl.isBlank()) {
        throw ServerChangedIOException("The server this request was issued for has no URL")
    }
    return profile.credentials
}
