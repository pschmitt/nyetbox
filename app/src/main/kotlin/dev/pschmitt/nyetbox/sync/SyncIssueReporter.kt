package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.ui.common.TextResolver
import dev.pschmitt.nyetbox.ui.common.UiText
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Collects non-fatal sync warnings until the complete sync can persist them as one issue. Warnings
 * are kept as [UiText] so context-free repositories can describe them by resource; they are
 * resolved when the sync pass persists them (see [drain]).
 */
@Singleton
class SyncIssueReporter @Inject constructor() {
    private val warnings = linkedSetOf<UiText>()

    /** Reports an already built message (server or platform provided text). */
    fun report(message: String) {
        if (message.isNotBlank()) report(UiText.Raw(message))
    }

    @Synchronized
    fun report(message: UiText) {
        warnings += message
    }

    @Synchronized
    fun drain(resolver: TextResolver): List<String> =
        warnings
            .map { it.resolve(resolver) }
            .filter { it.isNotBlank() }
            .distinct()
            .also {
                warnings.clear()
            }
}
