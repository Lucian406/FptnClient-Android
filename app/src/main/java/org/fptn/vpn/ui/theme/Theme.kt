package org.fptn.vpn.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

fun themeColorScheme(colors: ThemeColors): ColorScheme = darkColorScheme(
    primary = colors.accent,
    onPrimary = colors.onAccent,
    primaryContainer = colors.accent.copy(alpha = 0.25f),
    onPrimaryContainer = colors.textPrimary,
    secondary = colors.accent,
    onSecondary = colors.onAccent,
    tertiary = colors.hint,
    onTertiary = colors.onAccent,
    background = colors.background,
    onBackground = colors.textPrimary,
    surface = colors.background,
    onSurface = colors.textPrimary,
    surfaceVariant = colors.card,
    onSurfaceVariant = colors.textSecondary,
    surfaceContainerLowest = colors.background,
    surfaceContainerLow = colors.background,
    surfaceContainer = colors.background,
    surfaceContainerHigh = colors.background,
    surfaceContainerHighest = colors.background,
    outline = colors.textSecondary,
    outlineVariant = colors.textSecondary.copy(alpha = 0.5f),
    error = colors.hint,
    onError = colors.onAccent,
)

/**
 * App-wide Material 3 theme driven by [ThemeState.currentTheme]. Selecting a theme or editing
 * a custom color updates [ThemeState] snapshot state, so every screen, dialog and Material
 * component recomposes with the new palette immediately.
 */
@Composable
fun FptnTheme(
    content: @Composable () -> Unit,
) {
    val colors = ThemeState.currentTheme.colors
    CompositionLocalProvider(LocalThemeColors provides colors) {
        MaterialTheme(
            colorScheme = themeColorScheme(colors),
            content = content,
        )
    }
}
