package org.fptn.vpn.ui.common

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
        // A touch is the user steering focus by hand: a pending post-dialog restore must not
        // yank focus back to the opener while the user is tapping around the screen. The tap
        // that CLOSES a dialog is not seen here (it lands in the dialog's own window), so the
        // guard armed by that very close survives; only touches on the screen cancel it.
        DialogFocusRestore.onPointer()
    }

}

/**
 * Short "keep the focus on the dialog opener" guard, armed by [ClearFocusAfterDialog] when a
 * dialog closes and canceled when the next dialog opens, a navigation key is pressed, or a
 * touch lands on the app window.
 *
 * Why it exists: closing a dialog on a keyboard/touch hybrid device does not reliably leave
 * focus on the element that opened it. A touch INSIDE the dialog (its "ОК"/"Отмена"/"Сохранить"
 * buttons) drops the host window's view-level focus; when the dialog window is then dismissed,
 * androidx's AndroidComposeView.requestFocus (requestFocusBypassUnfocusableComposeView in
 * ui 1.9.x) sees the compose view without view focus and runs a compose focusSearch from the
 * ROOT - landing on the first focusable of the screen, the "random top element" - even when a
 * compose-level restore already re-focused the opener. Keyboard closes restore the retained
 * view focus chain instead and early-return, which is why only the tap-close path steals.
 *
 * The steal is not pinned to a fixed instant after the close: on an Android Studio emulator
 * every early re-assert (+77/+154/+307ms) reported success and the steal STILL landed
 * afterwards, well past the 500ms window the ladder used to cover. So the defense is layered
 * instead of timed:
 * - [arm] schedules the [RETRY_DELAYS_MS] ladder as a backstop, inside a generous
 *   [RESTORE_WINDOW_MS] that outlasts every ladder step;
 * - a window-focus-change listener (see [arm]) posts a re-assert the moment the HOST window
 *   regains focus after the dialog window is dismissed - the event the steal rides on - so
 *   the correction lands AFTER the framework's focus assignment instead of racing it;
 * - [tvFocusHighlight] reports unexpected focus losses of the opener via [onLoss], which
 *   catches thieves that carry no focus highlight of their own (for them [onGain] never
 *   fires), while [onGain] corrects steals onto highlighted elements;
 * - the first navigation key after a tap-close re-asserts the opener before the key moves
 *   focus ([preKeyReassert]) - the touch-mode exit that key triggers re-assigns view focus
 *   in the framework BEFORE app code sees the key;
 * - everything cancels on a navigation key ([onNavKey]), on pointer activity ([onPointer])
 *   or when a new dialog opens ([cancel]): from that moment the user is steering focus
 *   deliberately.
 */
object DialogFocusRestore {
    // Generous on purpose: it only has to outlast the framework's post-close focus juggling
    // (window-focus regain, touch-mode bookkeeping), which can trail the dismissal well past
    // a second on a loaded emulator. Every correction inside the window is a no-op while the
    // opener already holds focus, and the guard is dropped as soon as the user navigates or
    // taps. Must stay above the last [RETRY_DELAYS_MS] step.
    private const val RESTORE_WINDOW_MS = 2000L
    private const val MAX_ENFORCE = 4

    // Fixed re-assert times after the close (ms). Backstop for steals that arrive on no
    // particular event; the window-focus-regain listener is the event-anchored correction.
    private val RETRY_DELAYS_MS = longArrayOf(60L, 150L, 300L, 600L, 1000L, 1600L)

    private var pendingRequester: FocusRequester? = null
    private var pendingNativeRestore: (() -> Boolean)? = null
    private var armedAt = 0L
    private var enforceCount = 0
    private var lastNavKeyAt = 0L
    private val handler = Handler(Looper.getMainLooper())

    // The host window's ViewTreeObserver, kept only to remove the listener when the guard
    // drops. A dialog/popup is its own window; the steal this guard exists for happens when
    // the HOST window regains focus after that window is dismissed.
    private var hostObserver: ViewTreeObserver? = null

