package dev.pschmitt.nyetbox.data.repository

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import retrofit2.HttpException

/** Pure helpers behind [PendingEditRepository]'s outbox reconciliation (NBC-459/460/461). */
private const val ERROR_EXCERPT_LENGTH = 300

/**
 * Whether an HTTP status is a transient condition worth retrying later (as opposed to a permanent
 * refusal that should mark the queued mutation rejected): server errors, request timeout and rate
 * limiting.
 */
internal fun isRetryableHttpStatus(code: Int): Boolean = code >= 500 || code == 408 || code == 429

/** "HTTP 400: {...}" with a bounded, whitespace-collapsed excerpt of the response body. */
internal fun HttpException.describe(): String {
    val body =
        runCatching { response()?.errorBody()?.string() }
            .getOrNull()
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(ERROR_EXCERPT_LENGTH)
            ?.takeIf { it.isNotBlank() }
    return "HTTP ${code()}: ${body ?: message()}"
}

/** Every negative integer value anywhere in [value] - a reference to a queued create's local id. */
internal fun localIdReferences(value: JsonElement): Set<Int> {
    val found = linkedSetOf<Int>()

    fun visit(element: JsonElement) {
        when (element) {
            is JsonObject -> element.values.forEach(::visit)
            is JsonArray -> element.forEach(::visit)
            is JsonPrimitive ->
                if (!element.isString) element.intOrNull?.takeIf { it < 0 }?.let(found::add)
        }
    }
    visit(value)
    return found
}

/** Rewrites every numeric reference to [from] in [value] to [to] (NBC-459 local-id remapping). */
internal fun remapLocalId(value: JsonElement, from: Int, to: Int): JsonElement =
    when (value) {
        is JsonObject -> JsonObject(value.mapValues { (_, child) -> remapLocalId(child, from, to) })
        is JsonArray -> JsonArray(value.map { remapLocalId(it, from, to) })
        is JsonPrimitive ->
            if (!value.isString && value.intOrNull == from) JsonPrimitive(to) else value
    }

internal fun remapLocalId(value: JsonObject, from: Int, to: Int): JsonObject =
    remapLocalId(value as JsonElement, from, to) as JsonObject

/**
 * Whether [server] already reflects every field of [patch] (NBC-460): a PATCH whose response was
 * lost is detected this way, instead of being mistaken for a conflicting server-side change. An
 * empty patch is never "applied".
 */
internal fun patchApplied(patch: JsonObject, server: JsonObject): Boolean =
    patch.isNotEmpty() && patch.all { (key, wanted) -> valueMatches(wanted, server[key]) }

private fun valueMatches(wanted: JsonElement, actual: JsonElement?): Boolean =
    when {
        wanted is JsonNull -> actual == null || actual is JsonNull
        actual == null || actual is JsonNull -> false
        wanted is JsonObject && actual is JsonObject ->
            wanted.all { (key, child) -> valueMatches(child, actual[key]) }
        wanted is JsonArray && actual is JsonArray ->
            wanted.size == actual.size &&
                wanted.map(::scalarOf).sorted() == actual.map(::scalarOf).sorted()
        else -> scalarOf(wanted) == scalarOf(actual)
    }

/**
 * Reduces a value to a comparable scalar: a nested object is its `id` (relations) or `value`
 * (choices), numbers are normalized so `1`, `1.0` and `"1.00"` agree.
 */
private fun scalarOf(element: JsonElement): String =
    when (element) {
        is JsonObject -> (element["id"] ?: element["value"])?.let(::scalarOf) ?: element.toString()
        is JsonArray -> element.joinToString(",", "[", "]") { scalarOf(it) }
        JsonNull -> "null"
        is JsonPrimitive -> {
            val content = element.contentOrNull.orEmpty()
            content.toDoubleOrNull()?.let { number ->
                if (number == Math.rint(number) && kotlin.math.abs(number) < 1e15) {
                    number.toLong().toString()
                } else number.toString()
            } ?: content
        }
    }

/** Body keys that identify a created object well enough to look it up again (NBC-460). */
private val IDENTITY_KEYS =
    listOf("name", "slug", "model", "serial", "asset_tag", "label", "address", "prefix", "vid")

/** What a create body says about the object's identity, for [findCreateMatch]. */
internal data class CreateIdentity(
    /** Textual identifying fields, sent as list filters and verified client-side. */
    val fields: Map<String, String>,
    /** Integer relation fields (`device`, `site`, ...), sent as `<key>_id` filters. */
    val relations: Map<String, Int>,
)

/** Null when the body carries nothing to identify it by - reconciliation is then impossible. */
internal fun createIdentity(body: JsonObject): CreateIdentity? {
    val fields =
        IDENTITY_KEYS.mapNotNull { key ->
                val primitive = body[key] as? JsonPrimitive
                primitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { key to it }
            }
            .toMap()
    if (fields.isEmpty()) return null
    val relations =
        body.entries
            .filter { (key, value) -> key !in IDENTITY_KEYS && value is JsonPrimitive }
            .mapNotNull { (key, value) ->
                (value as JsonPrimitive).takeIf { !it.isString }?.intOrNull?.let { key to it }
            }
            .toMap()
    return CreateIdentity(fields, relations)
}

/** The list filters to look [identity] up with. */
internal fun CreateIdentity.queryParams(): Map<String, String> = buildMap {
    put("limit", "50")
    putAll(fields)
    relations.forEach { (key, id) -> put("${key}_id", id.toString()) }
}

/**
 * The single candidate matching [identity], or null if none or several do. Candidates are verified
 * client-side because NetBox silently ignores a filter it does not know, which would otherwise
 * return an unrelated unfiltered page.
 */
internal fun findCreateMatch(identity: CreateIdentity, candidates: List<JsonObject>): JsonObject? {
    val matches = candidates.filter { candidate ->
        identity.fields.all { (key, wanted) ->
            (candidate[key] as? JsonPrimitive)?.contentOrNull == wanted
        } &&
            identity.relations.all { (key, wantedId) ->
                when (val actual = candidate[key]) {
                    null,
                    JsonNull -> true
                    is JsonObject -> (actual["id"] as? JsonPrimitive)?.intOrNull == wantedId
                    is JsonPrimitive -> actual.intOrNull == wantedId
                    else -> true
                }
            }
    }
    return matches.singleOrNull()
}
