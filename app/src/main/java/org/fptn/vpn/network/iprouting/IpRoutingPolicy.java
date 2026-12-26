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

import org.fptn.vpn.enums.ModePriority;
import org.fptn.vpn.enums.RoutingDecision;

/**
 * IP-only routing decision for an IPv4 destination address. There are two IP
 * lists: Direct IP (split-tunnel mode) and Blocked IP (blacklist mode). When an
 * address is in both lists, {@link ModePriority} decides which mode wins.
 */
public final class IpRoutingPolicy {
    private static final IpRoutingPolicy EMPTY =
            new IpRoutingPolicy(null, null, ModePriority.BLACKLIST);

    private final IpRoutingIndex directIndex;
    private final IpRoutingIndex blockedIndex;
    private final ModePriority modePriority;

    public IpRoutingPolicy(IpRoutingIndex directIndex, IpRoutingIndex blockedIndex) {
        this(directIndex, blockedIndex, ModePriority.BLACKLIST);
    }

    public IpRoutingPolicy(IpRoutingIndex directIndex, IpRoutingIndex blockedIndex,
                           ModePriority modePriority) {
        this.directIndex = directIndex != null ? directIndex : IpRoutingIndex.empty();
        this.blockedIndex = blockedIndex != null ? blockedIndex : IpRoutingIndex.empty();
        this.modePriority = modePriority != null ? modePriority : ModePriority.BLACKLIST;
    }

    public static IpRoutingPolicy empty() {
        return EMPTY;
    }

    public RoutingDecision decide(int ipv4) {
        if (modePriority == ModePriority.BLACKLIST) {
            if (blockedIndex.contains(ipv4)) {
                return RoutingDecision.BLOCK;
            }
            if (directIndex.contains(ipv4)) {
                return RoutingDecision.DIRECT;
            }
        } else {
            if (directIndex.contains(ipv4)) {
                return RoutingDecision.DIRECT;
            }
            if (blockedIndex.contains(ipv4)) {
                return RoutingDecision.BLOCK;
            }
        }
        return RoutingDecision.DEFAULT;
    }

    public RoutingDecision decideIpv6(byte[] ipv6) {
        boolean blocked = blockedIndex.contains(ipv6);
        boolean direct = directIndex.contains(ipv6);
        if (modePriority == ModePriority.BLACKLIST) {
            if (blocked) {
                return RoutingDecision.BLOCK;
            }
            if (direct) {
                return RoutingDecision.DIRECT;
            }
        } else {
            if (direct) {
                return RoutingDecision.DIRECT;
            }
            if (blocked) {
                return RoutingDecision.BLOCK;
            }
        }
        return RoutingDecision.DEFAULT;
    }

    public boolean containsBlockedIpv6(byte[] ipv6) {
        return blockedIndex.contains(ipv6);
    }

    public boolean containsDirectIpv6(byte[] ipv6) {
        return directIndex.contains(ipv6);
    }

    public boolean containsBlocked(int ipv4) {
        return blockedIndex.contains(ipv4);
    }

    public boolean containsDirect(int ipv4) {
        return directIndex.contains(ipv4);
    }

    public boolean isBlocked(int ipv4) {
        return decide(ipv4) == RoutingDecision.BLOCK;
    }

    public boolean isDirect(int ipv4) {
        return decide(ipv4) == RoutingDecision.DIRECT;
    }

    public boolean hasDirect() {
        return !directIndex.isEmpty();
    }

    public boolean hasBlocked() {
        return !blockedIndex.isEmpty();
    }

    public ModePriority modePriority() {
        return modePriority;
    }

    public IpRoutingIndex directIndex() {
        return directIndex;
    }

    public IpRoutingIndex blockedIndex() {
        return blockedIndex;
    }
}
