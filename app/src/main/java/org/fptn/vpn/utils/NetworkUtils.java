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

import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.enums.NetworkType;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Enumeration;
import java.util.Optional;

public class NetworkUtils {
    private static final String TAG = NetworkUtils.class.getSimpleName();

    public static final String UNKNOWN_IP = "UNKNOWN";

    public static String getCurrentIPAddress() {
        try {
            Enumeration<NetworkInterface> networkInterfaceEnumeration = NetworkInterface.getNetworkInterfaces();
            while (networkInterfaceEnumeration.hasMoreElements()) {
                NetworkInterface networkInterface = networkInterfaceEnumeration.nextElement();
                Enumeration<InetAddress> inetAddressEnumeration = networkInterface.getInetAddresses();
                while (inetAddressEnumeration.hasMoreElements()) {
                    InetAddress inetAddress = inetAddressEnumeration.nextElement();
                    if (!inetAddress.isLoopbackAddress()
                            && (inetAddress instanceof Inet4Address || inetAddress instanceof Inet6Address)) {
                        XLog.tag(TAG).d("Current IP address [ip=%s, iface=%s]", inetAddress.getHostAddress(), networkInterface.getName());
                        return inetAddress.getHostAddress();
                    }
                }
            }
        } catch (SocketException e) {
            XLog.tag(TAG).e("Failed to resolve local IP address: %s", e.getMessage());
        }

        return UNKNOWN_IP;
    }

    public static NetworkType getActiveNetworkType(ConnectivityManager connectivityManager) {
        return Optional.ofNullable(connectivityManager.getActiveNetwork())
                .map(connectivityManager::getNetworkCapabilities)
                .map(NetworkUtils::getNetworkType)
                .orElse(NetworkType.UNKNOWN);
    }


