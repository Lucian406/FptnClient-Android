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
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Random;

/**
 * TCP relay for domain-identifiable protocols. It completes the client
 * handshake locally, reads the first HTTP request (Host header) or TLS
 * ClientHello (SNI) and only then decides whether the flow belongs to the
 * split tunnel (direct), the blacklist (block) or the VPN (default). This
 * closes the plain-HTTP gap and makes HTTPS split tunneling work without
 * relying on a SYN-time SNI guess.
 */
final class DomainRelay {
    private static final String TAG = DomainRelay.class.getSimpleName();

    private static final int WINDOW = 32 * 1024;
    private static final int SEND_BUFFER = 64 * 1024;
    private static final int MAX_SEGMENT = 1400;
    private static final int MAX_INITIAL = 32 * 1024;
    private static final long SEQ_MASK = 0xFFFFFFFFL;

    private static final String[] HTTP_METHODS = {
            "GET ", "POST ", "HEAD ", "PUT ", "DELETE ", "OPTIONS ", "PATCH ", "CONNECT ", "TRACE "
    };

    private static final String H2C_PREFACE = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n";

    private static final Random RANDOM = new Random();

    private final Splitter splitter;
    private final Splitter.Bridge bridge;
    private final long flowKey;
    private final IPPacket template;

    private final ByteArrayOutputStream request = new ByteArrayOutputStream();
    private final ByteBuffer toServer = ByteBuffer.allocate(SEND_BUFFER);
    private final ByteBuffer fromServer = ByteBuffer.allocate(MAX_SEGMENT);

    private SocketChannel channel;
    private long sendNext;
    private long receiveNext;
    private boolean connected;
    private boolean closed;
    private boolean decided;
    private boolean clientFin;
    private boolean vpnProxyRegistered;
    private long vpnProxyKey;

    private DomainRelay(Splitter splitter, Splitter.Bridge bridge, long flowKey, IPPacket syn) {
        this.splitter = splitter;
        this.bridge = bridge;
        this.flowKey = flowKey;
        this.template = syn.copy();
        this.sendNext = RANDOM.nextInt() & SEQ_MASK;
        this.receiveNext = (syn.getSequence() + 1) & SEQ_MASK;
    }

    static DomainRelay open(Splitter splitter, Splitter.Bridge bridge, long flowKey, IPPacket syn) {
        DomainRelay relay = new DomainRelay(splitter, bridge, flowKey, syn);
        relay.sendToApp(relay.sendNext, IPPacket.FLAG_SYN | IPPacket.FLAG_ACK, null, 0, 0);
        relay.sendNext = (relay.sendNext + 1) & SEQ_MASK;
        XLog.tag(TAG).i("Domain relay opened [dst=%s:%d]",
                syn.getDestination().getHostAddress(), syn.getDestinationPort());
        return relay;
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
            if (connected) {
                sendToApp(sendNext - 1, IPPacket.FLAG_SYN | IPPacket.FLAG_ACK, null, 0, 0);
            }
            return;
        }

        int offset = packet.getPayloadOffset();
        int payloadLength = packet.getPayloadLength();
        if (payloadLength > 0) {
            if (packet.getSequence() != receiveNext) {
                sendAck();
                return;
            }
            if (!decided) {
                if (request.size() + payloadLength > MAX_INITIAL) {
                    decide(null, -1);
                    if (toServer.remaining() < payloadLength) {
                        sendRst();
                        return;
                    }
                    toServer.put(packet.getData(), offset, payloadLength);
                    receiveNext = (receiveNext + payloadLength) & SEQ_MASK;
                    sendAck();
                    return;
                }
                request.write(packet.getData(), offset, payloadLength);
                receiveNext = (receiveNext + payloadLength) & SEQ_MASK;
                sendAck();
                tryDecide();
            } else {
                if (toServer.remaining() < payloadLength) {
                    sendRst();
                    return;
                }
                toServer.put(packet.getData(), offset, payloadLength);
                receiveNext = (receiveNext + payloadLength) & SEQ_MASK;
                if (channel != null) {
                    splitter.updateInterest(channel, connected
                            ? (SelectionKey.OP_READ | SelectionKey.OP_WRITE)
                            : SelectionKey.OP_CONNECT);
                }
                sendAck();
            }
        }

