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

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import com.elvishew.xlog.XLog;

import java.io.IOException;
import java.net.URL;
import java.net.URLConnection;

/**
 * Picks the network used for geo database downloads. When a VPN is active the
 * download is attempted through the VPN network first; if that fails (broken
 * tunnel, VPN without internet, app excluded from the VPN) the caller retries
 * over the underlying non-VPN network.
 */
public final class GeoNetwork {
    private static final String TAG = GeoNetwork.class.getSimpleName();

    private GeoNetwork() {
    }

    public static Network findVpnNetwork(Context context) {
        ConnectivityManager cm = connectivityManager(context);
        if (cm == null) {
            return null;
        }
        try {
            Network active = cm.getActiveNetwork();
            if (isVpnWithInternet(cm, active)) {
                return active;
            }
            for (Network network : cm.getAllNetworks()) {
                if (isVpnWithInternet(cm, network)) {
                    return network;
                }
            }
        } catch (RuntimeException e) {
            XLog.tag(TAG).w("Failed to find VPN network: %s", e.getMessage());
        }
        return null;
    }

    public static Network findDirectNetwork(Context context) {
        ConnectivityManager cm = connectivityManager(context);
        if (cm == null) {
            return null;
        }
        try {
            Network active = cm.getActiveNetwork();
            if (isDirectWithInternet(cm, active)) {
                return active;
            }
            Network fallback = null;
            for (Network network : cm.getAllNetworks()) {
                if (!isDirectWithInternet(cm, network)) {
                    continue;
                }
                NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    return network;
                }
                if (fallback == null) {
                    fallback = network;
                }
            }
            return fallback;
        } catch (RuntimeException e) {
            XLog.tag(TAG).w("Failed to find direct network: %s", e.getMessage());
            return null;
        }
    }

    public static URLConnection openConnection(URL url, Network network) throws IOException {
        if (network != null) {
            return network.openConnection(url);
        }
        return url.openConnection();
    }

    private static ConnectivityManager connectivityManager(Context context) {
        return (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    private static boolean isVpnWithInternet(ConnectivityManager cm, Network network) {
        if (network == null) {
            return false;
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps != null
                && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private static boolean isDirectWithInternet(ConnectivityManager cm, Network network) {
        if (network == null) {
            return false;
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps != null
                && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }
}
