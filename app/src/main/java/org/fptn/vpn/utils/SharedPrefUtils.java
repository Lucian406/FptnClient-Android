/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Website: https://fptn.org
 */

package org.fptn.vpn.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.R;
import org.fptn.vpn.core.common.Constants;
import org.fptn.vpn.database.entity.ServerEntity;
import org.fptn.vpn.enums.AppLanguage;
import org.fptn.vpn.enums.BypassCensorshipMethod;
import org.fptn.vpn.enums.ConnectionStrategy;
import org.fptn.vpn.enums.DomainCheckStrategy;
import org.fptn.vpn.enums.ModePriority;
import org.fptn.vpn.enums.PerAppSortMode;
import org.fptn.vpn.enums.PerAppVpnMode;
import org.fptn.vpn.enums.SniSpoofingMode;
import org.fptn.vpn.network.DomainListStore;

import java.util.Objects;

public class SharedPrefUtils {
    private static final String TAG = SharedPrefUtils.class.getSimpleName();
    private static final String LAST_ERROR_NOTIFICATION_DESCRIPTOR_PREF_KEY = "last_error_notification_descriptor";
    private static final String LAST_SNI_RESULT_FOUND_PREF_KEY = "last_sni_result_found";
    private static final String LAST_SNI_RESULT_SNI_PREF_KEY = "last_sni_result_sni";
    private static final String LAST_GEO_UPDATE_SUCCESS_PREF_KEY = "last_geo_update_success";
    private static final String LAST_GEO_UPDATE_ERROR_CODE_PREF_KEY = "last_geo_update_error_code";
    private static final String SELECTED_THEME_PREF_KEY = "selected_theme_id";
    private static final String CUSTOM_THEMES_PREF_KEY = "custom_themes_json";
    private static final String LAST_SELECTED_SERVER_SNAPSHOT_ID_PREF_KEY = "LAST_SELECTED_SERVER_SNAPSHOT_ID_V1";
    private static final String LAST_SELECTED_SERVER_SNAPSHOT_NAME_PREF_KEY = "LAST_SELECTED_SERVER_SNAPSHOT_NAME_V1";
    private static final String LAST_SELECTED_SERVER_SNAPSHOT_COUNTRY_PREF_KEY = "LAST_SELECTED_SERVER_SNAPSHOT_COUNTRY_V1";
    private static final String LAST_SELECTED_SERVER_SNAPSHOT_CENSURED_PREF_KEY = "LAST_SELECTED_SERVER_SNAPSHOT_CENSURED_V1";
    private static final String LAST_SELECTED_SERVER_SNAPSHOT_FAVORITE_PREF_KEY = "LAST_SELECTED_SERVER_SNAPSHOT_FAVORITE_V1";

    /* SNI */
    public static String getSniHostname(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getString(Constants.CURRENT_SNI_SHARED_PREF_KEY,
                AppLocaleUtils.localizedContext(context).getString(R.string.default_sni));
    }

    public static void saveSniHostname(Context context, String newSni) {
        if (newSni != null && !newSni.isBlank()) {
            SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
            sharedPreferences.edit().putString(Constants.CURRENT_SNI_SHARED_PREF_KEY, newSni).apply();
            XLog.tag(TAG).d("Saved " + Constants.CURRENT_SNI_SHARED_PREF_KEY + " = " + newSni);
        }
    }

    /* THEMES */
    public static String getSelectedThemeId(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getString(SELECTED_THEME_PREF_KEY, "default");
    }

