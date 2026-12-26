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

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Minimal TCP client for one DNS-over-TCP query sent through the VPN tunnel.
 * The VPN app's own sockets bypass the VPN (its package is disallowed), so a
 * non-split TCP DNS query cannot use a normal socket; instead it is sent as raw
 * IP packets through the WebSocket tunnel and the reply is intercepted before
 * it reaches TUN.
 */
final class VpnTcpDnsQuery {
    private static final String TAG = VpnTcpDnsQuery.class.getSimpleName();

    private static final int WINDOW = 32 * 1024;
    private static final long SEQ_MASK = 0xFFFFFFFFL;
    private static final int TIMEOUT_MS = 5000;
    private static final int DNS_PORT = 53;
    private static final Random RANDOM = new Random();

    private final TcpDnsProxy proxy;
    private final InetAddress source;
    private final InetAddress destination;
    private final int sourcePort;
    private final byte[] query;
    private final ByteArrayOutputStream response = new ByteArrayOutputStream();
    private final CompletableFuture<byte[]> future = new CompletableFuture<>();

    private long clientSeq = RANDOM.nextInt() & SEQ_MASK;
    private long serverSeq;
    private long expectedServerSeq;
    private long ack;
    private boolean synAckReceived;
    private boolean closed;

    VpnTcpDnsQuery(TcpDnsProxy proxy, InetAddress source, InetAddress destination,
                   int sourcePort, byte[] tcpDnsQuery) {
        this.proxy = proxy;
        this.source = source;
        this.destination = destination;
        this.sourcePort = sourcePort;
        this.query = tcpDnsQuery;
    }

    boolean matches(IPPacket packet) {
        return packet.getSourcePort() == DNS_PORT
                && packet.getDestinationPort() == sourcePort
                && destination.equals(packet.getSource())
                && source.equals(packet.getDestination());
    }

    byte[] run() {
        try {
            send(IPPacket.FLAG_SYN, null, 0, 0);
            return future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            XLog.tag(TAG).w("VPN TCP DNS query failed [dst=%s]: %s",
                    destination.getHostAddress(), e.getMessage());
            cancel();
            return null;
        }
    }

    synchronized void onPacket(IPPacket packet) {
        if (closed) {
            return;
        }
        if (packet.isRst()) {
            complete(null);
            return;
        }
        if (packet.isSyn() && packet.isAck()) {
            if (!synAckReceived) {
                synAckReceived = true;
                serverSeq = packet.getSequence();
                expectedServerSeq = (serverSeq + 1) & SEQ_MASK;
                clientSeq = (clientSeq + 1) & SEQ_MASK;
                ack = expectedServerSeq;
                send(IPPacket.FLAG_ACK, null, 0, 0);
                send(IPPacket.FLAG_PSH | IPPacket.FLAG_ACK, query, 0, query.length);
                clientSeq = (clientSeq + query.length) & SEQ_MASK;
            }
            return;
        }
        if (packet.isFin()) {
            complete(completeResponse());
            return;
        }
        int payloadLength = packet.getPayloadLength();
        if (payloadLength > 0) {
            long sequence = packet.getSequence();
            int diff = (int) (sequence - expectedServerSeq);
            if (diff == 0) {
                response.write(packet.getData(), packet.getPayloadOffset(), payloadLength);
                expectedServerSeq = (expectedServerSeq + payloadLength) & SEQ_MASK;
                ack = expectedServerSeq;
                send(IPPacket.FLAG_ACK, null, 0, 0);
                checkComplete();
            } else if (diff < 0 && diff + payloadLength > 0) {
                int skip = -diff;
                int remaining = payloadLength - skip;
                response.write(packet.getData(), packet.getPayloadOffset() + skip, remaining);
                expectedServerSeq = (expectedServerSeq + remaining) & SEQ_MASK;
                ack = expectedServerSeq;
                send(IPPacket.FLAG_ACK, null, 0, 0);
                checkComplete();
            }
        }
    }

    private void checkComplete() {
        byte[] result = completeResponse();
        if (result == null) {
            return;
        }
        send(IPPacket.FLAG_FIN | IPPacket.FLAG_ACK, null, 0, 0);
        clientSeq = (clientSeq + 1) & SEQ_MASK;
        complete(result);
    }

    private byte[] completeResponse() {
        byte[] data = response.toByteArray();
        if (data.length < 2) {
            return null;
        }
        int length = ((data[0] & 0xFF) << 8) | (data[1] & 0xFF);
        if (length <= 0 || length > 65535) {
            return null;
        }
        if (data.length < 2 + length) {
            return null;
        }
        return Arrays.copyOfRange(data, 0, 2 + length);
    }

    private synchronized void send(int flags, byte[] payload, int offset, int length) {
        if (closed) {
            return;
        }
        byte[] packet = IPPacket.buildTcpRequest(source, destination, sourcePort, DNS_PORT,
                clientSeq, ack, flags, WINDOW, payload, offset, length);
        proxy.vpnSender().send(packet, packet.length);
    }

    private synchronized void complete(byte[] result) {
        if (closed) {
            return;
        }
        closed = true;
        future.complete(result);
        proxy.scheduleRemoveVpnQuery(sourcePort, this);
    }

    synchronized void cancel() {
        if (!closed) {
            send(IPPacket.FLAG_RST | IPPacket.FLAG_ACK, null, 0, 0);
            closed = true;
        }
        future.complete(null);
        proxy.removeVpnQuery(sourcePort, this);
    }
}
