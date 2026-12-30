package org.fptn.vpn.ui.common

import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager

/**
 * Hardware-keyboard focus escape for Compose text fields on phones: Compose consumes Tab
 * inside a text field (inserting a tab character) and vertical arrows while editing, which
 * leaves a physical keyboard stuck in the field. Intercept those keys before the field and
 * move focus instead; Left/Right still move the cursor.
 *
 * [verticalArrows] should stay false for genuinely multiline editors where Up/Down move the
 * cursor between lines; Tab still leaves those fields.
 */
fun Modifier.textFieldFocusKeys(
    verticalArrows: Boolean = true,
    tab: Boolean = true,
): Modifier = composed {
    val focusManager = LocalFocusManager.current
    onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.Tab -> if (tab) {
                val direction = if (event.isShiftPressed) {
                    FocusDirection.Previous
                } else {
                    FocusDirection.Next
                }
                focusManager.moveFocus(direction)
                true
            } else {
                false
            }
            Key.DirectionDown -> if (verticalArrows) {
                focusManager.moveFocus(FocusDirection.Down)
                true
            } else {
                false
            }
            Key.DirectionUp -> if (verticalArrows) {
                focusManager.moveFocus(FocusDirection.Up)
                true
            } else {
                false
            }
            else -> false
        }
    }
}
