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

package org.fptn.vpn.network;

import android.content.Context;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.network.iprouting.IpRoutingIndex;
import org.fptn.vpn.network.iprouting.IpRoutingStore;
import org.fptn.vpn.utils.SharedPrefUtils;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Warms the compiled domain and IP indexes on a background thread so the first
 * VPN connection does not have to build a multi-million-rule index on its own
 * startup path. The raw list files and the index format are unchanged.
 */
public final class IndexPrebuilder {
    private static final String TAG = IndexPrebuilder.class.getSimpleName();

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "fptn-index-prebuilder");
        thread.setDaemon(true);
        return thread;
    });

    private IndexPrebuilder() {
    }

    public static void prebuildAsync(Context context) {
        Context appContext = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            long startedAt = System.currentTimeMillis();
            boolean blacklistMode = SharedPrefUtils.getBlacklistModeEnabled(appContext);
            if (blacklistMode && SharedPrefUtils.getBlacklistDomainsRulesEnabled(appContext)) {
                prebuildDomain(appContext, DomainListStore.ListId.BLACKLIST);
            }
            boolean splitTunnelMode = SharedPrefUtils.getSplitTunnelModeEnabled(appContext);
            if (splitTunnelMode && SharedPrefUtils.getSplitTunnelDomainsRulesEnabled(appContext)) {
                prebuildDomain(appContext, DomainListStore.ListId.SPLIT_TUNNEL);
            }
            if (splitTunnelMode && SharedPrefUtils.getIpRoutingDirectEnabled(appContext)) {
                prebuildIp(appContext, IpRoutingStore.ListId.DIRECT);
            }
            if (blacklistMode && SharedPrefUtils.getIpRoutingBlockedEnabled(appContext)) {
                prebuildIp(appContext, IpRoutingStore.ListId.BLOCKED);
            }
            XLog.tag(TAG).i("Index prebuild finished [ms=%d]",
                    System.currentTimeMillis() - startedAt);
        });
    }

    private static void prebuildDomain(Context context, DomainListStore.ListId id) {
        try {
            DomainListIndex index = DomainListIndex.loadOrBuild(context, id);
            XLog.tag(TAG).i("Prebuilt %s domain index [rules=%d]",
                    id.name(), index.ruleCount());
        } catch (RuntimeException | OutOfMemoryError e) {
            XLog.tag(TAG).w("Failed to prebuild %s domain index: %s",
                    id.name(), e.getMessage());
        }
    }

    private static void prebuildIp(Context context, IpRoutingStore.ListId id) {
        try {
            IpRoutingIndex index = IpRoutingIndex.loadOrBuild(context, id);
            XLog.tag(TAG).i("Prebuilt %s IP index [rules=%d, ranges=%d]",
                    id.name(), index.ruleCount(), index.intervalCount());
        } catch (RuntimeException | OutOfMemoryError e) {
            XLog.tag(TAG).w("Failed to prebuild %s IP index: %s",
                    id.name(), e.getMessage());
        }
    }
}
