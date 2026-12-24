package dev.pschmitt.nyetbox.ui.dashboard

import dev.pschmitt.nyetbox.data.repository.CustomFieldDefinition
import dev.pschmitt.nyetbox.ui.theme.isOfflineStatus
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What the home screen says about a change. */
sealed interface ChangeLine

/** A new journal entry: its own name is only a date, so the object and the text stand in for it. */
data class JournalNote(val objectName: String?, val text: String) : ChangeLine

/** The one field of a change that tells most about it, ready to show on the home screen. */
data class ChangeSummary(
    val field: String,
    val before: String?,
    val after: String?,
    /** The device went offline with this change. */
    val toOffline: Boolean = false,
    /** How many more fields the same change touched. */
    val otherFields: Int = 0,
) : ChangeLine

/** Fields people look for first; anything else follows in the order of the diff. */
private val TELLING_FIELDS =
    listOf(
        "status",
        "name",
        "rack",
        "position",
        "site",
        "location",
        "address",
        "primary_ip4",
        "primary_ip6",
        "device",
        "assigned_object_id",
        "role",
        "device_type",
        "serial",
        "asset_tag",
    )

private val BOOKKEEPING_FIELDS = setOf("last_updated", "created")

internal suspend fun summarizeChange(
    change: JsonObject,
    labels: DiffLabels,
    customFieldDefinitions: List<CustomFieldDefinition> = emptyList(),
    resolveJournalObject: suspend (journalEntryId: Int) -> String? = { null },
    resolveDisplay: suspend (endpointPath: String, id: Int) -> String?,
): ChangeLine? {
    journalNote(change, resolveJournalObject)?.let {
        return it
    }
    // A created or deleted object has every field in its diff, which says nothing. NetBox leaves
    // the missing side null or, depending on the version, an empty object.
    val pre = change.snapshot("prechange_data") ?: return null
    val post = change.snapshot("postchange_data") ?: return null
    val rows =
        buildDiffRows(pre, post, labels, customFieldDefinitions).filterNot {
            it.fieldKey in BOOKKEEPING_FIELDS
        }
    val telling =
        rows.minByOrNull { row ->
            TELLING_FIELDS.indexOf(row.fieldKey).takeIf { it >= 0 } ?: TELLING_FIELDS.size
        } ?: return null
    val row = resolveLinkedDiffRows(change, listOf(telling), resolveDisplay).single()
    return ChangeSummary(
        field = row.label.inSentence(),
        before = row.before.presentable(row.fieldKey),
        after = row.after.presentable(row.fieldKey),
        toOffline = row.fieldKey == "status" && isOfflineStatus(row.after),
        otherFields = rows.size - 1,
    )
}

private suspend fun journalNote(
    change: JsonObject,
    resolveObject: suspend (journalEntryId: Int) -> String?,
): JournalNote? {
    if (change.text("changed_object_type") != "extras.journalentry") return null
    if ((change["action"] as? JsonObject)?.text("value") != "create") return null
    val text = change.snapshot("postchange_data")?.text("comments")?.singleLine() ?: return null
    val id = change.text("changed_object_id")?.toIntOrNull()
    return JournalNote(objectName = id?.let { resolveObject(it) }, text = text)
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun String.singleLine(): String? =
    replace(Regex("\\s+"), " ").trim().takeIf(String::isNotEmpty)

private fun JsonObject.snapshot(key: String): JsonObject? =
    (this[key] as? JsonObject)?.takeIf { it.isNotEmpty() }

/** "Asset Tag" -> "asset tag", but "IP Address" keeps its acronym. */
private fun String.inSentence(): String =
    split(' ').joinToString(" ") { word ->
        if (word.length > 1 && word.all { it.isUpperCase() || it.isDigit() }) word
        else word.lowercase()
    }

private fun String?.presentable(fieldKey: String?): String? {
    val text = this?.singleLine() ?: return null
    return when (fieldKey) {
        // Snapshots hold the choice's value, not its label.
        "status" -> text.replace('_', ' ').replaceFirstChar(Char::uppercase)
        "position" -> text.removeSuffix(".0")
        else -> text
    }
}

/** "09:12" today, "Tue" this week, a date before that. Falls back to the raw text. */
internal fun changeTimeLabel(
    iso: String,
    now: Instant = Instant.now(),
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val time =
        runCatching { OffsetDateTime.parse(iso).atZoneSameInstant(zoneId) }.getOrNull()
            ?: return iso
    val today = now.atZone(zoneId).toLocalDate()
    val formatter =
        when {
            time.toLocalDate() == today -> DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
            time.toLocalDate() > today.minusDays(7) -> DateTimeFormatter.ofPattern("EEE")
            else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        }
    return formatter.withLocale(locale).format(time)
}
