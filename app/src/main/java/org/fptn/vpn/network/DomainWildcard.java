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

import android.icu.text.IDNA;

import java.util.ArrayList;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Glob-style domain pattern with '*' matching any characters WITHIN a single
 * DNS label (it does not cross the '.' boundary). Used in advanced blacklist
 * and split-tunnel domain matching alongside exact HashSet lookups.
 *
 * Semantics:
 *   "kaspersky*server.com"  matches "kaspersky1server.com", "kasperskyABCserver.com"
 *                           does NOT match "kaspersky.server.com" (star cannot cross dot)
 *                           does NOT match "kaspersky1server.ru"   (TLD label mismatch)
 *   "*-ads.example.com"     matches "doubleclick-ads.example.com"
 *   "kaspersky*.com"        matches "kaspersky1.com", "kasperskyXYZ.com"
 *
 * Suffix matching: a pattern matches any domain whose trailing labels match,
 * so "kaspersky*server.com" also matches "update.kaspersky1server.com".
 *
 * Patterns are stored post-IDN conversion and lowercased, so Unicode labels are
 * already Punycode (xn--...). The caller strips '*' before IDN conversion and
 * reinserts it into the converted pattern (see DomainWildcard.idnWithWildcards).
 *
 * Punycode breaks prefix relationships — punycode("суточно1") does NOT start
 * with punycode("суточно") — so a Unicode rule like "суточно*.ру" cannot
 * match "суточно1.ру" on its ASCII form alone. Whenever a pattern contains a
 * "xn--" label, a second matcher is compiled from the decoded Unicode form,
 * and the caller can retry the match against the Unicode form of the domain
 * (see matchesUnicode / toUnicodeDomain). ASCII matching is always tried
 * first and stays sufficient for ASCII patterns ("*google*", "*.com").
 */
public final class DomainWildcard {

    private final String original;
    // ASCII (Punycode) matcher — the form every DNS name and SNI arrives in.
    private final LabelMatcher asciiLabels;   // null in global-substring mode
    private final Pattern globalPattern;      // non-null only in global-substring mode
    // Unicode matcher — compiled only when the pattern contains a "xn--"
    // label that was successfully decoded; null otherwise.
    private final LabelMatcher unicodeLabels; // null in global-substring mode / ASCII-only patterns
    private final Pattern unicodeGlobalPattern;

    private DomainWildcard(String original, LabelMatcher asciiLabels, LabelMatcher unicodeLabels,
                           Pattern globalPattern, Pattern unicodeGlobalPattern) {
        this.original = original;
        this.asciiLabels = asciiLabels;
        this.unicodeLabels = unicodeLabels;
        this.globalPattern = globalPattern;
        this.unicodeGlobalPattern = unicodeGlobalPattern;
    }

    /**
     * Compile a glob domain pattern into a DomainWildcard.
     * Pattern must already be lowercased and IDN-converted (use idnWithWildcards
     * to preserve '*' across Punycode conversion). Returns null if the pattern
     * contains no '*' (caller should use the exact HashSet instead) or is invalid.
     */
    public static DomainWildcard compile(String pattern) {
        if (pattern == null || pattern.isEmpty() || !pattern.contains("*")) {
            return null;
        }
        // Decoded Unicode form of the pattern, when it contains Punycode
        // labels. Null when there is nothing to decode or decoding failed —
        // the ASCII matcher alone stays usable in both cases.
        String unicodePattern = toUnicodePattern(pattern);
        if (!pattern.contains(".")) {
            // A pattern without a dot is treated as a shell-glob substring match across the entire domain.
            // '*' matches everything, including dots: "*google*" blocks google.com,
            // mail.google.com, and mygoogleapp.com — which is what the user expects.
            try {
                return new DomainWildcard(pattern, null, null,
                        Pattern.compile(buildGlobalRegex(pattern)),
                        unicodePattern == null ? null : Pattern.compile(buildGlobalRegex(unicodePattern)));
            } catch (PatternSyntaxException e) {
                return null;
            }
        }
        LabelMatcher ascii = compileLabelMatcher(pattern);
        if (ascii == null) {
            return null;
        }
        LabelMatcher unicode = null;
        if (unicodePattern != null && !unicodePattern.equals(pattern)) {
            try {
                unicode = compileLabelMatcher(unicodePattern);
            } catch (PatternSyntaxException e) {
                unicode = null;   // ASCII matching still works
            }
        }
        return new DomainWildcard(pattern, ascii, unicode, null, null);
    }

