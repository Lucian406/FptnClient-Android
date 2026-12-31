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

package org.fptn.vpn.utils.backup;

import android.content.Context;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;

import org.fptn.vpn.enums.AppLanguage;
import org.fptn.vpn.enums.BypassCensorshipMethod;
import org.fptn.vpn.enums.DomainCheckStrategy;
import org.fptn.vpn.enums.GeoAutoUpdateMode;
import org.fptn.vpn.enums.GeoSourceMode;
import org.fptn.vpn.enums.ModePriority;
import org.fptn.vpn.enums.PerAppVpnMode;
import org.fptn.vpn.enums.SniSpoofingMode;
import org.fptn.vpn.network.DomainListStore;
import org.fptn.vpn.network.IndexPrebuilder;
import org.fptn.vpn.network.geo.GeoDataParser.DataType;
import org.fptn.vpn.network.geo.GeoDataStore;
import org.fptn.vpn.network.iprouting.IpRoutingStore;
import org.fptn.vpn.utils.AppRuleStore;
import org.fptn.vpn.utils.SharedPrefUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.fptn.vpn.enums.ConnectionStrategy;
import android.content.pm.PackageManager;

/**
 * Exports all user-configurable FPTN settings to JSON and applies them back.
 * Servers and access tokens are intentionally excluded: the backup file is
 * meant to be shareable and must not contain credentials.
 * Call only on a background thread (Room access).
 */
public final class SettingsBackupManager {
    public static final String BACKUP_TYPE = "fptn-settings-backup";
    public static final int BACKUP_VERSION = 1;

    private SettingsBackupManager() {
    }

    private static class BackupFile {
        String type;
        Integer version;
        BackupSettings settings;
        List<BackupAppRule> perAppVpnApps;
        String perAppVpnAppsGzipBase64;
    }

    // Boxed types: a field missing from the file stays null and is skipped on
    // import instead of silently resetting the setting to a default value.
    private static class BackupSettings {
        String sniHostname;
        String bypassCensorshipMethod;
        String sniSpoofingMode;
        String language;
        String selectedThemeId;
        String customThemesJson;
        String perAppVpnMode;
        Boolean showSystemApps;
        Boolean adBlockEnabled;
        Boolean splitTunnelModeEnabled;
        Boolean splitTunnelDomainsRulesEnabled;
        Boolean udpBlockVpnEnabled;
        Boolean udpBlockSplitTunnelEnabled;
        String splitTunnelDomains;
        String splitTunnelDomainsGzipBase64;
        Boolean splitTunnelDomainsDefault;
        Boolean blacklistModeEnabled;
        Boolean blacklistDomainsRulesEnabled;
        @SerializedName(value = "blacklist", alternate = {"domainBlacklist"})
        String blacklist;
        @SerializedName(value = "blacklistGzipBase64", alternate = {"domainBlacklistGzipBase64"})
        String blacklistGzipBase64;
        Boolean ipRoutingDirectEnabled;
        String ipRoutingDirect;
        String ipRoutingDirectGzipBase64;
        Boolean ipRoutingBlockedEnabled;
        String ipRoutingBlocked;
        String ipRoutingBlockedGzipBase64;
        String modePriority;
        String domainCheckStrategy;
        Boolean customDnsVpnEnabled;
        @SerializedName(value = "customDnsIpv4Enabled", alternate = {"customDnsEnabled"})
        Boolean customDnsIpv4Enabled;
        String customDnsIpv4;
        Boolean customDnsIpv6Enabled;
        String customDnsIpv6;
        String geoipUrl;
        String geositeUrl;
        String geoAutoUpdateMode;
        Boolean geoEnabled;
        String geoSourceMode;
        String geoipLocalName;
        String geositeLocalName;
        Boolean reconnectOnChangeNetworkType;
        Boolean reconnectOnChangeIp;
        Integer reconnectAttemptsCount;
        Integer delayBetweenReconnect;
        Boolean resetSelectedServerOnDisconnect;
        Boolean resetSelectedServerOnException;
        Boolean autoFallbackEnabled;
        Integer autoFallbackThreshold;
        Boolean showSpeedInNotification;
        Boolean showTrafficChart;
        Boolean showCountryFlags;
        Boolean killSwitchEnabled;
        Boolean killSwitchOnNetworkChange;
        Boolean splitTunnelDomainsAdvancedMode;
        @SerializedName(value = "blacklistAdvancedMode", alternate = {"domainBlacklistAdvancedMode"})
        Boolean blacklistAdvancedMode;
        String connectionStrategy;
        Boolean showTrafficInNotification;
        Boolean connectFailedHelpEnabled;
        Boolean allowLandscape;
        Boolean useSystemFontSize;
        Integer fontScaleIndex;
        Boolean autoStartOnBoot;
        Boolean keepDeviceAwake;
        Boolean favoritesEnabled;
        Boolean autoFavoritesEnabled;
        Boolean autoFallbackFavoritesEnabled;
        Boolean hideShareButton;
    }

