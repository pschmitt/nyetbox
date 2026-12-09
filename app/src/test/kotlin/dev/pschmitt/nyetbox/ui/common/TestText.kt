package dev.pschmitt.nyetbox.ui.common

import dev.pschmitt.nyetbox.R
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * A [TextResolver] for plain JVM unit tests: it maps the generated `R.string`/`R.plurals` ids back
 * to their names by reflection and formats the English text straight from `res/values/strings.xml`,
 * so helpers that return [UiText] can still be asserted on their final text without Robolectric.
 */
object TestText : TextResolver {
    private val stringNamesById: Map<Int, String> =
        R.string::class.java.fields.associate { it.getInt(null) to it.name }
    private val pluralNamesById: Map<Int, String> =
        R.plurals::class.java.fields.associate { it.getInt(null) to it.name }

    private val strings = mutableMapOf<String, String>()
    private val plurals = mutableMapOf<String, Map<String, String>>()

    init {
        val file =
            listOf("src/main/res/values/strings.xml", "app/src/main/res/values/strings.xml")
                .map(::File)
                .first { it.exists() }
        val root =
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            when (node.tagName) {
                "string" -> strings[node.getAttribute("name")] = unescape(node.textContent)
                "plurals" -> {
                    val items = node.getElementsByTagName("item")
                    plurals[node.getAttribute("name")] =
                        (0 until items.length).associate {
                            val item = items.item(it) as Element
                            item.getAttribute("quantity") to unescape(item.textContent)
                        }
                }
            }
        }
    }

    override fun string(id: Int, vararg args: Any): String {
        val name = checkNotNull(stringNamesById[id]) { "Unknown string id $id" }
        return String.format(
            Locale.ENGLISH,
            checkNotNull(strings[name]) { "No string $name" },
            *args,
        )
    }

    override fun quantity(id: Int, count: Int, vararg args: Any): String {
        val name = checkNotNull(pluralNamesById[id]) { "Unknown plurals id $id" }
        val items = checkNotNull(plurals[name]) { "No plurals $name" }
        val template = items[if (count == 1) "one" else "other"] ?: items.getValue("other")
        return String.format(Locale.ENGLISH, template, *args)
    }

    private fun unescape(raw: String): String {
        val text =
            raw.trim().let {
                if (it.startsWith("\"") && it.endsWith("\"")) it.drop(1).dropLast(1) else it
            }
        return buildString {
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '\\' && i + 1 < text.length) {
                    when (val next = text[i + 1]) {
                        'n' -> append('\n')
                        't' -> append('\t')
                        'u' -> {
                            append(text.substring(i + 2, i + 6).toInt(16).toChar())
                            i += 4
                        }
                        else -> append(next)
                    }
                    i += 2
                } else {
                    append(c)
                    i++
                }
            }
        }
    }
}

/** Resolves this [UiText] to its English text for assertions. */
fun UiText.text(): String = resolve(TestText)
