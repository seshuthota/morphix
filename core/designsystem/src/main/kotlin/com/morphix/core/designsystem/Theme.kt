package com.morphix.core.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeMonochrome
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant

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
    val fontFamily: FontFamily = FontFamily.Default,
    /** How the seed colour becomes a palette. Unused while dynamic colour is on. */
    val paletteStyle: PaletteStyle = PaletteStyle.Tonal,
    /** True black backgrounds while dark. */
    val pureBlack: Boolean = false,
    val cardSurface: CardSurfaceStyle = CardSurfaceStyle.Flat,
)

enum class DarkMode { System, Light, Dark }

/**
 * [Contrast] is the video-app look: grey surfaces, white-on-black (or black-on-white) controls,
 * and the seed colour used as it is for accents only ([ThemeTokens.accent]).
 */
enum class PaletteStyle { Tonal, Vibrant, Expressive, Neutral, Monochrome, Contrast }

/** What sits behind a video card. */
enum class CardSurfaceStyle { Flat, Tonal, Outlined }

/** Tokens that are not part of Material's theme but must agree across surfaces. */
@Immutable
data class ThemeTokens(
    val cornerRadius: Dp = 12.dp,
    val itemSpacing: Dp = 8.dp,
    val isDark: Boolean = false,
    val cardSurface: CardSurfaceStyle = CardSurfaceStyle.Flat,
    /**
     * Progress bars, the seek bar and tab indicators. The scheme's primary, except in the
     * contrast palette, where primary is white or black and this is the seed colour itself.
     */
    val accent: Color = Color.Unspecified,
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
    val contrast = props.paletteStyle == PaletteStyle.Contrast && !props.dynamicColor
    val colors = when {
        contrast -> remember(useDark) { contrastColorScheme(useDark) }

        props.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

        props.seedColor != null -> remember(props.seedColor, useDark, props.paletteStyle) {
            seedColorScheme(props.seedColor, useDark, props.paletteStyle)
        }

        // A palette style without a seed still means something: it restyles the stock purple.
        props.paletteStyle != PaletteStyle.Tonal -> remember(useDark, props.paletteStyle) {
            seedColorScheme(LightColors.primary, useDark, props.paletteStyle)
        }

        useDark -> DarkColors

        else -> LightColors
    }.let { scheme -> if (useDark && props.pureBlack) scheme.onTrueBlack() else scheme }
    val typography = remember(props.typeScale, props.fontFamily) {
        MorphixTypography.scaled(props.typeScale).withFamily(props.fontFamily)
    }
    val shapes = remember(props.cornerRadius) {
        Shapes(
            small = RoundedCornerShape(props.cornerRadius / 2),
            medium = RoundedCornerShape(props.cornerRadius),
            large = RoundedCornerShape(props.cornerRadius * 1.5f),
        )
    }
    CompositionLocalProvider(
        LocalThemeTokens provides ThemeTokens(
            cornerRadius = props.cornerRadius,
            itemSpacing = props.itemSpacing,
            isDark = useDark,
            cardSurface = props.cardSurface,
            accent = if (contrast) props.seedColor ?: DefaultAccent else colors.primary,
        ),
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
 * A Material 3 scheme derived from one seed colour with Material's own HCT tonal palettes
 * (material-color-utilities, tonal-spot variant). Every role comes from the generated scheme, so
 * the on-colours are the ones Material's algorithm tuned for contrast.
 */
fun seedColorScheme(seed: Color, dark: Boolean, style: PaletteStyle = PaletteStyle.Tonal): ColorScheme {
    val hct = Hct.fromInt(seed.toArgb())
    val scheme: DynamicScheme = when (style) {
        PaletteStyle.Tonal -> SchemeTonalSpot(hct, dark, 0.0)

        PaletteStyle.Vibrant -> SchemeVibrant(hct, dark, 0.0)

        PaletteStyle.Expressive -> SchemeExpressive(hct, dark, 0.0)

        PaletteStyle.Neutral -> SchemeNeutral(hct, dark, 0.0)

        PaletteStyle.Monochrome -> SchemeMonochrome(hct, dark, 0.0)

        // With dynamic colour off the contrast palette never comes here; neutral is its nearest kin.
        PaletteStyle.Contrast -> SchemeNeutral(hct, dark, 0.0)
    }
    fun neutral(tone: Int) = Color(scheme.neutralPalette.tone(tone))
    val colors = SchemeColors(
        primary = Color(scheme.primary),
        onPrimary = Color(scheme.onPrimary),
        primaryContainer = Color(scheme.primaryContainer),
        onPrimaryContainer = Color(scheme.onPrimaryContainer),
        inversePrimary = Color(scheme.inversePrimary),
        secondary = Color(scheme.secondary),
        onSecondary = Color(scheme.onSecondary),
        secondaryContainer = Color(scheme.secondaryContainer),
        onSecondaryContainer = Color(scheme.onSecondaryContainer),
        tertiary = Color(scheme.tertiary),
        onTertiary = Color(scheme.onTertiary),
        tertiaryContainer = Color(scheme.tertiaryContainer),
        onTertiaryContainer = Color(scheme.onTertiaryContainer),
        background = Color(scheme.background),
        onBackground = Color(scheme.onBackground),
        surface = Color(scheme.surface),
        onSurface = Color(scheme.onSurface),
        surfaceVariant = Color(scheme.surfaceVariant),
        onSurfaceVariant = Color(scheme.onSurfaceVariant),
        surfaceTint = Color(scheme.surfaceTint),
        inverseSurface = Color(scheme.inverseSurface),
        inverseOnSurface = Color(scheme.inverseOnSurface),
        error = Color(scheme.error),
        onError = Color(scheme.onError),
        errorContainer = Color(scheme.errorContainer),
        onErrorContainer = Color(scheme.onErrorContainer),
        outline = Color(scheme.outline),
        outlineVariant = Color(scheme.outlineVariant),
        scrim = Color(scheme.scrim),
        surfaceBright = neutral(if (dark) 24 else 98),
        surfaceDim = neutral(if (dark) 6 else 87),
        surfaceContainer = neutral(if (dark) 12 else 94),
        surfaceContainerHigh = neutral(if (dark) 17 else 92),
        surfaceContainerHighest = neutral(if (dark) 22 else 90),
        surfaceContainerLow = neutral(if (dark) 10 else 96),
        surfaceContainerLowest = neutral(if (dark) 4 else 100),
    )
    return if (dark) colors.toDarkColorScheme() else colors.toLightColorScheme()
}

/** The accent of the contrast palette when the definition names no seed colour. */
val DefaultAccent = Color(0xFFE8303A)

/**
 * The contrast palette: neutral greys with no tint, and controls in the text colour. Colour comes
 * only from [ThemeTokens.accent] and from the content itself, as in a video app.
 */
fun contrastColorScheme(dark: Boolean): ColorScheme = if (dark) {
    darkColorScheme(
        primary = Color(0xFFF1F1F1),
        onPrimary = Color(0xFF0F0F0F),
        primaryContainer = Color(0xFF3F3F3F),
        onPrimaryContainer = Color(0xFFF1F1F1),
        inversePrimary = Color(0xFF0F0F0F),
        secondary = Color(0xFFAAAAAA),
        onSecondary = Color(0xFF0F0F0F),
        secondaryContainer = Color(0xFF272727),
        onSecondaryContainer = Color(0xFFF1F1F1),
        tertiary = Color(0xFF3EA6FF),
        onTertiary = Color(0xFF0F0F0F),
        tertiaryContainer = Color(0xFF263850),
        onTertiaryContainer = Color(0xFFD6E9FF),
        background = Color(0xFF0F0F0F),
        onBackground = Color(0xFFF1F1F1),
        surface = Color(0xFF0F0F0F),
        onSurface = Color(0xFFF1F1F1),
        surfaceVariant = Color(0xFF272727),
        onSurfaceVariant = Color(0xFFAAAAAA),
        surfaceTint = Color(0xFFF1F1F1),
        inverseSurface = Color(0xFFF1F1F1),
        inverseOnSurface = Color(0xFF0F0F0F),
        outline = Color(0xFF717171),
        outlineVariant = Color(0xFF3F3F3F),
        surfaceBright = Color(0xFF3F3F3F),
        surfaceDim = Color(0xFF0F0F0F),
        surfaceContainerLowest = Color(0xFF0A0A0A),
        surfaceContainerLow = Color(0xFF181818),
        surfaceContainer = Color(0xFF212121),
        surfaceContainerHigh = Color(0xFF272727),
        surfaceContainerHighest = Color(0xFF3F3F3F),
    )
} else {
    lightColorScheme(
        primary = Color(0xFF0F0F0F),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE5E5E5),
        onPrimaryContainer = Color(0xFF0F0F0F),
        inversePrimary = Color(0xFFF1F1F1),
        secondary = Color(0xFF606060),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFF2F2F2),
        onSecondaryContainer = Color(0xFF0F0F0F),
        tertiary = Color(0xFF065FD4),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFDEF1FF),
        onTertiaryContainer = Color(0xFF0B2F5B),
        background = Color(0xFFFFFFFF),
        onBackground = Color(0xFF0F0F0F),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF0F0F0F),
        surfaceVariant = Color(0xFFF2F2F2),
        onSurfaceVariant = Color(0xFF606060),
        surfaceTint = Color(0xFF0F0F0F),
        inverseSurface = Color(0xFF0F0F0F),
        inverseOnSurface = Color(0xFFF1F1F1),
        outline = Color(0xFF909090),
        outlineVariant = Color(0xFFE5E5E5),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFE5E5E5),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF9F9F9),
        surfaceContainer = Color(0xFFF2F2F2),
        surfaceContainerHigh = Color(0xFFEDEDED),
        surfaceContainerHighest = Color(0xFFE5E5E5),
    )
}