    private static class BackupAppRule {
        String packageName;
        boolean allowed;
        boolean disallowed;
    }

    public static String exportToJson(Context context) {
        BackupFile backup = new BackupFile();
        backup.type = BACKUP_TYPE;
        backup.version = BACKUP_VERSION;

        BackupSettings settings = new BackupSettings();
        settings.sniHostname = SharedPrefUtils.getSniHostname(context);
        settings.bypassCensorshipMethod = SharedPrefUtils.getBypassCensorshipMethod(context).name();
        settings.sniSpoofingMode = SharedPrefUtils.getSniSpoofingMode(context).name();
        settings.language = SharedPrefUtils.getAppLanguage(context).name();
        settings.selectedThemeId = SharedPrefUtils.getSelectedThemeId(context);
        settings.customThemesJson = SharedPrefUtils.getCustomThemesJson(context);
        settings.perAppVpnMode = SharedPrefUtils.getPerAppVPNMode(context).name();
        settings.showSystemApps = SharedPrefUtils.getShowSystemApps(context);
        settings.adBlockEnabled = SharedPrefUtils.getAdBlockEnabled(context);
        settings.splitTunnelModeEnabled = SharedPrefUtils.getSplitTunnelModeEnabled(context);
        settings.splitTunnelDomainsRulesEnabled = SharedPrefUtils.getSplitTunnelDomainsRulesEnabled(context);
        settings.udpBlockVpnEnabled = SharedPrefUtils.getUdpBlockVpnEnabled(context);
        settings.udpBlockSplitTunnelEnabled = SharedPrefUtils.getUdpBlockSplitTunnelEnabled(context);
        if (DomainListStore.isCustom(context, DomainListStore.ListId.SPLIT_TUNNEL)) {
            if (DomainListStore.isBackupCompressed(context, DomainListStore.ListId.SPLIT_TUNNEL)) {
                settings.splitTunnelDomainsGzipBase64 =
                        DomainListStore.exportForBackup(context, DomainListStore.ListId.SPLIT_TUNNEL);
            } else {
                settings.splitTunnelDomains = SharedPrefUtils.getSplitTunnelDomains(context);
            }
        } else {
            settings.splitTunnelDomainsDefault = true;
        }
        settings.blacklistModeEnabled = SharedPrefUtils.getBlacklistModeEnabled(context);
        settings.blacklistDomainsRulesEnabled = SharedPrefUtils.getBlacklistDomainsRulesEnabled(context);
        if (DomainListStore.isBackupCompressed(context, DomainListStore.ListId.BLACKLIST)) {
            settings.blacklistGzipBase64 =
                    DomainListStore.exportForBackup(context, DomainListStore.ListId.BLACKLIST);
        } else {
            settings.blacklist = SharedPrefUtils.getBlacklistDomains(context);
        }
        settings.ipRoutingDirectEnabled = SharedPrefUtils.getIpRoutingDirectEnabled(context);
        settings.ipRoutingBlockedEnabled = SharedPrefUtils.getIpRoutingBlockedEnabled(context);
        settings.modePriority = SharedPrefUtils.getModePriority(context).name();
        settings.domainCheckStrategy = SharedPrefUtils.getDomainCheckStrategy(context).name();
        if (IpRoutingStore.isBackupCompressed(context, IpRoutingStore.ListId.DIRECT)) {
            settings.ipRoutingDirectGzipBase64 =
                    IpRoutingStore.exportForBackup(context, IpRoutingStore.ListId.DIRECT);
        } else {
            String direct = IpRoutingStore.exportForBackup(context, IpRoutingStore.ListId.DIRECT);
            settings.ipRoutingDirect = direct != null ? direct : "";
        }
        if (IpRoutingStore.isBackupCompressed(context, IpRoutingStore.ListId.BLOCKED)) {
            settings.ipRoutingBlockedGzipBase64 =
                    IpRoutingStore.exportForBackup(context, IpRoutingStore.ListId.BLOCKED);
        } else {
            String blocked = IpRoutingStore.exportForBackup(context, IpRoutingStore.ListId.BLOCKED);
            settings.ipRoutingBlocked = blocked != null ? blocked : "";
        }
        settings.customDnsVpnEnabled = SharedPrefUtils.getCustomDnsVpnEnabled(context);
        settings.customDnsIpv4Enabled = SharedPrefUtils.getCustomDnsIpv4Enabled(context);
        settings.customDnsIpv4 = SharedPrefUtils.getCustomDnsIpv4(context);
        settings.customDnsIpv6Enabled = SharedPrefUtils.getCustomDnsIpv6Enabled(context);
        settings.customDnsIpv6 = SharedPrefUtils.getCustomDnsIpv6(context);
        settings.geoipUrl = GeoDataStore.getGeoipUrl(context);
        settings.geositeUrl = GeoDataStore.getGeositeUrl(context);
        settings.geoAutoUpdateMode = GeoDataStore.getAutoUpdateMode(context).name();
        boolean geoEnabled = GeoDataStore.isEnabled(context);
        GeoSourceMode geoSourceMode = geoEnabled
                ? GeoDataStore.getSourceMode(context) : GeoSourceMode.NONE;
        settings.geoEnabled = geoEnabled;
        settings.geoSourceMode = geoSourceMode.name();
        if (geoSourceMode == GeoSourceMode.OFFLINE) {
            settings.geoipLocalName = GeoDataStore.getLocalFileName(context, DataType.GEOIP);
            settings.geositeLocalName = GeoDataStore.getLocalFileName(context, DataType.GEOSITE);
        }
        settings.reconnectOnChangeNetworkType = SharedPrefUtils.getReconnectOnChangeNetworkTypeEnabled(context);
        settings.reconnectOnChangeIp = SharedPrefUtils.getReconnectOnChangeIPEnabled(context);
        settings.reconnectAttemptsCount = SharedPrefUtils.getReconnectAttemptsCount(context);
        settings.delayBetweenReconnect = SharedPrefUtils.getDelayBetweenReconnect(context);
        settings.resetSelectedServerOnDisconnect = SharedPrefUtils.getResetSelectedServerEnabled(context);
        settings.resetSelectedServerOnException = SharedPrefUtils.getResetSelectedServerOnExceptionEnabled(context);
        settings.autoFallbackEnabled = SharedPrefUtils.getAutoFallbackEnabled(context);
        settings.autoFallbackThreshold = SharedPrefUtils.getAutoFallbackThreshold(context);
        settings.showSpeedInNotification = SharedPrefUtils.getShowSpeedInNotification(context);
        settings.showTrafficChart = SharedPrefUtils.getShowTrafficChart(context);
        settings.showCountryFlags = SharedPrefUtils.getShowCountryFlags(context);
        settings.killSwitchEnabled = SharedPrefUtils.getKillSwitchEnabled(context);
        settings.killSwitchOnNetworkChange = SharedPrefUtils.getKillSwitchOnNetworkChangeEnabled(context);
        settings.splitTunnelDomainsAdvancedMode = SharedPrefUtils.getSplitTunnelDomainsAdvancedModeEnabled(context);
        settings.blacklistAdvancedMode = SharedPrefUtils.getBlacklistAdvancedModeEnabled(context);
        settings.connectionStrategy = SharedPrefUtils.getConnectionStrategy(context).name();
        settings.showTrafficInNotification = SharedPrefUtils.getShowTrafficInNotification(context);
        settings.connectFailedHelpEnabled = SharedPrefUtils.getConnectFailedHelpEnabled(context);
        settings.allowLandscape = SharedPrefUtils.getAllowLandscape(context);
        settings.useSystemFontSize = SharedPrefUtils.getUseSystemFontSize(context);
        settings.fontScaleIndex = SharedPrefUtils.getFontScaleIndex(context);
        settings.autoStartOnBoot = SharedPrefUtils.getAutoStartOnBoot(context);
        settings.keepDeviceAwake = SharedPrefUtils.getKeepDeviceAwake(context);
        settings.favoritesEnabled = SharedPrefUtils.getFavoritesEnabled(context);
        settings.autoFavoritesEnabled = SharedPrefUtils.getAutoFavoritesEnabled(context);
        settings.autoFallbackFavoritesEnabled = SharedPrefUtils.getAutoFallbackFavoritesEnabled(context);
        settings.hideShareButton = SharedPrefUtils.getHideShareButton(context);

        backup.settings = settings;

        if (AppRuleStore.isLarge(context)) {
            backup.perAppVpnAppsGzipBase64 = AppRuleStore.exportGzipBase64(context);
        } else {
            List<BackupAppRule> rules = new ArrayList<>();
            for (AppRuleStore.Rule rule : AppRuleStore.exportRules(context)) {
                BackupAppRule backupRule = new BackupAppRule();
                backupRule.packageName = rule.packageName;
                backupRule.allowed = (rule.flags & AppRuleStore.FLAG_ALLOWED) != 0;
                backupRule.disallowed = (rule.flags & AppRuleStore.FLAG_DISALLOWED) != 0;
                rules.add(backupRule);
            }
            backup.perAppVpnApps = rules;
        }

        return new GsonBuilder().setPrettyPrinting().create().toJson(backup);
    }

