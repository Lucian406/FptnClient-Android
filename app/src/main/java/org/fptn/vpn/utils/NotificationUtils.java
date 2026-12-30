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

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;
import android.service.notification.StatusBarNotification;

import androidx.annotation.RequiresApi;

import org.fptn.vpn.R;
import org.fptn.vpn.core.common.Constants;
import org.fptn.vpn.network.geo.GeoUpdateNotifier;
import org.fptn.vpn.services.snichecker.SniCheckerService;
import org.fptn.vpn.services.vpn.FptnService;
import org.jetbrains.annotations.NotNull;

public class NotificationUtils {
    public static void configureNotificationChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        Context localized = AppLocaleUtils.localizedContext(context);
        NotificationManager notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);

        // add main notification channel
        createOrUpdateNotificationChannel(context, notificationManager,
                Constants.MAIN_NOTIFICATION_CHANNEL_ID,
                localized.getString(R.string.notification_channel_name),
                Constants.MAIN_NOTIFICATION_CHANNEL_VERSION,
                Constants.MAIN_NOTIFICATION_CHANNEL_VERSION_NUM,
                Constants.MAIN_NOTIFICATION_CHANNEL_GROUP_ID,
                localized.getString(R.string.notification_group_name),
                NotificationManager.IMPORTANCE_DEFAULT, true);

        // create error notification channel
        createOrUpdateNotificationChannel(context, notificationManager,
                Constants.ERROR_NOTIFICATION_CHANNEL_ID,
                localized.getString(R.string.error_notification_channel_name),
                Constants.ERROR_NOTIFICATION_CHANNEL_VERSION,
                Constants.ERROR_NOTIFICATION_CHANNEL_VERSION_NUM,
                Constants.ERROR_NOTIFICATION_CHANNEL_GROUP_ID,
                localized.getString(R.string.errors_notification_group_name),
                NotificationManager.IMPORTANCE_HIGH, true);

        // add sni checker notification channel
        createOrUpdateNotificationChannel(context, notificationManager,
                Constants.SNI_CHECKER_NOTIFICATION_CHANNEL_ID,
                localized.getString(R.string.sni_checker_notification_channel_name),
                Constants.SNI_CHECKER_NOTIFICATION_CHANNEL_VERSION,
                Constants.SNI_CHECKER_NOTIFICATION_CHANNEL_VERSION_NUM,
                Constants.SNI_CHECKER_NOTIFICATION_CHANNEL_GROUP_ID,
                localized.getString(R.string.sni_checker_notification_group_name),
                NotificationManager.IMPORTANCE_LOW, true);

        // add geo data auto-update notification channel
        createOrUpdateNotificationChannel(context, notificationManager,
                Constants.GEO_UPDATE_NOTIFICATION_CHANNEL_ID,
                localized.getString(R.string.geo_update_notification_channel_name),
                Constants.GEO_UPDATE_NOTIFICATION_CHANNEL_VERSION,
                Constants.GEO_UPDATE_NOTIFICATION_CHANNEL_VERSION_NUM,
                Constants.GEO_UPDATE_NOTIFICATION_CHANNEL_GROUP_ID,
                localized.getString(R.string.geo_update_notification_group_name),
                NotificationManager.IMPORTANCE_DEFAULT, false);
    }

    public static void refreshNotificationsForLanguageChange(Context context) {
        updateNotificationChannelNames(context);
        FptnService.refreshForLanguageChange(context);
        SniCheckerService.refreshForLanguageChange(context);
        GeoUpdateNotifier.refreshForLanguageChange(context);
    }

    public static void updateNotificationChannelNames(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        Context localized = AppLocaleUtils.localizedContext(context);
        NotificationManager notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager == null) {
            return;
        }
        updateNotificationChannel(localized, notificationManager,
                Constants.MAIN_NOTIFICATION_CHANNEL_ID,
                R.string.notification_channel_name,
                Constants.MAIN_NOTIFICATION_CHANNEL_GROUP_ID,
                R.string.notification_group_name);
        updateNotificationChannel(localized, notificationManager,
                Constants.ERROR_NOTIFICATION_CHANNEL_ID,
                R.string.error_notification_channel_name,
                Constants.ERROR_NOTIFICATION_CHANNEL_GROUP_ID,
                R.string.errors_notification_group_name);
        updateNotificationChannel(localized, notificationManager,
                Constants.SNI_CHECKER_NOTIFICATION_CHANNEL_ID,
                R.string.sni_checker_notification_channel_name,
                Constants.SNI_CHECKER_NOTIFICATION_CHANNEL_GROUP_ID,
                R.string.sni_checker_notification_group_name);
        updateNotificationChannel(localized, notificationManager,
                Constants.GEO_UPDATE_NOTIFICATION_CHANNEL_ID,
                R.string.geo_update_notification_channel_name,
                Constants.GEO_UPDATE_NOTIFICATION_CHANNEL_GROUP_ID,
                R.string.geo_update_notification_group_name);
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private static void updateNotificationChannel(Context context, NotificationManager notificationManager,
                                                  @NotNull String channelId,
                                                  int channelNameRes,
                                                  @NotNull String channelGroupId,
                                                  int channelGroupNameRes) {
        NotificationChannel existing = notificationManager.getNotificationChannel(channelId);
        if (existing == null) {
            return;
        }
        notificationManager.createNotificationChannelGroup(
                new NotificationChannelGroup(channelGroupId, context.getString(channelGroupNameRes)));
        NotificationChannel updated = new NotificationChannel(
                channelId,
                context.getString(channelNameRes),
                existing.getImportance());
        updated.setGroup(existing.getGroup());
        if (existing.getDescription() != null) {
            updated.setDescription(existing.getDescription());
        }
        notificationManager.createNotificationChannel(updated);
    }

    @SuppressWarnings("deprecation")
    public static Notification.Builder createNotificationBuilder(Context context, String channelId) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return new Notification.Builder(context, channelId);
        }
        Notification.Builder builder = new Notification.Builder(context);
        if (Constants.ERROR_NOTIFICATION_CHANNEL_ID.equals(channelId)) {
            builder.setPriority(Notification.PRIORITY_HIGH);
        } else if (Constants.SNI_CHECKER_NOTIFICATION_CHANNEL_ID.equals(channelId)) {
            builder.setPriority(Notification.PRIORITY_LOW);
        }
        return builder;
    }

    public static boolean isNotificationActive(Context context, int notificationId) {
        NotificationManager notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager == null) {
            return false;
        }
        for (StatusBarNotification notification : notificationManager.getActiveNotifications()) {
            if (notification.getId() == notificationId) {
                return true;
            }
        }
        return false;
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private static void createOrUpdateNotificationChannel(Context context, NotificationManager notificationManager,
                                                          @NotNull String channelId,
                                                          @NotNull String channelName,
                                                          @NotNull String versionTag,
                                                          int versionNum,
                                                          @NotNull String channelGroupId,
                                                          String channelGroupName,
                                                          int importance,
                                                          boolean disableSound) {
        // add notification channel
        NotificationChannel notificationChannel = notificationManager.getNotificationChannel(channelId);
        int notificationChannelOnDevice = SharedPrefUtils.getNotificationChannelVersion(context, versionTag);
        // remove existed notification channel if their version lower than in constants
        if (notificationChannel != null && notificationChannelOnDevice < versionNum) {
            notificationManager.deleteNotificationChannel(channelId);
            notificationChannel = null;
        }

        if (notificationChannel == null) {
            notificationManager.createNotificationChannelGroup(
                    new NotificationChannelGroup(channelGroupId, channelGroupName));

            NotificationChannel newNotificationChannel = new NotificationChannel(
                    channelId,
                    channelName,
                    importance);
            if (disableSound) {
                newNotificationChannel.setSound(null, null); //disable sound
            }
            newNotificationChannel.setGroup(channelGroupId);

            notificationManager.createNotificationChannel(newNotificationChannel);
            SharedPrefUtils.saveNotificationChannelVersion(context, versionTag, versionNum);
        }
    }
}