    private val windowFocusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
        if (focused && (pendingRequester != null || pendingNativeRestore != null)) {
            // Posted, not run inline: the steal may execute within the same dispatch as this
            // callback, and a posted re-assert always lands after that dispatch completes.
            handler.post { reassert() }
        }
    }

    /** Arm the guard for [requester]; called when a dialog closes. */
    internal fun arm(
        requester: FocusRequester?,
        view: View?,
        nativeRestore: (() -> Boolean)? = null,
    ) {
        clearGuard()
        pendingRequester = requester
        pendingNativeRestore = nativeRestore
        armedAt = SystemClock.uptimeMillis()
        enforceCount = 0
        // Capture the observer arm-time: view.viewTreeObserver returns the live observer of
        // the attached view, and removal below must target the same instance.
        val observer = view?.viewTreeObserver
        if (observer != null) {
            observer.addOnWindowFocusChangeListener(windowFocusListener)
            hostObserver = observer
        }
        for (delay in RETRY_DELAYS_MS) {
            handler.postDelayed(::reassert, delay)
        }
    }

    /** Drop the armed guard; called when a (new) dialog opens. */
    internal fun cancel() {
        clearGuard()
    }

    /** A navigation key was pressed - the user is steering focus deliberately again. */
    internal fun onNavKey() {
        lastNavKeyAt = SystemClock.uptimeMillis()
        clearGuard()
    }

    /**
     * Pointer activity on the app window - the user is steering by touch. Drop the armed
     * guard so a pending post-dialog restore cannot fight the element the user just tapped.
     */
    internal fun onPointer() {
        clearGuard()
    }

    /**
     * A navigation key arrived while the guard is still armed (a dialog closed recently).
     *
     * The FIRST hardware key after a touch-close also flips the display back out of touch
     * mode, and that exit (ViewRootImpl.leaveTouchMode -> restoreDefaultFocus) re-assigns
     * view focus BEFORE this app's key hook runs; with the compose view left unfocused by
     * the touch-mode entry, AndroidComposeView.requestFocus then fills the vacuum with the
     * first focusable of the screen. Re-assert the opener right here, so this very keypress
     * moves focus FROM the opener (the intended post-dialog behavior) instead of from
     * whatever the touch-mode exit parked focus on. A no-op when the opener already holds
     * focus; runs before [onNavKey] cancels the guard.
     */
    internal fun preKeyReassert() {
        if (pendingRequester == null && pendingNativeRestore == null) return
        if (SystemClock.uptimeMillis() - armedAt > RESTORE_WINDOW_MS) {
            clearGuard()
            return
        }
        requestPending()
    }

    private fun reassert() {
        if (pendingRequester == null && pendingNativeRestore == null) return
        if (SystemClock.uptimeMillis() - armedAt > RESTORE_WINDOW_MS) {
            clearGuard()
            return
        }
        if (lastNavKeyAt >= armedAt) {
            // The user moved focus deliberately after the dialog closed.
            clearGuard()
            return
        }
        requestPending()
    }

    private fun requestPending() {
        val requester = pendingRequester
        if (requester != null) {
            runCatching { requester.requestFocus() }
        } else {
            runCatching { pendingNativeRestore?.invoke() }
        }
    }

    /**
     * A highlighted element gained focus. If it is not the dialog opener we are armed for and
     * the user has not navigated since the close, treat it as the post-close steal and put the
     * focus back on the opener (bounded retries).
     */
    internal fun onGain(requester: FocusRequester) {
        if (pendingRequester == null && pendingNativeRestore == null) return
        val now = SystemClock.uptimeMillis()
        if (now - armedAt > RESTORE_WINDOW_MS) {
            clearGuard()
            return
        }
        if (pendingRequester != null && requester == pendingRequester) return
        if (lastNavKeyAt >= armedAt) return
        if (enforceCount >= MAX_ENFORCE) return
        enforceCount++
        handler.post {
            requestPending()
        }
    }

    /**
     * The armed-for opener LOST focus with no navigation key and no pointer input since the
     * close: the post-close steal just moved focus off the opener. The thief may carry no
     * focus highlight at all, in which case [onGain] never fires - this loss report from the
     * opener's own [tvFocusHighlight] is what catches that case. Put the opener back within
     * the same bounded budget as [onGain]. Reported from both [tvFocusHighlight] variants'
     * unfocus paths; every other element's loss is ignored (requester != target).
     */
    internal fun onLoss(requester: FocusRequester) {
        val target = pendingRequester ?: return
        if (requester != target) return
        if (SystemClock.uptimeMillis() - armedAt > RESTORE_WINDOW_MS) {
            clearGuard()
            return
        }
        if (lastNavKeyAt >= armedAt) return
        if (enforceCount >= MAX_ENFORCE) return
        enforceCount++
        handler.post {
            runCatching { target.requestFocus() }
        }
    }

    private fun clearGuard() {
        pendingRequester = null
        pendingNativeRestore = null
        hostObserver?.let { observer ->
            // The observer dies when the view detaches; a dead one can no longer hold the
            // listener, so skipping the removal for it is safe.
            if (observer.isAlive) {
                observer.removeOnWindowFocusChangeListener(windowFocusListener)
            }
        }
        hostObserver = null
    }
}

