package org.fptn.vpn.ui.common

import android.content.res.ColorStateList
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.fptn.vpn.R
import org.fptn.vpn.ui.theme.LocalThemeColors

/**
 * Compose wrapper around the app's real `BottomNavigationView` (Home / Settings / Share),
 * reproducing `CustomBottomNavigationListener`'s navigation behavior. Kept as an `AndroidView`
 * rather than a Compose `NavigationBar`, so the selected/unselected item styling that comes
 * from the app's Material theme stays pixel-identical instead of being re-derived.
 *
 * [isHomeScreen]/[isSettingsScreen] mirror the legacy `context instanceof HomeActivity` /
 * `context instanceof SettingsActivity` checks that predate the Compose port: every screen
 * under Settings (Logs, PerAppVpnMode, UpdateToken, Backup, BypassMethods,
 * ExperimentalSettings) shows the Settings tab as selected without *being* the Settings
 * screen, so re-tapping "Settings" from one of them must still navigate to the real Settings
 * screen.
 *
 * [settingsEnabled] mirrors `HomeActivity`'s `settingsMenuItem.setEnabled(!activeState)`: Home
 * disables the Settings tab while a VPN connection is active/connecting, so the user can't
 * navigate away mid-connection. [homeEnabled] is the same idea used by BypassMethodsScreen: while
 * SNI auto-select checking is running, both tabs are disabled so the user can't navigate away and
 * lose sight of it (the app also always reopens directly on BypassMethodsScreen while checking is
 * active — see `SplashScreen`'s `sniActive` routing). Every other screen leaves both at the
 * default (always enabled).
 *
 * The Share item is hidden when "Hide share button" is on in Additional settings;
 * ShareButtonState.hidden is Compose state, so toggling the switch recomposes the bar live.
 */
