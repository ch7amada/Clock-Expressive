package org.fossify.clock.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.fossify.clock.helpers.ClockPalette
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockColorSchemesTest {
    @Test
    fun `text is readable on every container of every curated palette`() {
        val failures = ClockPalette.entries.flatMap { palette ->
            listOf(false, true).flatMap { dark ->
                textPairs(curatedColorScheme(palette, dark)).mapNotNull { (name, text, container) ->
                    contrast(text, container).takeIf { it < MIN_TEXT_CONTRAST }
                        ?.let { "$palette dark=$dark $name %.2f".format(it) }
                }
            }
        }

        assertEquals(emptyList<String>(), failures)
    }

    /** Text colour and background of every pair the screens draw. */
    private fun textPairs(colors: ColorScheme): List<Triple<String, Color, Color>> = with(colors) {
        val surfaces = listOf(
            "surface" to surface,
            "surfaceContainerLow" to surfaceContainerLow,
            "surfaceContainer" to surfaceContainer,
            "surfaceContainerHigh" to surfaceContainerHigh,
            "surfaceContainerHighest" to surfaceContainerHighest,
        )
        val onSurfaces = surfaces.flatMap { (name, container) ->
            listOf(
                Triple("onSurface on $name", onSurface, container),
                Triple("onSurfaceVariant on $name", onSurfaceVariant, container),
            )
        }
        onSurfaces + listOf(
            Triple("primary on surface", primary, surface), // seconds, active lap column
            Triple("primary on surfaceContainer", primary, surfaceContainer), // fastest lap
            Triple("onPrimary on primary", onPrimary, primary),
            Triple("onTertiary on tertiary", onTertiary, tertiary),
            Triple("onPrimaryContainer on primaryContainer", onPrimaryContainer, primaryContainer),
            Triple("onSecondaryContainer on secondaryContainer", onSecondaryContainer, secondaryContainer),
            Triple("onTertiaryContainer on tertiaryContainer", onTertiaryContainer, tertiaryContainer),
        )
    }

    private fun contrast(a: Color, b: Color): Float {
        val (darker, lighter) = listOf(a.luminance(), b.luminance()).sorted()
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private companion object {
        const val MIN_TEXT_CONTRAST = 4.5f
    }
}
