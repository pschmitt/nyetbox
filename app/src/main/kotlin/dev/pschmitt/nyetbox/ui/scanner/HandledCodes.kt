package dev.pschmitt.nyetbox.ui.scanner

/**
 * Remembers codes that were dealt with, so that they count once for as long as the camera sees
 * them. Several, because two stickers next to each other are read in turns.
 */
internal class HandledCodes(private val now: () -> Long = System::currentTimeMillis) {
    private val lastSeen = mutableMapOf<String, Long>()

    @Synchronized
    fun add(raw: String) {
        lastSeen[raw] = now()
    }

    /** Whether [raw] was dealt with and has not left the picture since. Call it for every read. */
    @Synchronized
    fun isStillInView(raw: String): Boolean {
        val time = now()
        lastSeen.values.removeAll { time - it >= GONE_AFTER_MS }
        if (raw !in lastSeen) return false
        lastSeen[raw] = time
        return true
    }

    companion object {
        /** Longer than the few frames in which a code held by hand is not readable. */
        const val GONE_AFTER_MS = 2_000L
    }
}
