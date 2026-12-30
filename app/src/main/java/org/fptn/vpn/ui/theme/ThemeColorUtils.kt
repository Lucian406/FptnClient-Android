package org.fptn.vpn.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import java.util.Locale

fun Color.contrastRatio(other: Color): Float {
    val a = luminance()
    val b = other.luminance()
    val hi = maxOf(a, b)
    val lo = minOf(a, b)
    return (hi + 0.05f) / (lo + 0.05f)
}

fun Color.toThemeArgbLong(): Long = toArgb().toLong() and 0xFFFFFFFFL

fun colorFromThemeArgbLong(value: Long?): Color? = value?.let { Color(it.toInt()) }

fun Color.toHexString(): String {
    val argb = toArgb()
    return if ((argb ushr 24) and 0xFF == 0xFF) {
        String.format(Locale.US, "#%06X", argb and 0xFFFFFF)
    } else {
        String.format(Locale.US, "#%08X", argb)
    }
}

fun parseHexColor(input: String): Color? {
    var value = input.trim()
    if (value.startsWith("#")) {
        value = value.substring(1)
    }
    if (value.length != 6 && value.length != 8) {
        return null
    }
    if (!value.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
        return null
    }
    val parsed = value.toLong(16)
    return if (value.length == 6) {
        Color((0xFF000000L or parsed).toInt())
    } else {
        Color(parsed.toInt())
    }
}

/** Curated palette offered by the color picker. */
val ThemeColorPalette: List<Color> = listOf(
    "#FFFFFF", "#F5F5F5", "#E0E0E0", "#BDBDBD", "#9E9E9E", "#757575",
    "#424242", "#212121", "#000000", "#1B023B", "#03DAC5", "#BCBC1C",
    "#FFEB3B", "#FFC107", "#FF9800", "#FF5722", "#F44336", "#E91E63",
    "#9C27B0", "#673AB7", "#3F51B5", "#2196F3", "#03A9F4", "#00BCD4",
    "#009688", "#4CAF50", "#8BC34A", "#CDDC39", "#795548", "#607D8B",
    "#FFCDD2", "#F8BBD0", "#E1BEE7", "#D1C4E9", "#C5CAE9", "#BBDEFB",
    "#B3E5FC", "#B2EBF2", "#B2DFDB", "#C8E6C9", "#DCEDC8", "#F0F4C3",
    "#FFF9C4", "#FFECB3", "#FFE0B2", "#FFCCBC", "#D7CCC8", "#CFD8DC",
    "#B71C1C", "#880E4F", "#4A148C", "#311B92", "#1A237E", "#0D47A1",
    "#01579B", "#006064", "#004D40", "#1B5E20", "#33691E", "#827717",
    "#F57F17", "#E65100", "#BF360C", "#3E2723", "#263238",
).map { parseHexColor(it)!! }
