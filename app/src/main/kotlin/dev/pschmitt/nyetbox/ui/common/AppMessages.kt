package dev.pschmitt.nyetbox.ui.common

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.pschmitt.nyetbox.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull

/**
 * A one-shot message to show as a snackbar on whichever screen is resumed next - used when the
 * screen that produced the message is about to be popped (e.g. "Deleted" after leaving a detail
 * screen). [ShowAppMessages] consumes it once its screen is resumed.
 */
object AppMessages {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun post(message: String) {
        _pending.value = message
    }

    /** Atomically takes the pending message so only one screen shows it. */
    fun take(): String? {
        while (true) {
            val current = _pending.value ?: return null
            if (_pending.compareAndSet(current, null)) return current
        }
    }
}

/**
 * Shows messages posted by a screen that was just popped in [host], but only once this screen is
 * resumed (not while it is still the one animating away).
 */
@Composable
fun ShowAppMessages(host: SnackbarHostState) {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val resumed = lifecycleState == Lifecycle.State.RESUMED
    // Not keyed on the message: taking it would restart the effect and dismiss the snackbar.
    LaunchedEffect(host, resumed) {
        if (resumed)
            AppMessages.pending.filterNotNull().collect {
                AppMessages.take()?.let { host.showSnackbar(it) }
            }
    }
}

/** Snackbar text for a finished (or queued, when offline) delete. */
fun deleteResultMessage(
    context: android.content.Context,
    result: dev.pschmitt.nyetbox.data.repository.DeleteSubmission,
): String =
    if (result == dev.pschmitt.nyetbox.data.repository.DeleteSubmission.Queued) {
        context.getString(dev.pschmitt.nyetbox.R.string.common_deletion_queued_will_sync_when)
    } else {
        context.getString(dev.pschmitt.nyetbox.R.string.common_deleted)
    }
