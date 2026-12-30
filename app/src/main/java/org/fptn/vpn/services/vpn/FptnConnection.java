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

package org.fptn.vpn.services.vpn;

import static org.fptn.vpn.enums.ConnectionSubnets.ALL_SUBNET;
import static org.fptn.vpn.enums.ConnectionSubnets.FPTN_SERVER_SUBNET;
import static org.fptn.vpn.enums.ConnectionSubnets.IP_V4_PREFIX_LENGTH;
import static org.fptn.vpn.enums.ConnectionSubnets.IP_V6_PREFIX_LENGTH;
import static org.fptn.vpn.enums.ConnectionSubnets.LOCAL_SUBNET;
import static org.fptn.vpn.enums.ConnectionSubnets.LOCAL_TUN_INTERFACE_SUBNET;
import static org.fptn.vpn.enums.ConnectionSubnets.TUN_ADDRESS;

import android.app.PendingIntent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.IpPrefix;
import android.net.Network;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.utils.AppExclusion;
import org.fptn.vpn.utils.AppRuleStore;
import org.fptn.vpn.database.entity.ServerEntity;
import org.fptn.vpn.enums.BypassCensorshipMethod;
import org.fptn.vpn.enums.ConnectionSubnets;
import org.fptn.vpn.enums.ConnectionStrategy;
import org.fptn.vpn.enums.ConnectionState;
import org.fptn.vpn.enums.NetworkType;
import org.fptn.vpn.enums.PerAppVpnMode;
import org.fptn.vpn.enums.RoutingDecision;
import org.fptn.vpn.enums.SniSpoofingMode;
import org.fptn.vpn.network.IPPacket;
import org.fptn.vpn.network.DirectDnsResolver;
import org.fptn.vpn.network.Splitter;
import org.fptn.vpn.network.TcpDnsProxy;
import org.fptn.vpn.network.TrafficPolicy;
import org.fptn.vpn.network.geo.GeoNetwork;
import org.fptn.vpn.services.websocket.DnsServers;
import org.fptn.vpn.services.websocket.WebSocketAlreadyShutdownException;
import org.fptn.vpn.services.websocket.WebSocketClientWrapper;
import org.fptn.vpn.utils.DataRateCalculator;
import org.fptn.vpn.utils.NetworkUtils;
import org.fptn.vpn.utils.IPUtils;
import org.fptn.vpn.vpnclient.exception.ErrorCode;
import org.fptn.vpn.vpnclient.exception.PVNClientException;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import inet.ipaddr.IPAddress;
import inet.ipaddr.IPAddressString;
import lombok.Getter;
import lombok.Setter;


public class FptnConnection extends Thread implements Splitter.Bridge {
    private static final String TAG = FptnConnection.class.getSimpleName();

    /**
     * Maximum packet size is constrained by the MTU
     */
    private static final int MAX_PACKET_SIZE = 1500;
    private static final int TUN_POLL_TIMEOUT_MS = 250;

    private static final ConnectionSubnets[] RESERVED_SUBNETS = {
            LOCAL_TUN_INTERFACE_SUBNET, FPTN_SERVER_SUBNET, LOCAL_SUBNET
    };

    /**
     * Google apps (YouTube, Gmail, ...) rely on these companion packages; without
     * them in the tunnel they break in allowed-only mode. Tunneled implicitly.
     */
    private static final String[] GOOGLE_SERVICE_PACKAGES = {
            "com.google.android.gms",   // Play Services
            "com.google.android.gsf",   // Services Framework
            "com.android.vending"       // Play Store
    };

    @Getter
    private final int connectionId;
    private final FptnService service;

    @Getter
    private final ServerEntity serverEntity;
    private final WebSocketClientWrapper webSocketClient;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final DataRateCalculator downloadRate = new DataRateCalculator(1000);
    private final DataRateCalculator uploadRate = new DataRateCalculator(1000);
    private final AtomicLong totalDownloadBytes = new AtomicLong(0);
    private final AtomicLong totalUploadBytes = new AtomicLong(0);
    private final Thread currentThread = this;

    @Getter
    private final AtomicInteger reconnectCount = new AtomicInteger(0);

    @Setter
    private PendingIntent configureVpnIntent;

    private volatile ParcelFileDescriptor vpnInterface;
    private FileOutputStream outputStream;

    private volatile boolean tunNeedsRecreate = false;
    private volatile boolean connectedOnce = false;
    private final AtomicBoolean processBoundToDirectNetwork = new AtomicBoolean(false);
    private final AtomicBoolean shutdownStarted = new AtomicBoolean(false);
    private volatile String pendingShutdownReason = null;

    private long connectionStartElapsedRealtime;
    private ScheduledFuture<?> onFailureScheduledTask;
    @Getter
    @Setter
    private String currentIPAddress;
    @Getter
    @Setter
    private volatile NetworkType currentNetworkType;

    private final int maxReconnectCount;
    private final int fallbackThreshold; // 0 = disabled
    private final int delayBetweenAttempts;
    private final PerAppVpnMode perAppVpnMode;
    private final AppRuleStore appRules;
    private final ConnectivityManager connectivityManager;
    private final TrafficPolicy trafficPolicy;
    private final Map<Integer, Long> bypassAddresses; // outlives reconnects
    private final DirectDnsResolver directDnsResolver;
    private volatile Splitter splitter;
    private volatile TcpDnsProxy tcpDnsProxy;
    private final String customDnsIpv4; // null when custom DNS is disabled
    private final String customDnsIpv6; // null when custom DNS is disabled

    private List<String> allowedPackages;
    private List<String> disallowedPackages;

