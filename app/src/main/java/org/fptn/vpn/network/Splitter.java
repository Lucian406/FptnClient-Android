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

import org.fptn.vpn.enums.RoutingDecision;
import org.fptn.vpn.network.iprouting.IpRoutingPolicy;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.channels.SelectableChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.Iterator;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

public class Splitter {
    private static final String TAG = Splitter.class.getSimpleName();

    private static final int MAX_ADDRESSES = 1024 * 16;
    private static final long ADDRESS_TTL_MILLIS = 24 * 60 * 60 * 1000L; // 24 hours
    private static final long UDP_IDLE_MILLIS = 60 * 1000L;
    private static final long SELECT_TIMEOUT_MILLIS = 1000L;
    private static final int QUIC_UDP_PORT = 443;
    private static final Set<Integer> DOMAIN_PORTS = Set.of(80, 443, 8000, 8080, 8443, 8888);

    public interface Bridge {
        void toTun(byte[] packet);

        boolean protect(Socket socket);

        boolean protect(DatagramSocket socket);
    }

    private final DomainListIndex domainIndex;
    private final Bridge bridge;
    private final IpRoutingPolicy ipRoutingPolicy;
    private final boolean rejectUnknownQuicEnabled;
    private final TrafficPolicy trafficPolicy;

    private final Map<Integer, Long> addresses;
    private final Map<Long, TcpRelay> tcpFlows = new ConcurrentHashMap<>();
    private final Map<Long, DomainRelay> domainFlows = new ConcurrentHashMap<>();
    private final Map<Long, UdpRelay> udpFlows = new ConcurrentHashMap<>();
    private final Set<Long> vpnProxyFlows = ConcurrentHashMap.newKeySet();

    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    private final Selector selector;
    private final Thread ioThread;
    private volatile boolean running = true;

    public Splitter(DomainListIndex domainIndex,
                    Map<Integer, Long> addresses, Bridge bridge)
            throws IOException {
        this(domainIndex, addresses, bridge, IpRoutingPolicy.empty(), false);
    }

    public Splitter(DomainListIndex domainIndex,
                    Map<Integer, Long> addresses, Bridge bridge,
                    IpRoutingPolicy ipRoutingPolicy)
            throws IOException {
        this(domainIndex, addresses, bridge, ipRoutingPolicy, false);
    }

    public Splitter(DomainListIndex domainIndex,
                    Map<Integer, Long> addresses, Bridge bridge,
                    IpRoutingPolicy ipRoutingPolicy,
                    boolean rejectUnknownQuicEnabled)
            throws IOException {
        this(domainIndex, addresses, bridge, ipRoutingPolicy, rejectUnknownQuicEnabled, null);
    }

    public Splitter(DomainListIndex domainIndex,
                    Map<Integer, Long> addresses, Bridge bridge,
                    IpRoutingPolicy ipRoutingPolicy,
                    boolean rejectUnknownQuicEnabled,
                    TrafficPolicy trafficPolicy)
            throws IOException {
        this.domainIndex = domainIndex != null ? domainIndex : DomainListIndex.empty();
        this.addresses = addresses;
        this.bridge = bridge;
        this.ipRoutingPolicy = ipRoutingPolicy != null ? ipRoutingPolicy : IpRoutingPolicy.empty();
        this.rejectUnknownQuicEnabled = rejectUnknownQuicEnabled;
        this.trafficPolicy = trafficPolicy;
        this.selector = Selector.open();
        this.ioThread = new Thread(this::runIoLoop, "splitter-io");
        this.ioThread.setDaemon(true);
        this.ioThread.start();
        XLog.tag(TAG).i("Split tunneling enabled [rules=%d, knownAddresses=%d, directIps=%d, blockedIps=%d]",
                this.domainIndex.ruleCount(), addresses.size(),
                this.ipRoutingPolicy.directIndex().ruleCount(),
                this.ipRoutingPolicy.blockedIndex().ruleCount());
    }

    public boolean handleOutbound(IPPacket packet) {
        if (!packet.isIpv4()) {
            return handleOutbound(packet,
                    ipRoutingPolicy.decideIpv6(packet.getDestination().getAddress()));
        }
        return handleOutbound(packet, ipRoutingPolicy.decide(packet.getDestinationIpv4()));
    }

