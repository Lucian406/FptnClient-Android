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

import org.fptn.vpn.enums.DomainCheckStrategy;
import org.fptn.vpn.enums.ModePriority;
import org.fptn.vpn.enums.RoutingDecision;
import org.fptn.vpn.network.iprouting.IpRoutingPolicy;

/**
 * Combines the two user modes and the domain-check strategy into one decision.
 *
 * <p>Mode priority orders the modes: the higher-priority mode's rules are
 * checked first (both its domain rule and its IP rule). The domain-check
 * strategy only orders the rules inside each mode:
 * <ul>
 *   <li>{@link DomainCheckStrategy#DOMAIN_ONLY}: for connections with a known
 *       domain only domain rules are checked; IP rules apply to IP literals;</li>
 *   <li>{@link DomainCheckStrategy#DOMAIN_THEN_IP}: within each mode the
 *       domain rule is checked before the IP rule;</li>
 *   <li>{@link DomainCheckStrategy#ALWAYS_IP}: within each mode the IP rule is
 *       checked before the domain rule.</li>
 * </ul>
 */
public final class TrafficPolicy {
    private final DomainBlocker domainBlocker;
    private final DomainListIndex splitTunnelDomains;
    private final IpRoutingPolicy ipRoutingPolicy;
    private final ModePriority modePriority;
    private final DomainCheckStrategy domainCheckStrategy;
    private final boolean blockUdpVpn;
    private final boolean blockUdpSplitTunnel;

    public TrafficPolicy(DomainBlocker domainBlocker,
                         DomainListIndex splitTunnelDomains,
                         IpRoutingPolicy ipRoutingPolicy,
                         ModePriority modePriority,
                         DomainCheckStrategy domainCheckStrategy) {
        this(domainBlocker, splitTunnelDomains, ipRoutingPolicy, modePriority,
                domainCheckStrategy, false, false);
    }

    public TrafficPolicy(DomainBlocker domainBlocker,
                         DomainListIndex splitTunnelDomains,
                         IpRoutingPolicy ipRoutingPolicy,
                         ModePriority modePriority,
                         DomainCheckStrategy domainCheckStrategy,
                         boolean blockUdpVpn,
                         boolean blockUdpSplitTunnel) {
        this.domainBlocker = domainBlocker;
        this.splitTunnelDomains = splitTunnelDomains;
        this.ipRoutingPolicy = ipRoutingPolicy != null ? ipRoutingPolicy : IpRoutingPolicy.empty();
        this.modePriority = modePriority != null ? modePriority : ModePriority.BLACKLIST;
        this.domainCheckStrategy = domainCheckStrategy != null
                ? domainCheckStrategy : DomainCheckStrategy.DOMAIN_THEN_IP;
        this.blockUdpVpn = blockUdpVpn;
        this.blockUdpSplitTunnel = blockUdpSplitTunnel;
    }

    public RoutingDecision decide(String domain, int ipv4, boolean hasDomain) {
        boolean domainKnown = hasDomain;
        boolean blacklistDomain = hasDomain && domainBlocker != null
                && domainBlocker.isBlacklisted(domain);
        boolean splitTunnelDomain = hasDomain && splitTunnelDomains != null
                && splitTunnelDomains.matches(domain);
        boolean blockedIp = ipRoutingPolicy.containsBlocked(ipv4);
        boolean directIp = ipRoutingPolicy.containsDirect(ipv4);

        if (modePriority == ModePriority.BLACKLIST) {
            RoutingDecision decision = evaluate(blacklistDomain, blockedIp, domainKnown,
                    RoutingDecision.BLOCK);
            if (decision != RoutingDecision.DEFAULT) {
                return decision;
            }
            return evaluate(splitTunnelDomain, directIp, domainKnown, RoutingDecision.DIRECT);
        }

        RoutingDecision decision = evaluate(splitTunnelDomain, directIp, domainKnown,
                RoutingDecision.DIRECT);
        if (decision != RoutingDecision.DEFAULT) {
            return decision;
        }
        return evaluate(blacklistDomain, blockedIp, domainKnown, RoutingDecision.BLOCK);
    }

    public RoutingDecision decideIpv6(String domain, boolean hasDomain, byte[] ipv6) {
        boolean blacklistDomain = hasDomain && domainBlocker != null
                && domainBlocker.isBlacklisted(domain);
        boolean splitTunnelDomain = hasDomain && splitTunnelDomains != null
                && splitTunnelDomains.matches(domain);
        boolean blockedIp = ipRoutingPolicy.containsBlockedIpv6(ipv6);
        boolean directIp = ipRoutingPolicy.containsDirectIpv6(ipv6);
        if (modePriority == ModePriority.BLACKLIST) {
            RoutingDecision decision = evaluate(blacklistDomain, blockedIp, hasDomain,
                    RoutingDecision.BLOCK);
            if (decision != RoutingDecision.DEFAULT) {
                return decision;
            }
            return evaluate(splitTunnelDomain, directIp, hasDomain, RoutingDecision.DIRECT);
        }
        RoutingDecision decision = evaluate(splitTunnelDomain, directIp, hasDomain,
                RoutingDecision.DIRECT);
        if (decision != RoutingDecision.DEFAULT) {
            return decision;
        }
        return evaluate(blacklistDomain, blockedIp, hasDomain, RoutingDecision.BLOCK);
    }

