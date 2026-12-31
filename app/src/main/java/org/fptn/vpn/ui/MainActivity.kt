package org.fptn.vpn.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.LocaleList
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.fptn.vpn.ui.common.DialogFocusRestore
import org.fptn.vpn.ui.common.FocusHighlightGate
import org.fptn.vpn.ui.common.isFocusMovingKey
import org.fptn.vpn.ui.common.trackFocusHighlightNavKeys
import org.fptn.vpn.ui.common.trackFocusHighlightPointer
import org.fptn.vpn.ui.input.HidDpadDeviceWatcher
import org.fptn.vpn.ui.input.HidDpadInputHandler
import org.fptn.vpn.ui.navigation.AppNavHost
import org.fptn.vpn.ui.navigation.AppRoute
import org.fptn.vpn.ui.theme.FptnTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.fptn.vpn.core.common.Constants
import org.fptn.vpn.database.AppDatabase
import org.fptn.vpn.ui.common.AppLanguageState
import org.fptn.vpn.ui.common.findActivity
import org.fptn.vpn.ui.theme.AppTheme
import org.fptn.vpn.utils.AppLocaleUtils
import org.fptn.vpn.utils.SharedPrefUtils
import org.fptn.vpn.ui.theme.FontScaleState

/**
 * The single entry-point activity hosting the whole Compose UI. Every screen is a Compose
 * destination in [AppNavHost], and screen-to-screen navigation goes straight through the
 * `NavController` — no [intentForRoute] involved.
 *
 * Two ways in:
 * - Normal launch: starts at [AppRoute.SPLASH], which resolves the user's destination and
 *   navigates within the same [AppNavHost].
 * - External launch: something outside the Compose graph that has no `NavController` to call —
 *   today just `SniCheckerService`'s notification tap `PendingIntent` — builds an [intentForRoute]
 *   Intent to open a specific route directly. Since this activity is `singleTop`, that Intent is
 *   usually delivered to [onNewIntent] instead of a fresh `onCreate`, and is forwarded into the
 *   existing `NavController`.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var navController: NavHostController

    private val hidDpadInput: HidDpadInputHandler by lazy {
        HidDpadInputHandler(
            dispatchKey = ::dispatchSyntheticKey,
            onBack = { onBackPressedDispatcher.onBackPressed() },
        )
    }

    private val hidDpadDeviceWatcher: HidDpadDeviceWatcher by lazy {
        HidDpadDeviceWatcher(this) { hidDpadInput.reset() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        hidDpadDeviceWatcher.start()

        // Orientation is controlled from a single place: App.applyOrientation() re-applies it on
        // every activity create/resume, so setting it here would be overridden right away.

        val requestedRoute = intent.getStringExtra(EXTRA_ROUTE)
        val startRoute = requestedRoute
            ?.takeIf { it in KNOWN_ROUTES }
            ?.let { validateRouteForSession(it) }
            ?: AppRoute.SPLASH
        setContent {
            navController = rememberNavController()
            FptnTheme {
                // Read the reactive fields from FontScaleState.
                // Compose automatically subscribes to changes:
                // when FontScaleState.setUseSystem() / setIndex() is called from Settings,
                // the entire UI is immediately recomposed with the new fontScale, without restarting the app.
                val systemDensity = LocalDensity.current
                val effectiveDensity = FontScaleState.effectiveFontScaleOrNull()?.let { fs ->
                    Density(
                        density = systemDensity.density,
                        fontScale = fs,
                    )
                } ?: systemDensity

                val language = AppLanguageState.language
                val baseConfiguration = LocalConfiguration.current
                val appContext = LocalContext.current
                val localizedConfiguration = remember(language, baseConfiguration) {
                    val locale = AppLocaleUtils.getLocale(appContext)
                    Configuration(baseConfiguration).apply {
                        setLocales(LocaleList(locale))
                        setLayoutDirection(locale)
                    }
                }
                val localizedContext = remember(appContext, localizedConfiguration) {
                    AppLocaleUtils.localizedContextWrapper(appContext, localizedConfiguration)
                }
                val layoutDirection = if (localizedConfiguration.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                    LayoutDirection.Rtl
                } else {
                    LayoutDirection.Ltr
                }

                val themeColors = AppTheme.colors
                val currentView = LocalView.current
                SideEffect {
                    val activity = currentView.context.findActivity() ?: return@SideEffect
                    val window = activity.window
                    val backgroundArgb = themeColors.background.toArgb()
                    @Suppress("DEPRECATION")
                    run {
                        window.statusBarColor = backgroundArgb
                        window.navigationBarColor = backgroundArgb
                    }
                    window.setBackgroundDrawable(ColorDrawable(backgroundArgb))
                    val controller = androidx.core.view.WindowCompat.getInsetsController(window, currentView)
                    val lightBars = themeColors.background.luminance() > 0.5f
                    controller.isAppearanceLightStatusBars = lightBars
                    controller.isAppearanceLightNavigationBars = lightBars
                }

                CompositionLocalProvider(
                    LocalDensity provides effectiveDensity,
                    LocalConfiguration provides localizedConfiguration,
                    LocalLayoutDirection provides layoutDirection,
                    LocalContext provides localizedContext,
                ) {
                    // Root-level focus-highlight bookkeeping (see FocusHighlightGate): the
                    // tunneling key hook and the pointer hook observe every event of the app
                    // window no matter which screen or dialog is showing.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .trackFocusHighlightNavKeys()
                            .trackFocusHighlightPointer(),
                    ) {
                        AppNavHost(
                            navController = navController,
                            startRoute = startRoute,
                        )
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (hidDpadInput.onKeyEvent(event)) {
            return true
        }
        if (isFocusMovingKey(event.keyCode)) {
            // The first hardware key after a touch-closed dialog can be consumed by Android's
            // touch-mode exit before it reaches the Compose root preview handler. Re-assert the
            // dialog opener here, at the Activity level, so focus returns to it instead of
            // staying on the first focusable of the screen. Handling ACTION_UP as well covers
            // the case where the touch-mode exit swallowed the ACTION_DOWN entirely.
            DialogFocusRestore.preKeyReassert()
            FocusHighlightGate.onNavigationKey()
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (hidDpadInput.onGenericMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            hidDpadInput.reset()
        }
    }

    override fun onPause() {
        hidDpadInput.reset()
        super.onPause()
    }

    override fun onDestroy() {
        hidDpadDeviceWatcher.stop()
        hidDpadInput.dispose()
        super.onDestroy()
    }

    private fun dispatchSyntheticKey(keyCode: Int) {
        val decorView = window.decorView
        if (decorView.findFocus() == null) {
            (findComposeView(decorView) ?: decorView).requestFocusFromTouch()
            decorView.postOnAnimation { sendSyntheticKey(KeyEvent.KEYCODE_DPAD_UP) }
        } else {
            sendSyntheticKey(keyCode)
        }
    }

    private fun sendSyntheticKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        dispatchKeyEvent(
            KeyEvent(
                now,
                now,
                KeyEvent.ACTION_DOWN,
                keyCode,
                0,
                0,
                -1,
                0,
                0,
                InputDevice.SOURCE_KEYBOARD,
            ),
        )
        dispatchKeyEvent(
            KeyEvent(
                now,
                now,
                KeyEvent.ACTION_UP,
                keyCode,
                0,
                0,
                -1,
                0,
                0,
                InputDevice.SOURCE_KEYBOARD,
            ),
        )
    }

    private fun findComposeView(view: View): View? {
        if (view is ComposeView) {
            return findFocusableDescendant(view)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findComposeView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findFocusableDescendant(view: View): View? {
        if (view.isFocusable) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findFocusableDescendant(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // This activity's `singleTop` launch mode delivers an intentForRoute Intent here
        // (instead of a fresh onCreate) whenever it's already on top, e.g. the app is already
        // open when the SNI-check notification is tapped. Forward the route into the existing
        // NavHost instead of silently dropping it.
        val route = intent.getStringExtra(EXTRA_ROUTE) ?: return
        if (route !in KNOWN_ROUTES) {
            return
        }
        // Same session gate as onCreate: never navigate to an authenticated route when the
        // user is not signed in. Force-route to Login instead so the Compose back stack ends up
        // at the right destination even if the app was reopened from a stale notification.
        val validatedRoute = validateRouteForSession(route)
        if (validatedRoute == null) {
            navController.navigate(AppRoute.LOGIN) {
                popUpTo(0) { inclusive = true }
            }
            return
        }
        navController.navigate(validatedRoute) {
            launchSingleTop = true
        }
    }

    /**
     * Returns the route to actually start on, given a route requested via [EXTRA_ROUTE]:
     * - `null` if the requested route requires an authenticated session and the DB is empty
     *   (caller should fall back to [AppRoute.SPLASH] or force-route to [AppRoute.LOGIN]).
     * - The same route otherwise.
     *
     * Public routes (Login, Splash) are always allowed; everything else requires both a server
     * and a token in the DB.
     */
    private fun validateRouteForSession(route: String): String? {
        if (route !in KNOWN_ROUTES) return null
        // Public destinations — always allowed.
        if (route == AppRoute.SPLASH || route == AppRoute.LOGIN) return route

        // Strict 2s timeout: if Room is somehow stuck, fall back to "session invalid" rather than
        // hanging onCreate/onNewIntent and triggering ANR. Splash will then route the user
        // correctly once it can read the DB itself.
        //
        // runBlocking creates the coroutine that withTimeoutOrNull needs to suspend from;
        // withContext switches to Dispatchers.IO for the synchronous Room queries (AppDatabase
        // forbids main-thread queries).
        val (servers, tokens) = runBlocking {
            withTimeoutOrNull(2_000L) {
                withContext(Dispatchers.IO) {
                    val db = AppDatabase.getInstance(this@MainActivity)
                    Pair(db.serverDAO().getCountSync(), db.tokenDAO().getCount())
                }
            }
        } ?: Pair(0, 0)
        return if (servers > 0 && tokens > 0) route else null
    }

    companion object {
        private const val EXTRA_ROUTE = "route"

        private val KNOWN_ROUTES = setOf(
            AppRoute.SPLASH,
            AppRoute.LOGIN,
            AppRoute.UPDATE_TOKEN,
            AppRoute.LOGS,
            AppRoute.ROUTING_SETTINGS,
            AppRoute.PER_APP_VPN_MODE,
            AppRoute.BACKUP,
            AppRoute.BYPASS_METHODS,
            AppRoute.EXPERIMENTAL_SETTINGS,
            AppRoute.SETTINGS,
            AppRoute.HOME,
            AppRoute.TOKEN_MANAGEMENT,
            AppRoute.THEME_SETTINGS,
        )

        /**
         * Intent for launch points outside the Compose graph — with no `NavController` to call
         * directly — to open a specific [AppRoute] (e.g. `SniCheckerService`'s notification tap
         * `PendingIntent`).
         */
        @JvmStatic
        fun intentForRoute(context: Context, route: String): Intent =
            Intent(context, MainActivity::class.java).putExtra(EXTRA_ROUTE, route)
    }
}
