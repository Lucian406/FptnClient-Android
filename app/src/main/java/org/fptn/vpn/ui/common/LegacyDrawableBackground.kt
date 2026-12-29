package org.fptn.vpn.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.fptn.vpn.R
import org.fptn.vpn.ui.theme.LocalThemeColors

/**
 * Paints a legacy drawable resource (shape, gradient, layer-list, vector, or raster) as the
 * full-bounds background of a composable. Theme-colored legacy shapes are drawn directly from
 * the active [org.fptn.vpn.ui.theme.ThemeColors] so background/card/button/input colors change
 * live with the selected theme; every other drawable is rendered as before.
 */
fun Modifier.legacyDrawableBackground(@DrawableRes id: Int): Modifier = composed {
    val context = LocalContext.current
    val colors = LocalThemeColors.current
    val themed = id == R.drawable.application_background ||
        id == R.drawable.round_settings_back_white10_20 ||
        id == R.drawable.round_back_white10_20 ||
        id == R.drawable.round_back_secondary_100 ||
        id == R.drawable.round_back_secondary_cancel_100
    if (themed) {
        this.drawWithCache {
            onDrawBehind {
                when (id) {
                    R.drawable.application_background ->
                        drawRect(color = colors.background, topLeft = Offset.Zero, size = size)
                    R.drawable.round_settings_back_white10_20 ->
                        drawRoundRect(
                            color = colors.card,
                            topLeft = Offset.Zero,
                            size = size,
                            cornerRadius = CornerRadius(20.dp.toPx()),
                        )
                    R.drawable.round_back_white10_20 ->
                        drawRoundRect(
                            color = colors.inputBackground,
                            topLeft = Offset.Zero,
                            size = size,
                            cornerRadius = CornerRadius(20.dp.toPx()),
                        )
                    R.drawable.round_back_secondary_100 ->
                        drawRoundRect(
                            color = colors.accent,
                            topLeft = Offset.Zero,
                            size = size,
                            cornerRadius = CornerRadius(100.dp.toPx()),
                        )
                    R.drawable.round_back_secondary_cancel_100 ->
                        drawRoundRect(
                            color = colors.secondaryButton,
                            topLeft = Offset.Zero,
                            size = size,
                            cornerRadius = CornerRadius(100.dp.toPx()),
                        )
                }
            }
        }
    } else {
        val drawable = remember(id) { ContextCompat.getDrawable(context, id) }
        if (drawable == null) {
            this
        } else {
            this.drawWithCache {
                val width = size.width.toInt().coerceAtLeast(1)
                val height = size.height.toInt().coerceAtLeast(1)
                drawable.setBounds(0, 0, width, height)
                onDrawBehind {
                    drawIntoCanvas { canvas ->
                        drawable.draw(canvas.nativeCanvas)
                    }
                }
            }
        }
    }
}
