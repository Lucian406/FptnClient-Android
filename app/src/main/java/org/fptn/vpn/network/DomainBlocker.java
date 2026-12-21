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

    private static final int[] SPLIT_TUNNEL_DOMAIN_ARRAYS = {R.array.split_tunnel_domains};

    // Built-in lists: ad-block feed + detector arrays. Never overridden by user rules.
    private final Set<String> blockedDomains;
    private final Set<String> allowedDomains;
    // User blacklist — checked before the built-in lists at every level, so an
    // explicit user rule can never be vetoed by the ad-block protection allowlist.
    private final Set<String> userBlockedDomains;
    private final DomainWildcardSet blockedWildcards;
    private final DomainWildcardSet allowedWildcards;
    private final DomainWildcardSet userBlockedWildcards;
    private final boolean advancedModeEnabled;

    public DomainBlocker(Context context, boolean adBlockEnabled, String domainBlacklist,
                         boolean blockDetectorDomains, boolean advancedModeEnabled) {
        this.advancedModeEnabled = advancedModeEnabled;
        blockedDomains = new HashSet<>();
        userBlockedDomains = new HashSet<>();
        allowedDomains = new HashSet<>();
        List<DomainWildcard> userWildcardList = new ArrayList<>();
        List<DomainWildcard> detectorWildcardList = new ArrayList<>();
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
        if (adBlockEnabled) {
            blockedDomains.addAll(loadBlocklist(context));
        }
        ParsedDomains parsed = parseDomains(domainBlacklist, advancedModeEnabled);
        userBlockedDomains.addAll(parsed.exact);
        userWildcardList.addAll(parsed.wildcards);
        if (blockDetectorDomains) {
            for (int arrayId : SPLIT_TUNNEL_DOMAIN_ARRAYS) {
                for (String domain : context.getResources().getStringArray(arrayId)) {
                    String d = normalizeDomain(domain);
                    if (d == null) {
                        continue;
                    }
                    if (advancedModeEnabled && d.contains("*")) {
                        DomainWildcard w = DomainWildcard.compile(DomainWildcard.idnWithWildcards(d));
                        if (w != null) detectorWildcardList.add(w);
                    } else if (d.contains(".")) {
                        blockedDomains.add(d);
                    }
                }
            }
        }
        userBlockedWildcards = DomainWildcardSet.of(userWildcardList);
        blockedWildcards = DomainWildcardSet.of(detectorWildcardList);
        allowedWildcards = DomainWildcardSet.of(allowedWildcardList);
        XLog.tag(TAG).i("Blocklist DNS loaded [domains=%d, allowed=%d, wildcards=%d, allowedWildcards=%d, user=%d, userWildcards=%d, advanced=%b]",
                blockedDomains.size(), allowedDomains.size(),
                detectorWildcardList.size(), allowedWildcardList.size(),
                userBlockedDomains.size(), userWildcardList.size(), advancedModeEnabled);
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
        String d = normalizeDomain(raw);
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
        // Reject obvious non-hostnames (URLs, spaces, separators); non-ASCII
        // passes through and is validated by the IDN conversion below.
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '-' || c == '_' || c == '*'
                    || c >= 0x80;
            if (!ok) {
                return null;
            }
        }
        return DomainWildcard.idnWithWildcards(d);
    }

    // holder for parsed exact domains + wildcard patterns
    private static final class ParsedDomains {
        final Set<String> exact = new HashSet<>();
        final List<DomainWildcard> wildcards = new ArrayList<>();
    }

    // Parses a user-entered domain list: newline/comma separated. Entries that
    // can never match are logged and skipped, so a typo never silently eats
    // the whole rule.
    private static ParsedDomains parseDomains(String text, boolean advancedModeEnabled) {
        ParsedDomains result = new ParsedDomains();
        if (text == null) {
            return result;
        }
        for (String entry : text.split("[\n,]")) {
            if (entry.trim().isEmpty()) {
                continue;
            }
            String rule = normalizeRule(entry, advancedModeEnabled);
            if (rule == null) {
                XLog.tag(TAG).w("Domain blacklist: ignoring invalid entry [%s]", entry.trim());
                continue;
            }
            if (rule.indexOf('*') >= 0) {
                DomainWildcard w = DomainWildcard.compile(rule);
                if (w != null) {
                    result.wildcards.add(w);
                } else {
                    XLog.tag(TAG).w("Domain blacklist: ignoring invalid wildcard [%s]", entry.trim());
                }
            } else {
                result.exact.add(rule);
            }
        }
        return result;
    }

    // Returns 127.0.0.1 (A) or ::1 (AAAA) so SDK gets a "successful" DNS response,
    // attempts TCP connect to loopback, gets connection refused, and does NOT fall back to DoH.
    public byte[] processPacket(IPPacket packet) {
        if (!packet.isDnsQuery()) {
            return null;
        }
        final String domain = packet.getDnsDomain();
        if (domain == null || !isDomainBlocked(domain)) {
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

    public byte[] blockBySni(IPPacket packet) {
        String sni = packet.getSni();
        if (sni == null || !isDomainBlocked(sni)) {
            return null;
        }
        XLog.tag(TAG).i("Blocked TLS connection [sni=%s]", sni);
        return IPPacket.buildTcp(packet, packet.getAcknowledgment(),
                packet.getSequence() + packet.getPayloadLength(),
                IPPacket.FLAG_RST | IPPacket.FLAG_ACK, 0, null, 0, 0);
    }

    // Checks a domain and its parents against a split-tunnel bypass list.
    // Bare-TLD rules DO match here by design — bypassing a whole zone
    // ("th", "tm") is a supported advanced-mode use case.
    public static boolean matches(Set<String> rules, String domain) {
        return matches(rules, null, domain);   // delegate — backward compat
    }

    // overload with wildcard index (for Splitter)
    public static boolean matches(Set<String> rules, DomainWildcardSet wildcardRules, String domain) {
        if (domain == null) {
            return false;
        }
        String d = normalizeDomain(domain);
        if (d == null) {
            return false;
        }
        while (d.contains(".")) {
            if (rules.contains(d)) {
                return true;
            }
            d = d.substring(d.indexOf('.') + 1);
        }
        if (rules.contains(d)) {
            return true;
        }
        return wildcardRules != null && wildcardRules.matchesAny(domain);
    }

    // Checks domain, all parent domains, AND the bare TLD against the rules.
    // e.g. "sub.ads.example.com" matches if "ads.example.com", "example.com",
    // or (advanced mode) "com" is blocked.
    // Per level the order is: user rule → built-in allowlist → built-in
    // blocklist. The most specific rule wins, but the user always wins the
    // tie: the blacklist exists to block, so no built-in list may veto it.
    private boolean isDomainBlocked(String domain) {
        String d = normalizeDomain(domain);
        if (d == null) return false;
        // Phase 1: exact walk, most-specific level first
        while (d.contains(".")) {
            if (userBlockedDomains.contains(d)) return true;
            if (allowedDomains.contains(d)) return false;
            if (blockedDomains.contains(d)) return true;
            int dot = d.indexOf('.');
            d = d.substring(dot + 1);
        }
        // Bare TLD check — only active in advanced mode to avoid false positives
        if (advancedModeEnabled) {
            if (userBlockedDomains.contains(d)) return true;
            if (allowedDomains.contains(d)) return false;
            if (blockedDomains.contains(d)) return true;
        }
        // Phase 2: wildcard fallback (only if no exact rule matched)
        if (advancedModeEnabled) {
            if (userBlockedWildcards.matchesAny(d)) return true;
            if (allowedWildcards.matchesAny(d)) return false;
            if (blockedWildcards.matchesAny(d)) return true;
        }
        return false;
    }

    private Set<String> loadBlocklist(Context context) {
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
