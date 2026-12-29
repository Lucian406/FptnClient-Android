package org.fptn.vpn.ui.theme

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.fptn.vpn.R
import org.fptn.vpn.utils.AppLocaleUtils
import org.fptn.vpn.utils.SharedPrefUtils
import java.util.UUID

/**
 * Global app theme state. Mirrors [org.fptn.vpn.ui.common.AppLanguageState] and
 * [FontScaleState]: loaded in App.onCreate, reactive through Compose snapshot state, and
 * persisted immediately on every change. Custom themes are stored as JSON in SharedPreferences
 * and included in settings backup export/import.
 */
object ThemeState {
    const val DEFAULT_THEME_ID = "default"
    const val MAX_THEME_NAME_LENGTH = 48

    var selectedThemeId: String by mutableStateOf(DEFAULT_THEME_ID)
        private set

    var customThemes: List<ThemeDefinition> by mutableStateOf(emptyList())
        private set

    val currentTheme: ThemeDefinition
        get() = resolveTheme(selectedThemeId)

    val allThemes: List<ThemeDefinition>
        get() = BuiltInThemes + customThemes

    fun resolveTheme(id: String): ThemeDefinition =
        BuiltInThemes.firstOrNull { it.id == id }
            ?: customThemes.firstOrNull { it.id == id }
            ?: DefaultTheme

    fun load(context: Context) {
        val appContext = context.applicationContext
        val savedSelected = SharedPrefUtils.getSelectedThemeId(appContext)
        val savedCustom = decodeCustomThemes(SharedPrefUtils.getCustomThemesJson(appContext))
        val validSelected = BuiltInThemes.any { it.id == savedSelected } ||
            savedCustom.any { it.id == savedSelected }
        val resolvedSelected = if (validSelected) savedSelected else DEFAULT_THEME_ID
        if (resolvedSelected != savedSelected) {
            SharedPrefUtils.saveSelectedThemeId(appContext, resolvedSelected)
        }
        runOnMain {
            customThemes = savedCustom
            selectedThemeId = resolvedSelected
        }
    }

    fun select(context: Context, id: String) {
        if (BuiltInThemes.none { it.id == id } && customThemes.none { it.id == id }) {
            return
        }
        selectedThemeId = id
        SharedPrefUtils.saveSelectedThemeId(context.applicationContext, id)
    }

    fun createCustom(context: Context, colors: ThemeColors, name: String): String {
        val normalized = normalizeThemeName(name).ifEmpty {
            normalizeThemeName(AppLocaleUtils.localizedContext(context).getString(R.string.theme_new_default_name, 1))
        }
        val id = "custom_" + UUID.randomUUID().toString().replace("-", "")
        val theme = ThemeDefinition(id = id, customName = normalized, colors = colors)
        customThemes = customThemes + theme
        persistCustomThemes(context)
        select(context, id)
        return id
    }

    fun copyBuiltIn(context: Context, base: ThemeDefinition, baseDisplayName: String): String {
        val baseName = AppLocaleUtils.localizedContext(context)
            .getString(R.string.theme_default_copy_name, baseDisplayName)
        val name = uniqueCustomName(baseName)
        return createCustom(context, base.colors, name)
    }

    fun createNewFromCurrent(context: Context): String {
        val name = uniqueNewThemeName(context)
        return createCustom(context, currentTheme.colors, name)
    }

    fun renameCustom(context: Context, id: String, rawName: String): Boolean {
        val normalized = normalizeThemeName(rawName)
        if (normalized.isEmpty()) {
            return false
        }
        var found = false
        val updated = customThemes.map { theme ->
            if (theme.id == id) {
                found = true
                if (theme.customName == normalized) theme else theme.copy(customName = normalized)
            } else {
                theme
            }
        }
        if (!found) {
            return false
        }
        customThemes = updated
        persistCustomThemes(context)
        return true
    }

    fun updateCustomColors(context: Context, id: String, colors: ThemeColors) {
        var found = false
        val updated = customThemes.map { theme ->
            if (theme.id == id) {
                found = true
                theme.copy(colors = colors)
            } else {
                theme
            }
        }
        if (!found) {
            return
        }
        customThemes = updated
        persistCustomThemes(context)
    }

    fun resetCustomColors(context: Context, id: String) {
        updateCustomColors(context, id, DefaultThemeColors)
    }

    fun deleteCustom(context: Context, id: String) {
        if (customThemes.none { it.id == id }) {
            return
        }
        val wasSelected = selectedThemeId == id
        customThemes = customThemes.filterNot { it.id == id }
        persistCustomThemes(context)
        if (wasSelected) {
            select(context, DEFAULT_THEME_ID)
        }
    }

    fun limitThemeNameInput(raw: String): String {
        val flattened = raw.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        if (flattened.codePointCount(0, flattened.length) <= MAX_THEME_NAME_LENGTH) {
            return flattened
        }
        val end = flattened.offsetByCodePoints(0, MAX_THEME_NAME_LENGTH)
        return flattened.substring(0, end)
    }

    fun normalizeThemeName(raw: String): String =
        limitThemeNameInput(raw).trim()

