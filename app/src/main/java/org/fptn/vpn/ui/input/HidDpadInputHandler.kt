package org.fptn.vpn.ui.input

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs

/**
 * Translates HID gamepad/joystick/remote input that does not arrive as `KEYCODE_DPAD_*` into
 * regular D-pad/center/back key events, so the existing Compose focus navigation, focus
 * highlight gate, dialog focus restoration and screen-level handling keep working unchanged.
 *
 * Standard keyboards and D-pads that already emit `KEYCODE_DPAD_*` are not intercepted.
 */
class HidDpadInputHandler(
    private val dispatchKey: (Int) -> Unit,
    private val onNavigationKey: () -> Unit = {},
    private val onBack: (() -> Unit)? = null,
) {
    private val mapper = HidDpadMapper()
    private val handler = Handler(Looper.getMainLooper())
    private var disposed = false

    private val repeatRunnable = object : Runnable {
        override fun run() {
            if (disposed) {
                return
            }
            val now = SystemClock.uptimeMillis()
            val action = mapper.repeatDue(now)
            if (action != null) {
                dispatchDirection(action.direction)
            }
            scheduleRepeat(now)
        }
    }

    /**
     * Call from `Activity.dispatchGenericMotionEvent` or a window's
     * `View.OnGenericMotionListener`. Returns true when the event was consumed.
     */
    fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!isGamepadSource(event)) {
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL -> {
                reset()
                return false
            }
            MotionEvent.ACTION_UP -> {
                val wasHolding = mapper.isHolding
                reset()
                return wasHolding
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_DOWN -> Unit
            else -> return false
        }

        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val useHat = abs(hatX) >= HAT_THRESHOLD || abs(hatY) >= HAT_THRESHOLD
        val x = if (useHat) hatX else event.getAxisValue(MotionEvent.AXIS_X)
        val y = if (useHat) hatY else event.getAxisValue(MotionEvent.AXIS_Y)

        val now = SystemClock.uptimeMillis()
        val action = mapper.update(event.deviceId, x, y, now)
        if (action != null) {
            dispatchDirection(action.direction)
        }
        scheduleRepeat(now)
        return true
    }

    /**
     * Call before the normal key dispatch. Maps gamepad face buttons that do not produce
     * D-pad/Enter key codes into their navigation equivalents; all other key events are left
     * untouched.
     */
    fun onKeyEvent(event: KeyEvent): Boolean {
        if (!isGamepadSource(event)) {
            return false
        }
        val mappedKeyCode = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_BUTTON_1,
            -> KeyEvent.KEYCODE_DPAD_CENTER

            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_2,
            -> KeyEvent.KEYCODE_BACK

            else -> return false
        }
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    if (mappedKeyCode == KeyEvent.KEYCODE_BACK && onBack != null) {
                        onBack.invoke()
                    } else {
                        dispatchKey(mappedKeyCode)
                    }
                }
                true
            }
            KeyEvent.ACTION_UP -> true
            else -> false
        }
    }

    /** Drop any held direction and pending repeat, e.g. when the window loses focus. */
    fun reset() {
        handler.removeCallbacks(repeatRunnable)
        mapper.reset()
    }

    fun dispose() {
        disposed = true
        reset()
    }

    private fun scheduleRepeat(nowMs: Long) {
        handler.removeCallbacks(repeatRunnable)
        if (disposed) {
            return
        }
        val delayMs = mapper.timeUntilNextRepeatMs(nowMs) ?: return
        handler.postDelayed(repeatRunnable, delayMs.coerceAtLeast(1L))
    }

    private fun dispatchDirection(direction: HidDpadDirection) {
        val keyCode = when (direction) {
            HidDpadDirection.UP -> KeyEvent.KEYCODE_DPAD_UP
            HidDpadDirection.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
            HidDpadDirection.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
            HidDpadDirection.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        }
        onNavigationKey()
        dispatchKey(keyCode)
    }

    private fun isGamepadSource(event: MotionEvent): Boolean =
        event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
            event.isFromSource(InputDevice.SOURCE_JOYSTICK)

    private fun isGamepadSource(event: KeyEvent): Boolean =
        event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
            event.isFromSource(InputDevice.SOURCE_JOYSTICK)

    companion object {
        private const val HAT_THRESHOLD = 0.5f
    }
}
