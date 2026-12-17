package org.fptn.vpn.ui.common

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.fptn.vpn.utils.SharedPrefUtils

/**
 * Global "Hide share button" state, mirroring [org.fptn.vpn.ui.theme.FontScaleState]: a
 * Compose state singleton, so any `@Composable` reading [hidden] (each screen's
 * [BottomNavBar]) subscribes to it. When the user flips the switch in Additional settings,
 * the Share item hides and reappears immediately on that screen — without navigating away.
 *
 * Loaded once in [org.fptn.vpn.App.onCreate] when the app starts.
 * After importing settings from a backup, [load] must be called manually.
 */
object ShareButtonState {
    var hidden: Boolean by mutableStateOf(false)
        private set

    /**
     * Loads the value from SharedPreferences. Safe to call multiple times.
     */
    fun load(context: Context) {
        hidden = SharedPrefUtils.getHideShareButton(context)
    }

    /**
     * Updates the flag in both the state and SharedPreferences.
     * All Composable functions that read [hidden] will automatically recompose.
     */
    fun set(context: Context, value: Boolean) {
        hidden = value
        SharedPrefUtils.saveHideShareButton(context, value)
    }
}
