package dev.pschmitt.nyetbox.ui.common

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType

/*
 * What is typed into a server form has to arrive exactly as typed: NetBox tokens are case
 * sensitive, so the keyboard must neither correct nor capitalize anything (NBC-511).
 */

internal val ServerUrlKeyboard = verbatimKeyboard(KeyboardType.Uri)

internal val TokenNameKeyboard = verbatimKeyboard(KeyboardType.Ascii)

internal val TokenKeyboard = verbatimKeyboard(KeyboardType.Password)

private fun verbatimKeyboard(type: KeyboardType) =
    KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = type,
    )
