package org.fptn.vpn.ui.common

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import org.fptn.vpn.utils.isTv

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

/**
 * On Android TV Compose opens the Leanback IME as soon as a text field gains focus. The IME
 * then eats the first Back press (hiding the keyboard) and D-pad keys, so leaving a dialog or
 * screen takes two Back presses. Hide the IME on focus on TV; the user can still open it
 * explicitly with Center/Enter on the field.
 */
fun Modifier.tvHideKeyboardOnFocus(): Modifier = composed {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTv() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(isTv, focused) {
        if (isTv && focused) {
            keyboardController?.hide()
        }
    }
    onFocusChanged { focused = it.isFocused }
}

/**
 * On Android TV a focused text field otherwise swallows the first Back press (it only exits
 * text input), forcing the user to press Back twice to leave a dialog or screen. Intercept
 * Back/Escape before the field on TV and run [onBack] (or the activity's back dispatcher by
 * default). On phones the standard behavior is preserved so Back can hide the IME first.
 */
fun Modifier.tvTextFieldBackHandler(onBack: (() -> Unit)? = null): Modifier = composed {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTv() }
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    onPreviewKeyEvent { event ->
        if (isTv && event.type == KeyEventType.KeyDown &&
            (event.key == Key.Back || event.key == Key.Escape)
        ) {
            if (onBack != null) onBack() else backDispatcher?.onBackPressed()
            true
        } else {
            false
        }
    }
}