        if (packet.isFin()) {
            clientFin = true;
            receiveNext = (receiveNext + 1) & SEQ_MASK;
            sendAck();
            if (!decided) {
                decide(null, -1);
            }
            if (channel != null) {
                splitter.updateInterest(channel, connected
                        ? (SelectionKey.OP_READ | SelectionKey.OP_WRITE)
                        : SelectionKey.OP_CONNECT);
            }
        }
    }

    private void tryDecide() {
        if (decided) {
            return;
        }
        byte[] data = request.toByteArray();
        if (data.length == 0) {
            return;
        }
        if (isH2cPrefacePrefix(data)) {
            if (data.length < H2C_PREFACE.length()) {
                if (data.length >= MAX_INITIAL) {
                    decide(null, -1);
                }
                return;
            }
            if (startsWith(data, H2C_PREFACE)) {
                blockH2c();
                return;
            }
        }
        if (isTlsCandidate(data)) {
            if (data.length < 5) {
                return;
            }
            int recordLength = ((data[3] & 0xFF) << 8) | (data[4] & 0xFF);
            int total = 5 + recordLength;
            if (data.length < total && data.length < MAX_INITIAL) {
                return;
            }
            int parseLength = Math.min(data.length, total);
            decide(IPPacket.parseSni(data, 0, parseLength), -1);
            return;
        }
        if (looksLikeHttp(data)) {
            int headerEnd = findHeaderEnd(data);
            if (headerEnd < 0) {
                if (data.length >= MAX_INITIAL) {
                    decide(null, -1);
                }
                return;
            }
            if (isH2cUpgrade(data, headerEnd)) {
                blockH2c();
                return;
            }
            decide(parseHost(data, headerEnd), headerEnd);
            return;
        }
        if (data.length >= 4) {
            decide(null, -1);
        }
    }

    private void blockH2c() {
        if (decided) {
            return;
        }
        decided = true;
        XLog.tag(TAG).i("Domain h2c blocked [dst=%s:%d]",
                template.getDestination().getHostAddress(), template.getDestinationPort());
        sendRst();
    }

    private void decide(String host, int httpHeaderEnd) {
        if (decided) {
            return;
        }
        decided = true;
        RoutingDecision decision = host != null
                ? splitter.decideHttpHost(host, template)
                : RoutingDecision.DEFAULT;
        if (decision == RoutingDecision.BLOCK) {
            XLog.tag(TAG).i("Domain host blocked [host=%s, dst=%s:%d]",
                    host, template.getDestination().getHostAddress(),
                    template.getDestinationPort());
            sendRst();
            return;
        }
        boolean direct = decision == RoutingDecision.DIRECT;
        byte[] data = request.toByteArray();
        if (httpHeaderEnd >= 0) {
            data = rewriteHttpRequest(data, httpHeaderEnd);
        }
        if (data.length > toServer.capacity()) {
            sendRst();
            return;
        }
        toServer.put(data);
        if (!openSocket(direct)) {
            sendRst();
            return;
        }
        XLog.tag(TAG).i("Domain host routed [host=%s, decision=%s, dst=%s:%d]",
                host, decision, template.getDestination().getHostAddress(),
                template.getDestinationPort());
    }

    private boolean openSocket(boolean direct) {
        try {
            channel = SocketChannel.open();
            channel.configureBlocking(false);
            if (direct) {
                if (!bridge.protect(channel.socket())) {
                    throw new IOException("protect failed");
                }
            } else {
                channel.bind(new InetSocketAddress(0));
                int localPort = channel.socket().getLocalPort();
                vpnProxyKey = Splitter.flowKey(template.getSource(), template.getDestination(),
                        localPort, template.getDestinationPort());
                splitter.registerVpnProxyFlow(vpnProxyKey);
                vpnProxyRegistered = true;
            }
            boolean connectedNow = channel.connect(new InetSocketAddress(
                    template.getDestination(), template.getDestinationPort()));
            splitter.register(channel,
                    connectedNow ? (SelectionKey.OP_READ | SelectionKey.OP_WRITE)
                            : SelectionKey.OP_CONNECT,
                    this::onSelected);
            if (connectedNow) {
                onConnected();
            }
            return true;
        } catch (Exception e) {
            XLog.tag(TAG).w("Domain relay socket failed [direct=%b, dst=%s:%d]: %s",
                    direct, template.getDestination(), template.getDestinationPort(),
                    e.getMessage());
            closeChannel();
            unregisterVpnProxy();
            return false;
        }
    }

    private void onSelected(SelectionKey key) {
        if (closed) {
            return;
        }
        try {
            if (channel.isConnected()) {
                onConnected();
            } else if (key.isConnectable() && channel.finishConnect()) {
                onConnected();
            }
            if (key.isValid() && key.isWritable()) {
                flushToServer();
            }
            if (key.isValid() && key.isReadable()) {
                readFromServer();
            }
        } catch (IOException | RuntimeException e) {
            if (closed) {
                return;
            }
            XLog.tag(TAG).w("Domain relay error [%s]: %s",
                    e.getClass().getSimpleName(), e.getMessage());
            synchronized (this) {
                sendRst();
            }
        }
    }

    private synchronized void onConnected() {
        if (connected) {
            return;
        }
        connected = true;
        XLog.tag(TAG).i("Domain relay connected [dst=%s:%d]",
                template.getDestination().getHostAddress(), template.getDestinationPort());
        try {
            flushToServer();
        } catch (IOException e) {
            sendRst();
            return;
        }
        splitter.updateInterest(channel, SelectionKey.OP_READ | SelectionKey.OP_WRITE);
    }

    private synchronized void flushToServer() throws IOException {
        if (channel == null) {
            return;
        }
        toServer.flip();
        if (toServer.hasRemaining()) {
            channel.write(toServer);
        }
        toServer.compact();
        if (clientFin && toServer.position() == 0) {
            try {
                channel.shutdownOutput();
            } catch (IOException ignored) {
            }
        }
        int ops = SelectionKey.OP_READ;
        if (toServer.position() > 0) {
            ops |= SelectionKey.OP_WRITE;
        }
        splitter.updateInterest(channel, ops);
    }

    private void readFromServer() throws IOException {
        while (true) {
            fromServer.clear();
            int read = channel.read(fromServer);
            if (read == 0) {
                return;
            }
            synchronized (this) {
                if (read < 0) {
                    sendToApp(sendNext, IPPacket.FLAG_FIN | IPPacket.FLAG_ACK, null, 0, 0);
                    sendNext = (sendNext + 1) & SEQ_MASK;
                    close();
                    return;
                }
                sendToApp(sendNext, IPPacket.FLAG_PSH | IPPacket.FLAG_ACK,
                        fromServer.array(), 0, read);
                sendNext = (sendNext + read) & SEQ_MASK;
            }
        }
    }

    private void sendAck() {
        sendToApp(sendNext, IPPacket.FLAG_ACK, null, 0, 0);
    }

    private void sendRst() {
        sendToApp(sendNext, IPPacket.FLAG_RST | IPPacket.FLAG_ACK, null, 0, 0);
        close();
    }

    private void sendToApp(long seq, int flags, byte[] payload, int offset, int length) {
        bridge.toTun(IPPacket.buildTcp(template, seq & SEQ_MASK, receiveNext,
                flags, WINDOW, payload, offset, length));
    }

    synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        closeChannel();
        unregisterVpnProxy();
        splitter.removeDomain(flowKey);
    }

    private void closeChannel() {
        if (channel != null) {
            try {
                channel.close();
            } catch (IOException ignored) {
            }
            channel = null;
        }
    }

    private void unregisterVpnProxy() {
        if (vpnProxyRegistered) {
            splitter.unregisterVpnProxyFlow(vpnProxyKey);
            vpnProxyRegistered = false;
        }
    }

    private static boolean isTlsCandidate(byte[] data) {
        if (data.length == 0 || (data[0] & 0xFF) != 0x16) {
            return false;
        }
        return data.length < 2 || (data[1] & 0xFF) == 0x03;
    }

    private static boolean looksLikeHttp(byte[] data) {
        if (data.length < 4) {
            return true;
        }
        for (String method : HTTP_METHODS) {
            if (startsWith(data, method)) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWith(byte[] data, String prefix) {
        if (data.length < prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if ((data[i] & 0xFF) != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isH2cPrefacePrefix(byte[] data) {
        int length = Math.min(data.length, H2C_PREFACE.length());
        for (int i = 0; i < length; i++) {
            if ((data[i] & 0xFF) != H2C_PREFACE.charAt(i)) {
                return false;
            }
        }
        return length > 0;
    }

    private static boolean isH2cUpgrade(byte[] data, int headerEnd) {
        String text = new String(data, 0, headerEnd, StandardCharsets.ISO_8859_1);
        String[] lines = text.split("\r\n");
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = lines[i].substring(0, colon).trim();
            String value = lines[i].substring(colon + 1).trim();
            if (name.equalsIgnoreCase("HTTP2-Settings")) {
                return true;
            }
            if (name.equalsIgnoreCase("Upgrade")
                    && value.toLowerCase(Locale.ROOT).contains("h2c")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Forces one HTTP request per connection by replacing any Connection/Keep-Alive
     * headers with Connection: close. This prevents a client from reusing a keep-alive
     * connection for a request with a different Host after the first request was routed.
     * Upgrade requests (WebSocket, etc.) are left untouched.
     */
    private static byte[] rewriteHttpRequest(byte[] data, int headerEnd) {
        String headers = new String(data, 0, headerEnd, StandardCharsets.ISO_8859_1);
        String[] lines = headers.split("\r\n", -1);
        if (lines.length == 0 || lines[0].startsWith("CONNECT ")) {
            return data;
        }
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = lines[i].substring(0, colon).trim();
            if (name.equalsIgnoreCase("Upgrade")) {
                return data;
            }
            if (name.equalsIgnoreCase("Connection")
                    && lines[i].substring(colon + 1).toLowerCase(Locale.ROOT).contains("upgrade")) {
                return data;
            }
        }
        StringBuilder out = new StringBuilder(headers.length() + 32);
        out.append(lines[0]).append("\r\n");
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) {
                if (!lines[i].isEmpty()) {
                    out.append(lines[i]).append("\r\n");
                }
                continue;
            }
            String name = lines[i].substring(0, colon).trim();
            if (name.equalsIgnoreCase("Connection")
                    || name.equalsIgnoreCase("Keep-Alive")
                    || name.equalsIgnoreCase("Proxy-Connection")) {
                continue;
            }
            out.append(lines[i]).append("\r\n");
        }
        out.append("Connection: close\r\n\r\n");
        byte[] headerBytes = out.toString().getBytes(StandardCharsets.ISO_8859_1);
        int bodyOffset = headerEnd + 4;
        byte[] result = new byte[headerBytes.length + (data.length - bodyOffset)];
        System.arraycopy(headerBytes, 0, result, 0, headerBytes.length);
        System.arraycopy(data, bodyOffset, result, headerBytes.length, data.length - bodyOffset);
        return result;
    }

    private static int findHeaderEnd(byte[] data) {
        for (int i = 0; i + 3 < data.length; i++) {
            if (data[i] == '\r' && data[i + 1] == '\n'
                    && data[i + 2] == '\r' && data[i + 3] == '\n') {
                return i;
            }
        }
        return -1;
    }

    private static String parseHost(byte[] data, int headerEnd) {
        String text = new String(data, 0, headerEnd, StandardCharsets.ISO_8859_1);
        String[] lines = text.split("\r\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            if (!line.substring(0, colon).trim().equalsIgnoreCase("Host")) {
                continue;
            }
            String value = line.substring(colon + 1).trim();
            if (value.isEmpty()) {
                return null;
            }
            if (value.startsWith("[")) {
                int end = value.indexOf(']');
                if (end > 1) {
                    return value.substring(1, end).toLowerCase(Locale.ROOT);
                }
            }
            int port = value.lastIndexOf(':');
            if (port > 0 && value.indexOf(':') == port) {
                value = value.substring(0, port);
            }
            value = value.toLowerCase(Locale.ROOT);
            if (value.endsWith(".")) {
                value = value.substring(0, value.length() - 1);
            }
            return value.isEmpty() ? null : value;
        }
        return null;
    }
}
