package dev.pschmitt.nyetbox.ui.common

import dev.pschmitt.nyetbox.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A one-shot message to show as a snackbar on whichever screen is resumed next - used when the
 * screen that produced the message is about to be popped (e.g.
 * context.getString(dev.pschmitt.nyetbox.R.string.common_deleted) after leaving a detail screen).
 * [NetBoxResponsiveScaffold] consumes it once its screen is resumed.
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

/** Snackbar text for a finished (or queued, when offline) delete. */
fun deleteResultMessage(
    context: android.content.Context,
    result: dev.pschmitt.nyetbox.data.repository.DeleteSubmission,
): String =
    if (result == dev.pschmitt.nyetbox.data.repository.DeleteSubmission.Queued) {
        context.getString(dev.pschmitt.nyetbox.R.string.common_deletion_queued_will_sync_when)
    } else {
        "Deleted"
    }
