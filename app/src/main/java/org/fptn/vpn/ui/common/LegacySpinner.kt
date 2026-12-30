package org.fptn.vpn.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fptn.vpn.R
import org.fptn.vpn.ui.input.HidDpadWindowEffect
import org.fptn.vpn.ui.theme.LocalThemeColors

private val DROPDOWN_ITEM_HEIGHT = 48.dp
private val DROPDOWN_VERTICAL_PADDING = 16.dp

/**
 * A generic single-select dropdown styled like the legacy `CustomSpinner`
 * (`spinner_background_down`/`spinner_background_up` background, plain text label). Unlike
 * [ServerDropdown], the label is just text rather than [ServerRow] content, so this is used for
 * enum-style pickers — connection strategy, SNI spoofing mode, and similar settings.
 *
 * The closed state swaps to the "up" background (arrow flips)
 * while open, the popup gets an explicit light [DropdownMenu.containerColor] since
 * [FptnTheme][org.fptn.vpn.ui.theme.FptnTheme] forces a dark Material3 scheme app-wide, the menu
 * is widened to the anchor's own measured width instead of Material3's default
 * widest-row sizing, and its height is capped (to roughly [maxVisibleItems] rows) so it scrolls
 * instead of flipping above the anchor when there isn't room below.
 *
 * By default the anchor fills the available width; pass [width] to size it to a fixed width
 * instead — e.g. when placed inline next to a label, where filling the row would leave the
 * control looking mostly empty.
 */
@Composable
fun <T> LegacySpinner(
    items: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    width: Dp? = null,
    minHeight: Dp = 40.dp,
    maxVisibleItems: Int = 5,
    itemHeight: Dp = DROPDOWN_ITEM_HEIGHT,
) {
    var expanded by remember { mutableStateOf(false) }
    var anchorWidthPx by remember { mutableIntStateOf(0) }
    val popupInputMode = remember { arrayOfNulls<InputModeManager>(1) }

    val density = LocalDensity.current
    val colors = LocalThemeColors.current
    val anchorRequester = remember { FocusRequester() }
    val itemRequesters = remember(items.size) { List(items.size) { FocusRequester() } }
    val selectedIndex = items.indexOf(selected)
    val rowHeight = itemHeight
    val maxMenuHeight = rowHeight * maxVisibleItems + DROPDOWN_VERTICAL_PADDING

    LaunchedEffect(enabled) {
        if (!enabled) {
            expanded = false
        }
    }

    LaunchedEffect(expanded) {
        if (expanded && selectedIndex >= 0) {
            repeat(5) {
                withFrameNanos { }
                if (runCatching { itemRequesters[selectedIndex].requestFocus() }.isSuccess) {
                    return@LaunchedEffect
                }
            }
        }
    }

    // Same stale-focus story as the dialogs (see ClearFocusAfterDialog): the dropdown popup is
    // its own focused window, and closing it on a phone with a hardware keyboard would reveal
    // the spinner's focus as a yellow highlight nobody navigated to. TV skips the cleanup.
    ClearFocusAfterDialog(dialogOpen = expanded)

    // Force LTR for the whole component to prevent popup positioning issues in RTL languages
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier = if (width != null) modifier.width(width) else modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = minHeight)
                    .alpha(if (enabled) 1f else 0.4f)
                    .onGloballyPositioned { anchorWidthPx = it.size.width }
                    .background(colors.inputBackground, RoundedCornerShape(20.dp))
                    .border(1.dp, colors.inputText.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                    .focusProperties { canFocus = enabled }
                    .tvFocusHighlight(requester = anchorRequester)
                    .clickable(enabled = enabled) {
                        LastFocusedElement.requester = anchorRequester
                        expanded = true
                    }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label(selected),
                    color = colors.inputText,
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    painter = painterResource(R.drawable.ic_outline_arrow_forward_ios_16),
                    contentDescription = null,
                    tint = colors.inputText,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .size(16.dp)
                        .rotate(if (expanded) -90f else 90f),
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = {
                    if (popupInputMode[0]?.inputMode == InputMode.Touch) {
                        FocusHighlightGate.onPointerActivity()
                    }
                    expanded = false
                },
                modifier = Modifier
                    .width(with(density) { anchorWidthPx.toDp() })
                    .heightIn(max = maxMenuHeight)
                    .trackFocusHighlightNavKeys()
                    .trackFocusHighlightPointer(),
                shape = RoundedCornerShape(20.dp),
                containerColor = colors.inputBackground,
            ) {
                HidDpadWindowEffect(onBack = { expanded = false })
                CompositionLocalProvider(
                    LocalDensity provides density,
                    LocalLayoutDirection provides LayoutDirection.Ltr
                ) {
                    val inputModeManager = LocalInputModeManager.current
                    popupInputMode[0] = inputModeManager
                    items.forEachIndexed { index, item ->
                        DropdownMenuItem(
                            modifier = Modifier
                                .heightIn(min = rowHeight)
                                .focusRequester(itemRequesters[index])
                                .tvFocusHighlight(cornerRadius = 8.dp),
                            text = {
                                Text(
                                    text = label(item),
                                    color = colors.inputText,
                                    fontSize = 14.sp,
                                    lineHeight = 17.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            onClick = {
                                if (inputModeManager.inputMode == InputMode.Touch) {
                                    FocusHighlightGate.onPointerActivity()
                                }
                                onSelect(item)
                                expanded = false
                            },
                        )
                    }
                }
            }
        }
    }
}