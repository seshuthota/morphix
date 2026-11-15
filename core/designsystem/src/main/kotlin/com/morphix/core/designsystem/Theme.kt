package com.morphix.core.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Theme options. The Experience Definition's theme maps onto these (runtime/ui); native screens
 * read the resulting [MaterialTheme] and [LocalThemeTokens].
 */
@Immutable
data class ThemeProps(
    val darkMode: DarkMode = DarkMode.System,
    val dynamicColor: Boolean = true,
    /** Used when dynamic colour is off or unavailable. */
    val seedColor: Color? = null,
    val cornerRadius: Dp = 12.dp,
    /** Multiplies every text size. */
    val typeScale: Float = 1f,
    /** Vertical gap between list items. */
    val itemSpacing: Dp = 8.dp,
)

enum class DarkMode { System, Light, Dark }

/** Tokens that are not part of Material's theme but must agree across surfaces. */
@Immutable
data class ThemeTokens(
    val cornerRadius: Dp = 12.dp,
    val itemSpacing: Dp = 8.dp,
    val isDark: Boolean = false,
)

val LocalThemeTokens = staticCompositionLocalOf { ThemeTokens() }

private val LightColors = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFF625B71),
    surface = Color(0xFFFFFBFE),
    background = Color(0xFFFFFBFE),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    surface = Color(0xFF141218),
    background = Color(0xFF141218),
)

val LocalAppDensity = staticCompositionLocalOf { 1f }

@Composable
fun MorphixTheme(
    props: ThemeProps = ThemeProps(),
    content: @Composable () -> Unit,
) {
    val useDark = when (props.darkMode) {
        DarkMode.System -> isSystemInDarkTheme()
        DarkMode.Light -> false
        DarkMode.Dark -> true
    }
    val context = LocalContext.current
    val colors = when {
        props.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        props.seedColor != null -> remember(props.seedColor, useDark) { seedColorScheme(props.seedColor, useDark) }
        useDark -> DarkColors
        else -> LightColors
    }
    val typography = remember(props.typeScale) { MorphixTypography.scaled(props.typeScale) }
    val shapes = remember(props.cornerRadius) {
        Shapes(
            small = RoundedCornerShape(props.cornerRadius / 2),
            medium = RoundedCornerShape(props.cornerRadius),
            large = RoundedCornerShape(props.cornerRadius * 1.5f),
        )
    }
    CompositionLocalProvider(
        LocalThemeTokens provides ThemeTokens(props.cornerRadius, props.itemSpacing, useDark),
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = typography,
            shapes = shapes,
            content = content,
        )
    }
}

/**
 * A Material-like scheme derived from one seed colour by adjusting HSL lightness. Not the full
 * Material You tonal algorithm (that library is not in the build), but legible in both modes.
 */
fun seedColorScheme(seed: Color, dark: Boolean): ColorScheme {
    val (h, s, _) = seed.toHsl()
    fun tone(lightness: Float, saturation: Float = s) = hsl(h, saturation.coerceIn(0f, 1f), lightness)
    return if (dark) {
        darkColorScheme(
            primary = tone(0.72f),
            onPrimary = tone(0.15f),
            primaryContainer = tone(0.28f),
            onPrimaryContainer = tone(0.90f),
            secondary = tone(0.75f, s * 0.4f),
            onSecondary = tone(0.15f, s * 0.4f),
            secondaryContainer = tone(0.25f, s * 0.3f),
            onSecondaryContainer = tone(0.90f, s * 0.3f),
            tertiary = hsl((h + 60f) % 360f, s * 0.6f, 0.72f),
            background = tone(0.07f, s * 0.15f),
            surface = tone(0.07f, s * 0.15f),
            surfaceVariant = tone(0.20f, s * 0.15f),
            surfaceContainer = tone(0.11f, s * 0.15f),
            onSurfaceVariant = tone(0.80f, s * 0.15f),
        )
    } else {
        lightColorScheme(
            primary = tone(0.38f),
            onPrimary = Color.White,
            primaryContainer = tone(0.88f),
            onPrimaryContainer = tone(0.12f),
            secondary = tone(0.40f, s * 0.4f),
            onSecondary = Color.White,
            secondaryContainer = tone(0.88f, s * 0.3f),
            onSecondaryContainer = tone(0.12f, s * 0.3f),
            tertiary = hsl((h + 60f) % 360f, s * 0.6f, 0.38f),
            background = tone(0.98f, s * 0.2f),
            surface = tone(0.98f, s * 0.2f),
            surfaceVariant = tone(0.90f, s * 0.15f),
            surfaceContainer = tone(0.94f, s * 0.15f),
            onSurfaceVariant = tone(0.30f, s * 0.15f),
        )
    }
}

private fun Color.toHsl(): Triple<Float, Float, Float> {
    val max = maxOf(red, green, blue)
    val min = minOf(red, green, blue)
    val l = (max + min) / 2f
    if (max == min) return Triple(0f, 0f, l)
    val d = max - min
    val s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
    val h = when (max) {
        red -> ((green - blue) / d + (if (green < blue) 6f else 0f))
        green -> ((blue - red) / d + 2f)
        else -> ((red - green) / d + 4f)
    } * 60f
    return Triple(h, s, l)
}

private fun hsl(h: Float, s: Float, l: Float): Color = Color.hsl(h.coerceIn(0f, 359.99f), s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))

private fun Typography.scaled(factor: Float): Typography {
    if (factor == 1f) return this
    fun TextStyle.s() = copy(fontSize = fontSize * factor, lineHeight = lineHeight * factor)
    return copy(
        displayLarge = displayLarge.s(), displayMedium = displayMedium.s(), displaySmall = displaySmall.s(),
        headlineLarge = headlineLarge.s(), headlineMedium = headlineMedium.s(), headlineSmall = headlineSmall.s(),
        titleLarge = titleLarge.s(), titleMedium = titleMedium.s(), titleSmall = titleSmall.s(),
        bodyLarge = bodyLarge.s(), bodyMedium = bodyMedium.s(), bodySmall = bodySmall.s(),
        labelLarge = labelLarge.s(), labelMedium = labelMedium.s(), labelSmall = labelSmall.s(),
    )
}
