package org.fptn.vpn.ui.common

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.LocaleListCompat
import org.fptn.vpn.enums.AppLanguage
import org.fptn.vpn.utils.NotificationUtils
import org.fptn.vpn.utils.SharedPrefUtils
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Global app language state, mirroring [org.fptn.vpn.ui.theme.FontScaleState] and
 * [CountryFlagsState]. The selected language is persisted in SharedPreferences and applied
 * immediately through the platform LocaleManager (API 33+) or AppCompatDelegate (older APIs).
 *
 * Loaded once in [org.fptn.vpn.App.onCreate] before MainActivity starts.
 * After importing settings from a backup, [load] must be called manually.
 */
object AppLanguageState {
    var language: AppLanguage by mutableStateOf(AppLanguage.SYSTEM)
        private set

    private val languageChangeListeners = CopyOnWriteArraySet<Runnable>()

    fun addLanguageChangeListener(listener: Runnable) {
        languageChangeListeners.add(listener)
    }

    fun removeLanguageChangeListener(listener: Runnable) {
        languageChangeListeners.remove(listener)
    }

    fun load(context: Context) {
        val saved = SharedPrefUtils.getAppLanguage(context)
        runOnMain {
            language = saved
            applyLocales(context.applicationContext, saved)
        }
    }

    fun set(context: Context, value: AppLanguage) {
        SharedPrefUtils.saveAppLanguage(context, value)
        runOnMain {
            language = value
            applyLocales(context.applicationContext, value)
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            Handler(Looper.getMainLooper()).post(block)
        }
    }

    private fun applyLocales(context: Context, value: AppLanguage) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            applyLocalesApi33(context, value)
        } else {
            AppCompatDelegate.setApplicationLocales(value.toLocaleListCompat())
        }
        NotificationUtils.refreshNotificationsForLanguageChange(context)
        languageChangeListeners.forEach { it.run() }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun applyLocalesApi33(context: Context, value: AppLanguage) {
        val localeManager = context.getSystemService(LocaleManager::class.java)
        if (localeManager == null) {
            AppCompatDelegate.setApplicationLocales(value.toLocaleListCompat())
            return
        }
        val locales = if (value == AppLanguage.SYSTEM) {
            LocaleList.getEmptyLocaleList()
        } else {
            LocaleList.forLanguageTags(value.languageTag)
        }
        localeManager.setApplicationLocales(locales)
    }

    private fun AppLanguage.toLocaleListCompat(): LocaleListCompat =
        if (this == AppLanguage.SYSTEM) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(languageTag)
        }
}
