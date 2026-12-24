package dev.pschmitt.nyetbox.ui.onboarding

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.backup.SettingsBackupManager
import dev.pschmitt.nyetbox.data.backup.SettingsBackupPasswordRequiredException
import dev.pschmitt.nyetbox.data.db.CacheDatabaseManager
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.sync.SyncScheduler
import dev.pschmitt.nyetbox.ui.common.displayMessage
import java.net.SocketTimeoutException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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

    fun connect(baseUrl: String, token: String, restoredBackup: Boolean = false) {
        if (baseUrl.isBlank() || token.isBlank()) {
            _uiState.value =
                OnboardingUiState.Error(
                    context.getString(R.string.onboarding_both_the_netbox_url_and)
                )
            return
        }
        _uiState.value = OnboardingUiState.Validating
        // Saved before the validation call so the dynamic base-url/auth interceptors pick it up.
        settingsRepository.save(baseUrl, token)
        viewModelScope.launch {
            // Validate only the lightweight API root here. Walking every app/model during login
            // made setup QR scans look broken on slower devices because one late app discovery
            // could time out the whole onboarding flow. The full directory and object cache are
            // populated by the normal background sync after the credentials are accepted.
            // Deliberately unpinned (NBC-497): validates the credentials that were just saved as
            // active.
            runCatching { api.getApiRoot(server = null) }
                .onSuccess {
                    // Before anything is cached or queued: this run has to use the same database
                    // as every later one (NBC-511).
                    cacheDatabaseManager.switchToActiveServer()
                    syncScheduler.scheduleStartup()
                    _uiState.value = OnboardingUiState.Success(restoredBackup)
                }
                .onFailure {
                    settingsRepository.clear()
                    _uiState.value = OnboardingUiState.Error(it.connectionMessage())
                }
        }
    }

    fun restoreBackup(uri: Uri, password: String? = null) {
        _uiState.value = OnboardingUiState.Validating
        viewModelScope.launch {
            try {
                backupManager.restore(uri, password)
                // The active one, not the first: connect() saves these credentials to the active
                // profile, and another server's would land in its database.
                val profile =
                    settingsRepository.activeServer.value
                        ?: error(context.getString(R.string.onboarding_backup_has_no_connection))
                // A backup already contains validated connection credentials. Reuse the normal
                // lightweight connection check so restore goes straight to the dashboard instead
                // of leaving the user on the login screen with a second manual Submit step.
                connect(profile.baseUrl, profile.token, restoredBackup = true)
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
