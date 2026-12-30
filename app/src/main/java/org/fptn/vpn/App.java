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

package org.fptn.vpn;

import android.app.Activity;
import android.app.Application;
import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.compose.foundation.ExperimentalFoundationApi;

import org.fptn.vpn.network.IndexPrebuilder;
import org.fptn.vpn.network.geo.GeoDataStore;
import org.fptn.vpn.utils.SharedPrefUtils;
import org.fptn.vpn.utils.XLogInitializer;

import com.elvishew.xlog.XLog;

@ExperimentalFoundationApi
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        androidx.compose.foundation.ComposeFoundationFlags.isNewContextMenuEnabled = false;
        initXLog();
        applyTvDefaults();
        registerOrientationController();
        // Apply the saved app language before any Activity is created, then load the other
        // Compose state singletons. Reading them in MainActivity is reactive.
        org.fptn.vpn.ui.common.AppLanguageState.INSTANCE.load(this);
        org.fptn.vpn.ui.theme.FontScaleState.INSTANCE.load(this);
        org.fptn.vpn.ui.theme.ThemeState.INSTANCE.load(this);
        // Same idea: BottomNavBar reads ShareButtonState.hidden reactively in Compose.
        org.fptn.vpn.ui.common.ShareButtonState.INSTANCE.load(this);
        // Server rows read CountryFlagsState.showFlags reactively in Compose.
        org.fptn.vpn.ui.common.CountryFlagsState.INSTANCE.load(this);
        // Refresh geo databases when the user opted into automatic updates, then
        // warm the compiled list indexes off the UI/connection path.
        GeoDataStore.maybeAutoUpdateAsync(this);
        IndexPrebuilder.prebuildAsync(this);
    }

    // Android TV is always landscape — force allowLandscape on first launch so the user
    // doesn't have to find and enable the toggle in Experimental Settings. Same test as
    // applyOrientation() below.
    private void applyTvDefaults() {
        if (isTvLike(this)) {
            SharedPrefUtils.saveAllowLandscape(this, true);
        }
    }

    // "TV-like" = any single signal is enough. Covers certified Android TV (leanback),
    // TV-type hardware (television), touch-less set-top boxes, and — the case that bites
    // in the field — boxes whose firmware declares a touchscreen but run the TV system
    // UI: those also ship FEATURE_LEANBACK-less ROMs, so UiModeManager is the signal that
    // actually fires there. A phone matches none of these (UI-side code keeps using the
    // hardware-only TvUtils.isTv() leanback check on purpose).
    private boolean isTvLike(@NonNull Context context) {
        PackageManager pm = context.getPackageManager();
        if (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                || pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)) {
            return true;
        }
        if (!pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
            return true;
        }
        UiModeManager uiModeManager =
                (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
        return uiModeManager != null
                && uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    // Portrait is the manifest baseline; on tablets (or when the user opts in) we
    // relax it to free rotation for every activity from a single place.
    private void registerOrientationController() {
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
                applyOrientation(activity);
            }

            // Re-apply on resume so a settings change takes effect on already-created
            // screens (onActivityCreated fires only once, at creation).
            @Override public void onActivityResumed(@NonNull Activity activity) {
                applyOrientation(activity);
            }

            @Override public void onActivityStarted(@NonNull Activity activity) {}
            @Override public void onActivityPaused(@NonNull Activity activity) {}
            @Override public void onActivityStopped(@NonNull Activity activity) {}
            @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {}
            @Override public void onActivityDestroyed(@NonNull Activity activity) {}
        });
    }

    private void applyOrientation(@NonNull Activity activity) {
        // TV screens are always landscape: force landscape on TV-like hardware regardless of
        // the phone-side "allow landscape" preference. SCREEN_ORIENTATION_LANDSCAPE (not
        // UNSPECIFIED) is deliberate: sensor-less boxes with a portrait-natural display stay
        // letterboxed portrait under UNSPECIFIED, so free rotation can't deliver what a TV
        // needs — and some boxes report a touchscreen, which made the previous touch-less
        // test miss them entirely.
        final int orientation;
        if (isTvLike(activity)) {
            orientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        } else if (SharedPrefUtils.getAllowLandscape(activity)) {
            orientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        } else {
            orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        }
        try {
            activity.setRequestedOrientation(orientation);
        } catch (IllegalStateException ignored) {
            // API 26 forbids setRequestedOrientation on translucent activities.
        }
    }

    private void initXLog() {
        XLogInitializer.init(this);
        XLog.i("XLog initialized successfully");
    }
}
