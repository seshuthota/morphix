package com.morphix.runtime.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.morphix.core.designsystem.DarkMode
import com.morphix.core.designsystem.ThemeProps
import com.morphix.runtime.definition.CornerRadius
import com.morphix.runtime.definition.Density
import com.morphix.runtime.definition.ThemeMode
import com.morphix.runtime.definition.ThemeSpec
import com.morphix.runtime.definition.TypeScale

/** Maps the definition theme onto the design system. Total: a malformed seed is ignored. */
fun ThemeSpec.toThemeProps(): ThemeProps = ThemeProps(
    darkMode = when (mode) {
        ThemeMode.System -> DarkMode.System
        ThemeMode.Light -> DarkMode.Light
        ThemeMode.Dark -> DarkMode.Dark
    },
    dynamicColor = dynamicColor,
    seedColor = seedColor?.let(::parseHexColor),
    cornerRadius = when (cornerRadius) {
        CornerRadius.None -> 0.dp
        CornerRadius.Small -> 4.dp
        CornerRadius.Medium -> 12.dp
        CornerRadius.Large -> 24.dp
    },
    typeScale = when (typeScale) {
        TypeScale.Small -> 0.9f
        TypeScale.Default -> 1f
        TypeScale.Large -> 1.15f
    },
    itemSpacing = when (density) {
        Density.Compact -> 4.dp
        Density.Comfortable -> 8.dp
    },
)

internal fun parseHexColor(value: String): Color? {
    if (!Regex("^#[0-9A-Fa-f]{6}$").matches(value)) return null
    return Color(0xFF000000 or value.substring(1).toLong(16))
}
