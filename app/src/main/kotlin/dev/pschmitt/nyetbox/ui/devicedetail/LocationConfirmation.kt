package dev.pschmitt.nyetbox.ui.devicedetail

import dev.pschmitt.nyetbox.data.db.DeviceEntity
import dev.pschmitt.nyetbox.ui.generic.JournalEntryUi
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/**
 * Starts every journal entry written by "It is here". Not translated: it is how the app finds the
 * entry again, whatever language the phone that wrote it was set to.
 */
internal const val LOCATION_CONFIRMED_PREFIX = "Location confirmed"

/** When somebody last confirmed the place. [created] is null while the entry is not sent yet. */
internal data class LocationConfirmation(val created: String?)

/** The journal text for "It is here": says where, because the device may move later. */
internal fun locationConfirmedComment(device: DeviceEntity): String {
    val place =
        listOfNotNull(
                device.siteName?.takeIf(String::isNotBlank),
                device.rackName?.takeIf(String::isNotBlank)?.let(::rackInSentence),
                device.position?.let { "unit ${formatRackUnit(it)}" },
            )
            .joinToString(", ")
    return if (place.isEmpty()) LOCATION_CONFIRMED_PREFIX else "$LOCATION_CONFIRMED_PREFIX: $place"
}

/** Many racks are already called "Rack B04". */
internal fun rackInSentence(name: String): String =
    if (name.startsWith("rack", ignoreCase = true)) name else "rack $name"

/** NetBox stores positions as decimals; only half units need to show one. */
internal fun formatRackUnit(position: Double): String =
    if (position % 1.0 == 0.0) position.toInt().toString() else position.toString()

/** An entry that still waits in the outbox has no date yet and is always the newest one. */
internal fun lastLocationConfirmation(entries: List<JournalEntryUi>): LocationConfirmation? {
    val confirmations = entries.filter { it.comments.startsWith(LOCATION_CONFIRMED_PREFIX) }
    if (confirmations.any { it.created.isBlank() }) return LocationConfirmation(created = null)
    return confirmations.maxByOrNull { it.created }?.let { LocationConfirmation(it.created) }
}

internal sealed interface ConfirmationAge {
    data object JustNow : ConfirmationAge

    data class Past(val count: Long, val unit: ChronoUnit) : ConfirmationAge

    /** Unreadable, or in the future because a clock is wrong: only the date itself helps. */
    data object Unknown : ConfirmationAge
}

internal fun confirmationAge(created: String, nowMillis: Long): ConfirmationAge {
    val time =
        runCatching { OffsetDateTime.parse(created).toInstant() }.getOrNull()
            ?: return ConfirmationAge.Unknown
    val age = Duration.between(time, Instant.ofEpochMilli(nowMillis))
    val days = age.toDays()
    return when {
        age.toMinutes() < -1 -> ConfirmationAge.Unknown
        age.toMinutes() < 1 -> ConfirmationAge.JustNow
        age.toHours() < 1 -> ConfirmationAge.Past(age.toMinutes(), ChronoUnit.MINUTES)
        days < 1 -> ConfirmationAge.Past(age.toHours(), ChronoUnit.HOURS)
        days < 14 -> ConfirmationAge.Past(days, ChronoUnit.DAYS)
        days < 60 -> ConfirmationAge.Past(days / 7, ChronoUnit.WEEKS)
        days < 730 -> ConfirmationAge.Past(days / 30, ChronoUnit.MONTHS)
        else -> ConfirmationAge.Past(days / 365, ChronoUnit.YEARS)
    }
}
