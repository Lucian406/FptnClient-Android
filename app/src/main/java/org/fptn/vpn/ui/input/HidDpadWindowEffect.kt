package org.fptn.vpn.ui.input

import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import org.fptn.vpn.ui.common.FocusHighlightGate

/**
 * Installs the HID D-pad adapter on the current Compose window's view.
 *
 * Needed for dialogs and popups because they live in their own Android windows: the activity's
 * `dispatchGenericMotionEvent`/`dispatchKeyEvent` never sees their input. The host activity
 * attaches [HidDpadInputHandler] directly; dialog/popup content calls this effect so HID axes
 * and gamepad face buttons work there too.
 */
@Composable
fun HidDpadWindowEffect(onBack: (() -> Unit)? = null) {
    val view = LocalView.current
    val currentOnBack by rememberUpdatedState(onBack)
    val hasOnBack = onBack != null
    DisposableEffect(view, hasOnBack) {
        val handler = HidDpadInputHandler(
            dispatchKey = { keyCode ->
                val now = SystemClock.uptimeMillis()
                val root = view.rootView
                root.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                root.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            },
            onNavigationKey = { FocusHighlightGate.onNavigationKey() },
            onBack = if (hasOnBack) {
                { currentOnBack?.invoke() }
            } else {
                null
            },
        )
        val motionListener = View.OnGenericMotionListener { _, event ->
            handler.onGenericMotionEvent(event)
        }
        val keyListener = View.OnKeyListener { _, _, event ->
            handler.onKeyEvent(event)
        }
        val windowFocusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (!hasFocus) {
                handler.reset()
            }
        }
        val deviceWatcher = HidDpadDeviceWatcher(view.context) { handler.reset() }
        view.setOnGenericMotionListener(motionListener)
        view.setOnKeyListener(keyListener)
        view.viewTreeObserver.addOnWindowFocusChangeListener(windowFocusListener)
        deviceWatcher.start()
        onDispose {
            deviceWatcher.stop()
            view.setOnGenericMotionListener(null)
            view.setOnKeyListener(null)
            if (view.viewTreeObserver.isAlive) {
                view.viewTreeObserver.removeOnWindowFocusChangeListener(windowFocusListener)
            }
            handler.dispose()
        }
    }
}
