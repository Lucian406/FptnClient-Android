package org.fptn.vpn.ui.common

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.fptn.vpn.utils.CountryFlags
import org.fptn.vpn.utils.SharedPrefUtils

/**
 * Global "Show country flags" state, mirroring [org.fptn.vpn.ui.theme.FontScaleState] and
 * [ShareButtonState]: a Compose state singleton, so server rows recompose immediately when the
 * switch is flipped in Additional settings. [CountryFlags] is also kept in sync for non-Compose
 * callers such as [org.fptn.vpn.database.entity.ServerEntity.getServerInfo] (notifications/logs).
 *
 * Loaded once in [org.fptn.vpn.App.onCreate] when the app starts.
 * After importing settings from a backup, [load] must be called manually.
 */
object CountryFlagsState {
    var showFlags: Boolean by mutableStateOf(true)
        private set

    fun load(context: Context) {
        val value = SharedPrefUtils.getShowCountryFlags(context)
        showFlags = value
        CountryFlags.setFlagsEnabled(value)
    }

    fun set(context: Context, value: Boolean) {
        showFlags = value
        CountryFlags.setFlagsEnabled(value)
        SharedPrefUtils.saveShowCountryFlags(context, value)
    }
}
