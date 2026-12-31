package org.fptn.vpn.ui.common

import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.StateSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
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
import org.fptn.vpn.ui.theme.ThemeColors
import org.fptn.vpn.ui.theme.contrastRatio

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
    val focusHighlightEnabled = FocusHighlightGate.enabled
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
            view.itemRippleColor = null
            view.itemBackground = bottomNavFocusBackground(view, colors, focusHighlightEnabled)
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

            val homeItem = view.findViewById<View>(R.id.menuHome)
            val settingsItem = view.findViewById<View>(R.id.menuSettings)
            val shareItem = view.findViewById<View>(R.id.menuShare)

            // BottomNavigationView keeps disabled menu items focusable on API 24, so D-pad
            // navigation could land on a greyed-out Settings tab with no action on Center.
            // Disable focusability alongside the menu item state so focus search skips it.
            homeItem?.apply {
                isFocusable = homeEnabled
                isFocusableInTouchMode = false
            }
            settingsItem?.apply {
                isFocusable = settingsEnabled
                isFocusableInTouchMode = false
            }
            shareItem?.apply {
                isFocusable = !hideShareButton
                isFocusableInTouchMode = false
            }

            // Native bottom-nav items are outside Compose's focus tree, so record a native
            // focus restorer for ClearFocusAfterDialog/DialogFocusRestore (e.g. closing Share
            // must return focus to the Share tab rather than to the last Compose element).
            fun registerNativeFocusRestore(item: View?) {
                item?.setOnFocusChangeListener { v, hasFocus ->
                    if (hasFocus) {
                        LastFocusedElement.requester = null
                        LastFocusedElement.nativeRestore = { v.requestFocus() }
                    }
                }
            }
            registerNativeFocusRestore(homeItem)
            registerNativeFocusRestore(settingsItem)
            registerNativeFocusRestore(shareItem)

            // Material's BottomNavigationView leaves the middle item out of horizontal
            // focus search: RIGHT from Home and LEFT from Share jump over Settings straight
            // to each other (setting nextFocus*Id does not help — the widget's own focus
            // search ignores it). Intercept LEFT/RIGHT on the item views and move focus to the
            // intended neighbor so D-pad/keyboard can reach every tab. When Settings is
            // disabled (VPN active), skip it and move directly between Home and Share.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                homeItem?.defaultFocusHighlightEnabled = false
                settingsItem?.defaultFocusHighlightEnabled = false
                shareItem?.defaultFocusHighlightEnabled = false
            }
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
                    (focusNeighbor(settingsItem) || focusNeighbor(shareItem))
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
                    (focusNeighbor(settingsItem) || focusNeighbor(homeItem))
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

private fun bottomNavFocusBackground(view: View, colors: ThemeColors, focusHighlightEnabled: Boolean): Drawable {
    val density = view.resources.displayMetrics.density
    val corner = 16f * density
    val stroke = 2f * density
    val haloWidth = 4f * density
    val focusColor = colors.focus.copy(alpha = 1f).toArgb()
    val haloColor = if (colors.focus.contrastRatio(colors.background) < 2f) {
        if (colors.focus.luminance() > 0.5f) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    } else {
        null
    }
    fun focusShape(alpha: Float): GradientDrawable {
        val inset = if (haloColor == null) stroke / 2f else haloWidth / 2f + stroke / 2f
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = (corner - inset).coerceAtLeast(0f)
            setColor(colors.focus.copy(alpha = alpha).toArgb())
            setStroke(stroke.toInt(), focusColor)
        }
    }
    fun stateDrawable(alpha: Float): Drawable {
        val fill = focusShape(alpha)
        val inset = if (haloColor == null) stroke / 2f else haloWidth / 2f + stroke / 2f
        if (haloColor == null) {
            return LayerDrawable(arrayOf<Drawable>(fill)).apply {
                setLayerInset(0, inset.toInt(), inset.toInt(), inset.toInt(), inset.toInt())
            }
        }
        val halo = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = corner
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke(haloWidth.toInt(), haloColor)
        }
        return LayerDrawable(arrayOf<Drawable>(halo, fill)).apply {
            setLayerInset(1, inset.toInt(), inset.toInt(), inset.toInt(), inset.toInt())
        }
    }
    val pressedDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = corner
        setColor(colors.textPrimary.copy(alpha = 0.12f).toArgb())
    }
    return StateListDrawable().apply {
        if (focusHighlightEnabled) {
            addState(intArrayOf(android.R.attr.state_focused), stateDrawable(0.35f))
        }
        addState(intArrayOf(android.R.attr.state_pressed), pressedDrawable)
        addState(StateSet.WILD_CARD, ColorDrawable(android.graphics.Color.TRANSPARENT))
    }
}