    /**
     * Same as {@link #handleOutbound(IPPacket)} but reuses the routing decision
     * already computed by the caller for this packet, avoiding repeated binary
     * searches over the IP routing indexes.
     */
    public boolean handleOutbound(IPPacket packet, RoutingDecision decision) {
        RoutingDecision effective = decision != null
                ? decision
                : (packet.isIpv4()
                        ? ipRoutingPolicy.decide(packet.getDestinationIpv4())
                        : ipRoutingPolicy.decideIpv6(packet.getDestination().getAddress()));
        if (packet.isTcp()) {
            return handleTcp(packet, effective);
        }
        if (packet.isUdp()) {
            return handleUdp(packet, effective);
        }
        return false;
    }

    public void handleInbound(IPPacket packet) {
        if (!packet.isDnsResponse()) {
            return;
        }
        String domain = packet.getDnsDomain();
        if (!domainIndex.matches(domain)) {
            return;
        }
        for (InetAddress address : packet.getDnsAddresses()) {
            remember(address, domain, "dns");
        }
    }

    private boolean resetIfBypass(IPPacket packet, RoutingDecision decision) {
        if (decision != RoutingDecision.DIRECT) {
            return false;
        }
        String sni = packet.getSni();
        if (sni != null && domainIndex.matches(sni)) {
            remember(packet.getDestination(), sni, "sni");
        }
        bridge.toTun(IPPacket.buildTcp(packet, packet.getAcknowledgment(),
                packet.getSequence() + packet.getPayloadLength(),
                IPPacket.FLAG_RST | IPPacket.FLAG_ACK, 0, null, 0, 0));
        XLog.tag(TAG).i("Tunneled flow reset before ClientHello [domain=%s, address=%s]",
                sni, packet.getDestination().getHostAddress());
        return true;
    }

    public void close() {
        running = false;
        selector.wakeup();
        for (TcpRelay relay : tcpFlows.values()) {
            relay.close();
        }
        for (DomainRelay relay : domainFlows.values()) {
            relay.close();
        }
        for (UdpRelay relay : udpFlows.values()) {
            relay.close();
        }
        try {
            selector.close();
        } catch (IOException ignored) {
        }
    }

    void register(SelectableChannel channel, int ops, Consumer<SelectionKey> handler) {
        tasks.add(() -> {
            try {
                SelectionKey key = channel.register(selector, ops, handler);
                // A non-blocking connect can finish before this task runs on the
                // selector thread. In that case OP_CONNECT may never be reported,
                // so notify the handler once if the channel is already connected.
                if ((ops & SelectionKey.OP_CONNECT) != 0
                        && channel instanceof SocketChannel
                        && ((SocketChannel) channel).isConnected()) {
                    handler.accept(key);
                }
            } catch (Exception e) {
                XLog.tag(TAG).w("Register failed: %s", e.getMessage());
            }
        });
        selector.wakeup();
    }

    void updateInterest(SelectableChannel channel, int ops) {
        tasks.add(() -> {
            SelectionKey key = channel.keyFor(selector);
            if (key != null && key.isValid()) {
                int newOps = ops;
                if ((key.interestOps() & SelectionKey.OP_CONNECT) != 0
                        && channel instanceof SocketChannel
                        && !((SocketChannel) channel).isConnected()) {
                    newOps |= SelectionKey.OP_CONNECT;
                }
                key.interestOps(newOps);
            }
        });
        selector.wakeup();
    }

    void removeTcp(long flowKey) {
        tcpFlows.remove(flowKey);
    }

    void removeDomain(long flowKey) {
        domainFlows.remove(flowKey);
    }

    void removeUdp(long flowKey) {
        udpFlows.remove(flowKey);
    }

    public boolean isVpnProxyFlow(IPPacket packet) {
        return !vpnProxyFlows.isEmpty() && vpnProxyFlows.contains(flowKey(packet));
    }

    void registerVpnProxyFlow(long flowKey) {
        vpnProxyFlows.add(flowKey);
    }