@Composable
fun BottomNavBar(
    isHomeScreen: Boolean,
    isSettingsScreen: Boolean,
    onNavigateHome: () -> Unit,
    onNavigateSettings: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    homeEnabled: Boolean = true,
    settingsEnabled: Boolean = true,
) {
    val selectedItemId = if (isHomeScreen) R.id.menuHome else R.id.menuSettings
    // ShareButtonState.hidden is Compose state: reading it here subscribes this composable to
    // it, so flipping the switch in Additional settings recomposes the bar live on this
    // screen, and every other screen picks the fresh value up on navigation.
    val hideShareButton = ShareButtonState.hidden
    // AndroidView keeps the same BottomNavigationView instance across configuration changes,
    // so the menu titles inflated from XML would stay in the old language after an in-app
    // language switch. Reading the strings here makes the bar recompose and update them.
    val homeTitle = stringResource(R.string.menu_home)
    val settingsTitle = stringResource(R.string.menu_settings)
    val shareTitle = stringResource(R.string.menu_share)
    val layoutDirection = LocalLayoutDirection.current
    val colors = LocalThemeColors.current
    val selectedColor = colors.accent.toArgb()
    val unselectedColor = colors.textSecondary.toArgb()
    val backgroundColor = colors.background.toArgb()
    val indicatorColor = colors.accent.copy(alpha = 0.22f).toArgb()

    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = { context ->
            BottomNavigationView(context).apply {
                inflateMenu(R.menu.bottom_nav_bar_menu)
                // The bar's own background must reach the real bottom edge of the screen
                // (behind the gesture nav bar) rather than floating above it, so consume the
                // navigation-bar inset here as bottom padding instead of letting an ancestor
                // Composable's `safeDrawingPadding` push the whole bar upward and expose the
                // screen background underneath.
                ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                    val navBarInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                    view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, navBarInset)
                    insets
                }
            }
        },
        update = { view ->
            // `BottomNavigationView.setSelectedItemId`/toggling a menu item's `isEnabled` can
            // synchronously redispatch through whichever listener is *currently* attached —
            // and since this lambda only re-registers fresh listeners at the end, an in-between
            // dispatch would run the *previous* recomposition's listener, closed over its stale
            // enabled/screen flags. That's exactly what fired a real "navigate to Settings" the
            // instant `settingsEnabled` flipped to false (SNI checking started): the old,
            // still-enabled listener ran before being replaced. Detach listeners first, so
            // nothing can fire off a mutation below, then reattach fresh ones with current
            // values once the view's state is settled.
            view.setOnItemSelectedListener(null)
            view.setOnItemReselectedListener(null)

            view.setBackgroundColor(backgroundColor)
            val tintStates = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(selectedColor, unselectedColor),
            )
            view.itemIconTintList = tintStates
            view.itemTextColor = tintStates
            view.setItemActiveIndicatorColor(ColorStateList.valueOf(indicatorColor))
            view.layoutDirection = if (layoutDirection == LayoutDirection.Rtl) {
                View.LAYOUT_DIRECTION_RTL
            } else {
                View.LAYOUT_DIRECTION_LTR
            }
            if (view.selectedItemId != selectedItemId) {
                view.selectedItemId = selectedItemId
            }
            view.menu.findItem(R.id.menuHome)?.apply {
                title = homeTitle
                isEnabled = homeEnabled
            }
            view.menu.findItem(R.id.menuSettings)?.apply {
                title = settingsTitle
                isEnabled = settingsEnabled
            }
            view.menu.findItem(R.id.menuShare)?.apply {
                title = shareTitle
                isVisible = !hideShareButton
            }

            // Material's BottomNavigationView leaves the middle item out of horizontal
            // focus search: RIGHT from Home and LEFT from Share jump over Settings straight
            // to each other (setting nextFocus*Id does not help — the widget's own focus
            // search ignores it). Intercept LEFT/RIGHT on the item views and move focus to the
            // intended neighbor so D-pad/keyboard can reach every tab.
            val homeItem = view.findViewById<View>(R.id.menuHome)
            val settingsItem = view.findViewById<View>(R.id.menuSettings)
            val shareItem = view.findViewById<View>(R.id.menuShare)
            // BottomNavigationView is a native view: its touch handling never reaches the
            // Compose root's pointer tracker, so a tap on the bar left the highlight gate ON
            // after keyboard navigation and the next screen/dialog flashed a yellow highlight.
            val pointerListener = View.OnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    FocusHighlightGate.onPointerActivity()
                }
                false
            }
            view.setOnTouchListener(pointerListener)
            homeItem?.setOnTouchListener(pointerListener)
            settingsItem?.setOnTouchListener(pointerListener)
            shareItem?.setOnTouchListener(pointerListener)
            fun focusNeighbor(target: View?): Boolean =
                target != null && target.isShown && target.isFocusable && target.requestFocus()
            homeItem?.setOnKeyListener { _, keyCode, event ->
                event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT &&
                    focusNeighbor(settingsItem)
            }
            settingsItem?.setOnKeyListener { _, keyCode, event ->
                event.action == KeyEvent.ACTION_DOWN && when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> focusNeighbor(homeItem)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> focusNeighbor(shareItem)
                    else -> false
                }
            }
            shareItem?.setOnKeyListener { _, keyCode, event ->
                event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT &&
                    focusNeighbor(settingsItem)
            }

            view.setOnItemSelectedListener { item ->
                when (item.itemId) {
                    selectedItemId -> true
                    R.id.menuHome -> {
                        if (homeEnabled) onNavigateHome()
                        true
                    }
                    R.id.menuSettings -> {
                        if (settingsEnabled) onNavigateSettings()
                        true
                    }
                    R.id.menuShare -> {
                        onShare()
                        false
                    }
                    else -> false
                }
            }
            view.setOnItemReselectedListener { item ->
                when (item.itemId) {
                    R.id.menuSettings -> if (!isSettingsScreen && settingsEnabled) onNavigateSettings()
                    R.id.menuHome -> if (!isHomeScreen && homeEnabled) onNavigateHome()
                }
            }
        },
    )
}
