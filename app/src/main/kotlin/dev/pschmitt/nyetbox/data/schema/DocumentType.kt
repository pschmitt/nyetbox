package dev.pschmitt.nyetbox.data.schema

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.ui.common.UiText

internal data class DocumentTypePresentation(
    val key: String,
    val label: UiText,
)

internal fun documentTypePresentation(raw: String?): DocumentTypePresentation? {
    val value = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val words = readableDocumentTypeWords(value)
    if (words.isEmpty()) return null

    val key = words.joinToString("").lowercase()
    val label =
        DOCUMENT_TYPE_LABELS[key]?.let { UiText.Resource(it) }
            ?: UiText.Raw(
                words
                    .mapIndexed { index, word ->
                        if (index == 0) word.replaceFirstChar { it.uppercase() } else word
                    }
                    .joinToString(" ")
            )
    return DocumentTypePresentation(key = key, label = label)
}

private fun readableDocumentTypeWords(value: String): List<String> =
    value
        .replace(CAMEL_CASE_BOUNDARY, " ")
        .replace(Regex("[_-]+"), " ")
        .split(Regex("\\s+"))
        .map(String::trim)
        .filter(String::isNotEmpty)
        .map(String::lowercase)

private val CAMEL_CASE_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])")

private val DOCUMENT_TYPE_LABELS =
    mapOf(
        "manual" to R.string.document_type_manual,
        "purchaseorder" to R.string.document_type_purchase_order,
        "floorplan" to R.string.document_type_floor_plan,
        "other" to R.string.document_type_other,
    )
