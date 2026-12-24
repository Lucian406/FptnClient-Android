package org.fptn.vpn.ui.common

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import org.fptn.vpn.utils.isTv

/**
 * Gates the yellow [tvFocusHighlight] so it only paints while the user is actually driving
 * the UI with focus-moving keys (D-pad / arrows / Tab), not merely because *something* holds
 * focus.
 *
 * Why this exists: on a phone with a hardware keyboard Android leaves touch mode, so every
 * interactive element becomes focusable and focus survives invisible under a dialog window.
 * When the dialog closes, whatever still holds focus on the screen flashes its yellow
 * highlight — even though the user never navigated there. The gate starts OFF, flips ON only
 * when a focus-moving key is seen at the app root ([trackFocusHighlightNavKeys]) and flips
 * OFF on any pointer press ([trackFocusHighlightPointer]), so a focus change that no
 * navigation caused can never light the highlight up.
 *
 * TV is unaffected in practice: the first D-pad press turns the gate ON and it stays ON —
 * exactly the old behavior (highlight visible whenever focus exists), minus the
 * pre-first-press highlight that nothing relied on.
 */
object FocusHighlightGate {
    var enabled by mutableStateOf(false)
        private set

    fun onNavigationKey() {
        enabled = true
        DialogFocusRestore.onNavKey()
    }

    fun onPointerActivity() {
        enabled = false
    }

    fun reset() {
        enabled = false
    }
}

/**
 * Short "keep the focus on the dialog opener" guard, armed by [ClearFocusAfterDialog] when a
 * dialog closes and canceled when the next dialog opens or a navigation key is pressed.
 *
 * Why it exists: closing a dialog on a keyboard/touch hybrid device does not reliably leave
 * focus on the element that opened it. A touch INSIDE the dialog (its "ОК"/"Отмена"/"Сохранить"
 * buttons) drops the host window's view-level focus; when the dialog window is then dismissed,
 * androidx's AndroidComposeView.requestFocus (requestFocusBypassUnfocusableComposeView in
 * ui 1.9.x) sees the compose view without view focus and runs a compose focusSearch from the
 * ROOT - landing on the first focusable of the screen, the "random top element" - even when a
 * compose-level restore already re-focused the opener. Keyboard closes restore the retained
 * view focus chain instead and early-return, which is why only the tap-close path steals. The
 * steal is a one-time event at the window transition, so besides the immediate restore and the
 * on-gain enforcement below, [arm] schedules deterministic re-asserts AFTER the transition
 * ([RETRY_DELAYS_MS]) - the last one lands after the steal and sticks.
 */
object DialogFocusRestore {
    private const val RESTORE_WINDOW_MS = 500L
    private const val MAX_ENFORCE = 2

    // Re-assert times after the close (ms). Must cover the framework's window-focus-regain
    // focus assignment, which happens shortly after the dialog window is dismissed.
    private val RETRY_DELAYS_MS = longArrayOf(60L, 150L, 300L)

    private var pendingRequester: FocusRequester? = null
    private var armedAt = 0L
    private var enforceCount = 0
    private var lastNavKeyAt = 0L
    private val handler = Handler(Looper.getMainLooper())

    /** Arm the guard for [requester]; called when a dialog closes. */
    internal fun arm(requester: FocusRequester?) {
        pendingRequester = requester
        armedAt = SystemClock.uptimeMillis()
        enforceCount = 0
        for (delay in RETRY_DELAYS_MS) {
            handler.postDelayed(::reassert, delay)
        }
    }

    /** Drop the armed guard; called when a (new) dialog opens. */
    internal fun cancel() {
        pendingRequester = null
    }

    /** A navigation key was pressed - the user is steering focus deliberately again. */
    internal fun onNavKey() {
        lastNavKeyAt = SystemClock.uptimeMillis()
        pendingRequester = null
    }

    private fun reassert() {
        val target = pendingRequester ?: return
        if (SystemClock.uptimeMillis() - armedAt > RESTORE_WINDOW_MS) {
            pendingRequester = null
            return
        }
        if (lastNavKeyAt >= armedAt) {
            // The user moved focus deliberately after the dialog closed.
            pendingRequester = null
            return
        }
        runCatching { target.requestFocus() }
    }

    /**
     * A highlighted element gained focus. If it is not the dialog opener we are armed for and
     * the user has not navigated since the close, treat it as the post-close steal and put the
     * focus back on the opener (bounded retries).
     */
    internal fun onGain(requester: FocusRequester) {
        val target = pendingRequester ?: return
        val now = SystemClock.uptimeMillis()
        if (now - armedAt > RESTORE_WINDOW_MS) {
            pendingRequester = null
            return
        }
        if (requester == target) return
        if (lastNavKeyAt >= armedAt) return
        if (enforceCount >= MAX_ENFORCE) return
        enforceCount++
        handler.post {
            runCatching { target.requestFocus() }
        }
    }
}