    void unregisterVpnProxyFlow(long flowKey) {
        vpnProxyFlows.remove(flowKey);
    }

    RoutingDecision decideHttpHost(String host, IPPacket template) {
        if (trafficPolicy != null) {
            if (template.isIpv4()) {
                return trafficPolicy.decide(host, template.getDestinationIpv4(), true);
            }
            return trafficPolicy.decideIpv6(host, true, template.getDestination().getAddress());
        }
        return domainIndex.matches(host) ? RoutingDecision.DIRECT : RoutingDecision.DEFAULT;
    }

    private boolean shouldInterceptDomain(IPPacket packet) {
        if (!packet.isSyn() || packet.isAck()) {
            return false;
        }
        if (!DOMAIN_PORTS.contains(packet.getDestinationPort())) {
            return false;
        }
        if (isVpnProxyFlow(packet)) {
            return false;
        }
        if (trafficPolicy != null) {
            return trafficPolicy.hasSplitTunnelDomainRules() || trafficPolicy.hasUserBlacklistRules();
        }
        return !domainIndex.isEmpty();
    }

    private boolean handleTcp(IPPacket packet, RoutingDecision decision) {
        if (decision == RoutingDecision.BLOCK) {
            return false;
        }
        if (isVpnProxyFlow(packet)) {
            return false;
        }
        long flowKey = flowKey(packet);
        DomainRelay domainRelay = domainFlows.get(flowKey);
        if (domainRelay != null) {
            domainRelay.onPacketFromApp(packet);
            return true;
        }
        TcpRelay relay = tcpFlows.get(flowKey);
        if (relay != null) {
            relay.onPacketFromApp(packet);
            return true;
        }
        if (!packet.isSyn() || packet.isAck()) {
            return resetIfBypass(packet, decision);
        }
        if (shouldInterceptDomain(packet)) {
            DomainRelay domain = DomainRelay.open(this, bridge, flowKey, packet);
            if (domain != null) {
                domainFlows.put(flowKey, domain);
                return true;
            }
        }
        if (!isBypass(decision)) {
            return false;
        }
        relay = TcpRelay.open(this, bridge, flowKey, packet);
        if (relay == null) {
            return false;
        }
        tcpFlows.put(flowKey, relay);
        return true;
    }

    private boolean handleUdp(IPPacket packet, RoutingDecision decision) {
        if (decision == RoutingDecision.BLOCK) {
            return false;
        }
        if (trafficPolicy != null && trafficPolicy.shouldBlockUdp(packet, decision)) {
            return rejectUdp(packet, decision);
        }
        long flowKey = flowKey(packet);
        UdpRelay relay = udpFlows.get(flowKey);
        if (relay == null) {
            if (!isBypass(decision)) {
                // No SNI visibility on UDP (QUIC ClientHello is encrypted): reject
                // unknown QUIC so the client falls back to TCP, where SNI routing
                // makes the direct-vs-tunnel decision.
                if ((packet.getDestinationPort() == QUIC_UDP_PORT
                        || packet.isQuicLongHeader())
                        && rejectUnknownQuicEnabled
                        && rejectUnknownQuic(packet)) {
                    return true;
                }
                return false;
            }
            relay = UdpRelay.open(this, bridge, flowKey, packet);
            if (relay == null) {
                return false;
            }
            udpFlows.put(flowKey, relay);
        }
        relay.onPacketFromApp(packet);
        return true;
    }

    private boolean rejectUdp(IPPacket packet, RoutingDecision decision) {
        byte[] icmp = packet.isIpv4()
                ? IPPacket.buildIcmpDestUnreachable(packet)
                : IPPacket.buildIcmpv6DestUnreachable(packet);
        if (icmp == null) {
            return false;
        }
        bridge.toTun(icmp);
        XLog.tag(TAG).i("UDP blocked [scope=%s, address=%s, port=%d]",
                decision == RoutingDecision.DIRECT ? "split_tunnel" : "vpn",
                packet.getDestination().getHostAddress(), packet.getDestinationPort());
        return true;
    }