    // Compiles a dot-separated glob pattern (ASCII or Unicode form) into
    // per-label matchers. Returns null when a label regex is invalid or no
    // wildcard survived.
    private static LabelMatcher compileLabelMatcher(String pattern) {
        String[] labels = pattern.split("\\.");
        if (labels.length == 0) {
            return null;
        }
        Pattern[] patterns = new Pattern[labels.length];
        String[] exact = new String[labels.length];
        boolean hasAnyWildcard = false;
        for (int i = 0; i < labels.length; i++) {
            String label = labels[i];
            if (label.contains("*")) {
                hasAnyWildcard = true;
                patterns[i] = Pattern.compile(buildLabelRegex(label));
                exact[i] = null;
            } else {
                patterns[i] = null;
                exact[i] = label;
            }
        }
        if (!hasAnyWildcard) {
            return null;
        }
        return new LabelMatcher(patterns, exact, labels.length);
    }

    /**
     * Convert a glob label to a regex. '*' becomes '[^.]*' (any chars except dot,
     * so the star stays within one DNS label). All other regex metacharacters are
     * escaped so the pattern is treated literally except for '*'.
     */
    private static String buildLabelRegex(String label) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < label.length(); i++) {
            char c = label.charAt(i);
            if (c == '*') {
                sb.append("[^.]*");
            } else if ("\\.[]{}()*+-?^$|".indexOf(c) >= 0) {
                sb.append('\\').append(c);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // '*' -> '.*' (any characters, INCLUDING the dot); other regex metacharacters are escaped.
    private static String buildGlobalRegex(String pattern) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '*') {
                sb.append(".*");
            } else if ("\\.[]{}()*+-?^$|".indexOf(c) >= 0) {
                sb.append('\\').append(c);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Check whether domain matches this pattern. Domain must be lowercased and
     * Punycode (as delivered by DNS). Supports suffix matching: the domain may
     * have more labels than the pattern (e.g. pattern "kaspersky*server.com"
     * matches "update.kaspersky1server.com").
     */
    public boolean matches(String domain) {
        if (domain == null || domain.isEmpty()) {
            return false;
        }
        if (globalPattern != null) {
            return globalPattern.matcher(domain).matches();
        }
        return asciiLabels.matches(domain);
    }

    /**
     * Same semantics as {@link #matches}, but against the Unicode form of the
     * pattern (decoded at compile time). Only possible when the pattern
     * contained a "xn--" label; callers reach it via the DomainWildcardSet
     * Unicode fallback pass, after the Punycode pass has failed.
     */
    public boolean matchesUnicode(String domain) {
        if (domain == null || domain.isEmpty()) {
            return false;
        }
        if (unicodeGlobalPattern != null) {
            return unicodeGlobalPattern.matcher(domain).matches();
        }
        return unicodeLabels != null && unicodeLabels.matches(domain);
    }

    public String original() {
        return original;
    }

    /** True when a decoded Unicode matcher was compiled for this pattern. */
    public boolean hasUnicodeVariant() {
        return unicodeLabels != null || unicodeGlobalPattern != null;
    }

    /**
     * The DNS label a pattern must match at the end of any matching domain —
     * the bucket key for the DomainWildcardSet index. Returns null when the
     * pattern can end on any label: global substring patterns ("*google*")
     * or patterns whose last label is itself a wildcard ("example.*").
     */
    public String suffixLabel() {
        if (globalPattern != null || asciiLabels == null) {
            return null;
        }
        if (asciiLabels.patterns[asciiLabels.count - 1] != null) {
            return null;   // wildcard last label — may end on any label
        }
        return asciiLabels.exact[asciiLabels.count - 1];
    }

    /**
     * Unicode form of a wire domain (lowercased Punycode), used for the
     * Unicode fallback pass: "xn--<суточно>1.xn--p1ag" -> "суточно1.ру".
     * Per-label conversion; returns null when the domain has no Punycode
     * labels (nothing a Unicode matcher could gain) or when a label cannot
     * be decoded — the caller then skips the fallback (the Punycode pass
     * has already failed at that point).
     */
    public static String toUnicodeDomain(String domain) {
        if (domain == null || domain.isEmpty() || !domain.contains("xn--")) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        int start = 0;
        while (start < domain.length()) {
            int dot = domain.indexOf('.', start);
            int end = dot >= 0 ? dot : domain.length();
            String label = idnLabelToUnicode(domain.substring(start, end));
            if (label == null) {
                return null;
            }
            sb.append(label);
            if (dot < 0) {
                break;
            }
            sb.append('.');
            start = dot + 1;
        }
        return sb.toString();
    }

    // Unicode (decoded) form of an ASCII/Punycode pattern: labels are turned
    // back from Punycode, '*' wildcards are preserved. Returns null when the
    // pattern has no "xn--" label or when decoding fails — in both cases the
    // caller keeps the ASCII matcher only.
    private static String toUnicodePattern(String pattern) {
        if (!pattern.contains("xn--")) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        int start = 0;
        while (start < pattern.length()) {
            int dot = pattern.indexOf('.', start);
            int end = dot >= 0 ? dot : pattern.length();
            String label = labelToUnicode(pattern.substring(start, end));
            if (label == null) {
                return null;
            }
            sb.append(label);
            if (dot < 0) {
                break;
            }
            sb.append('.');
            start = dot + 1;
        }
        return sb.toString();
    }

    // Decodes a single pattern label, keeping '*' as a wildcard marker.
    private static String labelToUnicode(String label) {
        if (!label.contains("xn--")) {
            return label;
        }
        String[] parts = label.split("\\*", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append('*');
            }
            if (!parts[i].isEmpty()) {
                String converted = idnLabelToUnicode(parts[i]);
                if (converted == null) {
                    return null;
                }
                sb.append(converted);
            }
        }
        return sb.toString();
    }

    /**
     * IDNA Unicode conversion of a single Punycode label. Primary: ICU UTS-46
     * (the same nontransitional mapping modern browsers apply); the app's
     * minSdk is 26, so android.icu is always available. Fallback: raw RFC 3492
     * Punycode — the IDNA2008 wire encoding — for fragments of wildcard
     * labels that UTS-46 rejects as standalone labels (see idnToAscii).
     * Returns null for undecodable input; labels without "xn--" pass through
     * unchanged.
     */
    private static String idnLabelToUnicode(String label) {
        if (!label.contains("xn--")) {
            return label;
        }
        IDNA.Info info = new IDNA.Info();
        StringBuilder out = IDNA.getUTS46Instance(IDNA.NONTRANSITIONAL_TO_UNICODE
                | IDNA.USE_STD3_RULES)
                .nameToUnicode(label, new StringBuilder(), info);
        if (info.hasErrors() || out.length() == 0) {
            if (!label.startsWith("xn--")) {
                return null;
            }
            return Punycode.decode(label.substring(4));
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }

    /**
     * IDNA conversion of a single label to Punycode. Primary: ICU UTS-46 — the
     * same nontransitional, STD3-strict mapping modern browsers apply
     * (faß.de → xn--fa-hia.de, not fass.de). Fallback: raw RFC 3492 Punycode
     * (the IDNA2008 wire encoding, no IDNA2003 nameprep involved). Needed
     * because a wildcard rule is converted in fragments: "суточно-*б*.ру"
     * contains the fragment "суточно-", which UTS-46 rejects as a standalone
     * label (it ends with '-') although the label it helps match, e.g.
     * "суточно-б", is perfectly valid. The fragment charset is already
     * restricted by the caller. Returns null when neither engine can convert
     * the input.
     */
    private static String idnToAscii(String label) {
        if (label.isEmpty()) {
            return null;
        }
        // Pure-ASCII labels need no IDN conversion. UTS-46 with STD3 rules
        // would reject the '_' that real DNS names use (_dmarc.example.com,
        // _sip._tcp.example.com); the label charset is already restricted to
        // [a-z0-9._*-] by the caller, so passing it through unchanged is safe.
        boolean ascii = true;
        for (int i = 0; i < label.length(); i++) {
            if (label.charAt(i) >= 0x80) {
                ascii = false;
                break;
            }
        }
        if (ascii) {
            return label;
        }
        IDNA.Info info = new IDNA.Info();
        StringBuilder converted = IDNA.getUTS46Instance(IDNA.NONTRANSITIONAL_TO_ASCII
                | IDNA.USE_STD3_RULES | IDNA.CHECK_BIDI | IDNA.CHECK_CONTEXTJ)
                .nameToASCII(label, new StringBuilder(), info);
        if (info.hasErrors() || converted.length() == 0) {
            return punycodeWireLabel(label);
        }
        return converted.toString().toLowerCase(Locale.ROOT);
    }

    // Wire form of one label: ASCII passes through, anything else becomes
    // "xn--" + RFC 3492 Punycode (null when the payload cannot be encoded).
    // Package-private so the standalone test harness (same package, JDK
    // source-file mode) can build wire domains exactly like production.
    static String punycodeWireLabel(String label) {
        boolean ascii = true;
        for (int i = 0; i < label.length(); i++) {
            if (label.charAt(i) >= 0x80) {
                ascii = false;
                break;
            }
        }
        if (ascii) {
            return label;
        }
        String payload = Punycode.encode(label);
        return payload == null ? null : "xn--" + payload;
    }

    /**
     * Convert a domain pattern with '*' wildcards to Punycode, label by
     * label, so the stars survive and the surrounding labels are validated.
     * Per-label conversion: a pattern like "kaspersky*.com" must not be
     * rejected only because the segment after '*' starts with a dot.
     *
     *   "kaspersky*server.com"  -> "kaspersky*server.com"          (ASCII unchanged)
     *   "касперский*сервер.рф"  -> "xn--...*xn--....xn--p1ai"      (each label Punycode'd)
     *
     * Returns null when any literal label is not a valid domain name.
     */
    public static String idnWithWildcards(String pattern) {
        if (pattern == null || pattern.isEmpty()) {
            return pattern;
        }
        StringBuilder sb = new StringBuilder();
        int start = 0;
        while (start < pattern.length()) {
            int dot = pattern.indexOf('.', start);
            int end = dot >= 0 ? dot : pattern.length();
            String label = idnLabelToAscii(pattern.substring(start, end));
            if (label == null) {
                return null;
            }
            sb.append(label);
            if (dot < 0) {
                break;
            }
            sb.append('.');
            start = dot + 1;
            if (start == pattern.length()) {
                break;   // trailing root dot — normalized away
            }
        }
        return sb.toString();
    }

    // IDN-converts a single DNS label to Punycode, keeping '*' as a wildcard marker.
    private static String idnLabelToAscii(String label) {
        if (label.indexOf('*') < 0) {
            return idnToAscii(label);
        }
        String[] parts = label.split("\\*", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append('*');
            }
            if (!parts[i].isEmpty()) {
                String converted = idnToAscii(parts[i]);
                if (converted == null) {
                    return null;
                }
                sb.append(converted);
            }
        }
        return sb.toString();
    }

    // Per-label matcher shared by the ASCII and Unicode passes: the domain may
    // have more labels than the pattern (suffix matching).
    private static final class LabelMatcher {
        final Pattern[] patterns;
        final String[] exact;
        final int count;

        LabelMatcher(Pattern[] patterns, String[] exact, int count) {
            this.patterns = patterns;
            this.exact = exact;
            this.count = count;
        }

        boolean matches(String domain) {
            String[] domainLabels = domain.split("\\.");
            if (domainLabels.length < count) {
                return false;
            }
            int offset = domainLabels.length - count;
            for (int i = 0; i < count; i++) {
                String domainLabel = domainLabels[offset + i];
                if (patterns[i] == null) {
                    if (!domainLabel.equals(exact[i])) {
                        return false;
                    }
                } else if (!patterns[i].matcher(domainLabel).matches()) {
                    return false;
                }
            }
            return true;
        }
    }

    // RFC 3492 Punycode — the wire encoding IDNA2008 uses for non-ASCII
    // labels. Ported from the reference implementation in CPython's
    // encodings/punycode.py (Martin v. Löwis). Works on code points (not
    // UTF-16 units), so astral characters such as emoji encode correctly.
    // There is no IDNA2003 nameprep anywhere: the input passes through
    // verbatim, which is what IDNA2008 does on the wire. encode returns the
    // payload WITHOUT the "xn--" prefix; decode takes the payload the same
    // way and returns null on malformed input instead of throwing.
    static final class Punycode {
        private static final int INITIAL_N = 128;
        private static final int INITIAL_BIAS = 72;
        private static final int BASE = 36;
        private static final int TMIN = 1;
        private static final int TMAX = 26;
        private static final int SKEW = 38;
        private static final int DAMP = 700;
        private static final int MAX_CODE_POINT = 0x10FFFF;

        private Punycode() {
        }

        // Threshold function (RFC 3492 section 3.3).
        private static long t(long j, long bias) {
            long res = BASE * (j + 1) - bias;
            if (res < TMIN) {
                return TMIN;
            }
            if (res > TMAX) {
                return TMAX;
            }
            return res;
        }

        // Bias adaptation (RFC 3492 section 3.4; (base - tmin) * tmax / 2 == 455).
        private static long adapt(long delta, boolean first, long numChars) {
            delta = first ? delta / DAMP : delta / 2;
            delta += delta / numChars;
            long divisions = 0;
            while (delta > ((BASE - TMIN) * TMAX) / 2) {
                delta /= BASE - TMIN;
                divisions += BASE;
            }
            return divisions + BASE * delta / (delta + SKEW);
        }

        private static char valueToDigit(long d) {
            if (d < 26) {
                return (char) ('a' + d);
            }
            return (char) ('0' - 26 + d);
        }

        private static int digitValue(char c) {
            if (c >= 'a' && c <= 'z') {
                return c - 'a';
            }
            if (c >= 'A' && c <= 'Z') {
                return c - 'A';
            }
            if (c >= '0' && c <= '9') {
                return c - '0' + 26;
            }
            return -1;
        }

        // Encodes one label into its Punycode payload (no "xn--" prefix);
        // null on overflow, which DNS-sized labels never reach.
        static String encode(String input) {
            int length = input.codePointCount(0, input.length());
            int[] cps = new int[length];
            for (int i = 0, k = 0; i < input.length(); ) {
                int cp = input.codePointAt(i);
                cps[k++] = cp;
                i += Character.charCount(cp);
            }
            // 3.1 Basic code point segregation
            StringBuilder base = new StringBuilder();
            TreeSet<Integer> extended = new TreeSet<>();
            for (int cp : cps) {
                if (cp < 0x80) {
                    base.append((char) cp);
                } else {
                    extended.add(cp);
                }
            }
            // 3.2 Insertion unsort coding
            ArrayList<Long> deltas = new ArrayList<>();
            long oldChar = 0x80;
            long oldIndex = -1;
            for (int c : extended) {
                long curlen = 0;
                for (int cp : cps) {
                    if (cp < c) {
                        curlen++;
                    }
                }
                long delta = (curlen + 1) * (c - oldChar);
                // selective_find over every occurrence of c, in input order
                long index = -1;
                int pos = -1;
                while (true) {
                    pos++;
                    if (pos == cps.length) {
                        break;   // no more occurrences of c
                    }
                    if (cps[pos] == c) {
                        index++;
                        delta += index - oldIndex;
                        deltas.add(delta - 1);
                        oldIndex = index;
                        delta = 0;
                    } else if (cps[pos] < c) {
                        index++;
                    }
                }
                oldChar = c;
            }
            // 3.3 + 3.4 Generalized variable-length integers, bias adaptation
            StringBuilder out = new StringBuilder(base);
            if (base.length() > 0) {
                out.append('-');
            }
            long bias = INITIAL_BIAS;
            for (int p = 0; p < deltas.size(); p++) {
                long delta = deltas.get(p);
                long j = 0;
                while (true) {
                    long tt = t(j, bias);
                    if (delta < tt) {
                        out.append(valueToDigit(delta));
                        break;
                    }
                    out.append(valueToDigit(tt + (delta - tt) % (BASE - tt)));
                    delta = (delta - tt) / (BASE - tt);
                    j++;
                }
                bias = adapt(deltas.get(p), p == 0, base.length() + p + 1);
            }
            return out.toString();
        }

        // Decodes a Punycode payload (no "xn--" prefix) back to a label.
        static String decode(String input) {
            for (int i = 0; i < input.length(); i++) {
                if (input.charAt(i) >= 0x80) {
                    return null;   // payload must be pure ASCII
                }
            }
            int split = input.lastIndexOf('-');
            int extStart;
            StringBuilder out = new StringBuilder();
            int baseLen;   // code points in the base part; grows per insertion
            if (split >= 0) {
                extStart = split + 1;
                baseLen = split;
                out.append(input, 0, split);
            } else {
                extStart = 0;
                baseLen = 0;
            }
            long pos = -1;
            long ch = INITIAL_N;
            long bias = INITIAL_BIAS;
            int extPos = extStart;
            boolean first = true;
            while (extPos < input.length()) {
                // decode_generalized_number
                long delta = 0;
                long w = 1;
                long j = 0;
                while (true) {
                    if (extPos >= input.length()) {
                        return null;   // incomplete generalized integer
                    }
                    int digit = digitValue(input.charAt(extPos++));
                    if (digit < 0) {
                        return null;
                    }
                    delta += digit * w;
                    long tt = t(j, bias);
                    if (digit < tt) {
                        break;
                    }
                    if (w > Long.MAX_VALUE / (BASE - tt)) {
                        return null;   // would overflow
                    }
                    w *= BASE - tt;
                    j++;
                }
                pos += delta + 1;
                ch += pos / (baseLen + 1);
                if (ch > MAX_CODE_POINT || ch < 0x80) {
                    return null;   // RFC 3492: basic code points fail; guard overflow
                }
                pos %= baseLen + 1;
                out.insert(out.offsetByCodePoints(0, (int) pos),
                        new String(Character.toChars((int) ch)));
                baseLen++;
                bias = adapt(delta, first, baseLen);
                first = false;
            }
            return out.toString();
        }
    }
}
