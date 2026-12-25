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

package org.fptn.vpn.network.iprouting;

/**
 * Routing decision for an IPv4 destination address based on the three user
 * lists. Precedence is Blocked > VPN > Direct: an address listed in several
 * lists is blocked first, then forced through the VPN, and only otherwise
 * bypasses the tunnel.
 */
public final class IpRoutingPolicy {
    public enum Decision {
        DEFAULT,
        DIRECT,
        VPN,
        BLOCK,
    }

    private static final IpRoutingPolicy EMPTY = new IpRoutingPolicy(null, null, null);

    private final IpRoutingIndex directIndex;
    private final IpRoutingIndex vpnIndex;
    private final IpRoutingIndex blockedIndex;

    public IpRoutingPolicy(IpRoutingIndex directIndex, IpRoutingIndex vpnIndex, IpRoutingIndex blockedIndex) {
        this.directIndex = directIndex != null ? directIndex : IpRoutingIndex.empty();
        this.vpnIndex = vpnIndex != null ? vpnIndex : IpRoutingIndex.empty();
        this.blockedIndex = blockedIndex != null ? blockedIndex : IpRoutingIndex.empty();
    }

    public static IpRoutingPolicy empty() {
        return EMPTY;
    }

    public Decision decide(int ipv4) {
        if (blockedIndex.contains(ipv4)) {
            return Decision.BLOCK;
        }
        if (vpnIndex.contains(ipv4)) {
            return Decision.VPN;
        }
        if (directIndex.contains(ipv4)) {
            return Decision.DIRECT;
        }
        return Decision.DEFAULT;
    }

    public boolean isBlocked(int ipv4) {
        return blockedIndex.contains(ipv4);
    }

    public boolean isVpn(int ipv4) {
        return vpnIndex.contains(ipv4);
    }

    public boolean isDirect(int ipv4) {
        return directIndex.contains(ipv4);
    }

    public boolean hasDirect() {
        return !directIndex.isEmpty();
    }

    public boolean hasVpn() {
        return !vpnIndex.isEmpty();
    }

    public boolean hasBlocked() {
        return !blockedIndex.isEmpty();
    }

    public IpRoutingIndex directIndex() {
        return directIndex;
    }

    public IpRoutingIndex vpnIndex() {
        return vpnIndex;
    }

    public IpRoutingIndex blockedIndex() {
        return blockedIndex;
    }
}