    public static void saveSelectedThemeId(Context context, String themeId) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(SELECTED_THEME_PREF_KEY, themeId).apply();
    }

    public static String getCustomThemesJson(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getString(CUSTOM_THEMES_PREF_KEY, "[]");
    }

    public static void saveCustomThemesJson(Context context, String json) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(CUSTOM_THEMES_PREF_KEY, json != null ? json : "[]").apply();
    }

    /* NOTIFICATIONS */
    public static void saveLastErrorNotificationDescriptor(Context context, String descriptor) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        if (descriptor == null) {
            sharedPreferences.edit().remove(LAST_ERROR_NOTIFICATION_DESCRIPTOR_PREF_KEY).apply();
        } else {
            sharedPreferences.edit().putString(LAST_ERROR_NOTIFICATION_DESCRIPTOR_PREF_KEY, descriptor).apply();
        }
    }

    public static String getLastErrorNotificationDescriptor(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getString(LAST_ERROR_NOTIFICATION_DESCRIPTOR_PREF_KEY, null);
    }

    public static void clearLastErrorNotificationDescriptor(Context context) {
        saveLastErrorNotificationDescriptor(context, null);
    }

    public static void saveLastSniResultNotification(Context context, boolean found, String sni) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit()
                .putBoolean(LAST_SNI_RESULT_FOUND_PREF_KEY, found);
        if (sni != null) {
            editor.putString(LAST_SNI_RESULT_SNI_PREF_KEY, sni);
        } else {
            editor.remove(LAST_SNI_RESULT_SNI_PREF_KEY);
        }
        editor.apply();
    }

    public static void clearLastSniResultNotification(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit()
                .remove(LAST_SNI_RESULT_FOUND_PREF_KEY)
                .remove(LAST_SNI_RESULT_SNI_PREF_KEY)
                .apply();
    }

    public static boolean hasLastSniResultNotification(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.contains(LAST_SNI_RESULT_FOUND_PREF_KEY);
    }

    public static boolean getLastSniResultFound(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(LAST_SNI_RESULT_FOUND_PREF_KEY, false);
    }

    public static String getLastSniResultSni(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getString(LAST_SNI_RESULT_SNI_PREF_KEY, null);
    }

    public static void saveLastGeoUpdateNotification(Context context, boolean success, String errorCode) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit()
                .putBoolean(LAST_GEO_UPDATE_SUCCESS_PREF_KEY, success);
        if (errorCode != null) {
            editor.putString(LAST_GEO_UPDATE_ERROR_CODE_PREF_KEY, errorCode);
        } else {
            editor.remove(LAST_GEO_UPDATE_ERROR_CODE_PREF_KEY);
        }
        editor.apply();
    }

    public static boolean hasLastGeoUpdateNotification(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.contains(LAST_GEO_UPDATE_SUCCESS_PREF_KEY);
    }

    public static boolean getLastGeoUpdateSuccess(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(LAST_GEO_UPDATE_SUCCESS_PREF_KEY, false);
    }

    public static String getLastGeoUpdateErrorCode(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getString(LAST_GEO_UPDATE_ERROR_CODE_PREF_KEY, null);
    }

    public static int getNotificationChannelVersion(Context context, String channelVersionTag) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getInt(channelVersionTag, 0);
    }

    public static void saveNotificationChannelVersion(Context context, String channelVersionTag, int version) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putInt(channelVersionTag, version).apply();
        XLog.tag(TAG).d("Saved " + channelVersionTag + " = " + version);
    }

    public static boolean isBatteryOptimizationRequested(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.BATTERY_OPTIMIZATION_REQUESTED_SHARED_PREF_KEY, false);
    }

    public static void saveBatteryOptimizationRequested(Context context, boolean requested) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.BATTERY_OPTIMIZATION_REQUESTED_SHARED_PREF_KEY, requested).apply();
        XLog.tag(TAG).d("Saved " + Constants.BATTERY_OPTIMIZATION_REQUESTED_SHARED_PREF_KEY + " = " + requested);
    }

    // Xiaomi "lock in Security" can't be read back from the OS, so we remember once the user has
    // opened it and treat the step as handled from then on.
    public static boolean isXiaomiPinDone(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.XIAOMI_PIN_DONE_SHARED_PREF_KEY, false);
    }

    public static void saveXiaomiPinDone(Context context, boolean done) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.XIAOMI_PIN_DONE_SHARED_PREF_KEY, done).apply();
        XLog.tag(TAG).d("Saved " + Constants.XIAOMI_PIN_DONE_SHARED_PREF_KEY + " = " + done);
    }

    /* QUICK SETTINGS TILE */
    public static boolean isQuickSettingsTileRequested(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.QUICK_SETTINGS_TILE_REQUESTED_SHARED_PREF_KEY, false);
    }

    public static void saveQuickSettingsTileRequested(Context context, boolean added) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.QUICK_SETTINGS_TILE_REQUESTED_SHARED_PREF_KEY, added).apply();
        XLog.tag(TAG).d("Saved " + Constants.QUICK_SETTINGS_TILE_REQUESTED_SHARED_PREF_KEY + " = " + added);
    }

    /* EXPERIMENTAL FEATURES */
    /* FAVORITES */
    public static boolean getFavoritesEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.FAVORITES_ENABLED_SHARED_PREF_KEY, false);
    }

    public static void saveFavoritesEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.FAVORITES_ENABLED_SHARED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.FAVORITES_ENABLED_SHARED_PREF_KEY + " = " + enabled);
    }

    public static boolean getAutoFavoritesEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.AUTO_FAVORITES_ENABLED_SHARED_PREF_KEY, false);
    }

    public static void saveAutoFavoritesEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.AUTO_FAVORITES_ENABLED_SHARED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.AUTO_FAVORITES_ENABLED_SHARED_PREF_KEY + " = " + enabled);
    }

    public static boolean getAutoFallbackFavoritesEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.AUTO_FALLBACK_FAVORITES_ENABLED_PREF_KEY, false);
    }

    public static void saveAutoFallbackFavoritesEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.AUTO_FALLBACK_FAVORITES_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.AUTO_FALLBACK_FAVORITES_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static boolean getReconnectOnChangeNetworkTypeEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.RECONNECT_ON_CHANGE_NETWORK_TYPE_ENABLED_SHARED_PREF_KEY, true);
    }

    public static void saveReconnectOnChangeNetworkTypeEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.RECONNECT_ON_CHANGE_NETWORK_TYPE_ENABLED_SHARED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.RECONNECT_ON_CHANGE_NETWORK_TYPE_ENABLED_SHARED_PREF_KEY + " = " + enabled);
    }

    public static boolean getReconnectOnChangeIPEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.RECONNECT_ON_CHANGE_IP_ENABLED_SHARED_PREF_KEY, true);
    }

    public static void saveReconnectOnChangeIPEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.RECONNECT_ON_CHANGE_IP_ENABLED_SHARED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.RECONNECT_ON_CHANGE_IP_ENABLED_SHARED_PREF_KEY + " = " + enabled);
    }

    public static int getReconnectAttemptsCount(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getInt(Constants.RECONNECT_ATTEMPTS_COUNT_SHARED_PREF_KEY, 35);
    }

    public static void saveReconnectAttemptsCount(Context context, int count) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putInt(Constants.RECONNECT_ATTEMPTS_COUNT_SHARED_PREF_KEY, count).apply();
        XLog.tag(TAG).d("Saved " + Constants.RECONNECT_ATTEMPTS_COUNT_SHARED_PREF_KEY + " = " + count);
    }


    public static int getDelayBetweenReconnect(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getInt(Constants.RECONNECT_DELAY_BETWEEN_SHARED_PREF_KEY, 1);
    }

    public static void saveDelayBetweenReconnect(Context context, int delayInSeconds) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putInt(Constants.RECONNECT_DELAY_BETWEEN_SHARED_PREF_KEY, delayInSeconds).apply();
        XLog.tag(TAG).d("Saved " + Constants.RECONNECT_DELAY_BETWEEN_SHARED_PREF_KEY + " = " + delayInSeconds);
    }

    public static boolean getResetSelectedServerEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.RESET_SELECTED_SERVER_PREF_KEY, true);
    }

    public static void saveResetSelectedServerEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.RESET_SELECTED_SERVER_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.RESET_SELECTED_SERVER_PREF_KEY + " = " + enabled);
    }

    public static boolean getResetSelectedServerOnExceptionEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.RESET_SELECTED_SERVER_ON_EXCEPTION_PREF_KEY, false);
    }

    public static void saveResetSelectedServerOnExceptionEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.RESET_SELECTED_SERVER_ON_EXCEPTION_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.RESET_SELECTED_SERVER_ON_EXCEPTION_PREF_KEY + " = " + enabled);
    }

    public static boolean getAutoFallbackEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.AUTO_FALLBACK_ENABLED_PREF_KEY, true);
    }

    public static void saveAutoFallbackEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.AUTO_FALLBACK_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.AUTO_FALLBACK_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static int getAutoFallbackThreshold(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getInt(Constants.AUTO_FALLBACK_THRESHOLD_PREF_KEY, 15);
    }

    public static void saveAutoFallbackThreshold(Context context, int count) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putInt(Constants.AUTO_FALLBACK_THRESHOLD_PREF_KEY, count).apply();
        XLog.tag(TAG).d("Saved " + Constants.AUTO_FALLBACK_THRESHOLD_PREF_KEY + " = " + count);
    }

    public static BypassCensorshipMethod getBypassCensorshipMethod(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        String methodName = sharedPreferences.getString(Constants.BYPASS_CENSORSHIP_METHOD_SHARED_PREF_KEY, null);
        for (BypassCensorshipMethod value : BypassCensorshipMethod.values()) {
            if (Objects.equals(methodName, value.name())) {
                return value;
            }
        }
        return BypassCensorshipMethod.TLS_OBFUSCATION;
    }

    public static void saveBypassCensorshipMethod(Context context, BypassCensorshipMethod method) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(Constants.BYPASS_CENSORSHIP_METHOD_SHARED_PREF_KEY, method.toString()).apply();
        XLog.tag(TAG).d("Saved " + Constants.BYPASS_CENSORSHIP_METHOD_SHARED_PREF_KEY + " = " + method);
    }


    public static SniSpoofingMode getSniSpoofingMode(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        String modeName = sharedPreferences.getString(Constants.SNI_SPOOFING_MODE_SHARED_PREF_KEY, null);
        for (SniSpoofingMode value : SniSpoofingMode.values()) {
            if (Objects.equals(modeName, value.name())) {
                return value;
            }
        }
        return SniSpoofingMode.SNI_REALITY_YANDEX_26_4;
    }

    public static void saveSniSpoofingMode(Context context, SniSpoofingMode mode) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(Constants.SNI_SPOOFING_MODE_SHARED_PREF_KEY, mode.toString()).apply();
        XLog.tag(TAG).d("Saved " + Constants.SNI_SPOOFING_MODE_SHARED_PREF_KEY + " = " + mode);
    }

    public static ConnectionStrategy getConnectionStrategy(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        String strategyName = sharedPreferences.getString(Constants.CONNECTION_STRATEGY_SHARED_PREF_KEY, null);
        for (ConnectionStrategy value : ConnectionStrategy.values()) {
            if (Objects.equals(strategyName, value.name())) {
                return value;
            }
        }
        return ConnectionStrategy.ROLLING_TUNNEL;
    }

    public static void saveConnectionStrategy(Context context, ConnectionStrategy strategy) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(Constants.CONNECTION_STRATEGY_SHARED_PREF_KEY, strategy.toString()).apply();
        XLog.tag(TAG).d("Saved " + Constants.CONNECTION_STRATEGY_SHARED_PREF_KEY + " = " + strategy);
    }

    /* Per-app VPN settings */
    public static PerAppVpnMode getPerAppVPNMode(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        String modeName = sharedPreferences.getString(Constants.PER_APP_VPN_MODE_SHARED_PREF_KEY, null);
        for (PerAppVpnMode value : PerAppVpnMode.values()) {
            if (value != PerAppVpnMode.OFF && Objects.equals(modeName, value.name())) {
                return value;
            }
        }
        return PerAppVpnMode.EXCEPT_DISALLOWED;
    }

    public static void savePerAppVPNMode(Context context, PerAppVpnMode perAppVPNMode) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(Constants.PER_APP_VPN_MODE_SHARED_PREF_KEY, perAppVPNMode.toString()).apply();
        XLog.tag(TAG).d("Saved " + Constants.PER_APP_VPN_MODE_SHARED_PREF_KEY + " = " + perAppVPNMode);
    }

    public static boolean getShowSystemApps(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.SHOW_SYSTEM_APPS_SHARED_PREF_KEY, false);
    }

    public static void saveShowSystemApps(Context context, boolean show) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.SHOW_SYSTEM_APPS_SHARED_PREF_KEY, show).apply();
        XLog.tag(TAG).d("Saved " + Constants.SHOW_SYSTEM_APPS_SHARED_PREF_KEY + " = " + show);
    }

    public static PerAppSortMode getPerAppSortMode(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        String sortModeName = sharedPreferences.getString(Constants.PER_APP_SORT_MODE_SHARED_PREF_KEY, null);
        for (PerAppSortMode value : PerAppSortMode.values()) {
            if (Objects.equals(sortModeName, value.name())) {
                return value;
            }
        }
        return PerAppSortMode.ENABLED_FIRST;
    }

    public static void savePerAppSortMode(Context context, PerAppSortMode sortMode) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(Constants.PER_APP_SORT_MODE_SHARED_PREF_KEY, sortMode.name()).apply();
        XLog.tag(TAG).d("Saved " + Constants.PER_APP_SORT_MODE_SHARED_PREF_KEY + " = " + sortMode);
    }

    /* App language */
    public static AppLanguage getAppLanguage(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        String languageName = sharedPreferences.getString(Constants.APP_LANGUAGE_SHARED_PREF_KEY, null);
        for (AppLanguage value : AppLanguage.values()) {
            if (Objects.equals(languageName, value.name())) {
                return value;
            }
        }
        return AppLanguage.SYSTEM;
    }

    public static void saveAppLanguage(Context context, AppLanguage appLanguage) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(Constants.APP_LANGUAGE_SHARED_PREF_KEY, appLanguage.name()).apply();
        XLog.tag(TAG).d("Saved " + Constants.APP_LANGUAGE_SHARED_PREF_KEY + " = " + appLanguage);
    }

    /* Share button visibility (bottom navigation bar) */
    public static boolean getHideShareButton(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.HIDE_SHARE_BUTTON_PREF_KEY, false);
    }

    public static void saveHideShareButton(Context context, boolean hide) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.HIDE_SHARE_BUTTON_PREF_KEY, hide).apply();
        XLog.tag(TAG).d("Saved " + Constants.HIDE_SHARE_BUTTON_PREF_KEY + " = " + hide);
    }

    /* Ad blocking */
    public static boolean getAdBlockEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.AD_BLOCK_ENABLED_PREF_KEY, true);
    }

    public static void saveAdBlockEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.AD_BLOCK_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.AD_BLOCK_ENABLED_PREF_KEY + " = " + enabled);
    }

    /* Blacklist mode */
    public static boolean getBlacklistModeEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.BLACKLIST_MODE_ENABLED_PREF_KEY, false);
    }

    public static void saveBlacklistModeEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.BLACKLIST_MODE_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.BLACKLIST_MODE_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static boolean getBlacklistDomainsRulesEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.BLACKLIST_DOMAINS_RULES_ENABLED_PREF_KEY, false);
    }

    public static void saveBlacklistDomainsRulesEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.BLACKLIST_DOMAINS_RULES_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.BLACKLIST_DOMAINS_RULES_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static String getBlacklistDomains(Context context) {
        return DomainListStore.readText(context, DomainListStore.ListId.BLACKLIST);
    }

    public static void saveBlacklistDomains(Context context, String domains) {
        DomainListStore.writeText(context, DomainListStore.ListId.BLACKLIST, domains);
        XLog.tag(TAG).d("Saved " + Constants.BLACKLIST_DOMAINS_PREF_KEY + " [chars=%d]",
                domains != null ? domains.length() : 0);
    }

    public static boolean getBlacklistAdvancedModeEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return getBooleanWithLegacyMigration(
                sharedPreferences,
                Constants.BLACKLIST_ADVANCED_MODE_PREF_KEY,
                Constants.LEGACY_DOMAIN_BLACKLIST_ADVANCED_MODE_PREF_KEY,
                false);
    }

    public static void saveBlacklistAdvancedModeEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.BLACKLIST_ADVANCED_MODE_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.BLACKLIST_ADVANCED_MODE_PREF_KEY + " = " + enabled);
    }

    private static boolean getBooleanWithLegacyMigration(
            SharedPreferences sharedPreferences,
            String key,
            String legacyKey,
            boolean defaultValue) {
        if (sharedPreferences.contains(key)) {
            return sharedPreferences.getBoolean(key, defaultValue);
        }
        if (sharedPreferences.contains(legacyKey)) {
            boolean value = sharedPreferences.getBoolean(legacyKey, defaultValue);
            sharedPreferences.edit().putBoolean(key, value).remove(legacyKey).apply();
            return value;
        }
        return defaultValue;
    }

    /* System Private DNS detection (for custom DNS and blacklist hints) */

    // Android 9+ stores the Private DNS mode as "off", "opportunistic" or
    // "hostname" (some OEMs/older builds used "on" for strict mode). Strict
    // mode routes DNS through DoT to the configured hostname, bypassing the
    // VPN's DNS servers; opportunistic mode may fall back to plain DNS.
    public static String getPrivateDnsMode(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return "off";   // the setting does not exist before Android 9
        }
        try {
            String mode = Settings.Global.getString(context.getContentResolver(), "private_dns_mode");
            if (mode == null || mode.isEmpty()) {
                return "opportunistic";
            }
            return mode;
        } catch (Exception e) {
            XLog.tag(TAG).w("Failed to read private DNS mode: %s", e.getMessage());
            return "off";
        }
    }

    public static String getPrivateDnsSpecifier(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return null;
        }
        try {
            String specifier = Settings.Global.getString(context.getContentResolver(), "private_dns_specifier");
            if (specifier == null || specifier.trim().isEmpty()) {
                return null;
            }
            return specifier.trim();
        } catch (Exception e) {
            XLog.tag(TAG).w("Failed to read private DNS specifier: %s", e.getMessage());
            return null;
        }
    }

    public static boolean isStrictPrivateDnsEnabled(Context context) {
        String mode = getPrivateDnsMode(context);
        return "hostname".equals(mode) || "on".equals(mode);
    }

    /* Last selected server (survives screen recreation) */
    public static int getLastSelectedServerId(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getInt(Constants.LAST_SELECTED_SERVER_ID_PREF_KEY, Constants.SELECTED_SERVER_ID_AUTO);
    }

    public static void saveLastSelectedServerId(Context context, int serverId) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putInt(Constants.LAST_SELECTED_SERVER_ID_PREF_KEY, serverId).apply();
        if (serverId == Constants.SELECTED_SERVER_ID_AUTO) {
            saveLastSelectedServerSnapshot(context, ServerEntity.AUTO);
        }
        XLog.tag(TAG).d("Saved " + Constants.LAST_SELECTED_SERVER_ID_PREF_KEY + " = " + serverId);
    }

    public static void saveLastSelectedServer(Context context, ServerEntity server) {
        if (server == null) {
            return;
        }
        saveLastSelectedServerId(context, server.getId());
        saveLastSelectedServerSnapshot(context, server);
    }

    public static void saveLastSelectedServerSnapshot(Context context, ServerEntity server) {
        if (server == null) {
            return;
        }
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putInt(LAST_SELECTED_SERVER_SNAPSHOT_ID_PREF_KEY, server.getId());
        if (server.getId() == Constants.SELECTED_SERVER_ID_AUTO || server.IsAuto()) {
            editor.remove(LAST_SELECTED_SERVER_SNAPSHOT_NAME_PREF_KEY);
            editor.remove(LAST_SELECTED_SERVER_SNAPSHOT_COUNTRY_PREF_KEY);
            editor.remove(LAST_SELECTED_SERVER_SNAPSHOT_CENSURED_PREF_KEY);
            editor.remove(LAST_SELECTED_SERVER_SNAPSHOT_FAVORITE_PREF_KEY);
        } else {
            editor.putString(LAST_SELECTED_SERVER_SNAPSHOT_NAME_PREF_KEY, server.getName() == null ? "" : server.getName());
            editor.putString(LAST_SELECTED_SERVER_SNAPSHOT_COUNTRY_PREF_KEY, server.getCountryCode() == null ? "" : server.getCountryCode());
            editor.putBoolean(LAST_SELECTED_SERVER_SNAPSHOT_CENSURED_PREF_KEY, server.isCensured());
            editor.putBoolean(LAST_SELECTED_SERVER_SNAPSHOT_FAVORITE_PREF_KEY, server.isFavorite());
        }
        editor.apply();
    }

    public static ServerEntity getLastSelectedServerSnapshot(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        int snapshotId = sharedPreferences.getInt(LAST_SELECTED_SERVER_SNAPSHOT_ID_PREF_KEY, Integer.MIN_VALUE);
        if (snapshotId == Integer.MIN_VALUE) {
            return null;
        }
        if (snapshotId == Constants.SELECTED_SERVER_ID_AUTO) {
            return ServerEntity.AUTO;
        }
        String name = sharedPreferences.getString(LAST_SELECTED_SERVER_SNAPSHOT_NAME_PREF_KEY, null);
        if (name == null || name.isEmpty()) {
            return null;
        }
        String countryCode = sharedPreferences.getString(LAST_SELECTED_SERVER_SNAPSHOT_COUNTRY_PREF_KEY, null);
        if (countryCode != null && countryCode.isEmpty()) {
            countryCode = null;
        }
        return ServerEntity.builder()
                .id(snapshotId)
                .selected(false)
                .name(name)
                .username("")
                .host("")
                .port(0)
                .countryCode(countryCode)
                .censured(sharedPreferences.getBoolean(LAST_SELECTED_SERVER_SNAPSHOT_CENSURED_PREF_KEY, false))
                .tokenId(0)
                .sortIndex(0)
                .favorite(sharedPreferences.getBoolean(LAST_SELECTED_SERVER_SNAPSHOT_FAVORITE_PREF_KEY, false))
                .build();
    }

    public static void clearLastSelectedServerSnapshot(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit()
                .remove(LAST_SELECTED_SERVER_SNAPSHOT_ID_PREF_KEY)
                .remove(LAST_SELECTED_SERVER_SNAPSHOT_NAME_PREF_KEY)
                .remove(LAST_SELECTED_SERVER_SNAPSHOT_COUNTRY_PREF_KEY)
                .remove(LAST_SELECTED_SERVER_SNAPSHOT_CENSURED_PREF_KEY)
                .remove(LAST_SELECTED_SERVER_SNAPSHOT_FAVORITE_PREF_KEY)
                .apply();
    }

    /* App-wide font scale override (null = use system font scale) */
    public static boolean getUseSystemFontSize(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.USE_SYSTEM_FONT_SIZE_PREF_KEY, true);
    }

    public static void saveUseSystemFontSize(Context context, boolean useSystem) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.USE_SYSTEM_FONT_SIZE_PREF_KEY, useSystem).apply();
        XLog.tag(TAG).d("Saved " + Constants.USE_SYSTEM_FONT_SIZE_PREF_KEY + " = " + useSystem);
    }

    public static int getFontScaleIndex(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getInt(Constants.FONT_SCALE_PREF_KEY, Constants.FONT_SCALE_DEFAULT_INDEX);
    }

    public static void saveFontScaleIndex(Context context, int index) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putInt(Constants.FONT_SCALE_PREF_KEY, index).apply();
        XLog.tag(TAG).d("Saved " + Constants.FONT_SCALE_PREF_KEY + " = " + index);
    }

    /* Auto-start on boot */
    public static boolean getAutoStartOnBoot(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.AUTO_START_ON_BOOT_PREF_KEY, false);
    }

    public static void saveAutoStartOnBoot(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.AUTO_START_ON_BOOT_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.AUTO_START_ON_BOOT_PREF_KEY + " = " + enabled);
    }

    /* Keep device awake while VPN is connected */
    public static boolean getKeepDeviceAwake(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.KEEP_DEVICE_AWAKE_PREF_KEY, false);
    }

    public static void saveKeepDeviceAwake(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.KEEP_DEVICE_AWAKE_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.KEEP_DEVICE_AWAKE_PREF_KEY + " = " + enabled);
    }

    /* Token freshness reminder */

    public static long getTokenUpdatedDate(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        long value = sharedPreferences.getLong(Constants.TOKEN_UPDATED_DATE_PREF_KEY, 0L);
        if (value == 0L) {
            value = System.currentTimeMillis();
            sharedPreferences.edit().putLong(Constants.TOKEN_UPDATED_DATE_PREF_KEY, value).apply();
            XLog.tag(TAG).d("Saved " + Constants.TOKEN_UPDATED_DATE_PREF_KEY + " = " + value);
        }
        return value;
    }

    public static void saveTokenUpdatedDate(Context context, long millis) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putLong(Constants.TOKEN_UPDATED_DATE_PREF_KEY, millis).apply();
        XLog.tag(TAG).d("Saved " + Constants.TOKEN_UPDATED_DATE_PREF_KEY + " = " + millis);
    }

    /* Help dialog after failed connections */
    public static boolean getConnectFailedHelpEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.CONNECT_FAILED_HELP_ENABLED_PREF_KEY, true);
    }

    public static void saveConnectFailedHelpEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.CONNECT_FAILED_HELP_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.CONNECT_FAILED_HELP_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static int getConnectFailuresInRow(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getInt(Constants.CONNECT_FAILURES_IN_ROW_PREF_KEY, 0);
    }

    public static void saveConnectFailuresInRow(Context context, int count) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putInt(Constants.CONNECT_FAILURES_IN_ROW_PREF_KEY, count).apply();
        XLog.tag(TAG).d("Saved " + Constants.CONNECT_FAILURES_IN_ROW_PREF_KEY + " = " + count);
    }

    /* Remote exclusion lists (synced from GitHub, see RemoteExclusionListSync) */
    public static long getRemoteListsLastSyncDate(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getLong(Constants.REMOTE_LISTS_LAST_SYNC_DATE_PREF_KEY, 0L);
    }

    public static void saveRemoteListsLastSyncDate(Context context, long millis) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putLong(Constants.REMOTE_LISTS_LAST_SYNC_DATE_PREF_KEY, millis).apply();
        XLog.tag(TAG).d("Saved " + Constants.REMOTE_LISTS_LAST_SYNC_DATE_PREF_KEY + " = " + millis);
    }

    /* Custom DNS */
    private static final String LEGACY_CUSTOM_DNS_ENABLED_PREF_KEY = "CUSTOM_DNS_ENABLED_V1";

    private static void migrateLegacyCustomDns(SharedPreferences sharedPreferences) {
        if (!sharedPreferences.contains(LEGACY_CUSTOM_DNS_ENABLED_PREF_KEY)) {
            return;
        }
        if (!sharedPreferences.contains(Constants.CUSTOM_DNS_IPV4_ENABLED_PREF_KEY)) {
            boolean legacy = sharedPreferences.getBoolean(LEGACY_CUSTOM_DNS_ENABLED_PREF_KEY, false);
            SharedPreferences.Editor editor = sharedPreferences.edit()
                    .putBoolean(Constants.CUSTOM_DNS_IPV4_ENABLED_PREF_KEY, legacy)
                    .remove(LEGACY_CUSTOM_DNS_ENABLED_PREF_KEY);
            if (!sharedPreferences.contains(Constants.CUSTOM_DNS_VPN_ENABLED_PREF_KEY)) {
                editor.putBoolean(Constants.CUSTOM_DNS_VPN_ENABLED_PREF_KEY, legacy);
            }
            editor.apply();
        } else {
            sharedPreferences.edit().remove(LEGACY_CUSTOM_DNS_ENABLED_PREF_KEY).apply();
        }
    }

    public static boolean getCustomDnsVpnEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        migrateLegacyCustomDns(sharedPreferences);
        if (sharedPreferences.contains(Constants.CUSTOM_DNS_VPN_ENABLED_PREF_KEY)) {
            return sharedPreferences.getBoolean(Constants.CUSTOM_DNS_VPN_ENABLED_PREF_KEY, false);
        }
        boolean ipv4Enabled = sharedPreferences.getBoolean(Constants.CUSTOM_DNS_IPV4_ENABLED_PREF_KEY, false);
        sharedPreferences.edit().putBoolean(Constants.CUSTOM_DNS_VPN_ENABLED_PREF_KEY, ipv4Enabled).apply();
        return ipv4Enabled;
    }

    public static void saveCustomDnsVpnEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit()
                .putBoolean(Constants.CUSTOM_DNS_VPN_ENABLED_PREF_KEY, enabled);
        if (!enabled) {
            editor.putBoolean(Constants.CUSTOM_DNS_IPV4_ENABLED_PREF_KEY, false)
                    .putBoolean(Constants.CUSTOM_DNS_IPV6_ENABLED_PREF_KEY, false);
        }
        editor.apply();
        XLog.tag(TAG).d("Saved " + Constants.CUSTOM_DNS_VPN_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static boolean getCustomDnsIpv4Enabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        migrateLegacyCustomDns(sharedPreferences);
        return sharedPreferences.getBoolean(Constants.CUSTOM_DNS_IPV4_ENABLED_PREF_KEY, false);
    }

    public static void saveCustomDnsIpv4Enabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.CUSTOM_DNS_IPV4_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.CUSTOM_DNS_IPV4_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static String getCustomDnsIpv4(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getString(Constants.CUSTOM_DNS_IPV4_PREF_KEY, "");
    }

    public static void saveCustomDnsIpv4(Context context, String ipv4) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(Constants.CUSTOM_DNS_IPV4_PREF_KEY, ipv4).apply();
        XLog.tag(TAG).d("Saved " + Constants.CUSTOM_DNS_IPV4_PREF_KEY + " = " + ipv4);
    }

    public static boolean getCustomDnsIpv6Enabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.CUSTOM_DNS_IPV6_ENABLED_PREF_KEY, false);
    }

    public static void saveCustomDnsIpv6Enabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.CUSTOM_DNS_IPV6_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.CUSTOM_DNS_IPV6_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static String getCustomDnsIpv6(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getString(Constants.CUSTOM_DNS_IPV6_PREF_KEY, "");
    }

    public static void saveCustomDnsIpv6(Context context, String ipv6) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putString(Constants.CUSTOM_DNS_IPV6_PREF_KEY, ipv6).apply();
        XLog.tag(TAG).d("Saved " + Constants.CUSTOM_DNS_IPV6_PREF_KEY + " = " + ipv6);
    }

    /* Speed in notification */
    public static boolean getShowSpeedInNotification(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.SHOW_SPEED_IN_NOTIFICATION_PREF_KEY, false);
    }

    public static void saveShowSpeedInNotification(Context context, boolean show) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.SHOW_SPEED_IN_NOTIFICATION_PREF_KEY, show).apply();
        XLog.tag(TAG).d("Saved " + Constants.SHOW_SPEED_IN_NOTIFICATION_PREF_KEY + " = " + show);
    }

    /* Traffic in notification */
    public static boolean getShowTrafficInNotification(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.SHOW_TRAFFIC_IN_NOTIFICATION_PREF_KEY, false);
    }

    public static void saveShowTrafficInNotification(Context context, boolean show) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.SHOW_TRAFFIC_IN_NOTIFICATION_PREF_KEY, show).apply();
        XLog.tag(TAG).d("Saved " + Constants.SHOW_TRAFFIC_IN_NOTIFICATION_PREF_KEY + " = " + show);
    }

    /* Split tunneling mode */
    public static boolean getSplitTunnelModeEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.SPLIT_TUNNEL_MODE_ENABLED_PREF_KEY, true);
    }

    public static void saveSplitTunnelModeEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.SPLIT_TUNNEL_MODE_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.SPLIT_TUNNEL_MODE_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static boolean getSplitTunnelDomainsRulesEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.SPLIT_TUNNEL_DOMAINS_RULES_ENABLED_PREF_KEY, true);
    }

    public static void saveSplitTunnelDomainsRulesEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.SPLIT_TUNNEL_DOMAINS_RULES_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.SPLIT_TUNNEL_DOMAINS_RULES_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static boolean getSplitTunnelDomainsAdvancedModeEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.SPLIT_TUNNEL_DOMAINS_ADVANCED_MODE_PREF_KEY, false);
    }

    public static void saveSplitTunnelDomainsAdvancedModeEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.SPLIT_TUNNEL_DOMAINS_ADVANCED_MODE_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.SPLIT_TUNNEL_DOMAINS_ADVANCED_MODE_PREF_KEY + " = " + enabled);
    }

    /* IP routing lists */
    public static boolean getIpRoutingDirectEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.IP_ROUTING_DIRECT_ENABLED_PREF_KEY, true);
    }

    public static void saveIpRoutingDirectEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.IP_ROUTING_DIRECT_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.IP_ROUTING_DIRECT_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static boolean getIpRoutingBlockedEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.IP_ROUTING_BLOCKED_ENABLED_PREF_KEY, false);
    }

    public static void saveIpRoutingBlockedEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.IP_ROUTING_BLOCKED_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.IP_ROUTING_BLOCKED_ENABLED_PREF_KEY + " = " + enabled);
    }

    /* Strict UDP blocking (opt-in, DNS/53 always allowed) */
    public static boolean getUdpBlockVpnEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.UDP_BLOCK_VPN_ENABLED_PREF_KEY, false);
    }

    public static void saveUdpBlockVpnEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.UDP_BLOCK_VPN_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.UDP_BLOCK_VPN_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static boolean getUdpBlockSplitTunnelEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.UDP_BLOCK_SPLIT_TUNNEL_ENABLED_PREF_KEY, false);
    }

    public static void saveUdpBlockSplitTunnelEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.UDP_BLOCK_SPLIT_TUNNEL_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.UDP_BLOCK_SPLIT_TUNNEL_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static ModePriority getModePriority(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        String name = sharedPreferences.getString(Constants.MODE_PRIORITY_PREF_KEY, null);
        for (ModePriority value : ModePriority.values()) {
            if (Objects.equals(name, value.name())) {
                return value;
            }
        }
        return ModePriority.BLACKLIST;
    }

    public static void saveModePriority(Context context, ModePriority priority) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        ModePriority value = priority != null ? priority : ModePriority.BLACKLIST;
        sharedPreferences.edit().putString(Constants.MODE_PRIORITY_PREF_KEY, value.name()).apply();
        XLog.tag(TAG).d("Saved " + Constants.MODE_PRIORITY_PREF_KEY + " = " + value);
    }

    public static DomainCheckStrategy getDomainCheckStrategy(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        String name = sharedPreferences.getString(Constants.DOMAIN_CHECK_STRATEGY_PREF_KEY, null);
        for (DomainCheckStrategy value : DomainCheckStrategy.values()) {
            if (Objects.equals(name, value.name())) {
                return value;
            }
        }
        return DomainCheckStrategy.DOMAIN_THEN_IP;
    }

    public static void saveDomainCheckStrategy(Context context, DomainCheckStrategy strategy) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        DomainCheckStrategy value = strategy != null ? strategy : DomainCheckStrategy.DOMAIN_THEN_IP;
        sharedPreferences.edit().putString(Constants.DOMAIN_CHECK_STRATEGY_PREF_KEY, value.name()).apply();
        XLog.tag(TAG).d("Saved " + Constants.DOMAIN_CHECK_STRATEGY_PREF_KEY + " = " + value);
    }

    public static String getSplitTunnelDomainsDefault(Context context) {
        return DomainListStore.defaultText(context, DomainListStore.ListId.SPLIT_TUNNEL);
    }

    public static String getSplitTunnelDomains(Context context) {
        return DomainListStore.readText(context, DomainListStore.ListId.SPLIT_TUNNEL);
    }

    public static void saveSplitTunnelDomains(Context context, String domains) {
        DomainListStore.writeText(context, DomainListStore.ListId.SPLIT_TUNNEL, domains);
        XLog.tag(TAG).d("Saved " + Constants.SPLIT_TUNNEL_DOMAINS_LIST_PREF_KEY + " [chars=%d]",
                domains != null ? domains.length() : 0);
    }

    /* Traffic chart on home screen */
    public static boolean getShowTrafficChart(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.SHOW_TRAFFIC_CHART_PREF_KEY, true);
    }

    public static void saveShowTrafficChart(Context context, boolean show) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.SHOW_TRAFFIC_CHART_PREF_KEY, show).apply();
        XLog.tag(TAG).d("Saved " + Constants.SHOW_TRAFFIC_CHART_PREF_KEY + " = " + show);
    }

    /* Country flags on server rows */
    public static boolean getShowCountryFlags(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.SHOW_COUNTRY_FLAGS_PREF_KEY, true);
    }

    public static void saveShowCountryFlags(Context context, boolean show) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.SHOW_COUNTRY_FLAGS_PREF_KEY, show).apply();
        XLog.tag(TAG).d("Saved " + Constants.SHOW_COUNTRY_FLAGS_PREF_KEY + " = " + show);
    }

    /* Kill-switch */
    public static boolean getKillSwitchEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.KILL_SWITCH_ENABLED_PREF_KEY, false);
    }

    public static void saveKillSwitchEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.KILL_SWITCH_ENABLED_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.KILL_SWITCH_ENABLED_PREF_KEY + " = " + enabled);
    }

    public static boolean getKillSwitchOnNetworkChangeEnabled(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        return sharedPreferences.getBoolean(Constants.KILL_SWITCH_ON_NETWORK_CHANGE_PREF_KEY, false);
    }

    public static void saveKillSwitchOnNetworkChangeEnabled(Context context, boolean enabled) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.KILL_SWITCH_ON_NETWORK_CHANGE_PREF_KEY, enabled).apply();
        XLog.tag(TAG).d("Saved " + Constants.KILL_SWITCH_ON_NETWORK_CHANGE_PREF_KEY + " = " + enabled);
    }

    /* Landscape orientation. Default is device-dependent: true on tablets (sw600dp), false on phones. */
    public static boolean getAllowLandscape(Context context) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        boolean deviceDefault = context.getResources().getBoolean(R.bool.allow_landscape_default);
        return sharedPreferences.getBoolean(Constants.ALLOW_LANDSCAPE_PREF_KEY, deviceDefault);
    }

    public static void saveAllowLandscape(Context context, boolean allow) {
        SharedPreferences sharedPreferences = context.getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean(Constants.ALLOW_LANDSCAPE_PREF_KEY, allow).apply();
        XLog.tag(TAG).d("Saved " + Constants.ALLOW_LANDSCAPE_PREF_KEY + " = " + allow);
    }

}
