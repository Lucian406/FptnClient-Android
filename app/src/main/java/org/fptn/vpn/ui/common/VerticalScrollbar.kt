package org.fptn.vpn.ui.common

import android.content.res.Configuration
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.fptn.vpn.ui.theme.LocalThemeColors
import org.fptn.vpn.utils.isTv

/**
 * A thin vertical scrollbar drawn on the side of a scrollable container. The bar itself is
 * not focusable; callers that want remote/keyboard scroll mode wrap it in a focusable hit
 * target (see [ScrollableDialogContent] and the list editors). Touch users can drag the
 * thumb directly.
 *
 * The bar is thicker on Android TV so it remains readable from across the room.
 */
@Composable
fun VerticalScrollbar(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    thumbColor: Color? = null,
    trackColor: Color? = null,
) {
    val colors = LocalThemeColors.current
    val effectiveThumbColor = thumbColor ?: colors.accent
    val effectiveTrackColor = trackColor ?: colors.textPrimary.copy(alpha = 0.14f)
    val context = LocalContext.current
    val isTv = remember { context.isTv() }
    val barWidth = if (isTv) 8.dp else 5.dp
    val minThumbHeight = if (isTv) 48.dp else 32.dp
    var trackHeight by remember { mutableStateOf(0) }

    val maxValue = scrollState.maxValue
    val viewportSize = scrollState.viewportSize
    val scrollable = maxValue > 0 && viewportSize > 0 && trackHeight > 0

    Box(
        modifier = modifier
            .width(barWidth)
            .fillMaxHeight()
            .onSizeChanged { trackHeight = it.height }
            .pointerInput(scrollState, maxValue, viewportSize, trackHeight) {
                if (!scrollable) return@pointerInput
                detectVerticalDragGestures { change, dragAmount ->
                    change.consume()
                    val thumbHeight = thumbHeightPx(
                        trackHeight = trackHeight.toFloat(),
                        viewportSize = viewportSize.toFloat(),
                        maxValue = maxValue.toFloat(),
                        minThumbHeight = minThumbHeight.value * density,
                    )
                    val scrollableTrack = (trackHeight - thumbHeight).coerceAtLeast(1f)
                    scrollState.dispatchRawDelta(dragAmount * maxValue / scrollableTrack)
                }
            }
            .drawBehind {
                if (!scrollable) return@drawBehind
                val trackHeightPx = size.height
                val thumbHeight = thumbHeightPx(
                    trackHeight = trackHeightPx,
                    viewportSize = viewportSize.toFloat(),
                    maxValue = maxValue.toFloat(),
                    minThumbHeight = minThumbHeight.toPx(),
                )
                val scrollableTrack = (trackHeightPx - thumbHeight).coerceAtLeast(0f)
                val thumbTop = if (maxValue > 0) {
                    (scrollState.value.toFloat() / maxValue.toFloat()) * scrollableTrack
                } else {
                    0f
                }
                val radius = CornerRadius(size.width / 2f)
                drawRoundRect(
                    color = effectiveTrackColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, trackHeightPx),
                    cornerRadius = radius,
                )
                drawRoundRect(
                    color = effectiveThumbColor,
                    topLeft = Offset(0f, thumbTop),
                    size = Size(size.width, thumbHeight),
                    cornerRadius = radius,
                )
            }
    )
}

private fun thumbHeightPx(
    trackHeight: Float,
    viewportSize: Float,
    maxValue: Float,
    minThumbHeight: Float,
): Float {
    val contentHeight = viewportSize + maxValue
    if (contentHeight <= 0f) return trackHeight
    return (trackHeight * viewportSize / contentHeight)
        .coerceAtLeast(minThumbHeight)
        .coerceAtMost(trackHeight)
}

/**
 * Dialog content with a vertical scrollbar on its right edge. The content is capped at
 * [maxHeight] so it scrolls on small screens and Android TV instead of being clipped by the
 * dialog window; the scrollbar is hidden while everything fits.
 *
 * On Android TV / hardware keyboard the scrollbar is a real focus target, matching the
 * text field's own scrollbar: Up/Down scroll the dialog content, Left moves focus to
 * [scrollbarLeftFocusRequester] when supplied, and touch users keep dragging the thumb.
 */
@Composable
fun ScrollableDialogContent(
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    scrollbarFocusRequester: FocusRequester? = null,
    scrollbarLeftFocusRequester: FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    val context = LocalContext.current
    val isTv = remember { context.isTv() }
    val configuration = LocalConfiguration.current
    val hasHardwareKeyboard = configuration.keyboard != Configuration.KEYBOARD_NOKEYS
    val scrollControlEnabled = isTv || hasHardwareKeyboard
    val internalFocusRequester = remember { FocusRequester() }
    val actualFocusRequester = scrollbarFocusRequester ?: internalFocusRequester
    val scrollable = scrollState.maxValue > 0 && scrollState.viewportSize > 0
    val scrollbarKeyModifier = Modifier.onPreviewKeyEvent { event ->
        if (!scrollControlEnabled || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val step = (scrollState.viewportSize / 3).coerceAtLeast(1)
        when (event.key) {
            Key.DirectionUp -> {
                scrollState.dispatchRawDelta(-step.toFloat())
                true
            }
            Key.DirectionDown -> {
                scrollState.dispatchRawDelta(step.toFloat())
                true
            }
            Key.DirectionLeft -> {
                if (scrollbarLeftFocusRequester != null) {
                    runCatching { scrollbarLeftFocusRequester.requestFocus() }
                    true
                } else {
                    false
                }
            }
            Key.DirectionRight -> true
            else -> false
        }
    }
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .verticalScroll(scrollState)
                .padding(end = 16.dp),
            content = content,
        )
        Box(modifier = Modifier.matchParentSize()) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(vertical = 8.dp)
                    .width(if (isTv) 14.dp else 10.dp)
                    .tvFocusHighlight(
                        cornerRadius = 4.dp,
                        requester = actualFocusRequester,
                    )
                    .then(scrollbarKeyModifier)
                    .focusable(enabled = scrollControlEnabled && scrollable),
            ) {
                VerticalScrollbar(
                    scrollState = scrollState,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxHeight(),
                )
            }
        }
    }
}