    public FptnConnection(final FptnService service,
                          final int connectionId,
                          final ServerEntity serverEntity,
                          final String currentIPAddress,
                          final NetworkType currentNetworkType,
                          final int maxReconnectCount,
                          final int fallbackThreshold,
                          final int delayBetweenAttempts,
                          final String sniHostName,
                          final BypassCensorshipMethod censorshipStrategy,
                          final SniSpoofingMode sniSpoofingMode,
                          final ConnectionStrategy connectionStrategy,
                          final PerAppVpnMode perAppVpnMode,
                          final AppRuleStore appRules,
                          final String preFetchedToken,
                          final ConnectivityManager connectivityManager,
                          final TrafficPolicy trafficPolicy,
                          final Map<Integer, Long> bypassAddresses,
                          final String customDnsIpv4,
                          final String customDnsIpv6,
                          final DnsServers preFetchedDnsServers) {
        this.service = service;
        this.connectionId = connectionId;
        this.serverEntity = serverEntity;
        this.currentIPAddress = currentIPAddress;
        this.currentNetworkType = currentNetworkType;
        this.perAppVpnMode = perAppVpnMode;
        this.appRules = appRules;
        this.connectivityManager = connectivityManager;
        this.trafficPolicy = trafficPolicy;
        this.directDnsResolver = (trafficPolicy != null && trafficPolicy.hasSplitTunnelDomainRules())
                ? new DirectDnsResolver(this, connectivityManager) : null;
        this.bypassAddresses = bypassAddresses;
        this.customDnsIpv4 = customDnsIpv4;
        this.customDnsIpv6 = customDnsIpv6;
        this.maxReconnectCount = maxReconnectCount;
        this.fallbackThreshold = fallbackThreshold;
        this.delayBetweenAttempts = delayBetweenAttempts;
        this.webSocketClient = new WebSocketClientWrapper(
                this.serverEntity,
                TUN_ADDRESS.getIpV4Address(),
                TUN_ADDRESS.getIpV6Address(),
                this::onConnectionOpen,
                this::onMessageReceived,
                this::onConnectionFailure,
                this::protectSocket,
                sniHostName,
                censorshipStrategy,
                sniSpoofingMode,
                connectionStrategy,
                preFetchedToken,
                preFetchedDnsServers
        );
    }

    @Override
    public void run() {
        XLog.tag(TAG).i("Connection started [id=%d, server=%s, thread=%d]",
                connectionId, serverEntity.getServerInfo(), Thread.currentThread().getId());
        try {
            if (currentThread.isInterrupted() || !service.isActiveConnection(this)) {
                XLog.tag(TAG).i("[id=%d] Connection no longer active before start — aborting", connectionId);
                return;
            }
            sendConnectionStateToService(ConnectionState.CONNECTING);

            if (trafficPolicy != null
                    && (trafficPolicy.hasQuicRejectRules() || trafficPolicy.hasDirectIpRules())) {
                splitter = new Splitter(trafficPolicy.splitTunnelDomains(), bypassAddresses, this,
                        trafficPolicy.ipRoutingPolicy(), trafficPolicy.hasQuicRejectRules(),
                        trafficPolicy);
            }
            if (directDnsResolver != null) {
                tcpDnsProxy = new TcpDnsProxy(this, trafficPolicy, directDnsResolver,
                        this::sendPacketToVpn);
            }

            setupTun();
            if (currentThread.isInterrupted() || !service.isActiveConnection(this) || webSocketClient.isShutdown()) {
                XLog.tag(TAG).i("[id=%d] Connection no longer active after TUN setup — aborting", connectionId);
                return;
            }
            startWebSocketViaDirectNetwork();
            configureConnectionTimeSpeedScheduler();

            byte[] byteBuffer = new byte[MAX_PACKET_SIZE];
            while (!currentThread.isInterrupted() && runTunReadLoop(byteBuffer)) {}
        } catch (PVNClientException e) {
            XLog.tag(TAG).w("[id=%d] DISCONNECT REASON: VPN client error [code=%s, msg=%s]",
                    connectionId, e.errorCode, e.errorMessage);
            sendExceptionToService(e);
        } catch (IOException ex) {
            XLog.tag(TAG).w("[id=%d] DISCONNECT REASON: IO error — VPN likely revoked by system or another app [%s]",
                    connectionId, ex.getMessage());
            pendingShutdownReason = FptnService.DISCONNECT_REASON_SYSTEM_REVOKED;
        } catch (WebSocketAlreadyShutdownException e) {
            XLog.tag(TAG).w("[id=%d] DISCONNECT REASON: WebSocket already shut down", connectionId);
            pendingShutdownReason = FptnService.DISCONNECT_REASON_CLOSED_UNEXPECTEDLY;
        } catch (InterruptedException e) {
            XLog.tag(TAG).i("[id=%d] DISCONNECT REASON: thread interrupted — explicit disconnect or service stopped", connectionId);
        } catch (Exception e) {
            XLog.tag(TAG).e("[id=%d] DISCONNECT REASON: unexpected exception [type=%s, msg=%s, wsStarted=%b]",
                    connectionId, e.getClass().getSimpleName(), e.getMessage(), webSocketClient.isStarted());
            pendingShutdownReason = FptnService.DISCONNECT_REASON_UNEXPECTED_ERROR;
        } finally {
            shutdown();
        }
    }

    private void startWebSocketViaDirectNetwork()
            throws PVNClientException, WebSocketAlreadyShutdownException {
        bindProcessToDirectNetwork();
        try {
            webSocketClient.startWebSocket();
        } catch (PVNClientException | WebSocketAlreadyShutdownException e) {
            unbindProcessFromDirectNetwork();
            throw e;
        }
    }