    /**
     * Domain-only decision for DNS queries (UDP and TCP). IP rules are not
     * applied because the destination is the DNS server, not the queried host.
     */
    public RoutingDecision decideDnsDomain(String domain) {
        if (domain == null || domain.isEmpty()) {
            return RoutingDecision.DEFAULT;
        }
        // DomainBlocker.shouldBlockDomain already applies mode priority (split-tunnel
        // bypass wins only when split tunnel has priority) and encrypted-DNS rules,
        // so this matches the UDP DNS path exactly.
        if (domainBlocker != null && domainBlocker.shouldBlockDomain(domain)) {
            return RoutingDecision.BLOCK;
        }
        if (splitTunnelDomains != null && splitTunnelDomains.matches(domain)) {
            return RoutingDecision.DIRECT;
        }
        return RoutingDecision.DEFAULT;
    }

    private RoutingDecision evaluate(boolean domainMatch, boolean ipMatch, boolean domainKnown,
                                     RoutingDecision decision) {
        if (!domainKnown) {
            return ipMatch ? decision : RoutingDecision.DEFAULT;
        }
        switch (domainCheckStrategy) {
            case DOMAIN_ONLY:
                return domainMatch ? decision : RoutingDecision.DEFAULT;
            case DOMAIN_THEN_IP:
                if (domainMatch) {
                    return decision;
                }
                return ipMatch ? decision : RoutingDecision.DEFAULT;
            case ALWAYS_IP:
            default:
                if (ipMatch) {
                    return decision;
                }
                return domainMatch ? decision : RoutingDecision.DEFAULT;
        }
    }

    public byte[] processDnsQuery(IPPacket packet) {
        return domainBlocker != null ? domainBlocker.processPacket(packet) : null;
    }

    /**
     * Blocks DoT (TCP/UDP 853) and known DoH endpoints while the user domain
     * blacklist is active, so encrypted DNS cannot bypass the plain DNS filter.
     * ECH hides the resolver name behind the shared Cloudflare ECH front, so
     * that front is blocked only when it points at a known DoH resolver IP.
     */
    public boolean shouldBlockEncryptedDns(IPPacket packet) {
        if (!hasUserBlacklistRules()) {
            return false;
        }
        if (packet.getDestinationPort() == EncryptedDns.DOT_PORT) {
            return true;
        }
        String sni = packet.getSni();
        if (sni == null) {
            return false;
        }
        if (EncryptedDns.isResolverDomain(sni)) {
            return true;
        }
        return EncryptedDns.isEchFront(sni)
                && EncryptedDns.isResolverIp(packet.getDestination());
    }

    public boolean isBlockedInbound(int ipv4) {
        return ipRoutingPolicy.decide(ipv4) == RoutingDecision.BLOCK;
    }

    /**
     * Domain-only blacklist check used for IPv6, where split-tunnel direct
     * routing is not available and a blacklisted domain must not fall back to
     * the VPN path.
     */
    public boolean isBlacklistedDomain(String domain) {
        return domainBlocker != null && domainBlocker.isBlacklisted(domain);
    }

    public boolean hasSplitTunnelDomainRules() {
        return splitTunnelDomains != null && !splitTunnelDomains.isEmpty();
    }

    public boolean hasUserBlacklistRules() {
        return domainBlocker != null && domainBlocker.hasUserBlockingRules();
    }

    /**
     * True when unknown QUIC flows must be rejected so the client falls back
     * to TCP and its SNI can be checked against split-tunnel or blacklist rules.
     */
    public boolean hasQuicRejectRules() {
        return hasSplitTunnelDomainRules() || hasUserBlacklistRules();
    }

    /**
     * Strict UDP blocking is opt-in and never blocks DNS (UDP/53), which is
     * required for name resolution and for the direct DNS resolver. The scope
     * follows the routing decision: VPN traffic is controlled by the VPN
     * toggle, direct split-tunnel traffic by the split-tunnel toggle.
     */
    public boolean shouldBlockUdp(IPPacket packet, RoutingDecision decision) {
        if (packet == null || !packet.isUdp()) {
            return false;
        }
        if (packet.getDestinationPort() == 53) {
            return false;
        }
        if (decision == RoutingDecision.DIRECT) {
            return blockUdpSplitTunnel;
        }
        if (decision == RoutingDecision.DEFAULT) {
            return blockUdpVpn;
        }
        return false;
    }

    public boolean isUdpBlockVpnEnabled() {
        return blockUdpVpn;
    }

    public boolean isUdpBlockSplitTunnelEnabled() {
        return blockUdpSplitTunnel;
    }

    public boolean hasDirectIpRules() {
        return ipRoutingPolicy.hasDirect();
    }

    public DomainListIndex splitTunnelDomains() {
        return splitTunnelDomains;
    }

    public IpRoutingPolicy ipRoutingPolicy() {
        return ipRoutingPolicy;
    }

    public ModePriority modePriority() {
        return modePriority;
    }

    public DomainCheckStrategy domainCheckStrategy() {
        return domainCheckStrategy;
    }
}
