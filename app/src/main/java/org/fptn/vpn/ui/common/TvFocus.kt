package org.fptn.vpn.ui.common

import android.view.ViewTreeObserver
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.fptn.vpn.ui.theme.LocalThemeColors
import org.fptn.vpn.ui.theme.contrastRatio
private const val TV_FOCUS_FILL_ALPHA = 0.45f // "semi-transparent": fill opacity of the highlight
private val TV_FOCUS_BORDER_WIDTH = 2.dp
private val TV_FOCUS_HALO_WIDTH = 4.dp
private const val TV_FOCUS_MIN_CONTRAST = 2.0f

/**
 * The [FocusRequester] of the highlighted element that most recently gained focus. Snapshotted
 * by [ClearFocusAfterDialog] the moment a dialog opens, so the TV restore can put focus back
 * exactly where the user was, no matter what the dialog did to focus while it was up.
 */
object LastFocusedElement {
    var requester: FocusRequester? = null
    var nativeRestore: (() -> Boolean)? = null
}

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
 * Painting is additionally gated by [FocusHighlightGate]: the highlight appears only while the
 * user is actually navigating with focus-moving keys. A focus change that no navigation caused
 * — most visibly the stale screen focus revealed when a dialog window closes on a phone with a
 * hardware keyboard — therefore stays unpainted. See [FocusHighlightGate] for the full story.
 *
 * The highlight also requires the element's own window to currently hold window focus
 * ([rememberWindowFocused]). A dialog or dropdown popup is its own focused window: whatever
 * kept focus on the screen underneath it — e.g. the item the user just pressed Enter on to
 * open the dialog — stops painting the moment that window takes focus, and would otherwise
 * keep glowing through the dim scrim for as long as the dialog is open. Items inside the
 * dialog/popup see their own focused window and paint normally; when the dialog closes, the
 * screen paints again (on TV that is exactly the wanted restored-focus behavior).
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
fun Modifier.tvFocusHighlight(
    cornerRadius: Dp = 20.dp,
    circle: Boolean = false,
    requester: FocusRequester? = null,
): Modifier = composed {
    var isFocused by remember { mutableStateOf(false) }
    val themeColors = LocalThemeColors.current
    val focusColor = themeColors.focus
    val focusHaloColor = focusContrastHalo(focusColor, themeColors.background, themeColors.card)
    val fallbackRequester = remember { FocusRequester() }
    val actualRequester = requester ?: fallbackRequester
    val windowFocused = rememberWindowFocused()
    val focusAlpha by animateFloatAsState(
        targetValue = if (isFocused && FocusHighlightGate.enabled && windowFocused) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "tvFocusHighlightAlpha",
    )
    this
        .focusRequester(actualRequester)
        .pointerInput(actualRequester) {
            awaitPointerEventScope {
                while (true) {
                    awaitFirstDown(requireUnconsumed = false)
                    LastFocusedElement.requester = actualRequester
                }
            }
        }
        .onFocusEvent { state ->
            isFocused = state.hasFocus
            if (state.hasFocus) {
                LastFocusedElement.requester = actualRequester
                LastFocusedElement.nativeRestore = null
                DialogFocusRestore.onGain(actualRequester)
            } else {
                // No navigation key and no pointer input ran since the last focus change
                // (either one cancels the guard first), so a loss on the armed dialog opener
                // is the post-close steal itself - report it even when the element focus
                // moved TO carries no tvFocusHighlight (onGain never sees those).
                DialogFocusRestore.onLoss(actualRequester)
            }
        }
        .drawBehind { drawTvFocusHighlight(focusAlpha, cornerRadius, circle, focusColor, focusHaloColor) }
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
    val themeColors = LocalThemeColors.current
    val focusColor = themeColors.focus
    val focusHaloColor = focusContrastHalo(focusColor, themeColors.background, themeColors.card)
    val requester = remember { FocusRequester() }
    val windowFocused = rememberWindowFocused()
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is FocusInteraction.Focus -> {
                    isFocused = true
                    LastFocusedElement.requester = requester
                    LastFocusedElement.nativeRestore = null
                    DialogFocusRestore.onGain(requester)
                }
                is FocusInteraction.Unfocus -> {
                    isFocused = false
                    // Same story as the onFocusEvent variant above: an unfocus with no
                    // navigation/pointer in between may be the post-close steal moving focus
                    // off the armed dialog opener.
                    DialogFocusRestore.onLoss(requester)
                }
            }
        }
    }
    val focusAlpha by animateFloatAsState(
        targetValue = if (isFocused && FocusHighlightGate.enabled && windowFocused) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "tvFocusHighlightAlpha",
    )
    this
        .focusRequester(requester)
        .pointerInput(requester) {
            awaitPointerEventScope {
                while (true) {
                    awaitFirstDown(requireUnconsumed = false)
                    LastFocusedElement.requester = requester
                }
            }
        }
        .drawBehind { drawTvFocusHighlight(focusAlpha, cornerRadius, circle, focusColor, focusHaloColor) }
}

