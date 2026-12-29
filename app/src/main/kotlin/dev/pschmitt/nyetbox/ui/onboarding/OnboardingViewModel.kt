package dev.pschmitt.nyetbox.ui.onboarding

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.backup.SettingsBackupManager
import dev.pschmitt.nyetbox.data.backup.SettingsBackupPasswordRequiredException
import dev.pschmitt.nyetbox.data.db.CacheDatabaseManager
import dev.pschmitt.nyetbox.data.repository.NetBoxCredentials
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.repository.isSameServerAddress
import dev.pschmitt.nyetbox.sync.SyncScheduler
import dev.pschmitt.nyetbox.ui.common.displayMessage
import dev.pschmitt.nyetbox.ui.common.withDefaultScheme
import java.net.SocketTimeoutException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed interface OnboardingUiState {
    data object Idle : OnboardingUiState

    data object Validating : OnboardingUiState

    data class Error(val message: String) : OnboardingUiState

    data class PasswordRequired(val uri: Uri) : OnboardingUiState

    data class Success(val restoredBackup: Boolean = false) : OnboardingUiState
}

@HiltViewModel
class OnboardingViewModel
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val api: GenericNetBoxApi,
    private val syncScheduler: SyncScheduler,
    private val backupManager: SettingsBackupManager,
    private val cacheDatabaseManager: CacheDatabaseManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow<OnboardingUiState>(OnboardingUiState.Idle)
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    /**
     * Connects to a NetBox, also while another one is already connected (a scanned setup code). The
     * new credentials are only tried first: until NetBox accepts them, the current connection, its
     * cache and its unsent changes are not touched (NBC-513).
     */
    fun connect(baseUrl: String, token: String) {
        if (baseUrl.isBlank() || token.isBlank()) {
            _uiState.value =
                OnboardingUiState.Error(
                    context.getString(R.string.onboarding_both_the_netbox_url_and)
                )
            return
        }
        val credentials = NetBoxCredentials(withDefaultScheme(baseUrl).trimEnd('/'), token.trim())
        validateThen(credentials) {
            activate(credentials)
            syncScheduler.scheduleStartup()
            _uiState.value = OnboardingUiState.Success()
        }
    }

    private fun validateThen(credentials: NetBoxCredentials, onAccepted: suspend () -> Unit) {
        if (credentials.baseUrl.toHttpUrlOrNull() == null) {
            _uiState.value =
                OnboardingUiState.Error(
                    context.getString(R.string.onboarding_couldn_t_reach_that_netbox)
                )
            return
        }
        _uiState.value = OnboardingUiState.Validating
        viewModelScope.launch {
            // Validate only the lightweight API root here. Walking every app/model during login
            // made setup QR scans look broken on slower devices because one late app discovery
            // could time out the whole onboarding flow. The full directory and object cache are
            // populated by the normal background sync after the credentials are accepted.
            runCatching { api.getApiRoot(ServerPin.candidate(credentials)) }
                .onSuccess { onAccepted() }
                .onFailure { _uiState.value = OnboardingUiState.Error(it.connectionMessage()) }
        }
    }

    /** Makes the profile of this address the active one; an unknown address gets a new profile. */
    private suspend fun activate(credentials: NetBoxCredentials) {
        settingsRepository.awaitTokens()
        val active = settingsRepository.activeServer.value
        val sameAddress =
            settingsRepository.serverProfiles.value.filter {
                isSameServerAddress(it.baseUrl, credentials.baseUrl)
            }
        val known = sameAddress.firstOrNull { it.id == active?.id } ?: sameAddress.firstOrNull()
        val profile =
            if (known == null) {
                settingsRepository.addServer(credentials.baseUrl, credentials.token)
            } else {
                settingsRepository.updateServer(
                    known.id,
                    known.baseUrl,
                    credentials.token,
                    displayName = null,
                ) ?: known
            }
        val leavesServer = active != null && active.id != profile.id
        if (leavesServer) syncScheduler.cancelForServerSwitch()
        // Database and credentials change together, and before anything is cached or queued: this
        // run has to use the same database as every later one (NBC-511).
        cacheDatabaseManager.switchTo(profile) { settingsRepository.switchServer(profile.id) }
        cacheDatabaseManager.recoverStrandedWrites()
        if (leavesServer) syncScheduler.schedulePeriodic()
    }

    fun restoreBackup(uri: Uri, password: String? = null) {
        _uiState.value = OnboardingUiState.Validating
        viewModelScope.launch {
            try {
                val settings = backupManager.read(uri, password).settings
                // The server that will be active, not the first one: see restoreBackupSettings.
                val profile =
                    settings.serverProfiles.firstOrNull { it.id == settings.activeServerId }
                        ?: settings.serverProfiles.firstOrNull()
                        ?: error(context.getString(R.string.onboarding_backup_has_no_connection))
                // Restoring replaces every setting, so only do it once the connection works. Then
                // go straight to the dashboard instead of leaving the user on the login screen
                // with a second manual Submit step.
                validateThen(profile.credentials) {
                    backupManager.restore(uri, password)
                    syncScheduler.scheduleStartup()
                    _uiState.value = OnboardingUiState.Success(restoredBackup = true)
                }
            } catch (_: SettingsBackupPasswordRequiredException) {
                _uiState.value = OnboardingUiState.PasswordRequired(uri)
            } catch (error: Exception) {
                _uiState.value =
                    OnboardingUiState.Error(
                        error.displayMessage(context)?.takeIf { it.isNotBlank() }
                            ?: context.getString(R.string.onboarding_could_not_restore_the_settings)
                    )
            }
        }
    }

    fun consumeRestoredBackup() {
        if (_uiState.value is OnboardingUiState.PasswordRequired) {
            _uiState.value = OnboardingUiState.Idle
        }
    }

    private fun Throwable.connectionMessage(): String =
        when {
            this is SocketTimeoutException ||
                message?.contains("timed out", ignoreCase = true) == true ->
                context.getString(R.string.onboarding_netbox_did_not_respond_in)
            message?.contains("401") == true || message?.contains("403") == true ->
                context.getString(R.string.onboarding_netbox_rejected_this_api_token)
            else ->
                message?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.onboarding_couldn_t_reach_that_netbox)
        }
}
