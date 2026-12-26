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

import com.elvishew.xlog.XLog;

import java.net.InetAddress;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Terminates TCP/53 flows when split-tunnel domain rules are active and routes
 * each DNS-over-TCP query independently: split-tunnel domains are resolved
 * directly through the underlying network, while all other domains are
 * forwarded through the VPN path.
 */
public final class TcpDnsProxy {
    private static final String TAG = TcpDnsProxy.class.getSimpleName();
    private static final int DNS_PORT = 53;

    public interface VpnSender {
        void send(byte[] packet, int length);
    }

    private final Splitter.Bridge bridge;
    private final TrafficPolicy trafficPolicy;
    private final Supplier<InetAddress> directServerProvider;
    private final int dnsPort;
    private final VpnSender vpnSender;
    private final Map<Long, TcpDnsRelay> flows = new ConcurrentHashMap<>();
    private final Map<Integer, VpnTcpDnsQuery> vpnQueries = new ConcurrentHashMap<>();
    private final Set<Integer> proxySourcePorts = ConcurrentHashMap.newKeySet();
    private final Random random = new Random();
    private final ScheduledExecutorService cleanup = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "tcp-dns-cleanup");
        thread.setDaemon(true);
        return thread;
    });

    public TcpDnsProxy(Splitter.Bridge bridge, TrafficPolicy trafficPolicy,
                       DirectDnsResolver directDnsResolver) {
        this(bridge, trafficPolicy, directDnsResolver, null);
    }

    public TcpDnsProxy(Splitter.Bridge bridge, TrafficPolicy trafficPolicy,
                       DirectDnsResolver directDnsResolver, VpnSender vpnSender) {
        this(bridge, trafficPolicy,
                directDnsResolver == null ? () -> null : directDnsResolver::pickServer,
                DNS_PORT, vpnSender);
    }

    public TcpDnsProxy(Splitter.Bridge bridge, TrafficPolicy trafficPolicy,
                       Supplier<InetAddress> directServerProvider, int dnsPort) {
        this(bridge, trafficPolicy, directServerProvider, dnsPort, null);
    }

    public TcpDnsProxy(Splitter.Bridge bridge, TrafficPolicy trafficPolicy,
                       Supplier<InetAddress> directServerProvider, int dnsPort,
                       VpnSender vpnSender) {
        this.bridge = bridge;
        this.trafficPolicy = trafficPolicy;
        this.directServerProvider = directServerProvider;
        this.dnsPort = dnsPort;
        this.vpnSender = vpnSender;
    }

    public boolean handleOutbound(IPPacket packet) {
        if (packet == null || !packet.isTcp() || packet.getDestinationPort() != dnsPort) {
            return false;
        }
        if (proxySourcePorts.contains(packet.getSourcePort())) {
            return false;
        }
        long key = Splitter.flowKey(packet);
        TcpDnsRelay relay = flows.get(key);
        if (packet.isSyn() && !packet.isAck()) {
            if (relay != null) {
                relay.close();
                flows.remove(key, relay);
            }
            relay = new TcpDnsRelay(this, bridge, key, packet);
            flows.put(key, relay);
            relay.onPacketFromApp(packet);
            return true;
        }
        if (relay != null) {
            relay.onPacketFromApp(packet);
            return true;
        }
        return false;
    }

    /**
     * Handles packets coming back from the VPN server for a synthetic TCP DNS
     * connection opened by {@link VpnTcpDnsQuery}. Returns true when the packet
     * was consumed and must not be written to TUN.
     */
    public boolean handleInbound(IPPacket packet) {
        if (packet == null || !packet.isTcp()) {
            return false;
        }
        int destinationPort = packet.getDestinationPort();
        if (destinationPort < 0) {
            return false;
        }
        VpnTcpDnsQuery query = vpnQueries.get(destinationPort);
        if (query == null || !query.matches(packet)) {
            return false;
        }
        query.onPacket(packet);
        return true;
    }

    byte[] resolveViaVpnTcp(byte[] tcpDnsQuery, InetAddress source, InetAddress destination) {
        if (vpnSender == null || source == null || destination == null) {
            return null;
        }
        for (int attempt = 0; attempt < 64; attempt++) {
            int port = 61000 + random.nextInt(4000);
            if (proxySourcePorts.contains(port)) {
                continue;
            }
            VpnTcpDnsQuery query = new VpnTcpDnsQuery(this, source, destination, port, tcpDnsQuery);
            if (vpnQueries.putIfAbsent(port, query) == null) {
                return query.run();
            }
        }
        return null;
    }

    void removeVpnQuery(int port, VpnTcpDnsQuery query) {
        vpnQueries.remove(port, query);
    }

    void scheduleRemoveVpnQuery(int port, VpnTcpDnsQuery query) {
        try {
            cleanup.schedule(() -> vpnQueries.remove(port, query), 2, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            vpnQueries.remove(port, query);
        }
    }

    VpnSender vpnSender() {
        return vpnSender;
    }

    void removeFlow(long key, TcpDnsRelay relay) {
        flows.remove(key, relay);
    }

    void registerProxyPort(int port) {
        proxySourcePorts.add(port);
    }

    void unregisterProxyPort(int port) {
        proxySourcePorts.remove(port);
    }

    TrafficPolicy trafficPolicy() {
        return trafficPolicy;
    }

    InetAddress directServer() {
        return directServerProvider.get();
    }

    int dnsPort() {
        return dnsPort;
    }

    public void close() {
        for (TcpDnsRelay relay : flows.values()) {
            relay.close();
        }
        flows.clear();
        for (VpnTcpDnsQuery query : vpnQueries.values()) {
            query.cancel();
        }
        vpnQueries.clear();
        proxySourcePorts.clear();
        cleanup.shutdownNow();
        XLog.tag(TAG).i("TCP DNS proxy closed");
    }
}