    public static NetworkRequest createNetworkRequest() {
        NetworkRequest.Builder builder = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .addTransportType(NetworkCapabilities.TRANSPORT_BLUETOOTH);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                builder.removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED);
            } catch (IllegalArgumentException e) {
                XLog.tag(TAG).d("NOT_BANDWIDTH_CONSTRAINED unsupported on this platform: %s", e.getMessage());
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            builder.addTransportType(NetworkCapabilities.TRANSPORT_LOWPAN);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.addTransportType(NetworkCapabilities.TRANSPORT_USB);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            builder.addTransportType(NetworkCapabilities.TRANSPORT_SATELLITE);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            builder.addTransportType(NetworkCapabilities.TRANSPORT_THREAD);
        }
        return builder.build();
    }

    public static NetworkType getNetworkType(NetworkCapabilities capabilities) {
        if (hasTransport(capabilities, NetworkCapabilities.TRANSPORT_WIFI)) {
            return NetworkType.WIFI;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                && hasTransport(capabilities, NetworkCapabilities.TRANSPORT_SATELLITE)) {
            return NetworkType.SATELLITE;
        }
        if (hasTransport(capabilities, NetworkCapabilities.TRANSPORT_CELLULAR)) {
            return NetworkType.CELLULAR;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && hasTransport(capabilities, NetworkCapabilities.TRANSPORT_USB)) {
            return NetworkType.USB;
        }
        if (hasTransport(capabilities, NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return NetworkType.ETHERNET;
        }
        if (hasTransport(capabilities, NetworkCapabilities.TRANSPORT_BLUETOOTH)) {
            return NetworkType.BLUETOOTH;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
                && hasTransport(capabilities, NetworkCapabilities.TRANSPORT_LOWPAN)) {
            return NetworkType.LOWPAN;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && hasTransport(capabilities, NetworkCapabilities.TRANSPORT_WIFI_AWARE)) {
            return NetworkType.WIFI_AWARE;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                && hasTransport(capabilities, NetworkCapabilities.TRANSPORT_THREAD)) {
            return NetworkType.THREAD;
        }
        return NetworkType.UNKNOWN;
    }

    private static boolean hasTransport(NetworkCapabilities capabilities, int transportType) {
        try {
            return capabilities.hasTransport(transportType);
        } catch (IllegalArgumentException e) {
            // Older platforms reject transport types introduced in newer API levels.
            return false;
        }
    }

    public static boolean isOnline(ConnectivityManager connectivityManager) {
        NetworkCapabilities capabilities = getUnderlyingNetworkCapabilities(connectivityManager);
        return capabilities != null
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    // Link is up but Android hasn't validated it (no real uplink, captive portal, or the
    // validation probe is blocked by censorship). Reconnect paths treat this like offline:
    // probing a dead uplink once per second produced endless "attempt N" notifications.
    public static boolean isNetworkValidated(ConnectivityManager connectivityManager) {
        NetworkCapabilities capabilities = getUnderlyingNetworkCapabilities(connectivityManager);
        return capabilities != null
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    // While the VPN is up, getActiveNetwork() returns the VPN itself, whose capabilities carry
    // INTERNET and VALIDATED even when the real uplink is gone or unvalidated. Inspect the
    // underlying non-VPN network instead so reconnect/wait logic sees the actual link state.
    @SuppressWarnings("deprecation")
    public static NetworkCapabilities getUnderlyingNetworkCapabilities(ConnectivityManager connectivityManager) {
        Network activeNetwork = connectivityManager.getActiveNetwork();
        if (activeNetwork == null) {
            return null;
        }
        NetworkCapabilities activeCapabilities = connectivityManager.getNetworkCapabilities(activeNetwork);
        if (activeCapabilities == null) {
            return null;
        }
        if (!activeCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return activeCapabilities;
        }
        Network[] networks = connectivityManager.getAllNetworks();
        if (networks == null) {
            return null;
        }
        NetworkCapabilities transportMatchedValidated = null;
        NetworkCapabilities transportMatched = null;
        NetworkCapabilities validatedNonMetered = null;
        NetworkCapabilities validated = null;
        NetworkCapabilities nonMetered = null;
        NetworkCapabilities fallback = null;
        for (Network network : networks) {
            NetworkCapabilities capabilities = connectivityManager.getNetworkCapabilities(network);
            if (capabilities == null
                    || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                continue;
            }
            boolean isValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            boolean isNotMetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            if (fallback == null) {
                fallback = capabilities;
            }
            if (isValidated && validated == null) {
                validated = capabilities;
            }
            if (isValidated && isNotMetered && validatedNonMetered == null) {
                validatedNonMetered = capabilities;
            }
            if (!isValidated && isNotMetered && nonMetered == null) {
                nonMetered = capabilities;
            }
            if (sharesNonVpnTransport(activeCapabilities, capabilities)) {
                if (isValidated) {
                    if (transportMatchedValidated == null
                            || (isNotMetered && !transportMatchedValidated.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))) {
                        transportMatchedValidated = capabilities;
                    }
                } else if (transportMatched == null) {
                    transportMatched = capabilities;
                }
            }
        }
        // While the VPN is up, Android mirrors the underlying transport(s) onto the VPN network's
        // capabilities on modern releases. Match that transport first: getAllNetworks() order is
        // not guaranteed, so returning the first validated network could keep reporting mobile
        // data after the VPN moved to Wi-Fi (or vice versa) and hide a network-type change from
        // the kill-switch / reconnect-on-change logic.
        if (transportMatchedValidated != null) {
            return transportMatchedValidated;
        }
        if (transportMatched != null) {
            return transportMatched;
        }
        if (validatedNonMetered != null) {
            return validatedNonMetered;
        }
        if (validated != null) {
            return validated;
        }
        if (nonMetered != null) {
            return nonMetered;
        }
        return fallback;
    }

    private static boolean sharesNonVpnTransport(NetworkCapabilities vpnCapabilities, NetworkCapabilities capabilities) {
        if (matchesTransport(vpnCapabilities, capabilities, NetworkCapabilities.TRANSPORT_WIFI)) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                && matchesTransport(vpnCapabilities, capabilities, NetworkCapabilities.TRANSPORT_SATELLITE)) return true;
        if (matchesTransport(vpnCapabilities, capabilities, NetworkCapabilities.TRANSPORT_CELLULAR)) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && matchesTransport(vpnCapabilities, capabilities, NetworkCapabilities.TRANSPORT_USB)) return true;
        if (matchesTransport(vpnCapabilities, capabilities, NetworkCapabilities.TRANSPORT_ETHERNET)) return true;
        if (matchesTransport(vpnCapabilities, capabilities, NetworkCapabilities.TRANSPORT_BLUETOOTH)) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
                && matchesTransport(vpnCapabilities, capabilities, NetworkCapabilities.TRANSPORT_LOWPAN)) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && matchesTransport(vpnCapabilities, capabilities, NetworkCapabilities.TRANSPORT_WIFI_AWARE)) return true;
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                && matchesTransport(vpnCapabilities, capabilities, NetworkCapabilities.TRANSPORT_THREAD);
    }

    private static boolean matchesTransport(NetworkCapabilities first, NetworkCapabilities second, int transportType) {
        return hasTransport(first, transportType) && hasTransport(second, transportType);
    }

}