/**
 * Reactive `View.hasWindowFocus` for the window this element is composed in, driven by
 * [ViewTreeObserver.OnWindowFocusChangeListener].
 *
 * Compose focus and window focus are independent: a dialog or dropdown popup is a separate
 * window that takes the window focus with it, while the host screen's compose tree keeps its
 * focused node — no unfocus event fires, so [onFocusEvent] alone cannot detect this. Reading
 * window focus here is what makes the highlight disappear under an open dialog/popup and come
 * back on the still-focused item when it closes (the correct restored-focus behavior on TV).
 *
 * One listener per highlight instance: each entry is a single node in the view's
 * ViewTreeObserver list, and per-instance registration keeps the state correct for every
 * window (the main screen window, dialog windows, popup windows) without cross-window caches.
 */
@Composable
private fun rememberWindowFocused(): Boolean {
    val view = LocalView.current
    var windowFocused by remember { mutableStateOf(view.hasWindowFocus()) }
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            windowFocused = focused
        }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose {
            view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
        }
    }
    return windowFocused
}

private fun focusContrastHalo(focus: Color, background: Color, card: Color): Color? {
    val visibleOnBackground = focus.contrastRatio(background) >= TV_FOCUS_MIN_CONTRAST
    val visibleOnCard = focus.contrastRatio(card) >= TV_FOCUS_MIN_CONTRAST
    if (visibleOnBackground && visibleOnCard) return null
    return if (focus.luminance() > 0.5f) Color.Black else Color.White
}

private fun DrawScope.drawTvFocusHighlight(
    focusAlpha: Float,
    cornerRadius: Dp,
    circle: Boolean,
    focusColor: Color,
    haloColor: Color?,
) {
    // Hard gate in the draw phase as well: the highlight disappears the moment the gate flips
    // OFF, with no leftover animation frames from a focus change nobody navigated into.
    if (focusAlpha > 0f && FocusHighlightGate.enabled) {
        val fill = focusColor.copy(alpha = TV_FOCUS_FILL_ALPHA * focusAlpha)
        val border = focusColor.copy(alpha = focusAlpha)
        val halo = haloColor?.copy(alpha = 0.9f * focusAlpha)
        if (circle) {
            val radius = minOf(size.width, size.height) / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            if (halo != null) {
                drawCircle(
                    color = halo,
                    radius = radius - TV_FOCUS_HALO_WIDTH.toPx() / 2f,
                    center = center,
                    style = Stroke(width = TV_FOCUS_HALO_WIDTH.toPx()),
                )
            }
            drawCircle(color = fill, radius = radius, center = center)
            drawCircle(
                color = border,
                radius = radius - TV_FOCUS_BORDER_WIDTH.toPx() / 2f,
                center = center,
                style = Stroke(width = TV_FOCUS_BORDER_WIDTH.toPx()),
            )
        } else {
            val corner = CornerRadius(cornerRadius.toPx())
            if (halo != null) {
                drawRoundRect(
                    color = halo,
                    topLeft = Offset.Zero,
                    size = Size(size.width, size.height),
                    cornerRadius = corner,
                    style = Stroke(width = TV_FOCUS_HALO_WIDTH.toPx()),
                )
            }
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