    private void bindProcessToDirectNetwork() {
        if (connectivityManager == null) {
            return;
        }
        Network directNetwork = GeoNetwork.findDirectNetwork(service);
        if (directNetwork == null) {
            return;
        }
        try {
            boolean bound = connectivityManager.bindProcessToNetwork(directNetwork);
            if (bound) {
                processBoundToDirectNetwork.set(true);
                XLog.tag(TAG).i("[id=%d] Bound process to direct network for WebSocket setup", connectionId);
            } else {
                XLog.tag(TAG).w("[id=%d] Could not bind process to direct network — relying on excluded server route", connectionId);
            }
        } catch (RuntimeException e) {
            XLog.tag(TAG).w("[id=%d] Failed to bind process to direct network: %s", connectionId, e.getMessage());
        }
    }

    private void unbindProcessFromDirectNetwork() {
        if (!processBoundToDirectNetwork.compareAndSet(true, false)) {
            return;
        }
        if (connectivityManager == null) {
            return;
        }
        try {
            connectivityManager.bindProcessToNetwork(null);
            XLog.tag(TAG).i("[id=%d] Unbound process from direct network", connectionId);
        } catch (RuntimeException e) {
            XLog.tag(TAG).w("[id=%d] Failed to unbind process from direct network: %s", connectionId, e.getMessage());
        }
    }

