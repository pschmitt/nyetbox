package dev.pschmitt.nyetbox.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import dev.pschmitt.nyetbox.R

/** Body and label text. Scripts Barlow does not cover fall back to the system font. */
val Barlow =
    FontFamily(
        Font(R.font.barlow_regular, FontWeight.Normal),
        Font(R.font.barlow_medium, FontWeight.Medium),
        Font(R.font.barlow_semibold, FontWeight.SemiBold),
        Font(R.font.barlow_bold, FontWeight.Bold),
    )

/** Titles and object names: NetBox names are long, so the headings use the narrower cut. */
val BarlowSemiCondensed =
    FontFamily(
        Font(R.font.barlow_semi_condensed_semibold, FontWeight.SemiBold),
        Font(R.font.barlow_semi_condensed_bold, FontWeight.Bold),
    )

private fun TextStyle.heading() =
    copy(fontFamily = BarlowSemiCondensed, fontWeight = FontWeight.Bold)

private fun TextStyle.text(weight: FontWeight? = fontWeight) =
    copy(fontFamily = Barlow, fontWeight = weight)

val NetBoxTypography =
    Typography().run {
        copy(
            displayLarge = displayLarge.heading(),
            displayMedium = displayMedium.heading(),
            displaySmall = displaySmall.heading(),
            headlineLarge = headlineLarge.heading(),
            headlineMedium = headlineMedium.heading(),
            headlineSmall = headlineSmall.heading(),
            titleLarge = titleLarge.heading(),
            titleMedium = titleMedium.text(FontWeight.SemiBold),
            titleSmall = titleSmall.text(FontWeight.SemiBold),
            bodyLarge = bodyLarge.text(),
            bodyMedium = bodyMedium.text(),
            bodySmall = bodySmall.text(),
            labelLarge = labelLarge.text(FontWeight.SemiBold),
            labelMedium = labelMedium.text(FontWeight.SemiBold),
            labelSmall = labelSmall.text(),
        )
    }