    public static void importFromJson(Context context, String json) {
        BackupFile backup = new Gson().fromJson(json, BackupFile.class);
        if (backup == null || !BACKUP_TYPE.equals(backup.type) || backup.settings == null) {
            throw new IllegalArgumentException("Not a valid FPTN settings backup file");
        }
        if (backup.version == null || backup.version > BACKUP_VERSION) {
            throw new IllegalArgumentException("Unsupported backup version: " + backup.version);
        }

        BackupSettings settings = backup.settings;
        if (settings.sniHostname != null) {
            SharedPrefUtils.saveSniHostname(context, settings.sniHostname);
        }
        BypassCensorshipMethod bypassMethod =
                parseEnum(BypassCensorshipMethod.class, settings.bypassCensorshipMethod);
        if (bypassMethod != null) {
            SharedPrefUtils.saveBypassCensorshipMethod(context, bypassMethod);
        }
        SniSpoofingMode sniSpoofingMode = parseEnum(SniSpoofingMode.class, settings.sniSpoofingMode);
        if (sniSpoofingMode != null) {
            SharedPrefUtils.saveSniSpoofingMode(context, sniSpoofingMode);
        }
        AppLanguage appLanguage = parseEnum(AppLanguage.class, settings.language);
        if (appLanguage != null) {
            SharedPrefUtils.saveAppLanguage(context, appLanguage);
        }
        if (settings.selectedThemeId != null) {
            SharedPrefUtils.saveSelectedThemeId(context, settings.selectedThemeId);
        }
        if (settings.customThemesJson != null) {
            SharedPrefUtils.saveCustomThemesJson(context, settings.customThemesJson);
        }
        PerAppVpnMode perAppVpnMode = parseEnum(PerAppVpnMode.class, settings.perAppVpnMode);
        if (perAppVpnMode != null) {
            SharedPrefUtils.savePerAppVPNMode(context, perAppVpnMode);
        }
        if (settings.showSystemApps != null) {
            SharedPrefUtils.saveShowSystemApps(context, settings.showSystemApps);
        }
        if (settings.adBlockEnabled != null) {
            SharedPrefUtils.saveAdBlockEnabled(context, settings.adBlockEnabled);
        }
        if (settings.splitTunnelModeEnabled != null) {
            SharedPrefUtils.saveSplitTunnelModeEnabled(context, settings.splitTunnelModeEnabled);
        }
        if (settings.splitTunnelDomainsRulesEnabled != null) {
            SharedPrefUtils.saveSplitTunnelDomainsRulesEnabled(context, settings.splitTunnelDomainsRulesEnabled);
        }
        if (settings.udpBlockVpnEnabled != null) {
            SharedPrefUtils.saveUdpBlockVpnEnabled(context, settings.udpBlockVpnEnabled);
        }
        if (settings.udpBlockSplitTunnelEnabled != null) {
            SharedPrefUtils.saveUdpBlockSplitTunnelEnabled(context, settings.udpBlockSplitTunnelEnabled);
        }
        if (!SharedPrefUtils.getSplitTunnelModeEnabled(context)) {
            SharedPrefUtils.saveSplitTunnelDomainsRulesEnabled(context, false);
            SharedPrefUtils.saveUdpBlockSplitTunnelEnabled(context, false);
        }
        if (settings.splitTunnelDomains != null) {
            SharedPrefUtils.saveSplitTunnelDomains(context, settings.splitTunnelDomains);
        } else if (settings.splitTunnelDomainsGzipBase64 != null) {
            restoreCompressedList(context, DomainListStore.ListId.SPLIT_TUNNEL,
                    settings.splitTunnelDomainsGzipBase64);
        } else if (Boolean.TRUE.equals(settings.splitTunnelDomainsDefault)) {
            DomainListStore.resetToDefault(context, DomainListStore.ListId.SPLIT_TUNNEL);
        }
        if (settings.blacklistModeEnabled != null) {
            SharedPrefUtils.saveBlacklistModeEnabled(context, settings.blacklistModeEnabled);
        }
        if (settings.blacklistDomainsRulesEnabled != null) {
            SharedPrefUtils.saveBlacklistDomainsRulesEnabled(context, settings.blacklistDomainsRulesEnabled);
        }
        if (!SharedPrefUtils.getBlacklistModeEnabled(context)) {
            SharedPrefUtils.saveBlacklistDomainsRulesEnabled(context, false);
        }
        if (settings.blacklist != null) {
            SharedPrefUtils.saveBlacklistDomains(context, settings.blacklist);
        } else if (settings.blacklistGzipBase64 != null) {
            restoreCompressedList(context, DomainListStore.ListId.BLACKLIST,
                    settings.blacklistGzipBase64);
        }
        if (settings.ipRoutingDirectEnabled != null) {
            SharedPrefUtils.saveIpRoutingDirectEnabled(context, settings.ipRoutingDirectEnabled);
        }
        if (settings.ipRoutingDirect != null) {
            IpRoutingStore.writeText(context, IpRoutingStore.ListId.DIRECT, settings.ipRoutingDirect);
        } else if (settings.ipRoutingDirectGzipBase64 != null) {
            restoreIpList(context, IpRoutingStore.ListId.DIRECT, settings.ipRoutingDirectGzipBase64);
        }
        if (settings.ipRoutingBlockedEnabled != null) {
            SharedPrefUtils.saveIpRoutingBlockedEnabled(context, settings.ipRoutingBlockedEnabled);
        }
        if (settings.ipRoutingBlocked != null) {
            IpRoutingStore.writeText(context, IpRoutingStore.ListId.BLOCKED, settings.ipRoutingBlocked);
        } else if (settings.ipRoutingBlockedGzipBase64 != null) {
            restoreIpList(context, IpRoutingStore.ListId.BLOCKED, settings.ipRoutingBlockedGzipBase64);
        }
        ModePriority modePriority = parseEnum(ModePriority.class, settings.modePriority);
        if (modePriority != null) {
            SharedPrefUtils.saveModePriority(context, modePriority);
        }
        DomainCheckStrategy domainCheckStrategy = parseEnum(DomainCheckStrategy.class, settings.domainCheckStrategy);
        if (domainCheckStrategy != null) {
            SharedPrefUtils.saveDomainCheckStrategy(context, domainCheckStrategy);
        }
        if (!SharedPrefUtils.getSplitTunnelModeEnabled(context)) {
            SharedPrefUtils.saveIpRoutingDirectEnabled(context, false);
        }
        if (!SharedPrefUtils.getBlacklistModeEnabled(context)) {
            SharedPrefUtils.saveIpRoutingBlockedEnabled(context, false);
        }
        Boolean customDnsVpnEnabled = settings.customDnsVpnEnabled;
        if (customDnsVpnEnabled == null) {
            customDnsVpnEnabled = settings.customDnsIpv4Enabled;
        }
        if (customDnsVpnEnabled != null) {
            SharedPrefUtils.saveCustomDnsVpnEnabled(context, customDnsVpnEnabled);
        }
        if (settings.customDnsIpv4Enabled != null) {
            SharedPrefUtils.saveCustomDnsIpv4Enabled(context,
                    customDnsVpnEnabled == null ? settings.customDnsIpv4Enabled
                            : customDnsVpnEnabled && settings.customDnsIpv4Enabled);
        }
        if (settings.customDnsIpv4 != null) {
            SharedPrefUtils.saveCustomDnsIpv4(context, settings.customDnsIpv4);
        }
        if (settings.customDnsIpv6Enabled != null) {
            SharedPrefUtils.saveCustomDnsIpv6Enabled(context,
                    customDnsVpnEnabled == null ? settings.customDnsIpv6Enabled
                            : customDnsVpnEnabled && settings.customDnsIpv6Enabled);
        }
        if (settings.customDnsIpv6 != null) {
            SharedPrefUtils.saveCustomDnsIpv6(context, settings.customDnsIpv6);
        }
        if (settings.geoipUrl != null) {
            GeoDataStore.saveGeoipUrl(context, settings.geoipUrl);
        }
        if (settings.geositeUrl != null) {
            GeoDataStore.saveGeositeUrl(context, settings.geositeUrl);
        }
        GeoAutoUpdateMode geoAutoUpdateMode = parseEnum(GeoAutoUpdateMode.class, settings.geoAutoUpdateMode);
        if (geoAutoUpdateMode != null) {
            GeoDataStore.saveAutoUpdateMode(context, geoAutoUpdateMode);
        }
        if (settings.geoEnabled != null) {
            GeoDataStore.saveEnabled(context, settings.geoEnabled);
        }
        GeoSourceMode geoSourceMode = parseEnum(GeoSourceMode.class, settings.geoSourceMode);
        if (geoSourceMode == null && Boolean.TRUE.equals(settings.geoEnabled)) {
            geoSourceMode = GeoSourceMode.ONLINE;
        }
        if (geoSourceMode != null) {
            if (Boolean.FALSE.equals(settings.geoEnabled)) {
                geoSourceMode = GeoSourceMode.NONE;
            }
            GeoDataStore.saveSourceMode(context, geoSourceMode);
        }
        if (settings.geoipLocalName != null) {
            GeoDataStore.saveLocalFileName(context, DataType.GEOIP, settings.geoipLocalName);
        } else if (geoSourceMode == GeoSourceMode.OFFLINE) {
            GeoDataStore.saveLocalFileName(context, DataType.GEOIP, null);
        }
        if (settings.geositeLocalName != null) {
            GeoDataStore.saveLocalFileName(context, DataType.GEOSITE, settings.geositeLocalName);
        } else if (geoSourceMode == GeoSourceMode.OFFLINE) {
            GeoDataStore.saveLocalFileName(context, DataType.GEOSITE, null);
        }
        GeoDataStore.maybeAutoUpdateAsync(context);
        if (settings.reconnectOnChangeNetworkType != null) {
            SharedPrefUtils.saveReconnectOnChangeNetworkTypeEnabled(context, settings.reconnectOnChangeNetworkType);
        }
        if (settings.reconnectOnChangeIp != null) {
            SharedPrefUtils.saveReconnectOnChangeIPEnabled(context, settings.reconnectOnChangeIp);
        }
        if (settings.reconnectAttemptsCount != null) {
            SharedPrefUtils.saveReconnectAttemptsCount(context, settings.reconnectAttemptsCount);
        }
        if (settings.delayBetweenReconnect != null) {
            SharedPrefUtils.saveDelayBetweenReconnect(context, settings.delayBetweenReconnect);
        }
        if (settings.resetSelectedServerOnDisconnect != null) {
            SharedPrefUtils.saveResetSelectedServerEnabled(context, settings.resetSelectedServerOnDisconnect);
        }
        if (settings.resetSelectedServerOnException != null) {
            SharedPrefUtils.saveResetSelectedServerOnExceptionEnabled(context, settings.resetSelectedServerOnException);
        }
        if (settings.autoFallbackEnabled != null) {
            SharedPrefUtils.saveAutoFallbackEnabled(context, settings.autoFallbackEnabled);
        }
        if (settings.autoFallbackThreshold != null) {
            SharedPrefUtils.saveAutoFallbackThreshold(context, settings.autoFallbackThreshold);
        }
        if (settings.showSpeedInNotification != null) {
            SharedPrefUtils.saveShowSpeedInNotification(context, settings.showSpeedInNotification);
        }
        if (settings.showTrafficChart != null) {
            SharedPrefUtils.saveShowTrafficChart(context, settings.showTrafficChart);
        }
        if (settings.showCountryFlags != null) {
            SharedPrefUtils.saveShowCountryFlags(context, settings.showCountryFlags);
        }
        if (settings.killSwitchEnabled != null) {
            SharedPrefUtils.saveKillSwitchEnabled(context, settings.killSwitchEnabled);
        }
        if (settings.killSwitchOnNetworkChange != null) {
            SharedPrefUtils.saveKillSwitchOnNetworkChangeEnabled(context, settings.killSwitchOnNetworkChange);
        }
        if (settings.splitTunnelDomainsAdvancedMode != null) {
            SharedPrefUtils.saveSplitTunnelDomainsAdvancedModeEnabled(context, settings.splitTunnelDomainsAdvancedMode);
        }
        if (settings.blacklistAdvancedMode != null) {
            SharedPrefUtils.saveBlacklistAdvancedModeEnabled(context, settings.blacklistAdvancedMode);
        }
        ConnectionStrategy connectionStrategy = parseEnum(ConnectionStrategy.class, settings.connectionStrategy);
        if (connectionStrategy != null) {
            SharedPrefUtils.saveConnectionStrategy(context, connectionStrategy);
        }
        if (settings.showTrafficInNotification != null) {
            SharedPrefUtils.saveShowTrafficInNotification(context, settings.showTrafficInNotification);
        }
        if (settings.connectFailedHelpEnabled != null) {
            SharedPrefUtils.saveConnectFailedHelpEnabled(context, settings.connectFailedHelpEnabled);
        }
        if (settings.allowLandscape != null) {
            SharedPrefUtils.saveAllowLandscape(context, settings.allowLandscape);
        }
        if (settings.useSystemFontSize != null) {
            SharedPrefUtils.saveUseSystemFontSize(context, settings.useSystemFontSize);
        }
        if (settings.fontScaleIndex != null) {
            SharedPrefUtils.saveFontScaleIndex(context, settings.fontScaleIndex);
        }
        if (settings.autoStartOnBoot != null) {
            SharedPrefUtils.saveAutoStartOnBoot(context, settings.autoStartOnBoot);
        }
        if (settings.keepDeviceAwake != null) {
            SharedPrefUtils.saveKeepDeviceAwake(context, settings.keepDeviceAwake);
        }
        if (settings.favoritesEnabled != null) {
            SharedPrefUtils.saveFavoritesEnabled(context, settings.favoritesEnabled);
        }
        if (settings.autoFavoritesEnabled != null) {
            SharedPrefUtils.saveAutoFavoritesEnabled(context, settings.autoFavoritesEnabled);
        }
        if (settings.autoFallbackFavoritesEnabled != null) {
            SharedPrefUtils.saveAutoFallbackFavoritesEnabled(context, settings.autoFallbackFavoritesEnabled);
        }
        if (settings.hideShareButton != null) {
            SharedPrefUtils.saveHideShareButton(context, settings.hideShareButton);
        }

        // TV overrides: force settings that make sense for TV, regardless of what
        // the backup file contained. TV is always landscape, has no battery, and
        // custom font sizes can break the 10-foot UI layout.
        boolean isTv = context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        if (isTv) {
            SharedPrefUtils.saveAllowLandscape(context, true);
            SharedPrefUtils.saveUseSystemFontSize(context, true);
        }

        if (backup.perAppVpnApps != null) {
            List<AppRuleStore.Rule> rules = new ArrayList<>();
            for (BackupAppRule rule : backup.perAppVpnApps) {
                if (rule == null || rule.packageName == null) {
                    continue;
                }
                int flags = (rule.allowed ? AppRuleStore.FLAG_ALLOWED : 0)
                        | (rule.disallowed ? AppRuleStore.FLAG_DISALLOWED : 0);
                rules.add(new AppRuleStore.Rule(rule.packageName, flags));
            }
            try {
                AppRuleStore.importRules(context, rules);
            } catch (IOException e) {
                throw new IllegalArgumentException("Failed to restore per-app rules: " + e.getMessage());
            }
        } else if (backup.perAppVpnAppsGzipBase64 != null) {
            try {
                AppRuleStore.importGzipBase64(context, backup.perAppVpnAppsGzipBase64);
            } catch (IOException e) {
                throw new IllegalArgumentException("Failed to restore per-app rules: " + e.getMessage());
            }
        }
        IndexPrebuilder.prebuildAsync(context);
    }

    private static void restoreCompressedList(Context context, DomainListStore.ListId id, String gzipBase64) {
        try {
            DomainListStore.importFromBackup(context, id, null, gzipBase64);
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to restore " + id.name() + " list: " + e.getMessage());
        }
    }

    private static void restoreIpList(Context context, IpRoutingStore.ListId id, String gzipBase64) {
        try {
            IpRoutingStore.importFromBackup(context, id, null, gzipBase64);
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to restore " + id.name() + " IP list: " + e.getMessage());
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> enumClass, String name) {
        try {
            return name != null ? Enum.valueOf(enumClass, name) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
