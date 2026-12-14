package org.fptn.vpn.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val TvFocusYellow = Color(0xFFFFEB3B) // Material Yellow 500 — the D-pad highlight color
private const val TV_FOCUS_FILL_ALPHA = 0.45f // "semi-transparent": fill opacity of the highlight
private val TV_FOCUS_BORDER_WIDTH = 2.dp

/**
 * TV focus indicator for D-pad / keyboard navigation: while the element is focused it gets a
 * semi-transparent yellow fill plus a solid yellow border, so the user can always see what the
 * remote is pointing at. Touch input never reports focus, so phones are unaffected.
 *
 * Why this exists: the app's selectable elements are plain `Modifier.clickable {}` /
 * `Modifier.selectable {}` rows over semi-transparent legacy drawable backgrounds. Compose's
 * default focus ripple is either rendered UNDER those backgrounds (the background modifier
 * comes after `clickable` in the chain) or is simply too faint on the dark purple theme, so on
 * Android TV the focused row was effectively invisible. This modifier draws its highlight with
 * `drawBehind` and must be placed in the modifier chain so that BOTH of these hold:
 *
 * 1. BEFORE `clickable`/`selectable`/`focusable` — Compose dispatches focus events outward
 *    only (`FocusTargetNode.dispatchFocusCallbacks` walks self + ancestors of the focus
 *    target, never its descendants), so a focus observer placed after the focus target never
 *    fires and the highlight would never appear.
 * 2. AFTER `legacyDrawableBackground(...)` — so the yellow layer draws on top of the legacy
 *    background but still behind the text/icons.
 *
 * The standard order is therefore:
 * `Modifier.legacyDrawableBackground(...).tvFocusHighlight().clickable(...)`.
 *
 * Not gated behind a "is TV" check on purpose: hardware-keyboard focus on phones benefits the
 * same way, and [onFocusEvent] never fires for touch input.
 *
 * For elements whose focusability comes from an explicitly shared [InteractionSource] (e.g. the
 * discrete seekbars built on `Modifier.focusable(...)`), use the [tvFocusHighlight] overload
 * that takes an InteractionSource instead: it does not depend on FocusEventNode correlation at
 * all.
 *
 * @param cornerRadius rounding of the highlight; the default matches the legacy
 *   `round_*_20` drawable family (20dp corners).
 * @param circle draw the highlight as a circle instead of a rounded rectangle — used for the
 *   round Connect button on HomeScreen.
 */
fun Modifier.tvFocusHighlight(cornerRadius: Dp = 20.dp, circle: Boolean = false): Modifier = composed {
    var isFocused by remember { mutableStateOf(false) }
    val focusAlpha by animateFloatAsState(
        targetValue = if (isFocused) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "tvFocusHighlightAlpha",
    )
    this
        .onFocusEvent { state -> isFocused = state.hasFocus }
        .drawBehind { drawTvFocusHighlight(focusAlpha, cornerRadius, circle) }
}

/**
 * Interaction-driven variant of [tvFocusHighlight] for elements whose focus state comes from an
 * [InteractionSource] we control: pass the same source to `Modifier.focusable(...)` /
 * `Modifier.clickable(...)` and to this modifier. It draws the identical highlight but does not
 * rely on FocusEventNode correlation at all — the interaction stream is exactly what the
 * default focus ripple listens to, so it always reflects D-pad focus.
 */
fun Modifier.tvFocusHighlight(
    interactionSource: InteractionSource,
    cornerRadius: Dp = 20.dp,
    circle: Boolean = false,
): Modifier = composed {
    var isFocused by remember { mutableStateOf(false) }
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is FocusInteraction.Focus -> isFocused = true
                is FocusInteraction.Unfocus -> isFocused = false
            }
        }
    }
    val focusAlpha by animateFloatAsState(
        targetValue = if (isFocused) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "tvFocusHighlightAlpha",
    )
    this.drawBehind { drawTvFocusHighlight(focusAlpha, cornerRadius, circle) }
}

private fun DrawScope.drawTvFocusHighlight(focusAlpha: Float, cornerRadius: Dp, circle: Boolean) {
    if (focusAlpha > 0f) {
        val fill = TvFocusYellow.copy(alpha = TV_FOCUS_FILL_ALPHA * focusAlpha)
        val border = TvFocusYellow.copy(alpha = focusAlpha)
        if (circle) {
            val radius = minOf(size.width, size.height) / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(color = fill, radius = radius, center = center)
            drawCircle(
                color = border,
                radius = radius - TV_FOCUS_BORDER_WIDTH.toPx() / 2f,
                center = center,
                style = Stroke(width = TV_FOCUS_BORDER_WIDTH.toPx()),
            )
        } else {
            val corner = CornerRadius(cornerRadius.toPx())
            drawRoundRect(
                color = fill,
                topLeft = Offset.Zero,
                size = Size(size.width, size.height),
                cornerRadius = corner,
            )
            drawRoundRect(
                color = border,
                topLeft = Offset.Zero,
                size = Size(size.width, size.height),
                cornerRadius = corner,
                style = Stroke(width = TV_FOCUS_BORDER_WIDTH.toPx()),
            )
        }
    }
}