    // Reject an unknown UDP/443 flow with ICMP port-unreachable so the client
    // quickly falls back to TCP (Chromium reacts to the socket error immediately,
    // instead of waiting for the QUIC handshake timeout).
    private boolean rejectUnknownQuic(IPPacket packet) {
        byte[] icmp = packet.isIpv4()
                ? IPPacket.buildIcmpDestUnreachable(packet)
                : IPPacket.buildIcmpv6DestUnreachable(packet);
        if (icmp == null) {
            return false;
        }
        bridge.toTun(icmp);
        XLog.tag(TAG).i("QUIC flow rejected, TCP fallback expected [address=%s, port=%d]",
                packet.getDestination().getHostAddress(), packet.getDestinationPort());
        return true;
    }

    static long flowKey(IPPacket packet) {
        return flowKey(packet.getSource(), packet.getDestination(),
                packet.getSourcePort(), packet.getDestinationPort());
    }

    static long flowKey(InetAddress source, InetAddress destination,
                        int sourcePort, int destinationPort) {
        if (source instanceof Inet4Address && destination instanceof Inet4Address) {
            return ((long) toInt(destination) << 32)
                    | ((long) sourcePort << 16)
                    | destinationPort;
        }
        long hash = source.hashCode();
        hash = hash * 31 + destination.hashCode();
        hash = hash * 31 + sourcePort;
        hash = hash * 31 + destinationPort;
        return hash | Long.MIN_VALUE;
    }

    private boolean isBypass(RoutingDecision decision) {
        return decision == RoutingDecision.DIRECT;
    }

    public boolean isKnownBypassAddress(int address) {
        Long expiry = addresses.get(address);
        if (expiry == null) {
            return false;
        }
        if (expiry < System.currentTimeMillis()) {
            addresses.remove(address);
            return false;
        }
        return true;
    }

    public void closeTcpFlow(IPPacket packet) {
        long key = flowKey(packet);
        TcpRelay relay = tcpFlows.remove(key);
        if (relay != null) {
            relay.close();
        }
        DomainRelay domainRelay = domainFlows.remove(key);
        if (domainRelay != null) {
            domainRelay.close();
        }
    }

    private void remember(InetAddress address, String domain, String source) {
        if (!(address instanceof Inet4Address)) {
            return;
        }
        int key = toInt(address);
        long expiry = System.currentTimeMillis() + ADDRESS_TTL_MILLIS;
        if (addresses.replace(key, expiry) != null) {
            return;
        }
        if (addresses.size() >= MAX_ADDRESSES) {
            XLog.tag(TAG).w("Bypass address limit reached [max=%d], ignoring %s",
                    MAX_ADDRESSES, address.getHostAddress());
            return;
        }
        addresses.put(key, expiry);
        XLog.tag(TAG).i("Bypass address learned [source=%s, domain=%s, address=%s, total=%d]",
                source, domain, address.getHostAddress(), addresses.size());
    }

    private static int toInt(InetAddress address) {
        byte[] raw = address.getAddress();
        return ((raw[0] & 0xFF) << 24) | ((raw[1] & 0xFF) << 16)
                | ((raw[2] & 0xFF) << 8) | (raw[3] & 0xFF);
    }

    private void runIoLoop() {
        while (running) {
            try {
                Runnable task;
                while ((task = tasks.poll()) != null) {
                    task.run();
                }
                selector.select(SELECT_TIMEOUT_MILLIS);
                Iterator<SelectionKey> keys = selector.selectedKeys().iterator();
                while (keys.hasNext()) {
                    SelectionKey key = keys.next();
                    keys.remove();
                    @SuppressWarnings("unchecked")
                    Consumer<SelectionKey> handler = (Consumer<SelectionKey>) key.attachment();
                    handler.accept(key);
                }
                evictIdleUdp();
            } catch (Exception e) {
                if (running) {
                    XLog.tag(TAG).w("Splitter io loop error [%s]: %s",
                            e.getClass().getSimpleName(), e.getMessage());
                }
            }
        }
    }

    private void evictIdleUdp() {
        long deadline = System.currentTimeMillis() - UDP_IDLE_MILLIS;
        for (UdpRelay relay : udpFlows.values()) {
            if (relay.getLastActivity() < deadline) {
                relay.close();
            }
        }
    }
}
