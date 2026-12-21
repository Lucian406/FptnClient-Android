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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable set of compiled wildcard patterns indexed by the DNS label a
 * pattern must match at the end of the domain (its suffix label). The
 * wildcard phase runs on every DNS query and every TLS ClientHello, so
 * scanning every pattern on every packet is wasteful once the lists grow;
 * here a pattern is only evaluated when its suffix label equals the
 * domain's own last label — "kaspersky*.com" is tried for "mail.kaspersky1.com"
 * but never for "mail.kaspersky1.ru".
 *
 * Patterns that can end on any label (global substring patterns like
 * "*google*" and patterns whose last label is itself a wildcard, e.g.
 * "example.*") go into the catch-all bucket and are checked for every
 * domain.
 *
 * Unicode fallback: Punycode breaks prefix relationships ("суточно1" is not
 * encoded through punycode("суточно")), so a rule like "суточно*.ру" cannot
 * match "суточно1.ру" on the Punycode form alone. When the set contains
 * patterns with a decoded Unicode matcher, a failed Punycode pass retries
 * the same buckets against the Unicode form of the domain (decoded once).
 */
public final class DomainWildcardSet {

    private static final DomainWildcardSet EMPTY =
            new DomainWildcardSet(Collections.emptyMap(), Collections.emptyList(), false);

    private final Map<String, List<DomainWildcard>> bySuffixLabel;
    private final List<DomainWildcard> unbounded;
    private final boolean anyUnicodePatterns;

    private DomainWildcardSet(Map<String, List<DomainWildcard>> bySuffixLabel,
                              List<DomainWildcard> unbounded, boolean anyUnicodePatterns) {
        this.bySuffixLabel = bySuffixLabel;
        this.unbounded = unbounded;
        this.anyUnicodePatterns = anyUnicodePatterns;
    }

    public static DomainWildcardSet of(List<DomainWildcard> patterns) {
        if (patterns == null || patterns.isEmpty()) {
            return EMPTY;
        }
        Map<String, List<DomainWildcard>> bySuffixLabel = new HashMap<>();
        List<DomainWildcard> unbounded = new ArrayList<>();
        boolean anyUnicodePatterns = false;
        for (DomainWildcard pattern : patterns) {
            anyUnicodePatterns |= pattern.hasUnicodeVariant();
            String suffixLabel = pattern.suffixLabel();
            if (suffixLabel == null) {
                unbounded.add(pattern);
            } else {
                List<DomainWildcard> bucket = bySuffixLabel.get(suffixLabel);
                if (bucket == null) {
                    bucket = new ArrayList<>();
                    bySuffixLabel.put(suffixLabel, bucket);
                }
                bucket.add(pattern);
            }
        }
        return new DomainWildcardSet(bySuffixLabel, unbounded, anyUnicodePatterns);
    }

    /** True if any pattern in the set matches the (lowercased, Punycode) domain. */
    public boolean matchesAny(String domain) {
        if (domain == null || domain.isEmpty()) {
            return false;
        }
        int dot = domain.lastIndexOf('.');
        String lastLabel = dot >= 0 ? domain.substring(dot + 1) : domain;
        List<DomainWildcard> bucket = bySuffixLabel.get(lastLabel);
        if (matchesAny(bucket, domain, false)) {
            return true;
        }
        if (matchesAny(unbounded, domain, false)) {
            return true;
        }
        // Unicode fallback: only after the Punycode pass failed, only when the
        // set actually holds Unicode rules, and with the domain decoded once.
        // Domains without Punycode labels short-circuit inside toUnicodeDomain.
        if (anyUnicodePatterns) {
            String unicodeDomain = DomainWildcard.toUnicodeDomain(domain);
            if (unicodeDomain != null) {
                if (matchesAny(bucket, unicodeDomain, true)) {
                    return true;
                }
                if (matchesAny(unbounded, unicodeDomain, true)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesAny(List<DomainWildcard> patterns, String domain, boolean unicode) {
        if (patterns == null || patterns.isEmpty()) {
            return false;
        }
        for (DomainWildcard pattern : patterns) {
            boolean matched = unicode ? pattern.matchesUnicode(domain) : pattern.matches(domain);
            if (matched) {
                return true;
            }
        }
        return false;
    }

    public boolean isEmpty() {
        return bySuffixLabel.isEmpty() && unbounded.isEmpty();
    }
}
