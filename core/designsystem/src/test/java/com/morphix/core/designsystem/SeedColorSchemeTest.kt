package com.morphix.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * Seed colour schemes must stay readable: every text/background role pair Material pairs up must
 * reach WCAG AA (4.5:1). Seeds cover hues, greys and the extremes so a bad tonal mapping shows up.
 */
class SeedColorSchemeTest {

    private val seeds = listOf(
        "#00897B", // teal (Demo 1)
        "#6750A4", // Material default purple
        "#B3261E", // red
        "#FFD600", // yellow, very light
        "#1E88E5", // blue
        "#795548", // brown, low chroma
        "#00E676", // green, high chroma
        "#7F00FF", // violet
        "#FF00FF", // magenta, difficult hue
        "#808080", // neutral grey
        "#000000", // black
        "#FFFFFF", // white
    )

    @Test
    fun `generated schemes meet WCAG AA for text and background pairs`() {
        seeds.forEach { hex ->
            val seed = seedColor(hex)
            listOf(false to "light", true to "dark").forEach { (dark, label) ->
                val scheme = seedColorScheme(seed, dark)
                textPairs(scheme).forEach { (pair, foreground, background) ->
                    val ratio = contrast(foreground, background)
                    assertTrue(ratio >= 4.5, "$hex $label $pair: %.2f".format(ratio))
                }
            }
        }
    }

    @Test
    fun `the scheme is derived from the seed, in both modes`() {
        val teal = seedColorScheme(seedColor("#00897B"), dark = false)
        val purple = seedColorScheme(seedColor("#6750A4"), dark = false)
        assertTrue(teal.primary != purple.primary, "different seeds should give different primaries")
        assertTrue(
            seedColorScheme(seedColor("#00897B"), dark = true).primary != teal.primary,
            "light and dark should differ",
        )
    }

    private fun seedColor(hex: String) = Color(0xFF000000 or hex.substring(1).toLong(16))

    private fun textPairs(scheme: ColorScheme): List<Triple<String, Color, Color>> = listOf(
        Triple("onPrimary/primary", scheme.onPrimary, scheme.primary),
        Triple("onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer),
        Triple("onSecondary/secondary", scheme.onSecondary, scheme.secondary),
        Triple("onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer),
        Triple("onTertiary/tertiary", scheme.onTertiary, scheme.tertiary),
        Triple("onTertiaryContainer/tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer),
        Triple("onBackground/background", scheme.onBackground, scheme.background),
        Triple("onSurface/surface", scheme.onSurface, scheme.surface),
        Triple("onSurfaceVariant/surface", scheme.onSurfaceVariant, scheme.surface),
        Triple("onSurfaceVariant/surfaceVariant", scheme.onSurfaceVariant, scheme.surfaceVariant),
        Triple("onSurface/surfaceContainer", scheme.onSurface, scheme.surfaceContainer),
        Triple("onSurface/surfaceContainerHigh", scheme.onSurface, scheme.surfaceContainerHigh),
        Triple("onSurface/surfaceContainerHighest", scheme.onSurface, scheme.surfaceContainerHighest),
        Triple("onError/error", scheme.onError, scheme.error),
        Triple("onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer),
        Triple("inverseOnSurface/inverseSurface", scheme.inverseOnSurface, scheme.inverseSurface),
    )

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun luminance(color: Color): Double =
        0.2126 * channel(color.red.toDouble()) +
            0.7152 * channel(color.green.toDouble()) +
            0.0722 * channel(color.blue.toDouble())

    private fun channel(value: Double): Double =
        if (value <= 0.03928) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
}
