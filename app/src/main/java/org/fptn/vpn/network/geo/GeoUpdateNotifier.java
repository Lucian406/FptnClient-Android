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

package org.fptn.vpn.network.geo;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.R;
import org.fptn.vpn.core.common.Constants;
import org.fptn.vpn.network.geo.GeoDataStore.FileUpdateResult;
import org.fptn.vpn.network.geo.GeoDataStore.UpdateSummary;
import org.fptn.vpn.ui.MainActivity;
import org.fptn.vpn.utils.AppLocaleUtils;
import org.fptn.vpn.utils.NotificationUtils;
import org.fptn.vpn.utils.SharedPrefUtils;

/** Posts a notification after an automatic geo database update. */
public final class GeoUpdateNotifier {
    private static final String TAG = GeoUpdateNotifier.class.getSimpleName();
    private static volatile Boolean lastNotificationSuccess;
    private static volatile String lastNotificationErrorCode;

    private GeoUpdateNotifier() {
    }

    public static void notifyAutoUpdateResult(Context context, UpdateSummary summary) {
        if (summary == null || summary.busy) {
            return;
        }
        Context app = context.getApplicationContext();
        if (!GeoDataStore.isOnlineMode(app)) {
            XLog.tag(TAG).i("Auto-update notification skipped: geo data is disabled or offline");
            return;
        }
        boolean success = summary.allSuccess();
        if (success && summary.geoip.notModified && summary.geosite.notModified) {
            XLog.tag(TAG).i("Auto-update: files are already up to date, skipping notification");
            return;
        }
        if (!canNotify(app)) {
            XLog.tag(TAG).w("Auto-update notification skipped: notifications are disabled");
            return;
        }
        String errorCode = success ? null : summary.firstErrorCode();
        try {
            postNotification(app, success, errorCode);
            lastNotificationSuccess = success;
            lastNotificationErrorCode = errorCode;
            SharedPrefUtils.saveLastGeoUpdateNotification(app, success, errorCode);
            XLog.tag(TAG).i("Auto-update notification posted [success=%b]", success);
        } catch (RuntimeException e) {
            XLog.tag(TAG).w("Failed to post auto-update notification: %s", e.getMessage());
        }
    }

    public static void refreshForLanguageChange(Context context) {
        Context app = context.getApplicationContext();
        Boolean success = lastNotificationSuccess;
        String errorCode = lastNotificationErrorCode;
        if (success == null && SharedPrefUtils.hasLastGeoUpdateNotification(app)) {
            success = SharedPrefUtils.getLastGeoUpdateSuccess(app);
            errorCode = SharedPrefUtils.getLastGeoUpdateErrorCode(app);
        }
        if (success == null || !canNotify(app)) {
            return;
        }
        if (!NotificationUtils.isNotificationActive(app, Constants.GEO_UPDATE_NOTIFICATION_ID)) {
            return;
        }
        try {
            postNotification(app, success, errorCode);
        } catch (RuntimeException e) {
            XLog.tag(TAG).w("Failed to refresh auto-update notification: %s", e.getMessage());
        }
    }

    @SuppressLint("MissingPermission") // callers verify POST_NOTIFICATIONS via canNotify()
    private static void postNotification(Context app, boolean success, String errorCode) {
        Context localized = AppLocaleUtils.localizedContext(app);
        NotificationUtils.configureNotificationChannels(app);
        String title;
        String text;
        if (success) {
            title = localized.getString(R.string.geo_update_notification_success_title);
            text = localized.getString(R.string.geo_update_notification_success_text);
        } else {
            title = localized.getString(R.string.geo_update_notification_error_title);
            String error = localized.getString(errorStringRes(errorCode));
            text = localized.getString(R.string.geo_update_notification_error_text, error);
        }
        PendingIntent contentIntent = PendingIntent.getActivity(
                app,
                0,
                new Intent(app, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = NotificationUtils.createNotificationBuilder(localized, Constants.GEO_UPDATE_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_logo)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .build();
        NotificationManagerCompat.from(app).notify(Constants.GEO_UPDATE_NOTIFICATION_ID, notification);
    }

    private static boolean canNotify(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }

    private static int errorStringRes(String errorCode) {
        if (errorCode == null) {
            return R.string.geo_data_error_io;
        }
        switch (errorCode) {
            case GeoDataStore.ERROR_INVALID_URL:
                return R.string.geo_data_error_invalid_url;
            case GeoDataStore.ERROR_NETWORK:
                return R.string.geo_data_error_network;
            case GeoDataStore.ERROR_HTTP:
                return R.string.geo_data_error_http;
            case GeoDataStore.ERROR_INVALID_FILE:
                return R.string.geo_data_error_invalid_file;
            case GeoDataStore.ERROR_BUSY:
                return R.string.geo_data_error_busy;
            default:
                return R.string.geo_data_error_io;
        }
    }
}