/** The two constructors take the same roles; one holder avoids writing the mapping twice. */
private data class SchemeColors(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val inversePrimary: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val onSurfaceVariant: Color,
    val surfaceTint: Color,
    val inverseSurface: Color,
    val inverseOnSurface: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val outline: Color,
    val outlineVariant: Color,
    val scrim: Color,
    val surfaceBright: Color,
    val surfaceDim: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainerLowest: Color,
) {
    fun toLightColorScheme(): ColorScheme = lightColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = inversePrimary,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = surfaceTint,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        outline = outline,
        outlineVariant = outlineVariant,
        scrim = scrim,
        surfaceBright = surfaceBright,
        surfaceDim = surfaceDim,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = surfaceContainerLowest,
    )

    fun toDarkColorScheme(): ColorScheme = darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = inversePrimary,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = surfaceTint,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        outline = outline,
        outlineVariant = outlineVariant,
        scrim = scrim,
        surfaceBright = surfaceBright,
        surfaceDim = surfaceDim,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = surfaceContainerLowest,
    )
}

/** Black backgrounds and near-black containers; every content colour is kept. */
private fun ColorScheme.onTrueBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color(0xFF111111),
    surfaceContainerHigh = Color(0xFF181818),
    surfaceContainerHighest = Color(0xFF202020),
)

private fun Typography.withFamily(family: FontFamily): Typography {
    if (family == FontFamily.Default) return this
    fun TextStyle.f() = copy(fontFamily = family)
    return copy(
        displayLarge = displayLarge.f(), displayMedium = displayMedium.f(), displaySmall = displaySmall.f(),
        headlineLarge = headlineLarge.f(), headlineMedium = headlineMedium.f(), headlineSmall = headlineSmall.f(),
        titleLarge = titleLarge.f(), titleMedium = titleMedium.f(), titleSmall = titleSmall.f(),
        bodyLarge = bodyLarge.f(), bodyMedium = bodyMedium.f(), bodySmall = bodySmall.f(),
        labelLarge = labelLarge.f(), labelMedium = labelMedium.f(), labelSmall = labelSmall.f(),
    )
}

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