    private void setupTun() throws UnknownHostException, PVNClientException {
        if (outputStream != null) {
            try { outputStream.close(); } catch (IOException ignored) {}
            outputStream = null;
        }

        VpnService.Builder builder = service.new Builder();
        builder.setMtu(MAX_PACKET_SIZE);
        builder.setBlocking(true);
        builder.setConfigureIntent(configureVpnIntent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false);
        }
        configurePerAppMode(builder);
        configureAddressesAndRoutes(builder);
        if (currentThread.isInterrupted() || webSocketClient.isShutdown() || !service.isActiveConnection(this)) {
            throw new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR);
        }

        ParcelFileDescriptor previous;
        synchronized (service) {
            if (currentThread.isInterrupted() || webSocketClient.isShutdown() || !service.isActiveConnection(this)) {
                throw new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR);
            }
            previous = vpnInterface;
            vpnInterface = builder.establish();
            if (vpnInterface != null) {
                FptnService.onOwnTunEstablished();
                service.onBlockingTunReplacedByRealTun();
            }
        }
        if (previous != null) {
            try { previous.close(); } catch (IOException ignored) {}
            FptnService.onOwnTunClosed();
        }

        XLog.tag(TAG).i("[id=%d] TUN interface established [fd=%s]", connectionId, vpnInterface);
        if (isTunInterfaceValid(vpnInterface)) {
            outputStream = new FileOutputStream(vpnInterface.getFileDescriptor());
        } else {
            throw new PVNClientException(ErrorCode.VPN_INTERFACE_ERROR);
        }
    }

    private boolean runTunReadLoop(byte[] byteBuffer) throws InterruptedException, WebSocketAlreadyShutdownException {
        ParcelFileDescriptor tunInterface = vpnInterface;
        if (tunInterface == null) {
            return false;
        }

        try (FileInputStream inputStream = new FileInputStream(tunInterface.getFileDescriptor())) {
            StructPollfd pollFd = new StructPollfd();
            pollFd.fd = tunInterface.getFileDescriptor();
            pollFd.events = (short) OsConstants.POLLIN;
            while (!currentThread.isInterrupted()) {
                int ready;
                try {
                    ready = Os.poll(new StructPollfd[]{pollFd}, TUN_POLL_TIMEOUT_MS);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EINTR) {
                        continue;
                    }
                    throw new IOException("TUN poll failed: " + e.getMessage(), e);
                }
                if (ready == 0) {
                    continue;
                }
                if (currentThread.isInterrupted()) {
                    break;
                }
                if ((pollFd.revents & OsConstants.POLLNVAL) != 0) {
                    throw new IOException("TUN interface closed");
                }
                if ((pollFd.revents & OsConstants.POLLIN) == 0) {
                    if ((pollFd.revents & (OsConstants.POLLERR | OsConstants.POLLHUP)) != 0) {
                        throw new IOException("TUN interface error [revents=" + pollFd.revents + "]");
                    }
                    continue;
                }
                int length = inputStream.read(byteBuffer);

                IPPacket packet = new IPPacket(byteBuffer, length);
                if (packet.isOk() && splitter != null && splitter.isVpnProxyFlow(packet)) {
                    uploadRate.update(length);
                    totalUploadBytes.addAndGet(length);
                    sendPacketToVpn(byteBuffer, length);
                    continue;
                }
                if (packet.isOk() && tcpDnsProxy != null && packet.isTcp()
                        && tcpDnsProxy.handleOutbound(packet)) {
                    continue;
                }
                if (packet.isOk() && trafficPolicy != null) {
                    byte[] blockedResponse = trafficPolicy.processDnsQuery(packet);
                    if (blockedResponse != null) {
                        if (outputStream != null) {
                            outputStream.write(blockedResponse);
                        }
                        continue;
                    }
                }

                if (packet.isOk() && directDnsResolver != null && packet.isDnsQuery()) {
                    String domain = packet.getDnsDomain();
                    if (domain != null && trafficPolicy.splitTunnelDomains().matches(domain)
                            && directDnsResolver.resolve(packet)) {
                        continue;
                    }
                }

                if (packet.isOk() && trafficPolicy != null
                        && trafficPolicy.shouldBlockEncryptedDns(packet)) {
                    byte[] blockedResponse = packet.isTcp()
                            ? buildTcpReset(packet) : buildBlockedIpResponse(packet);
                    if (blockedResponse != null && outputStream != null) {
                        outputStream.write(blockedResponse);
                    }
                    XLog.tag(TAG).i("Blocked encrypted DNS [proto=%s, address=%s, port=%d, sni=%s]",
                            packet.isTcp() ? "tcp" : "udp",
                            packet.getDestination().getHostAddress(),
                            packet.getDestinationPort(), packet.getSni());
                    continue;
                }

                if (packet.isOk() && packet.isIpv4() && trafficPolicy != null) {
                    String sni = packet.getSni();
                    boolean hasDomain = sni != null;
                    RoutingDecision routingDecision = trafficPolicy.decide(
                            sni, packet.getDestinationIpv4(), hasDomain);
                    if (routingDecision == RoutingDecision.BLOCK) {
                        if (hasDomain && splitter != null) {
                            splitter.closeTcpFlow(packet);
                        }
                        byte[] blockedResponse = hasDomain
                                ? buildTcpReset(packet) : buildBlockedIpResponse(packet);
                        if (blockedResponse != null && outputStream != null) {
                            outputStream.write(blockedResponse);
                        }
                        continue;
                    }
                    if (trafficPolicy.shouldBlockUdp(packet, routingDecision)) {
                        blockUdp(packet, routingDecision);
                        continue;
                    }
                    if (routingDecision == RoutingDecision.DIRECT) {
                        if (splitter != null) {
                            splitter.handleOutbound(packet, routingDecision);
                        }
                        continue;
                    }
                    if (splitter != null && splitter.handleOutbound(packet, routingDecision)) {
                        continue;
                    }
                } else if (packet.isOk() && !packet.isIpv4() && trafficPolicy != null) {
                    if (packet.isTcp()) {
                        String sni = packet.getSni();
                        boolean hasDomain = sni != null;
                        RoutingDecision routingDecision = trafficPolicy.decideIpv6(
                                sni, hasDomain, packet.getDestination().getAddress());
                        if (routingDecision == RoutingDecision.BLOCK) {
                            byte[] blockedResponse = hasDomain
                                    ? buildTcpReset(packet) : buildBlockedIpResponse(packet);
                            if (blockedResponse != null && outputStream != null) {
                                outputStream.write(blockedResponse);
                            }
                            continue;
                        }
                        if (routingDecision == RoutingDecision.DIRECT) {
                            if (splitter != null) {
                                splitter.handleOutbound(packet, routingDecision);
                            }
                            continue;
                        }
                        if (splitter != null && splitter.handleOutbound(packet, routingDecision)) {
                            continue;
                        }
                    } else if (packet.isUdp()) {
                        RoutingDecision routingDecision = trafficPolicy.decideIpv6(
                                null, false, packet.getDestination().getAddress());
                        if (routingDecision == RoutingDecision.BLOCK) {
                            byte[] blockedResponse = buildBlockedIpResponse(packet);
                            if (blockedResponse != null && outputStream != null) {
                                outputStream.write(blockedResponse);
                            }
                            continue;
                        }
                        if (trafficPolicy.shouldBlockUdp(packet, routingDecision)) {
                            blockUdp(packet, routingDecision);
                            continue;
                        }
                        if (routingDecision == RoutingDecision.DIRECT) {
                            if (splitter != null) {
                                splitter.handleOutbound(packet, routingDecision);
                            }
                            continue;
                        }
                        if (splitter != null && splitter.handleOutbound(packet, routingDecision)) {
                            continue;
                        }
                    } else if (splitter != null
                            && splitter.handleOutbound(packet, RoutingDecision.DEFAULT)) {
                        continue;
                    }
                } else if (packet.isOk() && splitter != null
                        && splitter.handleOutbound(packet)) {
                    continue;
                }

                uploadRate.update(length);
                totalUploadBytes.addAndGet(length);
                // If WebSocket isn't started (reconnecting), send() silently drops the packet.
                // No blocking/waiting on the native layer's reconnect state; the read loop
                // keeps draining the TUN interface regardless.
                sendPacketToVpn(byteBuffer, length);

            }
        } catch (IOException ex) {
            if (tunNeedsRecreate && !currentThread.isInterrupted()) {
                XLog.tag(TAG).i("[id=%d] TUN closed — recreating interface", connectionId);
                try {
                    setupTun();
                    tunNeedsRecreate = false;
                    XLog.tag(TAG).i("[id=%d] TUN interface recreated successfully", connectionId);
                    return true;
                } catch (Exception e) {
                    XLog.tag(TAG).e("[id=%d] Failed to recreate TUN: %s", connectionId, e.getMessage());
                }
            } else {
                XLog.tag(TAG).w("[id=%d] TUN interface closed: %s", connectionId, ex.getMessage());
            }
        }
        return false;
    }

    private static byte[] buildTcpReset(IPPacket packet) {
        return IPPacket.buildTcp(packet, packet.getAcknowledgment(),
                packet.getSequence() + packet.getPayloadLength(),
                IPPacket.FLAG_RST | IPPacket.FLAG_ACK, 0, null, 0, 0);
    }

    private static byte[] buildBlockedIpResponse(IPPacket packet) {
        if (packet.isTcp()) {
            if (packet.isSyn() && !packet.isAck()) {
                return IPPacket.buildTcp(packet, packet.getAcknowledgment(),
                        packet.getSequence() + 1,
                        IPPacket.FLAG_RST | IPPacket.FLAG_ACK, 0, null, 0, 0);
            }
            return null;
        }
        if (packet.isUdp()) {
            return packet.isIpv4()
                    ? IPPacket.buildIcmpDestUnreachable(packet)
                    : IPPacket.buildIcmpv6DestUnreachable(packet);
        }
        return null;
    }

    private void blockUdp(IPPacket packet, RoutingDecision decision) throws IOException {
        byte[] response = buildBlockedIpResponse(packet);
        if (response != null && outputStream != null) {
            outputStream.write(response);
        }
        XLog.tag(TAG).i("UDP blocked [scope=%s, address=%s, port=%d]",
                decision == RoutingDecision.DIRECT ? "split_tunnel" : "vpn",
                packet.getDestination().getHostAddress(), packet.getDestinationPort());
    }

    private void configurePerAppMode(VpnService.Builder builder) {
        if (allowedPackages == null) {
            resolvePerAppLists();
        }
        for (String packageName : allowedPackages) {
            try {
                builder.addAllowedApplication(packageName);
            } catch (PackageManager.NameNotFoundException e) {
                XLog.tag(TAG).w("[id=%d] Package not found, skipping [pkg=%s]", connectionId, packageName);
            }
        }
        for (String packageName : disallowedPackages) {
            try {
                builder.addDisallowedApplication(packageName);
            } catch (PackageManager.NameNotFoundException e) {
                XLog.tag(TAG).w("[id=%d] Package not found, skipping [pkg=%s]", connectionId, packageName);
            }
        }
    }

    private void resolvePerAppLists() {
        allowedPackages = new ArrayList<>();
        disallowedPackages = new ArrayList<>();
        String ownPackage = service.getPackageName();
        // Geo updates must use the VPN tunnel while it is connected. Android only routes an
        // app's sockets through VpnService when the app is not excluded from the VPN, so the
        // client tunnels itself. Its transport socket is protected separately (see
        // protectSocket), its WebSocket setup is bound to the direct network until the tunnel
        // opens (see startWebSocketViaDirectNetwork), and the splitter relays its own HTTP(S)
        // traffic.
        if (perAppVpnMode == PerAppVpnMode.OFF) {
            addAlwaysExcludedApps();
        } else if (perAppVpnMode == PerAppVpnMode.ONLY_ALLOWED) {
            if (appRules == null || !appRules.hasAllowed()) {
                // No apps selected: disallow every installed app except this client so no user
                // traffic is tunneled while geo updates can still use the VPN.
                for (ApplicationInfo appInfo : service.getPackageManager().getInstalledApplications(0)) {
                    if (appInfo.packageName.equalsIgnoreCase(ownPackage)) {
                        continue;
                    }
                    disallowedPackages.add(appInfo.packageName);
                }
            } else {
                // Implicitly tunnel Google's companion services so Google apps
                // (YouTube, Gmail, ...) don't break in allowed-only mode.
                allowedPackages.addAll(Arrays.asList(GOOGLE_SERVICE_PACKAGES));
                allowedPackages.add(ownPackage);
                AppExclusion exclusion = serverEntity.isCensured() ? null : new AppExclusion(service);
                for (ApplicationInfo appInfo : service.getPackageManager().getInstalledApplications(0)) {
                    String packageName = appInfo.packageName;
                    if (packageName.equalsIgnoreCase(ownPackage)) {
                        continue;
                    }
                    if ((appRules.getFlags(packageName) & AppRuleStore.FLAG_ALLOWED) == 0) {
                        continue;
                    }
                    if (exclusion != null && exclusion.isExcluded(packageName)) {
                        continue;
                    }
                    allowedPackages.add(packageName);
                }
            }
        } else if (perAppVpnMode == PerAppVpnMode.EXCEPT_DISALLOWED) {
            if (appRules != null) {
                for (ApplicationInfo appInfo : service.getPackageManager().getInstalledApplications(0)) {
                    if ((appRules.getFlags(appInfo.packageName) & AppRuleStore.FLAG_DISALLOWED) != 0) {
                        disallowedPackages.add(appInfo.packageName);
                    }
                }
            }
            addAlwaysExcludedApps();
        }
    }

    private void addAlwaysExcludedApps() {
        if (serverEntity.isCensured()) {
            return;
        }
        String ownPackage = service.getPackageName();
        AppExclusion exclusion = new AppExclusion(service);
        for (ApplicationInfo appInfo : service.getPackageManager().getInstalledApplications(0)) {
            if (appInfo.packageName.equalsIgnoreCase(ownPackage)) {
                continue;
            }
            if (exclusion.isExcluded(appInfo.packageName)) {
                disallowedPackages.add(appInfo.packageName);
            }
        }
    }

    public void shutdown() {
        if (!shutdownStarted.compareAndSet(false, true)) {
            return;
        }
        unbindProcessFromDirectNetwork();
        XLog.tag(TAG).i("[id=%d] Shutting down [alreadyInterrupted=%b]",
                connectionId, currentThread.isInterrupted());
        if (!currentThread.isInterrupted()) {
            currentThread.interrupt();
        }
        if (outputStream != null) {
            try {
                outputStream.close();
            } catch (IOException e) {
                XLog.tag(TAG).d("Unable to close output stream", e);
            }
        }
        closeVpnInterface();
        if (tcpDnsProxy != null) {
            tcpDnsProxy.close();
            tcpDnsProxy = null;
        }
        if (splitter != null) {
            splitter.close();
            splitter = null;
        }
        if (directDnsResolver != null) {
            directDnsResolver.shutdown();
        }
        webSocketClient.shutdown();
        scheduler.shutdown();

        sendConnectionStateToService(ConnectionState.DISCONNECTED, pendingShutdownReason);
    }

    private void configureConnectionTimeSpeedScheduler() {
        try {
            connectionStartElapsedRealtime = SystemClock.elapsedRealtime();
            scheduler.scheduleWithFixedDelay(() -> {
                String downloadSpeed = downloadRate.getFormatString();
                String uploadSpeed = uploadRate.getFormatString();
                long durationInSeconds = (SystemClock.elapsedRealtime() - connectionStartElapsedRealtime) / 1000L;
                sendSpeedInfoAndDurationToService(downloadSpeed, uploadSpeed, durationInSeconds,
                        totalDownloadBytes.get(), totalUploadBytes.get(),
                        downloadRate.getRateForSecond(), uploadRate.getRateForSecond());
            }, 1, 1, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            XLog.tag(TAG).i("update speed task rejected by scheduler", e);
        }
    }

    private void configureAddressesAndRoutes(VpnService.Builder builder) throws UnknownHostException, PVNClientException {
        configureDns(builder);
        IPAddress serverAddress = getServerIpAddress();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            addRoutesWithExclusions(builder, serverAddress);
        } else {
            addComplementRoutes(builder, serverAddress);
        }
    }

    private IPAddress getServerIpAddress() {
        String host = serverEntity.getHost();
        if (host == null || host.trim().isEmpty()) {
            return null;
        }
        try {
            return new IPAddressString(host.trim()).getAddress();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private boolean isAlreadyReserved(IPAddress address) {
        for (ConnectionSubnets subnet : RESERVED_SUBNETS) {
            String prefix = address.isIPv4()
                    ? subnet.getAsIpV4PrefixAsString()
                    : subnet.getAsIpV6PrefixAsString();
            IPAddress reserved = new IPAddressString(prefix).getAddress();
            if (reserved != null && reserved.contains(address)) {
                return true;
            }
        }
        return false;
    }

    private void configureDns(VpnService.Builder builder) throws PVNClientException {
        final DnsServers dnsServers = webSocketClient.getDnsServers();
        service.cacheDnsServers(serverEntity.getId(), dnsServers);

        // Custom DNS (added first so it takes priority)
        if (customDnsIpv4 != null && !customDnsIpv4.isEmpty()) {
            XLog.tag(TAG).i("[id=%d] Custom DNS configured [ipv4=%s]", connectionId, customDnsIpv4);
            builder.addDnsServer(customDnsIpv4);
            builder.addRoute(customDnsIpv4, IP_V4_PREFIX_LENGTH);
        }

        builder.addDnsServer(dnsServers.getIpv4());
        builder.addAddress(TUN_ADDRESS.getIpV4Address(), IP_V4_PREFIX_LENGTH);
        builder.addRoute(dnsServers.getIpv4(), IP_V4_PREFIX_LENGTH);

        boolean hasCustomIpv6 = customDnsIpv6 != null && !customDnsIpv6.isEmpty();
        if (hasCustomIpv6) {
            XLog.tag(TAG).i("[id=%d] Custom DNS configured [ipv6=%s]", connectionId, customDnsIpv6);
            builder.addDnsServer(customDnsIpv6);
            builder.addRoute(customDnsIpv6, IP_V6_PREFIX_LENGTH);
        }

        String ipv6Dns = dnsServers.getIpv6();
        boolean hasServerIpv6 = ipv6Dns != null && !ipv6Dns.trim().isEmpty();
        if (hasServerIpv6 && (!hasCustomIpv6 || !ipv6Dns.trim().equals(customDnsIpv6.trim()))) {
            builder.addDnsServer(ipv6Dns);
            builder.addRoute(ipv6Dns, IP_V6_PREFIX_LENGTH);
        }
        if (hasCustomIpv6 || hasServerIpv6) {
            builder.addAddress(TUN_ADDRESS.getIpV6Address(), IP_V6_PREFIX_LENGTH);
        }
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    private void addRoutesWithExclusions(VpnService.Builder builder, IPAddress serverAddress) throws UnknownHostException {
        for (ConnectionSubnets subnet : RESERVED_SUBNETS) {
            builder.excludeRoute(subnet.getAsIpV4Prefix());
            builder.excludeRoute(subnet.getAsIpV6Prefix());
        }
        if (serverAddress != null && !isAlreadyReserved(serverAddress)) {
            InetAddress inetAddress = InetAddress.getByName(serverAddress.toCanonicalString());
            int prefixLength = serverAddress.isIPv4() ? IP_V4_PREFIX_LENGTH : IP_V6_PREFIX_LENGTH;
            builder.excludeRoute(new IpPrefix(inetAddress, prefixLength));
        }
        builder.addRoute(ALL_SUBNET.getIpV4Address(), ALL_SUBNET.getV4prefix());
        builder.addRoute(ALL_SUBNET.getIpV6Address(), ALL_SUBNET.getV6prefix());
    }

    private void addComplementRoutes(VpnService.Builder builder, IPAddress serverAddress) {
        List<String> excludedV4 = new ArrayList<>();
        for (ConnectionSubnets subnet : RESERVED_SUBNETS) {
            excludedV4.add(subnet.getAsIpV4PrefixAsString());
        }
        if (serverAddress != null && serverAddress.isIPv4() && !isAlreadyReserved(serverAddress)) {
            excludedV4.add(serverAddress.toCanonicalString() + "/" + IP_V4_PREFIX_LENGTH);
        }
        addComplement(builder, ALL_SUBNET.getAsIpV4PrefixAsString(), excludedV4, IP_V4_PREFIX_LENGTH);

        List<String> excludedV6 = new ArrayList<>();
        for (ConnectionSubnets subnet : RESERVED_SUBNETS) {
            excludedV6.add(subnet.getAsIpV6PrefixAsString());
        }
        if (serverAddress != null && !serverAddress.isIPv4() && !isAlreadyReserved(serverAddress)) {
            excludedV6.add(serverAddress.toCanonicalString() + "/" + IP_V6_PREFIX_LENGTH);
        }
        addComplement(builder, ALL_SUBNET.getAsIpV6PrefixAsString(), excludedV6, IP_V6_PREFIX_LENGTH);
    }

    private void addComplement(VpnService.Builder builder, String rootPrefix,
            List<String> excludedPrefixes, int maxPrefixLength) {
        IPAddress root = new IPAddressString(rootPrefix).getAddress();
        List<IPAddress> excluded = new ArrayList<>();
        for (String prefix : excludedPrefixes) {
            excluded.add(new IPAddressString(prefix).getAddress());
        }

        List<IPAddress> included = new ArrayList<>();
        IPUtils.exclude(root, excluded, included, maxPrefixLength);
        for (IPAddress subnet : included) {
            String hostIp = subnet.getLower().toAddressString().getHostAddress().toString();
            Integer prefixLength = subnet.getLower().toAddressString().getNetworkPrefixLength();
            builder.addRoute(hostIp, prefixLength != null ? prefixLength : maxPrefixLength);
        }
        XLog.tag(TAG).i("[id=%d] Routes computed [root=%s, excluded=%d, routes=%d]",
                connectionId, rootPrefix, excluded.size(), included.size());
    }

    private void onConnectionOpen() {
        XLog.tag(TAG).i("[id=%d] WebSocket connected [reconnectCount=%d]",
                connectionId, reconnectCount.get());
        NetworkType activeNetworkType = NetworkUtils.getActiveNetworkType(connectivityManager);
        if (activeNetworkType != NetworkType.UNKNOWN) {
            currentNetworkType = activeNetworkType;
        }
        unbindProcessFromDirectNetwork();
        if (!isTunInterfaceValid(vpnInterface)) {
            XLog.tag(TAG).i("[id=%d] WebSocket opened but TUN is gone — VPN revoked, disconnecting", connectionId);
            webSocketClient.shutdown();
            service.disconnectSilently(connectionId);
            return;
        }
        reconnectCount.set(0);
        connectedOnce = true;
        if (!currentThread.isInterrupted() && service.isActiveConnection(this)) {
            sendConnectionStateToService(ConnectionState.CONNECTED);
            cancelReconnectTask();
        }
    }

    private void onMessageReceived(byte[][] packets) {
        int written = 0;

        try {
            for (byte[] data : packets) {
                if (data == null) {
                    continue;
                }
                IPPacket packet = new IPPacket(data, data.length);
                if (packet.isOk() && packet.isIpv4() && trafficPolicy != null
                        && trafficPolicy.isBlockedInbound(packet.getSourceIpv4())) {
                    continue;
                }
                if (packet.isOk() && tcpDnsProxy != null && tcpDnsProxy.handleInbound(packet)) {
                    continue;
                }
                if (packet.isOk() && splitter != null) {
                    splitter.handleInbound(packet);
                }
                FileOutputStream stream = outputStream;
                if (stream == null) {
                    break;
                }
                stream.write(data);
                written += data.length;
            }
            // Counted once per batch: both are hot on the receive path.
            downloadRate.update(written);
            totalDownloadBytes.addAndGet(written);
        } catch (Exception e) {
            XLog.tag(TAG).w("[id=%d] Failed to write packet batch to TUN after %d bytes: %s",
                    connectionId, written, e.getMessage());
            if (!tunNeedsRecreate && !currentThread.isInterrupted()) {
                tunNeedsRecreate = true;
                closeVpnInterface();
            }
        }
    }

    public void onConnectionFailure() {
        if (shutdownStarted.get() || webSocketClient.isShutdown()) {
            XLog.tag(TAG).i("[id=%d] Ignoring connection failure after shutdown", connectionId);
            return;
        }
        unbindProcessFromDirectNetwork();
        boolean tunValid = isTunInterfaceValid(vpnInterface);
        XLog.tag(TAG).w("[id=%d] Connection failure detected [wsStarted=%b, tunValid=%b, reconnectActive=%b]",
                connectionId,
                webSocketClient.isStarted(),
                tunValid,
                onFailureScheduledTask != null && !onFailureScheduledTask.isCancelled());
        if (!tunValid) {
            XLog.tag(TAG).i("[id=%d] Disconnecting silently [tunValid=%b]", connectionId, tunValid);
            service.disconnectSilently(connectionId);
            return;
        }
        if (!connectedOnce) {
            XLog.tag(TAG).e("[id=%d] Connection never established — giving up", connectionId);
            sendExceptionToService(new PVNClientException(ErrorCode.CONNECT_TO_SERVER_ERROR));
            onFailureInterrupt();
            return;
        }
        cancelReconnectTask();
        webSocketClient.stopWebSocket();
        try {
            onFailureScheduledTask = scheduler.scheduleWithFixedDelay(() -> {
                if (webSocketClient.isStarted()) {
                    XLog.tag(TAG).i("[id=%d] WebSocket already reconnected by native layer — cancelling Java retry", connectionId);
                    cancelReconnectTask();
                    return;
                }
                if (!NetworkUtils.isOnline(connectivityManager) || !NetworkUtils.isNetworkValidated(connectivityManager)) {
                    XLog.tag(TAG).i("[id=%d] No internet or unvalidated network — suspending reconnect, entering WAITING_FOR_NETWORK", connectionId);
                    cancelReconnectTask();
                    service.enterWaitingForNetwork(serverEntity.getId());
                    return;
                }
                int currentCount = reconnectCount.incrementAndGet();
                XLog.tag(TAG).i("[id=%d] Reconnecting [attempt %d/%d]", connectionId, currentCount, maxReconnectCount);
                if (!currentThread.isInterrupted() && isTunInterfaceValid(vpnInterface) && currentCount <= maxReconnectCount) {
                    if (fallbackThreshold > 0 && currentCount >= fallbackThreshold) {
                        XLog.tag(TAG).i("[id=%d] Fallback triggered [attempt %d/%d] — requesting all-server scan",
                                connectionId, currentCount, fallbackThreshold);
                        sendExceptionToService(new PVNClientException(ErrorCode.FALLBACK_TO_ALL_SERVERS));
                        onFailureInterrupt();
                        return;
                    }
                    try {
                        sendConnectionStateToService(ConnectionState.RECONNECTING, currentCount);
                        startWebSocketViaDirectNetwork();
                        cancelReconnectTask();
                    } catch (PVNClientException e) {
                        if (e.errorCode == ErrorCode.ACCESS_TOKEN_ERROR) {
                            webSocketClient.invalidateAccessToken();
                        }
                        if (e.errorCode == ErrorCode.ACCESS_TOKEN_ERROR || currentCount == maxReconnectCount) {
                            sendExceptionToService(e);
                            onFailureInterrupt();
                        }
                    } catch (WebSocketAlreadyShutdownException e) {
                        XLog.tag(TAG).w("[id=%d] WebSocket already shut down — aborting reconnect", connectionId);
                        onFailureInterrupt();
                    }
                } else {
                    XLog.tag(TAG).e("[id=%d] Reconnect limit reached [%d/%d] — giving up",
                            connectionId, currentCount, maxReconnectCount);
                    sendExceptionToService(new PVNClientException(ErrorCode.RECONNECTING_FAILED));
                    onFailureInterrupt();
                }
            }, (long) delayBetweenAttempts, delayBetweenAttempts, TimeUnit.SECONDS);
        } catch (RejectedExecutionException exception) {
            XLog.tag(TAG).e("[id=%d] Reconnect task rejected by scheduler — connection lost", connectionId);
        }
    }

    private void onFailureInterrupt() {
        if (!currentThread.isInterrupted()) {
            currentThread.interrupt();
        }
        cancelReconnectTask();
    }

    private void cancelReconnectTask() {
        if (onFailureScheduledTask != null && !onFailureScheduledTask.isCancelled()) {
            onFailureScheduledTask.cancel(true);
            onFailureScheduledTask = null;
        }
    }

    private void sendExceptionToService(PVNClientException exception) {
        service.sendExceptionToService(exception, connectionId);
    }

    private void sendSpeedInfoAndDurationToService(String downloadSpeed, String uploadSpeed, long duration, long totalDownload, long totalUpload, long downloadBps, long uploadBps) {
        service.updateSpeedInfo(downloadSpeed, uploadSpeed, duration, totalDownload, totalUpload, downloadBps, uploadBps);
    }

    private void sendConnectionStateToService(ConnectionState connectionState) {
        service.updateConnectionState(connectionState, reconnectCount.get(), connectionId, null);
    }

    private void sendConnectionStateToService(ConnectionState connectionState, String disconnectReason) {
        service.updateConnectionState(connectionState, reconnectCount.get(), connectionId, disconnectReason);
    }

    private void sendConnectionStateToService(ConnectionState connectionState, int count) {
        service.updateConnectionState(connectionState, count, connectionId, null);
    }

    private void closeVpnInterface() {
        synchronized (service) {
            if (vpnInterface != null) {
                try {
                    vpnInterface.close();
                } catch (IOException e) {
                    XLog.tag(TAG).d("Unable to close interface", e);
                }
                vpnInterface = null;
                FptnService.onOwnTunClosed();
            }
        }
    }

    private boolean isTunInterfaceValid(ParcelFileDescriptor vpnInterface) {
        return vpnInterface != null && vpnInterface.getFileDescriptor() != null && vpnInterface.getFileDescriptor().valid();
    }

    @Override
    public void toTun(byte[] packet) {
        FileOutputStream stream = outputStream;
        if (stream == null) {
            return;
        }
        try {
            stream.write(packet);
        } catch (IOException e) {
            XLog.tag(TAG).w("[id=%d] Failed to write relay packet to TUN: %s", connectionId, e.getMessage());
        }
    }

    private void sendPacketToVpn(byte[] packet, int length) {
        synchronized (webSocketClient) {
            webSocketClient.send(packet, length);
        }
    }

    @Override
    public boolean protect(java.net.Socket socket) {
        return service.protect(socket);
    }

    @Override
    public boolean protect(java.net.DatagramSocket socket) {
        return service.protect(socket);
    }

    private void protectSocket(int fd) {
        if (!service.protect(fd)) {
            XLog.tag(TAG).w("[id=%d] VpnService.protect failed [fd=%d]", connectionId, fd);
        }
    }

    public void onNetworkChanged() {
        XLog.tag(TAG).i("[id=%d] Network changed — forcing clean reconnect [wsStarted=%b]",
                connectionId, webSocketClient.isStarted());
        reconnectCount.set(0);
        onConnectionFailure();
    }
}