/** True for hardware keys that move focus between elements. */
internal fun isFocusMovingKey(keyCode: Int): Boolean = when (keyCode) {
    android.view.KeyEvent.KEYCODE_DPAD_UP,
    android.view.KeyEvent.KEYCODE_DPAD_DOWN,
    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
    android.view.KeyEvent.KEYCODE_TAB,
    android.view.KeyEvent.KEYCODE_PAGE_UP,
    android.view.KeyEvent.KEYCODE_PAGE_DOWN,
    android.view.KeyEvent.KEYCODE_MOVE_HOME,
    android.view.KeyEvent.KEYCODE_MOVE_END,
    -> true
    else -> false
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
fun Modifier.trackFocusHighlightNavKeys(): Modifier = composed {
    val view = LocalView.current
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnTouchModeChangeListener { inTouchMode ->
            // The first hardware key in a touch-opened dialog/popup exits touch mode before
            // the key reaches Compose focus search. Without this, that first key only focuses
            // the first clickable (which is not focusable in touch mode) while the gate stays
            // OFF, so the focused button/row paints no highlight until the second key.
            if (!inTouchMode) {
                FocusHighlightGate.onNavigationKey()
            }
        }
        view.viewTreeObserver.addOnTouchModeChangeListener(listener)
        onDispose {
            view.viewTreeObserver.removeOnTouchModeChangeListener(listener)
        }
    }
    onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown) {
            // A dialog may have just closed (see DialogFocusRestore): the touch-mode exit that
            // THIS keypress triggers re-assigns view focus before we get here, so put the
            // opener back first - the keypress then acts on the opener, as intended. This must
            // run for Enter/Center too, not only focus-moving keys: otherwise the first key
            // after a touch-close can land on whatever the framework focused instead.
            DialogFocusRestore.preKeyReassert()
            if (event.key in FocusMovingKeys) {
                FocusHighlightGate.onNavigationKey()
            }
        }
        false
    }
}

/**
 * Root-level observation: flips [FocusHighlightGate] OFF on any pointer press, since a
 * touch/mouse interaction is not keyboard navigation. Also cancels any armed
 * [DialogFocusRestore]: a touch is the user steering focus by hand, so a pending post-dialog
 * restore must not yank focus back from the element the user tapped. Never consumes events.
 * Install it once on the app root (see `MainActivity`).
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
 *   focusable of the screen. Dialog surfaces track pointer presses too, so the gate reflects
 *   the last input modality: keyboard-opened/keyboard-closed dialogs keep the yellow
 *   highlight on the restored opener, while touch interaction leaves the restored focus
 *   invisible until the user navigates; navigation then continues from where the user was.
 */
@Composable
fun ClearFocusAfterDialog(dialogOpen: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    val isTv = remember { context.isTv() }
    // The element that held focus when the dialog opened. Snapshotted at open because focus
    // may move INSIDE the dialog while it is up (e.g. its own highlighted rows).
    val opener = remember { mutableStateOf<FocusRequester?>(null) }
    val nativeOpener = remember { mutableStateOf<(() -> Boolean)?>(null) }
    DisposableEffect(dialogOpen) {
        if (dialogOpen) {
            val native = LastFocusedElement.nativeRestore
            nativeOpener.value = native
            opener.value = if (native != null) null else LastFocusedElement.requester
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
            // let the vacuum fill anyway - DialogFocusRestore keeps re-asserting the opener
            // for a short window in that case (ladder + window-focus-regain hook + focus-loss
            // enforcement, see DialogFocusRestore), until the user navigates or taps on the
            // screen itself.
            val requester = opener.value
            val nativeRestore = nativeOpener.value
            DialogFocusRestore.arm(requester, view, nativeRestore)
            Handler(Looper.getMainLooper()).post {
                if (nativeRestore != null) {
                    runCatching { nativeRestore() }
                } else {
                    runCatching { requester?.requestFocus() }
                }
            }
            // Phone: the gate already reflects the last input modality - dialog surfaces
            // track pointer presses too, so a keyboard-opened/keyboard-closed dialog keeps
            // the yellow highlight on the restored opener while a touch interaction leaves
            // the restored focus invisible until the next navigation key.
        }
    }
}