    private fun uniqueNewThemeName(context: Context): String {
        var index = 1
        while (true) {
            val candidate = normalizeThemeName(
                AppLocaleUtils.localizedContext(context).getString(R.string.theme_new_default_name, index),
            )
            if (customThemes.none { it.customName.equals(candidate, ignoreCase = true) }) {
                return candidate
            }
            index++
        }
    }

    private fun uniqueCustomName(rawBase: String): String {
        val base = normalizeThemeName(rawBase)
        if (customThemes.none { it.customName.equals(base, ignoreCase = true) }) {
            return base
        }
        var index = 2
        while (true) {
            val suffix = " $index"
            val maxBaseCodePoints = (MAX_THEME_NAME_LENGTH - suffix.length).coerceAtLeast(1)
            val truncatedBase = if (base.codePointCount(0, base.length) > maxBaseCodePoints) {
                base.substring(0, base.offsetByCodePoints(0, maxBaseCodePoints))
            } else {
                base
            }
            val candidate = normalizeThemeName(truncatedBase + suffix)
            if (customThemes.none { it.customName.equals(candidate, ignoreCase = true) }) {
                return candidate
            }
            index++
        }
    }

    private fun persistCustomThemes(context: Context) {
        SharedPrefUtils.saveCustomThemesJson(context.applicationContext, encodeCustomThemes(customThemes))
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            Handler(Looper.getMainLooper()).post(block)
        }
    }

    private data class StoredTheme(
        val id: String? = null,
        val name: String? = null,
        val background: Long? = null,
        val card: Long? = null,
        val textPrimary: Long? = null,
        val textSecondary: Long? = null,
        val hint: Long? = null,
        val accent: Long? = null,
        val onAccent: Long? = null,
        val focus: Long? = null,
        val inputBackground: Long? = null,
        val inputText: Long? = null,
        val placeholder: Long? = null,
        val secondaryButton: Long? = null,
    )

    private fun encodeCustomThemes(themes: List<ThemeDefinition>): String {
        val stored = themes.map { theme ->
            val c = theme.colors
            StoredTheme(
                id = theme.id,
                name = theme.customName,
                background = c.background.toThemeArgbLong(),
                card = c.card.toThemeArgbLong(),
                textPrimary = c.textPrimary.toThemeArgbLong(),
                textSecondary = c.textSecondary.toThemeArgbLong(),
                hint = c.hint.toThemeArgbLong(),
                accent = c.accent.toThemeArgbLong(),
                onAccent = c.onAccent.toThemeArgbLong(),
                focus = c.focus.toThemeArgbLong(),
                inputBackground = c.inputBackground.toThemeArgbLong(),
                inputText = c.inputText.toThemeArgbLong(),
                placeholder = c.placeholder.toThemeArgbLong(),
                secondaryButton = c.secondaryButton.toThemeArgbLong(),
            )
        }
        return Gson().toJson(stored)
    }

    private fun decodeCustomThemes(json: String?): List<ThemeDefinition> {
        if (json.isNullOrBlank()) {
            return emptyList()
        }
        return try {
            val type = object : TypeToken<List<StoredTheme>>() {}.type
            val stored: List<StoredTheme>? = Gson().fromJson(json, type)
            val seen = HashSet<String>()
            stored.orEmpty().mapNotNull { item ->
                val id = item.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                if (BuiltInThemes.any { it.id == id } || !seen.add(id)) {
                    return@mapNotNull null
                }
                val name = normalizeThemeName(item.name.orEmpty())
                if (name.isEmpty()) {
                    return@mapNotNull null
                }
                val colors = ThemeColors(
                    background = colorFromThemeArgbLong(item.background) ?: DefaultThemeColors.background,
                    card = colorFromThemeArgbLong(item.card) ?: DefaultThemeColors.card,
                    textPrimary = colorFromThemeArgbLong(item.textPrimary) ?: DefaultThemeColors.textPrimary,
                    textSecondary = colorFromThemeArgbLong(item.textSecondary) ?: DefaultThemeColors.textSecondary,
                    hint = colorFromThemeArgbLong(item.hint) ?: DefaultThemeColors.hint,
                    accent = colorFromThemeArgbLong(item.accent) ?: DefaultThemeColors.accent,
                    onAccent = colorFromThemeArgbLong(item.onAccent) ?: DefaultThemeColors.onAccent,
                    focus = colorFromThemeArgbLong(item.focus) ?: DefaultThemeColors.focus,
                    inputBackground = colorFromThemeArgbLong(item.inputBackground) ?: DefaultThemeColors.inputBackground,
                    inputText = colorFromThemeArgbLong(item.inputText) ?: DefaultThemeColors.inputText,
                    placeholder = colorFromThemeArgbLong(item.placeholder) ?: DefaultThemeColors.placeholder,
                    secondaryButton = colorFromThemeArgbLong(item.secondaryButton) ?: DefaultThemeColors.secondaryButton,
                )
                ThemeDefinition(id = id, customName = name, colors = colors)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}

@Composable
fun ThemeDefinition.displayName(): String =
    customName ?: stringResource(nameRes ?: R.string.theme_default_name)