/** Keys that can move focus between elements. */
private val FocusMovingKeys = setOf(
    Key.DirectionUp,
    Key.DirectionDown,
    Key.DirectionLeft,
    Key.DirectionRight,
    Key.Tab,
    Key.PageUp,
    Key.PageDown,
    Key.MoveHome,
    Key.MoveEnd,
)

/**
 * Root-level observation (tunneling phase — fires before any child sees the event): flips
 * [FocusHighlightGate] ON whenever a focus-moving hardware key goes down anywhere in the app
 * window. Never consumes the event; install it once on the app root (see `MainActivity`).
 */
fun Modifier.trackFocusHighlightNavKeys(): Modifier = onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown && event.key in FocusMovingKeys) {
        FocusHighlightGate.onNavigationKey()
    }
    false
}

/**
 * Root-level observation: flips [FocusHighlightGate] OFF on any pointer press, since a
 * touch/mouse interaction is not keyboard navigation. Never consumes events. Install it once
 * on the app root (see `MainActivity`).
 */
fun Modifier.trackFocusHighlightPointer(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitFirstDown(requireUnconsumed = false)
            FocusHighlightGate.onPointerActivity()
        }
    }
}

/**
 * Drops keyboard focus and re-arms the [FocusHighlightGate] when a dialog leaves composition.
 *
 * Dialogs render in their own window; the host screen keeps whatever focus it had underneath
 * it, invisibly. With a hardware keyboard attached (device out of touch mode) closing the
 * dialog — button, ESC, back — then reveals that stale focus as a yellow highlight on a row
 * the user never navigated to. Place this next to the dialog call sites, passing the combined
 * "any dialog open" flag: when it flips true→false the effect disposes and focus is put back
 * on the element that had it when the dialog opened (the [LastFocusedElement] snapshot), so
 * the next Enter press acts on the element the user actually came from - not on whatever
 * Compose's post-dialog restore picks.
 *
 * Why the restore matters on BOTH platforms:
 * - TV: Compose's own focus restoration after a Dialog closes is unreliable - focus can end
 *   up on the first focusable of the screen, so the next Enter press toggles a different
 *   switch. The gate is already ON there from the earlier navigation, so the restored item
 *   paints again.
 * - Phone (hardware keyboard, out of touch mode): plain clearFocus left a focus vacuum, and
 *   the next arrow key started its search from "nothing focused" - landing on the first
 *   focusable of the screen. The gate is reset here, so the restored focus stays invisible
 *   until the user navigates; navigation then continues from where the user actually was.
 */
@Composable
fun ClearFocusAfterDialog(dialogOpen: Boolean) {
    val context = LocalContext.current
    val isTv = remember { context.isTv() }
    // The element that held focus when the dialog opened. Snapshotted at open because focus
    // may move INSIDE the dialog while it is up (e.g. its own highlighted rows).
    val opener = remember { mutableStateOf<FocusRequester?>(null) }
    DisposableEffect(dialogOpen) {
        if (dialogOpen) {
            opener.value = LastFocusedElement.requester
            DialogFocusRestore.cancel()
        }
        val wasOpen = dialogOpen
        onDispose {
            if (!wasOpen) return@onDispose
            // Put focus back on the element that opened the dialog. Posted to the main
            // looper: at dispose time the dialog window may still be mid-teardown, so the
            // request is allowed to land a tick later. A stale requester (element removed
            // while the dialog was up, e.g. a deleted token card) just no-ops.
            //
            // Phones need this as much as TV. Plain clearFocus here left a focus vacuum: the
            // next arrow/D-pad key after the close started its search from "nothing focused"
            // and landed on the first focusable of the screen - the "random top element" the
            // user then activated by mistake. Re-focusing the opener fills that vacuum, so
            // navigation continues from where the user actually was. A touch INSIDE the
            // dialog (its own buttons) can still drop the opener's focus via touch mode and
            // let the vacuum fill anyway - DialogFocusRestore re-asserts the opener for a
            // short window in that case, until the user navigates deliberately.
            val requester = opener.value
            DialogFocusRestore.arm(requester)
            Handler(Looper.getMainLooper()).post {
                runCatching { requester?.requestFocus() }
            }
            if (!isTv) {
                // Phone: the restored focus stays invisible - nothing is highlighted after a
                // dialog until the user actually navigates (gate re-arms on the next nav key).
                FocusHighlightGate.reset()
            }
        }
    }
}
