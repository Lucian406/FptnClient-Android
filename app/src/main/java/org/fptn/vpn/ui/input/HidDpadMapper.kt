package org.fptn.vpn.ui.input

import kotlin.math.abs

enum class HidDpadDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

data class HidDpadAction(
    val direction: HidDpadDirection,
    val isRepeat: Boolean,
)

/**
 * Pure axis-to-D-pad state machine for HID gamepads, joysticks and remotes that report their
 * D-pad/stick as analog axes instead of `KEYCODE_DPAD_*` key events.
 *
 * The mapper is deliberately free of Android imports so the edge cases (dead zone, hysteresis,
 * diagonal resolution, repeat cadence, device switch) can be covered by local unit tests.
 */
class HidDpadMapper(
    private val pressThreshold: Float = DEFAULT_PRESS_THRESHOLD,
    private val releaseThreshold: Float = DEFAULT_RELEASE_THRESHOLD,
    private val initialRepeatDelayMs: Long = DEFAULT_INITIAL_REPEAT_DELAY_MS,
    private val repeatIntervalMs: Long = DEFAULT_REPEAT_INTERVAL_MS,
) {
    init {
        require(pressThreshold > 0f && pressThreshold.isFinite()) {
            "pressThreshold must be a positive finite value"
        }
        require(releaseThreshold >= 0f && releaseThreshold < pressThreshold) {
            "releaseThreshold must be in [0, pressThreshold)"
        }
        require(initialRepeatDelayMs >= 0L) {
            "initialRepeatDelayMs must not be negative"
        }
        require(repeatIntervalMs > 0L) {
            "repeatIntervalMs must be positive"
        }
    }

    var heldDirection: HidDpadDirection? = null
        private set

    private var activeDeviceId: Int = NO_DEVICE
    private var nextRepeatAtMs: Long = 0L

    val isHolding: Boolean
        get() = heldDirection != null

    /**
     * Feed the latest axes of [deviceId]. Returns a non-repeat action only when the direction
     * changes; holding the same direction is reported through [repeatDue].
     */
    fun update(deviceId: Int, x: Float, y: Float, nowMs: Long): HidDpadAction? {
        if (deviceId != activeDeviceId) {
            clearState()
            activeDeviceId = deviceId
        }
        val candidate = resolveDirection(x, y)
        if (candidate == null) {
            heldDirection = null
            nextRepeatAtMs = 0L
            return null
        }
        if (candidate == heldDirection) {
            return null
        }
        heldDirection = candidate
        nextRepeatAtMs = nowMs + initialRepeatDelayMs
        return HidDpadAction(candidate, isRepeat = false)
    }

    /**
     * Returns the next repeat action when the initial hold delay or the repeat interval has
     * elapsed. Returns `null` when nothing is held or the next repeat is still in the future.
     */
    fun repeatDue(nowMs: Long): HidDpadAction? {
        val direction = heldDirection ?: return null
        if (nowMs < nextRepeatAtMs) {
            return null
        }
        nextRepeatAtMs = nowMs + repeatIntervalMs
        return HidDpadAction(direction, isRepeat = true)
    }

    /** Delay until [repeatDue] can produce an action, or `null` when no direction is held. */
    fun timeUntilNextRepeatMs(nowMs: Long): Long? {
        if (heldDirection == null) {
            return null
        }
        return (nextRepeatAtMs - nowMs).coerceAtLeast(0L)
    }

    fun reset() {
        clearState()
        activeDeviceId = NO_DEVICE
    }

    private fun clearState() {
        heldDirection = null
        nextRepeatAtMs = 0L
    }

    private fun resolveDirection(x: Float, y: Float): HidDpadDirection? {
        if (!x.isFinite() || !y.isFinite()) {
            return null
        }
        val absX = abs(x)
        val absY = abs(y)
        val xThreshold = if (heldDirection == HidDpadDirection.LEFT || heldDirection == HidDpadDirection.RIGHT) {
            releaseThreshold
        } else {
            pressThreshold
        }
        val yThreshold = if (heldDirection == HidDpadDirection.UP || heldDirection == HidDpadDirection.DOWN) {
            releaseThreshold
        } else {
            pressThreshold
        }
        val xActive = absX >= xThreshold
        val yActive = absY >= yThreshold
        if (!xActive && !yActive) {
            return null
        }
        if (xActive && !yActive) {
            return if (x < 0f) HidDpadDirection.LEFT else HidDpadDirection.RIGHT
        }
        if (yActive && !xActive) {
            return if (y < 0f) HidDpadDirection.UP else HidDpadDirection.DOWN
        }

        val horizontal = if (x < 0f) HidDpadDirection.LEFT else HidDpadDirection.RIGHT
        val vertical = if (y < 0f) HidDpadDirection.UP else HidDpadDirection.DOWN
        return when {
            absX > absY + AXIS_TIE_EPSILON -> horizontal
            absY > absX + AXIS_TIE_EPSILON -> vertical
            heldDirection == HidDpadDirection.LEFT || heldDirection == HidDpadDirection.RIGHT -> horizontal
            heldDirection == HidDpadDirection.UP || heldDirection == HidDpadDirection.DOWN -> vertical
            else -> horizontal
        }
    }

    companion object {
        const val DEFAULT_PRESS_THRESHOLD = 0.5f
        const val DEFAULT_RELEASE_THRESHOLD = 0.3f
        const val DEFAULT_INITIAL_REPEAT_DELAY_MS = 450L
        const val DEFAULT_REPEAT_INTERVAL_MS = 110L
        private const val AXIS_TIE_EPSILON = 0.05f
        private const val NO_DEVICE = Int.MIN_VALUE
    }
}
