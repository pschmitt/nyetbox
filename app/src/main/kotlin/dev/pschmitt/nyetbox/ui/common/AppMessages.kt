package dev.pschmitt.nyetbox.ui.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A one-shot message to show as a snackbar on whichever screen is resumed next - used when the
 * screen that produced the message is about to be popped (e.g. "Deleted" after leaving a detail
 * screen). [NetBoxResponsiveScaffold] consumes it once its screen is resumed.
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
fun deleteResultMessage(result: dev.pschmitt.nyetbox.data.repository.DeleteSubmission): String =
    if (result == dev.pschmitt.nyetbox.data.repository.DeleteSubmission.Queued) {
        "Deletion queued - will sync when online"
    } else {
        "Deleted"
    }
