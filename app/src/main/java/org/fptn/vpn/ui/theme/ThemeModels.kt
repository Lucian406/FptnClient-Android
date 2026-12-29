package org.fptn.vpn.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * All user-configurable colors of one app theme. Every color role maps to a concrete
 * visual surface in the Compose UI, so editing a theme changes the whole app immediately.
 */
data class ThemeColors(
    val background: Color,
    val card: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    /** Yellow hints, warnings and error messages. */
    val hint: Color,
    /** Accent color: primary buttons, switches, radio buttons, links and selection. */
    val accent: Color,
    /** Text and icons drawn on top of [accent] buttons. */
    val onAccent: Color,
    /** Keyboard / Android TV focus highlight color. */
    val focus: Color,
    val inputBackground: Color,
    val inputText: Color,
    val placeholder: Color,
    val secondaryButton: Color,
)

data class ThemeDefinition(
    val id: String,
    val customName: String? = null,
    val nameRes: Int? = null,
    val colors: ThemeColors,
) {
    val isCustom: Boolean get() = customName != null
}

val LocalThemeColors = staticCompositionLocalOf { DefaultThemeColors }

/** Theme-aware color access for composables: `AppTheme.colors.textPrimary`, etc. */
object AppTheme {
    val colors: ThemeColors
        @Composable
        @ReadOnlyComposable
        get() = LocalThemeColors.current
}
