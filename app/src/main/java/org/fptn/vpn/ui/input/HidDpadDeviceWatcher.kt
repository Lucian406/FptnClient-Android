package org.fptn.vpn.ui.input

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper

/**
 * Resets a held HID direction when an input device disappears or is reconfigured. Without
 * this, a Bluetooth gamepad disconnected while its stick/hat was held would leave the repeat
 * runnable moving focus forever until the window loses focus.
 */
class HidDpadDeviceWatcher(
    context: Context,
    private val onDeviceChanged: () -> Unit,
) {
    private val inputManager = context.getSystemService(InputManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var registered = false

    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = Unit

        override fun onInputDeviceRemoved(deviceId: Int) {
            onDeviceChanged()
        }

        override fun onInputDeviceChanged(deviceId: Int) {
            onDeviceChanged()
        }
    }

    fun start() {
        if (registered) {
            return
        }
        val manager = inputManager ?: return
        manager.registerInputDeviceListener(listener, handler)
        registered = true
    }

    fun stop() {
        if (!registered) {
            return
        }
        inputManager?.unregisterInputDeviceListener(listener)
        registered = false
    }
}
