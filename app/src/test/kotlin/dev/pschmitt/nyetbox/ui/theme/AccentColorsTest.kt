package dev.pschmitt.nyetbox.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import dev.pschmitt.nyetbox.data.repository.ThemeAccent
import dev.pschmitt.nyetbox.ui.common.visualColorForEndpointPath
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/** Orange means "offline" and nothing else, so no accent may come close to it. */
class AccentColorsTest {
    /** The distance in CIE Lab: about 2 is just visible, the former orange accent had 17. */
    private fun distance(a: Color, b: Color): Float {
        val (first, second) = listOf(a, b).map { it.convert(ColorSpaces.CieLab) }
        val l = first.red - second.red
        val x = first.green - second.green
        val y = first.blue - second.blue
        return sqrt(l * l + x * x + y * y)
    }

    @Test
    fun `no accent looks like the offline orange, in light and dark`() {
        ThemeAccent.entries.forEach { accent ->
            listOf(false, true).forEach { dark ->
                val scheme = accentColorScheme(accent, dark)
                listOf(scheme.primary, scheme.secondary, scheme.tertiary).forEach { color ->
                    val distance = distance(color, OfflineOrange)
                    assertTrue("$accent, dark=$dark, $color: $distance", distance > 45)
                }
            }
            val typeColor = visualColorForEndpointPath("api/dcim/racks/", override = accent)
            assertTrue("$accent for a type", distance(typeColor, OfflineOrange) > 45)
        }
    }

    @Test
    fun `the check would have caught the former orange accent`() {
        assertTrue(distance(Color(0xFFEF6C00), OfflineOrange) < 45)
    }
}
