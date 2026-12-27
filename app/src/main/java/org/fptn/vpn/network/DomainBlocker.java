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

import android.content.Context;
import android.content.res.Resources;

import com.elvishew.xlog.XLog;
import org.fptn.vpn.R;
import org.fptn.vpn.enums.ModePriority;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPInputStream;

public class DomainBlocker {
    private static final String TAG = DomainBlocker.class.getSimpleName();

    // R.raw.blocklist → src/main/res/raw/blocklist.gz
    private static final int NULL_ROUTE_TTL_SECONDS = 600;
    private static final byte[] LOOPBACK_IPV4 = {127, 0, 0, 1};
    private static final byte[] LOOPBACK_IPV6 = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1};

    // The built-in ad-block feed is constant for the app version; parse it once
    // per process instead of re-reading the gzip on every connection attempt.
    private static volatile Set<String> cachedBlocklist;

    // Built-in lists: ad-block feed + detector index. User rules win ties at
    // every level, and split-tunnel priority can bypass all domain blocking.
    private final Set<String> blockedDomains;
    private final DomainListIndex detectorIndex;
    private final Set<String> allowedDomains;
    // User blacklist — checked before the built-in lists at every level, so an
    // explicit user rule can never be vetoed by the ad-block protection allowlist.
    private final DomainListIndex userBlockedIndex;
    private final DomainListIndex bypassIndex;
    private final boolean splitTunnelPriority;
    private final DomainWildcardSet allowedWildcards;
    private final boolean advancedModeEnabled;

    public DomainBlocker(Context context, boolean adBlockEnabled, DomainListIndex userBlacklist,
                         boolean blockDetectorDomains, boolean advancedModeEnabled,
                         DomainListIndex bypassIndex, ModePriority modePriority) {
        this.advancedModeEnabled = advancedModeEnabled;
        this.bypassIndex = bypassIndex;
        this.splitTunnelPriority = modePriority == ModePriority.SPLIT_TUNNEL;
        blockedDomains = adBlockEnabled ? loadBlocklist(context) : Collections.emptySet();
        allowedDomains = new HashSet<>();
        List<DomainWildcard> allowedWildcardList = new ArrayList<>();
        for (String domain : context.getResources().getStringArray(R.array.allowed_domains)) {
            String d = normalizeDomain(domain);
            if (d == null) {
                continue;
            }
            if (advancedModeEnabled && d.contains("*")) {
                DomainWildcard w = DomainWildcard.compile(DomainWildcard.idnWithWildcards(d));
                if (w != null) allowedWildcardList.add(w);
            } else if (d.contains(".")) {
                allowedDomains.add(d);
            }
        }
        userBlockedIndex = userBlacklist;
        detectorIndex = blockDetectorDomains
                ? DomainListIndex.loadDefaultSplitTunnel(context) : null;
        allowedWildcards = DomainWildcardSet.of(allowedWildcardList);
        XLog.tag(TAG).i("Blocklist DNS loaded [domains=%d, allowed=%d, detector=%d, detectorWildcards=%d, allowedWildcards=%d, user=%d, userWildcards=%d, bypass=%d, bypassWildcards=%d, splitTunnelPriority=%b, advanced=%b]",
                blockedDomains.size(), allowedDomains.size(),
                detectorIndex != null ? detectorIndex.exactCount() : 0,
                detectorIndex != null ? detectorIndex.wildcardCount() : 0,
                allowedWildcardList.size(),
                userBlockedIndex != null ? userBlockedIndex.exactCount() : 0,
                userBlockedIndex != null ? userBlockedIndex.wildcardCount() : 0,
                bypassIndex != null ? bypassIndex.exactCount() : 0,
                bypassIndex != null ? bypassIndex.wildcardCount() : 0,
                splitTunnelPriority,
                advancedModeEnabled);
    }

    // Trim, lowercase (locale-independent) and strip the trailing root dot.
    // DNS names are compared as ASCII; Locale.ROOT avoids the Turkish
    // dotless-i mapping ("I".toLowerCase() → "ı") that would silently break
    // rule matching on tr/az devices.
    public static String normalizeDomain(String domain) {
        if (domain == null) {
            return null;
        }
        String d = domain.trim().toLowerCase(Locale.ROOT);
        if (d.endsWith(".")) {
            d = d.substring(0, d.length() - 1);
        }
        return d.isEmpty() ? null : d;
    }

    // Normalizes ONE user-entered rule: optional "domain:" prefix (fptn desktop
    // format), trailing root dot and — in advanced mode — a leading zone dot
    // (".ru" → "ru"). IDN-converts non-ASCII (Cyrillic, Arabic, …) to Punycode;
    // '*' wildcard rules are advanced-mode only. Rejects entries that could
    // never match a real hostname (URLs, spaces, empty labels) and returns null
    // for them. The blacklist and the split-tunnel bypass list share this grammar.
    public static String normalizeRule(String raw, boolean advancedMode) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String d = normalizeDomain(trimmed);
        if (d == null) {
            return null;
        }
        if (d.startsWith("domain:")) {
            d = normalizeDomain(d.substring("domain:".length()));
            if (d == null) {
                return null;
            }
        }
        if (d.indexOf('*') >= 0 && !advancedMode) {
            return null;   // wildcards are an advanced-mode feature
        }
        if (advancedMode && d.startsWith(".")) {
            d = normalizeDomain(d.substring(1));
            if (d == null) {
                return null;
            }
        }
        if (d.indexOf("..") >= 0) {
            return null;   // empty label — "example..com"
        }
        if (!advancedMode && d.indexOf('.') < 0) {
            return null;   // bare zones need advanced mode
        }
        if (!isValidDomainChars(d)) {
            return null;
        }
        return DomainWildcard.idnWithWildcards(d);
    }

    /** Normalizes an exact-host domain coming from a geosite Full entry. */
    static String normalizeExactDomain(String raw) {
        String d = normalizeDomain(raw);
        if (d == null || d.indexOf('*') >= 0 || d.indexOf("..") >= 0) {
            return null;
        }
        if (!isValidDomainChars(d)) {
            return null;
        }
        return DomainWildcard.idnWithWildcards(d);
    }

    private static boolean isValidDomainChars(String d) {
        // Reject obvious non-hostnames (URLs, spaces, separators); non-ASCII
        // passes through and is validated by the IDN conversion.
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '-' || c == '_' || c == '*'
                    || c >= 0x80;
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    // Returns 127.0.0.1 (A) or ::1 (AAAA) so SDK gets a "successful" DNS response,
    // attempts TCP connect to loopback, gets connection refused, and does NOT fall back to DoH.
    public byte[] processPacket(IPPacket packet) {
        if (!packet.isDnsQuery()) {
            return null;
        }
        final String domain = packet.getDnsDomain();
        if (domain == null || !shouldBlockDomain(domain)) {
            return null;
        }

        XLog.tag(TAG).i("Blocked DNS query [domain=%s]", domain);
        DnsRecordType type = packet.getDnsQueryType();
        return switch (type) {
            case A -> packet.buildDnsAnswer(type, LOOPBACK_IPV4, NULL_ROUTE_TTL_SECONDS);
            case AAAA -> packet.buildDnsAnswer(type, LOOPBACK_IPV6, NULL_ROUTE_TTL_SECONDS);
            default -> packet.buildDnsNxDomain();
        };
    }

    /**
     * True when the domain matches any blocking rule (user blacklist, ad-block
     * feed, detector list or allowlist override). Split-tunnel priority is not
     * applied here; callers combine this with the split-tunnel domain index.
     */
    public boolean isBlacklisted(String domain) {
        String d = normalizeDomain(domain);
        if (d == null) return false;
        // Exact-only rules (from geosite Full entries) match the hostname itself, never its subdomains.
        if (userBlockedIndex != null && userBlockedIndex.containsExactOnly(d)) return true;
        if (detectorIndex != null && detectorIndex.containsExactOnly(d)) return true;
        // Phase 1: exact walk, most-specific level first
        String suffix = d;
        while (suffix.indexOf('.') >= 0) {
            if (userBlockedIndex != null && userBlockedIndex.containsExact(suffix)) return true;
            if (allowedDomains.contains(suffix)) return false;
            if (blockedDomains.contains(suffix)
                    || (detectorIndex != null && detectorIndex.containsExact(suffix))) return true;
            suffix = suffix.substring(suffix.indexOf('.') + 1);
        }
        // Bare TLD check — only active in advanced mode to avoid false positives
        if (advancedModeEnabled) {
            if (userBlockedIndex != null && userBlockedIndex.containsExact(suffix)) return true;
            if (allowedDomains.contains(suffix)) return false;
            if (blockedDomains.contains(suffix)) return true;
        }
        // Phase 2: wildcard fallback (only if no exact rule matched)
        if (advancedModeEnabled) {
            if (userBlockedIndex != null && userBlockedIndex.matchesWildcard(d)) return true;
            if (allowedWildcards.matchesAny(d)) return false;
            if (detectorIndex != null && detectorIndex.matchesWildcard(d)) return true;
        }
        // Phase 3: regex rules (from geosite Regex entries)
        if (userBlockedIndex != null && userBlockedIndex.matchesRegex(d)) return true;
        if (allowedWildcards.matchesAny(d)) return false;
        if (detectorIndex != null && detectorIndex.matchesRegex(d)) return true;
        return false;
    }

    /**
     * DNS-query blocking decision: a split-tunnel domain wins over the blacklist
     * only when the split-tunnel mode has priority.
     */
    public boolean shouldBlockDomain(String domain) {
        String d = normalizeDomain(domain);
        if (d == null) {
            return false;
        }
        if (hasUserBlockingRules() && EncryptedDns.isResolverDomain(d)) {
            return true;
        }
        if (!isBlacklisted(d)) {
            return false;
        }
        return !(splitTunnelPriority && bypassIndex != null && bypassIndex.matchesNormalized(d));
    }

    /** True when any blocking rule set is non-empty. */
    public boolean hasBlockingRules() {
        return !blockedDomains.isEmpty()
                || (detectorIndex != null && !detectorIndex.isEmpty())
                || hasUserBlockingRules();
    }

    /** True when the user blacklist itself has at least one rule. */
    public boolean hasUserBlockingRules() {
        return userBlockedIndex != null && !userBlockedIndex.isEmpty();
    }

    private static Set<String> loadBlocklist(Context context) {
        Set<String> cached = cachedBlocklist;
        if (cached != null) {
            return cached;
        }
        try (InputStream is = context.getResources().openRawResource(R.raw.blocklist);
             GZIPInputStream gzis = new GZIPInputStream(is);
             BufferedReader reader = new BufferedReader(new InputStreamReader(gzis))) {

            Set<String> domains = new HashSet<>();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#' || line.charAt(0) == '!') {
                    continue;
                }
                int commentIdx = line.indexOf('#');
                if (commentIdx >= 0) {
                    line = line.substring(0, commentIdx);
                }
                line = normalizeDomain(line);
                if (line == null) {
                    continue;
                }

                // Hosts format: "0.0.0.0 domain.com" or "127.0.0.1 domain.com"
                // Plain format: "domain.com"
                String domain;
                int space = line.indexOf(' ');
                if (space < 0) {
                    space = line.indexOf('\t');
                }
                if (space >= 0) {
                    domain = line.substring(space + 1).trim();
                } else {
                    domain = line;
                }
                if (!domain.contains(".") || domain.equals("0.0.0.0")) {
                    continue;
                }
                domains.add(domain);
            }
            cachedBlocklist = domains;
            return domains;
        } catch (OutOfMemoryError e) {
            XLog.tag(TAG).w("Not enough memory to load blocklist — ad blocking inactive");
            return Collections.emptySet();
        } catch (IOException | Resources.NotFoundException e) {
            XLog.tag(TAG).w("Blocklist not found — ad blocking inactive: %s", e.getMessage());
            return Collections.emptySet();
        }
    }
}
