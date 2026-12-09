package dev.pschmitt.nyetbox.ui.common

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/**
 * Resolves string and plural resources. The production implementation wraps a [Context]; unit tests
 * plug in a resolver backed by `strings.xml` so pure formatting helpers can still be asserted on
 * their final text.
 */
interface TextResolver {
    fun string(@StringRes id: Int, vararg args: Any): String

    fun quantity(@PluralsRes id: Int, count: Int, vararg args: Any): String
}

/** [TextResolver] backed by a [Context]'s resources. */
class ContextTextResolver(private val context: Context) : TextResolver {
    override fun string(id: Int, vararg args: Any): String = context.getString(id, *args)

    override fun quantity(id: Int, count: Int, vararg args: Any): String =
        context.resources.getQuantityString(id, count, *args)
}

fun Context.textResolver(): TextResolver = ContextTextResolver(this)

/**
 * User-visible text that is not resolved yet, so pure (non-Android) helpers and ViewModels can
 * describe a message by resource id and arguments and leave the resolution to the display site.
 * Arguments may themselves be [UiText]s; they are resolved recursively.
 */
sealed interface UiText {
    data class Resource(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText

    data class Plural(
        @PluralsRes val id: Int,
        val count: Int,
        val args: List<Any> = emptyList(),
    ) : UiText

    /** Text that is data rather than app copy (server-provided names, numbers, already built). */
    data class Raw(val value: String) : UiText

    /** [parts] resolved and joined with the literal [separator]. */
    data class Joined(val parts: List<UiText>, val separator: String) : UiText

    /** [inner] resolved with its first character upper-cased. */
    data class Capitalized(val inner: UiText) : UiText

    fun resolve(resolver: TextResolver): String =
        when (this) {
            is Resource -> resolver.string(id, *args.resolveAll(resolver))
            is Plural -> resolver.quantity(id, count, *args.resolveAll(resolver))
            is Raw -> value
            is Joined -> parts.joinToString(separator) { it.resolve(resolver) }
            is Capitalized -> inner.resolve(resolver).replaceFirstChar { it.uppercase() }
        }

    fun resolve(context: Context): String = resolve(context.textResolver())

    companion object {
        fun of(@StringRes id: Int, vararg args: Any): UiText = Resource(id, args.toList())

        fun raw(value: String): UiText = Raw(value)
    }
}

private fun List<Any>.resolveAll(resolver: TextResolver): Array<Any> =
    map { if (it is UiText) it.resolve(resolver) else it }.toTypedArray()

/** Resolves this text in composition, re-resolving on configuration (locale) changes. */
@Composable
fun UiText.asString(): String {
    LocalConfiguration.current
    return resolve(LocalContext.current)
}

/**
 * Implemented by exceptions raised in context-free code (codecs, interceptors, protocol helpers)
 * whose failure can be shown to the user. The exception keeps its English technical `message` for
 * logs and diagnostics; the display site resolves [userText] with [displayMessage].
 */
interface UserFacingError {
    val userText: UiText
}

/** General-purpose [UserFacingError]: [detail] is the technical (log) message. */
open class UserFacingException(
    override val userText: UiText,
    detail: String,
    cause: Throwable? = null,
) : Exception(detail, cause), UserFacingError {
    constructor(
        @StringRes id: Int,
        detail: String,
        vararg args: Any,
    ) : this(UiText.of(id, *args), detail)
}

/**
 * The text to show for this failure: the resolved [UserFacingError.userText] when it carries one,
 * otherwise the throwable's own (server or platform provided) message.
 */
fun Throwable.displayMessage(resolver: TextResolver): String? =
    (this as? UserFacingError)?.userText?.resolve(resolver) ?: message

/** [displayMessage] as a deferred [UiText], for context-free code that reports failures. */
fun Throwable.displayText(): UiText =
    (this as? UserFacingError)?.userText ?: UiText.Raw(message.toString())

fun Throwable.displayMessage(context: Context): String? = displayMessage(context.textResolver())
