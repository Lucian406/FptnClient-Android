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

import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import com.elvishew.xlog.XLog;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Resolves split-tunnel domains through the underlying (non-VPN) network DNS
 * so the VPN DNS server does not see queries for domains that are routed
 * directly. The response is written back to TUN with the original VPN DNS
 * address as its source, so the application sees a normal DNS reply.
 */
public final class DirectDnsResolver {
    private static final String TAG = DirectDnsResolver.class.getSimpleName();
    private static final int DNS_PORT = 53;
    private static final int TIMEOUT_MILLIS = 3000;
    private static final int MAX_RESPONSE = 4096;
    private static final long SERVER_CACHE_MILLIS = 30_000L;

    private final Splitter.Bridge bridge;
    private final ConnectivityManager connectivityManager;
    private final ExecutorService executor;

    private volatile List<InetAddress> dnsServers = Collections.emptyList();
    private volatile long dnsServersExpiry;

    public DirectDnsResolver(Splitter.Bridge bridge, ConnectivityManager connectivityManager) {
        this.bridge = bridge;
        this.connectivityManager = connectivityManager;
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "direct-dns");
            thread.setDaemon(true);
            return thread;
        };
        this.executor = Executors.newFixedThreadPool(2, factory);
    }

    public boolean resolve(IPPacket query) {
        if (query == null || !query.isDnsQuery()) {
            return false;
        }
        InetAddress server = pickServer();
        if (server == null) {
            return false;
        }
        int offset = query.getPayloadOffset();
        int length = query.getPayloadLength();
        if (offset < 0 || length <= 0) {
            return false;
        }
        byte[] payload = Arrays.copyOfRange(query.getData(), offset, offset + length);
        IPPacket template = query.copy();
        try {
            executor.execute(() -> send(template, payload, server));
            return true;
        } catch (Exception e) {
            XLog.tag(TAG).w("Direct DNS submit failed [%s]: %s",
                    query.getDnsDomain(), e.getMessage());
            return false;
        }
    }

    private void send(IPPacket query, byte[] payload, InetAddress server) {
        try (DatagramSocket socket = new DatagramSocket()) {
            if (!bridge.protect(socket)) {
                XLog.tag(TAG).w("Direct DNS protect failed [server=%s]",
                        server.getHostAddress());
                return;
            }
            socket.setSoTimeout(TIMEOUT_MILLIS);
            socket.send(new DatagramPacket(payload, payload.length, server, DNS_PORT));
            byte[] buffer = new byte[MAX_RESPONSE];
            DatagramPacket response = new DatagramPacket(buffer, buffer.length);
            socket.receive(response);
            byte[] reply = IPPacket.buildUdp(query, buffer, 0, response.getLength());
            if (reply != null) {
                bridge.toTun(reply);
                XLog.tag(TAG).i("Direct DNS resolved [domain=%s, server=%s, bytes=%d]",
                        query.getDnsDomain(), server.getHostAddress(), response.getLength());
            }
        } catch (Exception e) {
            XLog.tag(TAG).w("Direct DNS failed [domain=%s, server=%s]: %s",
                    query.getDnsDomain(), server.getHostAddress(), e.getMessage());
        }
    }

    private InetAddress pickServer() {
        long now = System.currentTimeMillis();
        if (now < dnsServersExpiry && !dnsServers.isEmpty()) {
            return dnsServers.get(0);
        }
        List<InetAddress> servers = loadServers();
        if (!servers.isEmpty()) {
            dnsServers = servers;
            dnsServersExpiry = now + SERVER_CACHE_MILLIS;
            return servers.get(0);
        }
        return dnsServers.isEmpty() ? null : dnsServers.get(0);
    }

    private List<InetAddress> loadServers() {
        List<InetAddress> result = new ArrayList<>();
        try {
            Network[] networks = connectivityManager.getAllNetworks();
            if (networks == null) {
                return result;
            }
            for (Network network : networks) {
                NetworkCapabilities capabilities = connectivityManager.getNetworkCapabilities(network);
                if (capabilities == null
                        || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                        || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    continue;
                }
                LinkProperties properties = connectivityManager.getLinkProperties(network);
                if (properties == null) {
                    continue;
                }
                for (InetAddress dns : properties.getDnsServers()) {
                    if (dns != null && !dns.isAnyLocalAddress() && !dns.isLoopbackAddress()) {
                        result.add(dns);
                    }
                }
            }
        } catch (Exception e) {
            XLog.tag(TAG).w("Direct DNS server lookup failed: %s", e.getMessage());
        }
        if (result.size() > 1) {
            result.sort((a, b) -> Boolean.compare(!(a instanceof Inet4Address), !(b instanceof Inet4Address)));
        }
        return result;
    }

    public void shutdown() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(200, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
