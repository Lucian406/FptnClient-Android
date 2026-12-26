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

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Local TCP endpoint for one DNS-over-TCP connection. DNS messages are parsed
 * from the TCP stream and resolved one by one: split-tunnel domains through a
 * protected direct socket, everything else through the original VPN DNS path.
 */
final class TcpDnsRelay {
    private static final String TAG = TcpDnsRelay.class.getSimpleName();

    private static final int WINDOW = 32 * 1024;
    private static final int MAX_SEGMENT = 1400;
    private static final long SEQ_MASK = 0xFFFFFFFFL;
    private static final int MAX_DNS_MESSAGE = 65535;
    private static final int UPSTREAM_TIMEOUT_MS = 5000;
    private static final int DNS_TYPE_A = 1;
    private static final int DNS_TYPE_AAAA = 28;
    private static final byte[] LOOPBACK_IPV4 = {127, 0, 0, 1};
    private static final byte[] LOOPBACK_IPV6 = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1};

    private static final Random RANDOM = new Random();

    private final TcpDnsProxy proxy;
    private final Splitter.Bridge bridge;
    private final long flowKey;
    private final IPPacket template;
    private final ByteArrayOutputStream inbound = new ByteArrayOutputStream();
    private final ExecutorService worker;

    private long sendNext;
    private long receiveNext;
    private boolean connected;
    private boolean closed;
    private boolean clientFin;
    private int pendingQueries;

    TcpDnsRelay(TcpDnsProxy proxy, Splitter.Bridge bridge, long flowKey, IPPacket syn) {
        this.proxy = proxy;
        this.bridge = bridge;
        this.flowKey = flowKey;
        this.template = syn.copy();
        this.sendNext = RANDOM.nextInt() & SEQ_MASK;
        this.receiveNext = (syn.getSequence() + 1) & SEQ_MASK;
        this.worker = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "tcp-dns-relay");
            thread.setDaemon(true);
            return thread;
        });
    }

    synchronized void onPacketFromApp(IPPacket packet) {
        if (closed) {
            return;
        }
        if (packet.isRst()) {
            close();
            return;
        }
        if (packet.isSyn()) {
            if (!connected) {
                connected = true;
                sendToApp(sendNext, IPPacket.FLAG_SYN | IPPacket.FLAG_ACK, null, 0, 0);
                sendNext = (sendNext + 1) & SEQ_MASK;
            } else {
                sendToApp((sendNext - 1) & SEQ_MASK,
                        IPPacket.FLAG_SYN | IPPacket.FLAG_ACK, null, 0, 0);
            }
            return;
        }
        if (packet.isFin()) {
            clientFin = true;
            receiveNext = (receiveNext + 1) & SEQ_MASK;
            if (pendingQueries == 0) {
                sendToApp(sendNext, IPPacket.FLAG_FIN | IPPacket.FLAG_ACK, null, 0, 0);
                sendNext = (sendNext + 1) & SEQ_MASK;
                close();
            } else {
                sendAck();
            }
            return;
        }

        int offset = packet.getPayloadOffset();
        int payloadLength = packet.getPayloadLength();
        if (payloadLength > 0) {
            long sequence = packet.getSequence();
            int diff = (int) (sequence - receiveNext);
            if (diff == 0) {
                inbound.write(packet.getData(), offset, payloadLength);
                receiveNext = (receiveNext + payloadLength) & SEQ_MASK;
                sendAck();
                processInbound();
            } else if (diff < 0 && diff + payloadLength > 0) {
                int skip = -diff;
                int remaining = payloadLength - skip;
                inbound.write(packet.getData(), offset + skip, remaining);
                receiveNext = (receiveNext + remaining) & SEQ_MASK;
                sendAck();
                processInbound();
            } else {
                sendAck();
            }
        }
    }

    private void processInbound() {
        byte[] buffer = inbound.toByteArray();
        int position = 0;
        while (buffer.length - position >= 2) {
            int messageLength = ((buffer[position] & 0xFF) << 8) | (buffer[position + 1] & 0xFF);
            if (messageLength == 0 || messageLength > MAX_DNS_MESSAGE) {
                close();
                return;
            }
            if (buffer.length - position < 2 + messageLength) {
                break;
            }
            byte[] query = Arrays.copyOfRange(buffer, position, position + 2 + messageLength);
            position += 2 + messageLength;
            submitQuery(query);
        }
        if (position > 0) {
            inbound.reset();
            inbound.write(buffer, position, buffer.length - position);
        }
    }

    private void submitQuery(byte[] query) {
        pendingQueries++;
        try {
            worker.execute(() -> {
                try {
                    handleQuery(query);
                } finally {
                    queryFinished();
                }
            });
        } catch (RejectedExecutionException e) {
            pendingQueries--;
            close();
        }
    }

    private synchronized void queryFinished() {
        pendingQueries--;
        if (clientFin && pendingQueries == 0 && !closed) {
            sendToApp(sendNext, IPPacket.FLAG_FIN | IPPacket.FLAG_ACK, null, 0, 0);
            sendNext = (sendNext + 1) & SEQ_MASK;
            close();
        }
    }

    private void handleQuery(byte[] query) {
        int messageLength = query.length - 2;
        String domain = IPPacket.parseDnsQueryDomain(query, 2, messageLength);
        RoutingDecision decision = domain == null
                ? RoutingDecision.DEFAULT
                : proxy.trafficPolicy().decideDnsDomain(domain);
        byte[] response;
        if (decision == RoutingDecision.BLOCK) {
            response = buildBlockedResponse(query);
            XLog.tag(TAG).i("TCP DNS blocked [domain=%s]", domain);
        } else if (decision == RoutingDecision.DIRECT) {
            InetAddress server = proxy.directServer();
            if (server == null) {
                response = buildErrorResponse(query, 2);
                XLog.tag(TAG).w("TCP DNS direct server unavailable [domain=%s]", domain);
            } else {
                response = exchange(query, true, server);
                if (response == null) {
                    response = buildErrorResponse(query, 2);
                    XLog.tag(TAG).w("TCP DNS direct failed [domain=%s, server=%s]",
                            domain, server.getHostAddress());
                } else {
                    XLog.tag(TAG).i("TCP DNS resolved directly [domain=%s, server=%s]",
                            domain, server.getHostAddress());
                }
            }
        } else {
            InetAddress server = template.getDestination();
            if (proxy.vpnSender() != null) {
                response = proxy.resolveViaVpnTcp(query, template.getSource(), server);
                if (response == null) {
                    response = buildErrorResponse(query, 2);
                    XLog.tag(TAG).w("TCP DNS VPN path failed [domain=%s, server=%s]",
                            domain, server.getHostAddress());
                } else {
                    XLog.tag(TAG).i("TCP DNS resolved via VPN [domain=%s, server=%s]",
                            domain, server.getHostAddress());
                }
            } else {
                response = exchange(query, false, server);
                if (response == null) {
                    response = buildErrorResponse(query, 2);
                    XLog.tag(TAG).w("TCP DNS VPN path failed [domain=%s, server=%s]",
                            domain, server.getHostAddress());
                } else {
                    XLog.tag(TAG).i("TCP DNS resolved via VPN [domain=%s, server=%s]",
                            domain, server.getHostAddress());
                }
            }
        }
        if (response != null) {
            sendResponse(response);
        }
    }

    private byte[] exchange(byte[] query, boolean direct, InetAddress server) {
        Socket socket = new Socket();
        int localPort = -1;
        try {
            // Bind first so the socket has a file descriptor: VpnService.protect()
            // cannot protect an unconnected, descriptor-less Socket. Match the
            // wildcard address family to the upstream server so IPv6 works too.
            InetAddress wildcard = server instanceof Inet6Address
                    ? InetAddress.getByAddress(new byte[16])
                    : InetAddress.getByAddress(new byte[4]);
            socket.bind(new InetSocketAddress(wildcard, 0));
            localPort = socket.getLocalPort();
            if (direct) {
                if (!bridge.protect(socket)) {
                    return null;
                }
            } else {
                proxy.registerProxyPort(localPort);
            }
            socket.connect(new InetSocketAddress(server, proxy.dnsPort()), UPSTREAM_TIMEOUT_MS);
            socket.setSoTimeout(UPSTREAM_TIMEOUT_MS);
            OutputStream output = socket.getOutputStream();
            output.write(query);
            output.flush();
            DataInputStream input = new DataInputStream(socket.getInputStream());
            int length = input.readUnsignedShort();
            if (length <= 0) {
                return null;
            }
            byte[] response = new byte[2 + length];
            response[0] = (byte) (length >> 8);
            response[1] = (byte) length;
            input.readFully(response, 2, length);
            return response;
        } catch (IOException e) {
            XLog.tag(TAG).w("TCP DNS upstream error [direct=%b, server=%s]: %s",
                    direct, server.getHostAddress(), e.getMessage());
            return null;
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            if (localPort >= 0) {
                proxy.unregisterProxyPort(localPort);
            }
        }
    }

    private synchronized void sendResponse(byte[] response) {
        if (closed || response == null) {
            return;
        }
        int offset = 0;
        while (offset < response.length) {
            int chunk = Math.min(MAX_SEGMENT, response.length - offset);
            sendToApp(sendNext, IPPacket.FLAG_PSH | IPPacket.FLAG_ACK,
                    response, offset, chunk);
            sendNext = (sendNext + chunk) & SEQ_MASK;
            offset += chunk;
        }
    }

    private void sendAck() {
        sendToApp(sendNext, IPPacket.FLAG_ACK, null, 0, 0);
    }

    private void sendToApp(long seq, int flags, byte[] payload, int offset, int length) {
        bridge.toTun(IPPacket.buildTcp(template, seq & SEQ_MASK, receiveNext,
                flags, WINDOW, payload, offset, length));
    }

    private static byte[] buildErrorResponse(byte[] query, int rcode) {
        int messageLength = query.length - 2;
        int questionEnd = IPPacket.parseDnsQuestionEnd(query, 2, messageLength);
        int questionLength = questionEnd >= 0 ? questionEnd - 2 : messageLength;
        byte[] out = new byte[2 + questionLength];
        out[0] = (byte) (questionLength >> 8);
        out[1] = (byte) questionLength;
        System.arraycopy(query, 2, out, 2, questionLength);
        int base = 2;
        out[base + 2] = (byte) ((out[base + 2] & 0x01) | 0x80);
        out[base + 3] = (byte) (0x80 | (rcode & 0x0F));
        writeU16(out, base + 6, 0);
        writeU16(out, base + 8, 0);
        writeU16(out, base + 10, 0);
        return out;
    }

    private static byte[] buildBlockedResponse(byte[] query) {
        int messageLength = query.length - 2;
        int questionEnd = IPPacket.parseDnsQuestionEnd(query, 2, messageLength);
        if (questionEnd < 0) {
            return buildErrorResponse(query, 3);
        }
        int qtype = IPPacket.parseDnsQueryType(query, 2, messageLength);
        byte[] rdata;
        if (qtype == DNS_TYPE_A) {
            rdata = LOOPBACK_IPV4;
        } else if (qtype == DNS_TYPE_AAAA) {
            rdata = LOOPBACK_IPV6;
        } else {
            return buildErrorResponse(query, 3);
        }
        int questionLength = questionEnd - 2;
        int answerLength = 2 + 2 + 2 + 4 + 2 + rdata.length;
        int total = questionLength + answerLength;
        byte[] out = new byte[2 + total];
        out[0] = (byte) (total >> 8);
        out[1] = (byte) total;
        System.arraycopy(query, 2, out, 2, questionLength);
        int base = 2;
        out[base + 2] = (byte) ((out[base + 2] & 0x01) | 0x80);
        out[base + 3] = (byte) 0x80;
        writeU16(out, base + 6, 1);
        writeU16(out, base + 8, 0);
        writeU16(out, base + 10, 0);
        int at = 2 + questionLength;
        out[at++] = (byte) 0xC0;
        out[at++] = 0x0C;
        writeU16(out, at, qtype);
        at += 2;
        writeU16(out, at, 1);
        at += 2;
        writeU32(out, at, 60);
        at += 4;
        writeU16(out, at, rdata.length);
        at += 2;
        System.arraycopy(rdata, 0, out, at, rdata.length);
        return out;
    }

    private static void writeU16(byte[] out, int index, int value) {
        out[index] = (byte) (value >> 8);
        out[index + 1] = (byte) value;
    }

    private static void writeU32(byte[] out, int index, long value) {
        out[index] = (byte) (value >> 24);
        out[index + 1] = (byte) (value >> 16);
        out[index + 2] = (byte) (value >> 8);
        out[index + 3] = (byte) value;
    }

    synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        worker.shutdownNow();
        proxy.removeFlow(flowKey, this);
    }
}
