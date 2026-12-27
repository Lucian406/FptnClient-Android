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

import com.elvishew.xlog.XLog;

import org.fptn.vpn.network.geo.GeoDataParser;
import org.fptn.vpn.network.geo.GeoDataParser.CategoryInfo;
import org.fptn.vpn.network.geo.GeoDataParser.DataType;
import org.fptn.vpn.network.geo.GeoDataParser.GeoFileIndex;
import org.fptn.vpn.network.geo.GeoDataParser.GeoFormatException;
import org.fptn.vpn.network.geo.GeoDataStore;
import org.fptn.vpn.network.geo.GeoDirectives;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Compiled, immutable lookup index for one user domain list (split tunneling or
 * domain blacklist). Built once from the raw list file and cached on disk as a
 * binary file that is memory-mapped, so a list of millions of rules costs almost
 * no heap and loads in milliseconds on every connection instead of being parsed
 * from scratch.
 *
 * Exact rules (domains and bare TLD zones) are stored as sorted 128-bit hashes
 * (two independent 64-bit hashes, 16 bytes per rule): a lookup is a binary
 * search over the mapped table, O(log n) with no string retention.
 *
 * Wildcard rules are stored as UTF-8 patterns in a single blob, indexed by the
 * literal suffix labels they must end with (the last two labels when both are
 * literal, otherwise the last label; global patterns like "*google*" and
 * patterns with a wildcard last label like "example.*" go into the unbounded
 * list checked for every domain). Matching is a manual glob walk over labels —
 * no regex is compiled per pattern. Patterns containing Punycode labels keep a
 * decoded Unicode variant for the fallback pass, mirroring DomainWildcardSet.
 *
 * Binary format (big-endian):
 *   header (88 bytes): magic, version, sourceSize, sourceMtime, exactCount,
 *     wildcardCount, unicodeCount, unboundedCount, flags, reserved,
 *     exactOffset, wildcardOffset, recordsOffset, unicodeOffset, totalSize
 *   exact section: exactCount × (long h1, long h2), sorted by h1
 *   wildcard section: patternCount, blobLength, int[] offsets, byte[] flags,
 *     int[] unboundedIndices, byte[] blob
 *   records section: keyedCount × long (unsigned keyHash32 << 32 | patternIndex)
 *   unicode section: unicodeCount, unicodeBlobLength, int[] patternIndex,
 *     int[] offsets, byte[] unicodeBlob
 */
public final class DomainListIndex {
    private static final String TAG = DomainListIndex.class.getSimpleName();

    private static final int MAGIC = 0x46504C49;   // "FPLI"
    private static final int VERSION = 2;
    private static final int HEADER_SIZE = 112;

    private static final int KEY_TYPE_MASK = 3;
    private static final int KEY_TYPE_UNBOUNDED = 0;
    private static final int KEY_TYPE_LAST_LABEL = 1;
    private static final int KEY_TYPE_LAST_TWO = 2;
    private static final int FLAG_GLOBAL = 4;
    private static final int FLAG_UNICODE = 8;

    // Slot 0: blacklist, slot 1: custom split-tunnel list, slot 2: built-in split-tunnel default.
    private static final int DEFAULT_SPLIT_TUNNEL_SLOT = 2;
    private static final Object[] LOCKS = {new Object(), new Object(), new Object()};
    private static final AtomicReferenceArray<DomainListIndex> CACHE = new AtomicReferenceArray<>(3);
    private static final AtomicIntegerArray GENERATIONS = new AtomicIntegerArray(3);

    private static final DomainListIndex EMPTY = new DomainListIndex(null, null, 0L, 0L, 0L, 0,
            0, 0, 0, 0, 0, 0, false,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

    private final ByteBuffer buf;
    private final String sourceName;
    private final long sourceSize;
    private final long sourceMtime;
    private final long geoFingerprint;
    private final int sourceEntryCount;
    private final int exactCount;
    private final int exactOnlyCount;
    private final int wildcardCount;
    private final int unicodeCount;
    private final int unboundedCount;
    private final int regexCount;
    private final int keyedCount;
    private final boolean hasUnicode;
    private final int exactOffset;
    private final int exactOnlyOffset;
    private final int recordsOffset;
    private final int offsetsOffset;
    private final int flagsOffset;
    private final int unboundedOffset;
    private final int blobOffset;
    private final int unicodePatternIndexOffset;
    private final int unicodeOffsetsOffset;
    private final int unicodeBlobOffset;
    private final int regexOffset;
    private volatile Pattern[] regexPatterns;

    private DomainListIndex(ByteBuffer buf, String sourceName, long sourceSize, long sourceMtime,
                            long geoFingerprint, int sourceEntryCount,
                            int exactCount, int exactOnlyCount, int wildcardCount,
                            int unicodeCount, int unboundedCount, int regexCount,
                            boolean hasUnicode,
                            int exactOffset, int exactOnlyOffset, int recordsOffset,
                            int offsetsOffset, int flagsOffset, int unboundedOffset,
                            int blobOffset, int unicodePatternIndexOffset,
                            int unicodeOffsetsOffset, int unicodeBlobOffset,
                            int regexOffset, int keyedCount) {
        this.buf = buf;
        this.sourceName = sourceName;
        this.sourceSize = sourceSize;
        this.sourceMtime = sourceMtime;
        this.geoFingerprint = geoFingerprint;
        this.sourceEntryCount = sourceEntryCount;
        this.exactCount = exactCount;
        this.exactOnlyCount = exactOnlyCount;
        this.wildcardCount = wildcardCount;
        this.unicodeCount = unicodeCount;
        this.unboundedCount = unboundedCount;
        this.regexCount = regexCount;
        this.keyedCount = keyedCount;
        this.hasUnicode = hasUnicode;
        this.exactOffset = exactOffset;
        this.exactOnlyOffset = exactOnlyOffset;
        this.recordsOffset = recordsOffset;
        this.offsetsOffset = offsetsOffset;
        this.flagsOffset = flagsOffset;
        this.unboundedOffset = unboundedOffset;
        this.blobOffset = blobOffset;
        this.unicodePatternIndexOffset = unicodePatternIndexOffset;
        this.unicodeOffsetsOffset = unicodeOffsetsOffset;
        this.unicodeBlobOffset = unicodeBlobOffset;
        this.regexOffset = regexOffset;
    }

    public static DomainListIndex empty() {
        return EMPTY;
    }

    public static void invalidate(DomainListStore.ListId id) {
        int slot = id.ordinal();
        GENERATIONS.incrementAndGet(slot);
        CACHE.set(slot, null);
        if (id == DomainListStore.ListId.SPLIT_TUNNEL) {
            invalidateDefaultSplitTunnel();
        }
    }

    public static void invalidateDefaultSplitTunnel() {
        GENERATIONS.incrementAndGet(DEFAULT_SPLIT_TUNNEL_SLOT);
        CACHE.set(DEFAULT_SPLIT_TUNNEL_SLOT, null);
    }

    /** Drops every cached index and its on-disk file after a geo database change. */
    public static void invalidateAll(Context context) {
        for (int slot = 0; slot < CACHE.length(); slot++) {
            GENERATIONS.incrementAndGet(slot);
            CACHE.set(slot, null);
        }
        for (DomainListStore.ListId id : DomainListStore.ListId.values()) {
            deleteIndexFile(DomainListStore.indexFile(context, id));
            File defIndex = DomainListStore.defaultIndexFile(context, id);
            if (defIndex != null) {
                deleteIndexFile(defIndex);
            }
        }
    }

    private static void deleteIndexFile(File index) {
        if (index != null && index.exists()) {
            //noinspection ResultOfMethodCallIgnored
            index.delete();
        }
        if (index != null) {
            File tmp = new File(index.getParentFile(), index.getName() + ".tmp");
            if (tmp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    /**
     * Returns the compiled index for the list, reusing the in-memory cache, the
     * on-disk index file or building it from the raw list when either is stale
     * or missing. Never throws: a broken list degrades to an empty index.
     */
    public static DomainListIndex loadOrBuild(Context context, DomainListStore.ListId id) {
        return loadOrBuild(context, id, null);
    }

    public static DomainListIndex loadOrBuild(Context context, DomainListStore.ListId id,
                                              IndexBuildListener listener) {
        int slot = id.ordinal();
        DomainListStore.ensureMigrated(context);
        File raw = DomainListStore.listFile(context, id);
        if (raw.exists()) {
            return loadOrBuildFromFile(context, slot, raw, DomainListStore.indexFile(context, id), listener);
        }
        if (id == DomainListStore.ListId.SPLIT_TUNNEL) {
            File def = DomainListStore.ensureDefaultFile(context, id);
            if (def != null && def.exists()) {
                return loadOrBuildFromFile(context, DEFAULT_SPLIT_TUNNEL_SLOT, def,
                        DomainListStore.defaultIndexFile(context, id), listener);
            }
        }
        String def = DomainListStore.defaultText(context, id);
        long fingerprint = ((long) def.length() << 32) | (def.hashCode() & 0xFFFFFFFFL);
        long geoFingerprint = GeoDataStore.fingerprint(context);
        DomainListIndex cached = CACHE.get(slot);
        if (cached != null && cached.sourceSize == -1 && cached.sourceMtime == fingerprint
                && cached.geoFingerprint == geoFingerprint) {
            return cached;
        }
        synchronized (LOCKS[slot]) {
            int generation = GENERATIONS.get(slot);
            cached = CACHE.get(slot);
            if (cached != null && cached.sourceSize == -1 && cached.sourceMtime == fingerprint
                    && cached.geoFingerprint == geoFingerprint) {
                return cached;
            }
            DomainListIndex built = buildFromText(context, def, fingerprint, geoFingerprint);
            if (GENERATIONS.get(slot) == generation) {
                CACHE.set(slot, built);
            }
            return built;
        }
    }

    /** Compiled index for the built-in split-tunnel default list (materialized raw file). */
    public static DomainListIndex loadDefaultSplitTunnel(Context context) {
        File def = DomainListStore.ensureDefaultFile(context, DomainListStore.ListId.SPLIT_TUNNEL);
        if (def == null || !def.exists()) {
            return EMPTY;
        }
        return loadOrBuildFromFile(context, DEFAULT_SPLIT_TUNNEL_SLOT, def,
                DomainListStore.defaultIndexFile(context, DomainListStore.ListId.SPLIT_TUNNEL), null);
    }

    private static DomainListIndex loadOrBuildFromFile(Context context, int slot, File raw, File indexFile,
                                                       IndexBuildListener listener) {
        long size = raw.length();
        long mtime = raw.lastModified();
        String sourceName = raw.getName();
        long geoFingerprint = GeoDataStore.fingerprint(context);
        DomainListIndex cached = CACHE.get(slot);
        if (cached != null && cached.matchesSource(size, mtime, sourceName, geoFingerprint)) {
            return cached;
        }
        synchronized (LOCKS[slot]) {
            int generation = GENERATIONS.get(slot);
            cached = CACHE.get(slot);
            if (cached != null && cached.matchesSource(size, mtime, sourceName, geoFingerprint)) {
                return cached;
            }
            DomainListIndex loaded = tryMap(indexFile, size, mtime, sourceName, geoFingerprint);
            if (loaded == null) {
                loaded = buildFromFile(context, raw, size, mtime, indexFile, sourceName,
                        geoFingerprint, listener);
            }
            if (GENERATIONS.get(slot) == generation) {
                CACHE.set(slot, loaded);
            }
            return loaded;
        }
    }

    private boolean matchesSource(long size, long mtime, String name, long fingerprint) {
        return sourceSize == size && sourceMtime == mtime && geoFingerprint == fingerprint
                && (sourceName == null ? name == null : sourceName.equals(name));
    }

    public int exactCount() {
        return exactCount;
    }

    public int exactOnlyCount() {
        return exactOnlyCount;
    }

    public int wildcardCount() {
        return wildcardCount;
    }

    public int regexCount() {
        return regexCount;
    }

    public int sourceEntryCount() {
        return sourceEntryCount;
    }

    public int ruleCount() {
        return exactCount + exactOnlyCount + wildcardCount + regexCount;
    }

    public boolean isEmpty() {
        return exactCount == 0 && exactOnlyCount == 0 && wildcardCount == 0 && regexCount == 0;
    }

    /** True when the normalized domain itself is an exact rule (single level). */
    public boolean containsExact(String domain) {
        return containsExact(domain, 0, domain.length());
    }

    /** True when the normalized substring domain[start..end) is an exact rule. */
    public boolean containsExact(String domain, int start, int end) {
        return containsInTable(exactOffset, exactCount, domain, start, end);
    }

    /** True when the normalized domain itself is an exact-only ("full:") rule. */
    public boolean containsExactOnly(String domain) {
        return containsExactOnly(domain, 0, domain.length());
    }

    /** True when the normalized substring domain[start..end) is an exact-only rule. */
    public boolean containsExactOnly(String domain, int start, int end) {
        return containsInTable(exactOnlyOffset, exactOnlyCount, domain, start, end);
    }

    private boolean containsInTable(int offset, int count, String domain, int start, int end) {
        if (buf == null || count == 0 || start >= end) {
            return false;
        }
        long a = hash1(domain, start, end);
        long b = hash2(domain, start, end);
        int lo = 0;
        int hi = count - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long m = buf.getLong(offset + mid * 16);
            if (m < a) {
                lo = mid + 1;
            } else if (m > a) {
                hi = mid - 1;
            } else {
                int i = mid;
                while (i >= 0 && buf.getLong(offset + i * 16) == a) {
                    if (buf.getLong(offset + i * 16 + 8) == b) {
                        return true;
                    }
                    i--;
                }
                i = mid + 1;
                while (i < count && buf.getLong(offset + i * 16) == a) {
                    if (buf.getLong(offset + i * 16 + 8) == b) {
                        return true;
                    }
                    i++;
                }
                return false;
            }
        }
        return false;
    }

    /** Normalizes the domain and checks exact rules (domain + parents), exact-only, wildcards and regexes. */
    public boolean matches(String domain) {
        String d = DomainBlocker.normalizeDomain(domain);
        if (d == null) {
            return false;
        }
        return matchesNormalized(d);
    }

    /** Same as {@link #matches} for a domain already normalized by normalizeDomain. */
    public boolean matchesNormalized(String d) {
        if (buf == null || d == null || d.isEmpty()) {
            return false;
        }
        int len = d.length();
        if (containsExactOnly(d, 0, len)) {
            return true;
        }
        int start = 0;
        while (true) {
            if (containsExact(d, start, len)) {
                return true;
            }
            int dot = d.indexOf('.', start);
            if (dot < 0) {
                break;
            }
            start = dot + 1;
        }
        if (matchesWildcard(d)) {
            return true;
        }
        return matchesRegex(d);
    }

    /** True when any regex rule matches the normalized domain. */
    public boolean matchesRegex(String domain) {
        if (buf == null || regexCount == 0 || domain == null || domain.isEmpty()) {
            return false;
        }
        Pattern[] patterns = regexPatterns();
        for (Pattern pattern : patterns) {
            if (pattern != null && pattern.matcher(domain).find()) {
                return true;
            }
        }
        return false;
    }

    private Pattern[] regexPatterns() {
        Pattern[] local = regexPatterns;
        if (local != null) {
            return local;
        }
        synchronized (this) {
            local = regexPatterns;
            if (local != null) {
                return local;
            }
            Pattern[] compiled = new Pattern[regexCount];
            int offsetsStart = regexOffset + 8;
            int blobStart = offsetsStart + 4 * (regexCount + 1);
            for (int i = 0; i < regexCount; i++) {
                int start = buf.getInt(offsetsStart + i * 4);
                int end = buf.getInt(offsetsStart + (i + 1) * 4);
                if (start < 0 || end < start) {
                    continue;
                }
                byte[] bytes = new byte[end - start];
                for (int j = 0; j < bytes.length; j++) {
                    bytes[j] = buf.get(blobStart + start + j);
                }
                String pattern = new String(bytes, StandardCharsets.UTF_8);
                try {
                    compiled[i] = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
                } catch (PatternSyntaxException e) {
                    compiled[i] = null;
                }
            }
            regexPatterns = compiled;
            return compiled;
        }
    }

    /** True when any wildcard rule matches the normalized domain. */
    public boolean matchesWildcard(String domain) {
        if (buf == null || wildcardCount == 0 || domain == null || domain.isEmpty()) {
            return false;
        }
        if (matchWildcardPass(domain, domain, null, true)) {
            return true;
        }
        if (hasUnicode && domain.contains("xn--")) {
            String unicodeDomain = DomainWildcard.toUnicodeDomain(domain);
            if (unicodeDomain != null) {
                byte[] utf8 = unicodeDomain.getBytes(StandardCharsets.UTF_8);
                if (matchWildcardPass(domain, unicodeDomain, utf8, false)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean matchWildcardPass(String asciiDomain, String matchDomain, byte[] matchDomainUtf8,
                                      boolean asciiPass) {
        int len = asciiDomain.length();
        int lastDot = asciiDomain.lastIndexOf('.');
        int lastLabelStart = lastDot + 1;
        int h1 = hash32(asciiDomain, lastLabelStart, len);
        if (matchKeyed(h1, KEY_TYPE_LAST_LABEL, asciiDomain, lastLabelStart, len,
                matchDomain, matchDomainUtf8, asciiPass)) {
            return true;
        }
        if (lastDot >= 0) {
            int prevDot = lastDot > 0 ? asciiDomain.lastIndexOf('.', lastDot - 1) : -1;
            int secondLastStart = prevDot + 1;
            int h2 = hash32(asciiDomain, secondLastStart, len);
            if (matchKeyed(h2, KEY_TYPE_LAST_TWO, asciiDomain, secondLastStart, len,
                    matchDomain, matchDomainUtf8, asciiPass)) {
                return true;
            }
        }
        for (int i = 0; i < unboundedCount; i++) {
            int p = buf.getInt(unboundedOffset + i * 4);
            if (matchPattern(p, matchDomain, matchDomainUtf8, asciiPass)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchKeyed(int hash, int keyType, String asciiDomain, int keyStart, int keyEnd,
                               String matchDomain, byte[] matchDomainUtf8, boolean asciiPass) {
        long key = ((long) (hash & 0xFFFFFFFFL)) << 32;
        int lo = lowerBoundRecords(key);
        int hi = upperBoundRecords(key | 0xFFFFFFFFL);
        for (int i = lo; i < hi; i++) {
            long record = buf.getLong(recordsOffset + i * 8);
            int p = (int) record;
            if ((flags(p) & KEY_TYPE_MASK) != keyType) {
                continue;
            }
            if (!patternKeyMatches(p, keyType, asciiDomain, keyStart, keyEnd)) {
                continue;
            }
            if (matchPattern(p, matchDomain, matchDomainUtf8, asciiPass)) {
                return true;
            }
        }
        return false;
    }

    private int lowerBoundRecords(long key) {
        int lo = 0;
        int hi = keyedCount;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (buf.getLong(recordsOffset + mid * 8) < key) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private int upperBoundRecords(long key) {
        int lo = 0;
        int hi = keyedCount;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (buf.getLong(recordsOffset + mid * 8) <= key) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private boolean patternKeyMatches(int p, int keyType, String asciiDomain, int keyStart, int keyEnd) {
        int ps = offsets(p);
        int pe = offsets(p + 1);
        int keyStartInPattern;
        if (keyType == KEY_TYPE_LAST_LABEL) {
            int dot = lastDotInBlob(ps, pe);
            keyStartInPattern = dot < 0 ? ps : dot + 1;
        } else {
            int dot1 = lastDotInBlob(ps, pe);
            int dot2 = dot1 > ps ? lastDotInBlob(ps, dot1) : -1;
            keyStartInPattern = dot2 < 0 ? ps : dot2 + 1;
        }
        int plen = pe - keyStartInPattern;
        if (plen != keyEnd - keyStart) {
            return false;
        }
        for (int i = 0; i < plen; i++) {
            if (buf.get(blobOffset + keyStartInPattern + i) != (byte) asciiDomain.charAt(keyStart + i)) {
                return false;
            }
        }
        return true;
    }

    private boolean matchPattern(int p, String matchDomain, byte[] matchDomainUtf8, boolean asciiPass) {
        int f = flags(p);
        if (!asciiPass && (f & FLAG_UNICODE) == 0) {
            return false;
        }
        boolean global = (f & FLAG_GLOBAL) != 0;
        if (asciiPass) {
            int ps = offsets(p);
            int pe = offsets(p + 1);
            return global ? matchGlobalAscii(ps, pe, matchDomain) : matchLabelsAscii(ps, pe, matchDomain);
        }
        int slot = findUnicodeSlot(p);
        if (slot < 0) {
            return false;
        }
        int ps = unicodeOffsets(slot);
        int pe = unicodeOffsets(slot + 1);
        return global ? matchGlobalUtf8(ps, pe, matchDomainUtf8) : matchLabelsUtf8(ps, pe, matchDomainUtf8);
    }

    private int findUnicodeSlot(int p) {
        int lo = 0;
        int hi = unicodeCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int v = buf.getInt(unicodePatternIndexOffset + mid * 4);
            if (v < p) {
                lo = mid + 1;
            } else if (v > p) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -1;
    }

    private int offsets(int p) {
        return buf.getInt(offsetsOffset + p * 4);
    }

    private int flags(int p) {
        return buf.get(flagsOffset + p) & 0xFF;
    }

    private int unicodeOffsets(int slot) {
        return buf.getInt(unicodeOffsetsOffset + slot * 4);
    }

    private int lastDotInBlob(int from, int to) {
        for (int i = to - 1; i >= from; i--) {
            if (buf.get(blobOffset + i) == '.') {
                return i;
            }
        }
        return -1;
    }

    private int lastDotInUnicodeBlob(int from, int to) {
        for (int i = to - 1; i >= from; i--) {
            if (buf.get(unicodeBlobOffset + i) == '.') {
                return i;
            }
        }
        return -1;
    }

    private static int lastDotInBytes(byte[] data, int end) {
        for (int i = end - 1; i >= 0; i--) {
            if (data[i] == '.') {
                return i;
            }
        }
        return -1;
    }

    private boolean matchLabelsAscii(int ps, int pe, String domain) {
        int pEnd = pe;
        int dEnd = domain.length();
        while (pEnd > ps) {
            if (dEnd <= 0) {
                return false;
            }
            int pDot = lastDotInBlob(ps, pEnd);
            int pStart = pDot < 0 ? ps : pDot + 1;
            int dDot = domain.lastIndexOf('.', dEnd - 1);
            int dStart = dDot + 1;
            if (!matchLabelAscii(pStart, pEnd, domain, dStart, dEnd)) {
                return false;
            }
            pEnd = pDot < 0 ? ps : pDot;
            dEnd = dDot;
        }
        return true;
    }

    private boolean matchLabelAscii(int ps, int pe, String domain, int ds, int de) {
        boolean hasStar = false;
        for (int i = ps; i < pe; i++) {
            if (buf.get(blobOffset + i) == '*') {
                hasStar = true;
                break;
            }
        }
        if (!hasStar) {
            if (pe - ps != de - ds) {
                return false;
            }
            for (int i = 0; i < pe - ps; i++) {
                if (buf.get(blobOffset + ps + i) != (byte) domain.charAt(ds + i)) {
                    return false;
                }
            }
            return true;
        }
        int pi = ps;
        int ti = ds;
        int star = -1;
        int mark = ds;
        while (ti < de) {
            if (pi < pe && buf.get(blobOffset + pi) == '*') {
                star = pi++;
                mark = ti;
            } else if (pi < pe && buf.get(blobOffset + pi) == (byte) domain.charAt(ti)) {
                pi++;
                ti++;
            } else if (star >= 0) {
                pi = star + 1;
                ti = ++mark;
            } else {
                return false;
            }
        }
        while (pi < pe && buf.get(blobOffset + pi) == '*') {
            pi++;
        }
        return pi == pe;
    }

    private boolean matchGlobalAscii(int ps, int pe, String domain) {
        int pi = ps;
        int ti = 0;
        int star = -1;
        int mark = 0;
        int dLen = domain.length();
        while (ti < dLen) {
            if (pi < pe && buf.get(blobOffset + pi) == '*') {
                star = pi++;
                mark = ti;
            } else if (pi < pe && buf.get(blobOffset + pi) == (byte) domain.charAt(ti)) {
                pi++;
                ti++;
            } else if (star >= 0) {
                pi = star + 1;
                ti = ++mark;
            } else {
                return false;
            }
        }
        while (pi < pe && buf.get(blobOffset + pi) == '*') {
            pi++;
        }
        return pi == pe;
    }

    private boolean matchLabelsUtf8(int ps, int pe, byte[] domain) {
        int pEnd = pe;
        int dEnd = domain.length;
        while (pEnd > ps) {
            if (dEnd <= 0) {
                return false;
            }
            int pDot = lastDotInUnicodeBlob(ps, pEnd);
            int pStart = pDot < 0 ? ps : pDot + 1;
            int dDot = lastDotInBytes(domain, dEnd);
            int dStart = dDot + 1;
            if (!matchLabelUtf8(pStart, pEnd, domain, dStart, dEnd)) {
                return false;
            }
            pEnd = pDot < 0 ? ps : pDot;
            dEnd = dDot;
        }
        return true;
    }

    private boolean matchLabelUtf8(int ps, int pe, byte[] domain, int ds, int de) {
        boolean hasStar = false;
        for (int i = ps; i < pe; i++) {
            if (buf.get(unicodeBlobOffset + i) == '*') {
                hasStar = true;
                break;
            }
        }
        if (!hasStar) {
            if (pe - ps != de - ds) {
                return false;
            }
            for (int i = 0; i < pe - ps; i++) {
                if (buf.get(unicodeBlobOffset + ps + i) != domain[ds + i]) {
                    return false;
                }
            }
            return true;
        }
        int pi = ps;
        int ti = ds;
        int star = -1;
        int mark = ds;
        while (ti < de) {
            if (pi < pe && buf.get(unicodeBlobOffset + pi) == '*') {
                star = pi++;
                mark = ti;
            } else if (pi < pe && buf.get(unicodeBlobOffset + pi) == domain[ti]) {
                pi++;
                ti++;
            } else if (star >= 0) {
                pi = star + 1;
                ti = ++mark;
            } else {
                return false;
            }
        }
        while (pi < pe && buf.get(unicodeBlobOffset + pi) == '*') {
            pi++;
        }
        return pi == pe;
    }

    private boolean matchGlobalUtf8(int ps, int pe, byte[] domain) {
        int pi = ps;
        int ti = 0;
        int star = -1;
        int mark = 0;
        int dLen = domain.length;
        while (ti < dLen) {
            if (pi < pe && buf.get(unicodeBlobOffset + pi) == '*') {
                star = pi++;
                mark = ti;
            } else if (pi < pe && buf.get(unicodeBlobOffset + pi) == domain[ti]) {
                pi++;
                ti++;
            } else if (star >= 0) {
                pi = star + 1;
                ti = ++mark;
            } else {
                return false;
            }
        }
        while (pi < pe && buf.get(unicodeBlobOffset + pi) == '*') {
            pi++;
        }
        return pi == pe;
    }

    // ---------------------------------------------------------------- hashing

    private static long fmix64(long k) {
        k ^= k >>> 33;
        k *= 0xff51afd7ed558ccdL;
        k ^= k >>> 33;
        k *= 0xc4ceb9fe1a85ec53L;
        k ^= k >>> 33;
        return k;
    }

    static long hash1(CharSequence s, int start, int end) {
        long h = 0xcbf29ce484222325L;
        for (int i = start; i < end; i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return fmix64(h);
    }

    static long hash2(CharSequence s, int start, int end) {
        long h = 0x9e3779b97f4a7c15L;
        for (int i = start; i < end; i++) {
            h ^= s.charAt(i);
            h *= 0x9e3779b185ebca87L;
        }
        return fmix64(h);
    }

    static int hash32(CharSequence s, int start, int end) {
        int h = 0x811c9dc5;
        for (int i = start; i < end; i++) {
            h ^= s.charAt(i);
            h *= 0x01000193;
        }
        return h;
    }

    // ---------------------------------------------------------------- building

    private static final class Built {
        final long sourceSize;
        final long sourceMtime;
        final long geoFingerprint;
        final int sourceEntryCount;
        final int exactCount;
        final int exactOnlyCount;
        final int wildcardCount;
        final int unicodeCount;
        final int unboundedCount;
        final int regexCount;
        final int keyedCount;
        final boolean hasUnicode;
        final long[] h1;
        final long[] h2;
        final long[] fullH1;
        final long[] fullH2;
        final int[] offsets;
        final byte[] flags;
        final int[] unbounded;
        final byte[] blob;
        final int blobLength;
        final long[] records;
        final int[] unicodePatternIndex;
        final int[] unicodeOffsets;
        final byte[] unicodeBlob;
        final int unicodeBlobLength;
        final int[] regexOffsets;
        final byte[] regexBlob;
        final int regexBlobLength;

        Built(long sourceSize, long sourceMtime, long geoFingerprint, int sourceEntryCount,
              int exactCount, int exactOnlyCount, int wildcardCount,
              int unicodeCount, int unboundedCount, int regexCount, int keyedCount,
              boolean hasUnicode,
              long[] h1, long[] h2, long[] fullH1, long[] fullH2,
              int[] offsets, byte[] flags, int[] unbounded,
              byte[] blob, int blobLength, long[] records,
              int[] unicodePatternIndex, int[] unicodeOffsets,
              byte[] unicodeBlob, int unicodeBlobLength,
              int[] regexOffsets, byte[] regexBlob, int regexBlobLength) {
            this.sourceSize = sourceSize;
            this.sourceMtime = sourceMtime;
            this.geoFingerprint = geoFingerprint;
            this.sourceEntryCount = sourceEntryCount;
            this.exactCount = exactCount;
            this.exactOnlyCount = exactOnlyCount;
            this.wildcardCount = wildcardCount;
            this.unicodeCount = unicodeCount;
            this.unboundedCount = unboundedCount;
            this.regexCount = regexCount;
            this.keyedCount = keyedCount;
            this.hasUnicode = hasUnicode;
            this.h1 = h1;
            this.h2 = h2;
            this.fullH1 = fullH1;
            this.fullH2 = fullH2;
            this.offsets = offsets;
            this.flags = flags;
            this.unbounded = unbounded;
            this.blob = blob;
            this.blobLength = blobLength;
            this.records = records;
            this.unicodePatternIndex = unicodePatternIndex;
            this.unicodeOffsets = unicodeOffsets;
            this.unicodeBlob = unicodeBlob;
            this.unicodeBlobLength = unicodeBlobLength;
            this.regexOffsets = regexOffsets;
            this.regexBlob = regexBlob;
            this.regexBlobLength = regexBlobLength;
        }
    }

    private static final class LongList {
        long[] data = new long[16];
        int size;

        void add(long v) {
            if (size == data.length) {
                data = Arrays.copyOf(data, size * 2);
            }
            data[size++] = v;
        }
    }

    private static final class IntList {
        int[] data = new int[16];
        int size;

        void add(int v) {
            if (size == data.length) {
                data = Arrays.copyOf(data, size * 2);
            }
            data[size++] = v;
        }
    }

    private static final class ByteList {
        byte[] data = new byte[64];
        int size;

        void add(byte v) {
            if (size == data.length) {
                data = Arrays.copyOf(data, size * 2);
            }
            data[size++] = v;
        }

        void add(byte[] src, int off, int len) {
            if (size + len > data.length) {
                int cap = data.length;
                while (cap < size + len) {
                    cap *= 2;
                }
                data = Arrays.copyOf(data, cap);
            }
            System.arraycopy(src, off, data, size, len);
            size += len;
        }
    }

    // Fast path for entries already in canonical form (lowercase ASCII, no
    // "domain:" prefix, no leading/trailing dot, no empty labels): files written
    // by importFromStream are canonical, so a multi-million-rule rebuild skips
    // the per-line normalization allocations.
    static boolean isCanonicalRule(String s) {
        int len = s.length();
        if (len == 0) {
            return false;
        }
        if (s.charAt(0) == '.' || s.charAt(len - 1) == '.') {
            return false;
        }
        if (s.startsWith("domain:")) {
            return false;
        }
        char prev = 0;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '-' || c == '_' || c == '*';
            if (!ok) {
                return false;
            }
            if (c == '.' && prev == '.') {
                return false;
            }
            prev = c;
        }
        return true;
    }

    /** Accumulates every rule kind while reading a raw list and its geo directives. */
    private static final class RuleBuilder {
        final Context context;
        final LongList h1 = new LongList();
        final LongList h2 = new LongList();
        final LongList fullH1 = new LongList();
        final LongList fullH2 = new LongList();
        final ByteList blob = new ByteList();
        final IntList offsets = new IntList();
        final ByteList flags = new ByteList();
        final IntList unbounded = new IntList();
        final LongList records = new LongList();
        final IntList unicodePatternIndex = new IntList();
        final IntList unicodeOffsets = new IntList();
        final ByteList unicodeBlob = new ByteList();
        final java.util.List<String> regexes = new java.util.ArrayList<>();
        int patternCount;
        boolean hasUnicode;
        int sourceEntryCount;

        RuleBuilder(Context context) {
            this.context = context;
            offsets.add(0);
            unicodeOffsets.add(0);
        }

        void addEntry(String entry) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                return;
            }
            GeoDirectives.Parsed directive = GeoDirectives.parse(trimmed);
            if (directive != null) {
                sourceEntryCount++;
                if (!GeoDirectives.isAllowed(GeoDirectives.ListKind.DOMAIN, directive.kind)) {
                    XLog.tag(TAG).w("Ignoring %s in domain list", directive.canonical);
                    return;
                }
                if (directive.kind == GeoDirectives.Kind.IMPORT_GEOSITE) {
                    expandGeosite(directive.value);
                }
                return;
            }
            String rule = isCanonicalRule(trimmed)
                    ? trimmed : DomainBlocker.normalizeRule(trimmed, true);
            if (rule == null) {
                return;
            }
            sourceEntryCount++;
            addNormalizedRule(rule);
        }

        void addNormalizedRule(String rule) {
            if (rule.indexOf('*') >= 0) {
                addWildcard(rule);
                return;
            }
            h1.add(hash1(rule, 0, rule.length()));
            h2.add(hash2(rule, 0, rule.length()));
        }

        void addSuffixDomain(String raw) {
            String rule = DomainBlocker.normalizeRule(raw, true);
            if (rule == null) {
                return;
            }
            if (rule.indexOf('*') >= 0) {
                addWildcard(rule);
            } else {
                h1.add(hash1(rule, 0, rule.length()));
                h2.add(hash2(rule, 0, rule.length()));
            }
        }

        void addFullDomain(String raw) {
            String d = DomainBlocker.normalizeExactDomain(raw);
            if (d == null || d.isEmpty()) {
                return;
            }
            fullH1.add(hash1(d, 0, d.length()));
            fullH2.add(hash2(d, 0, d.length()));
        }

        void addPlainDomain(String raw) {
            String rule = DomainBlocker.normalizeRule("*" + raw + "*", true);
            if (rule == null) {
                return;
            }
            if (rule.indexOf('*') >= 0) {
                addWildcard(rule);
            }
        }

        void addRegex(String pattern) {
            if (pattern == null || pattern.isEmpty()) {
                return;
            }
            try {
                Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
            } catch (PatternSyntaxException e) {
                return;
            }
            regexes.add(pattern);
        }

        void addWildcard(String rule) {
            int lastDot = rule.lastIndexOf('.');
            int keyType;
            boolean global = false;
            int keyHash = 0;
            if (lastDot < 0) {
                global = true;
                keyType = KEY_TYPE_UNBOUNDED;
            } else {
                int lastLabelStart = lastDot + 1;
                if (rule.indexOf('*', lastLabelStart) >= 0) {
                    keyType = KEY_TYPE_UNBOUNDED;
                } else {
                    int prevDot = lastDot > 0 ? rule.lastIndexOf('.', lastDot - 1) : -1;
                    int secondLastStart = prevDot + 1;
                    int starInSecond = rule.indexOf('*', secondLastStart);
                    if (starInSecond >= 0 && starInSecond < lastDot) {
                        keyType = KEY_TYPE_LAST_LABEL;
                        keyHash = hash32(rule, lastLabelStart, rule.length());
                    } else {
                        keyType = KEY_TYPE_LAST_TWO;
                        keyHash = hash32(rule, secondLastStart, rule.length());
                    }
                }
            }
            byte[] utf8 = rule.getBytes(StandardCharsets.UTF_8);
            blob.add(utf8, 0, utf8.length);
            offsets.add(blob.size);
            int flag = keyType;
            if (global) {
                flag |= FLAG_GLOBAL;
            }
            if (rule.contains("xn--")) {
                String unicodePattern = DomainWildcard.toUnicodePattern(rule);
                if (unicodePattern != null && !unicodePattern.equals(rule)) {
                    flag |= FLAG_UNICODE;
                    hasUnicode = true;
                    byte[] uutf8 = unicodePattern.getBytes(StandardCharsets.UTF_8);
                    unicodeBlob.add(uutf8, 0, uutf8.length);
                    unicodePatternIndex.add(patternCount);
                    unicodeOffsets.add(unicodeBlob.size);
                }
            }
            flags.add((byte) flag);
            if (keyType == KEY_TYPE_UNBOUNDED) {
                unbounded.add(patternCount);
            } else {
                records.add(((long) (keyHash & 0xFFFFFFFFL)) << 32
                        | (patternCount & 0xFFFFFFFFL));
            }
            patternCount++;
        }

        void expandGeosite(String value) {
            if (context == null) {
                return;
            }
            if (!GeoDataStore.isActive(context)) {
                XLog.tag(TAG).i("Geo data is disabled or source not selected; ignoring import_geosite:%s", value);
                return;
            }
            GeoDirectives.CategorySpec spec = GeoDirectives.splitCategorySpec(value);
            if (spec == null) {
                return;
            }
            GeoFileIndex index = GeoDataStore.getIndex(context, DataType.GEOSITE);
            if (index == null) {
                XLog.tag(TAG).w("GeoSite database is not loaded; cannot expand %s", value);
                return;
            }
            CategoryInfo info = index.find(spec.category);
            if (info == null) {
                XLog.tag(TAG).w("GeoSite category not found: %s", spec.category);
                return;
            }
            if (info.reverseMatch) {
                XLog.tag(TAG).w("Skipping reverse-match GeoSite category: %s", spec.category);
                return;
            }
            try {
                GeoDataParser.parseGeoSiteCategory(GeoDataStore.geositeFile(context), info,
                        spec.attribute, (type, domain, attributes) -> {
                            switch (type) {
                                case GeoDataParser.DOMAIN_SUFFIX -> addSuffixDomain(domain);
                                case GeoDataParser.DOMAIN_FULL -> addFullDomain(domain);
                                case GeoDataParser.DOMAIN_PLAIN -> addPlainDomain(domain);
                                case GeoDataParser.DOMAIN_REGEX -> addRegex(domain);
                                default -> {
                                }
                            }
                        });
            } catch (IOException | GeoFormatException | RuntimeException e) {
                XLog.tag(TAG).w("Failed to expand GeoSite %s: %s", value, e.getMessage());
            }
        }

    }

    private static int dedupePairs(LongList h1, LongList h2) {
        int count = h1.size;
        if (count > 1) {
            sortPairs(h1.data, h2.data, 0, count - 1);
            int n = 0;
            for (int i = 0; i < count; i++) {
                if (n > 0 && h1.data[n - 1] == h1.data[i] && h2.data[n - 1] == h2.data[i]) {
                    continue;
                }
                h1.data[n] = h1.data[i];
                h2.data[n] = h2.data[i];
                n++;
            }
            count = n;
        }
        return count;
    }

    private static Built readRules(Context context, InputStream in, long sourceSize, long sourceMtime,
                                   long geoFingerprint) throws IOException {
        RuleBuilder b = new RuleBuilder(context);
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8), 64 * 1024);
        String line;
        boolean first = true;
        while ((line = reader.readLine()) != null) {
            if (first) {
                if (line.startsWith("﻿")) {
                    line = line.substring(1);
                }
                first = false;
            }
            String trimmedLine = line.trim();
            if (trimmedLine.isEmpty()) {
                continue;
            }
            int start = 0;
            for (int i = 0; i <= line.length(); i++) {
                if (i == line.length() || line.charAt(i) == ',') {
                    if (i > start) {
                        String entry = line.substring(start, i).trim();
                        if (!entry.isEmpty()) {
                            b.addEntry(entry);
                        }
                    }
                    start = i + 1;
                }
            }
        }

        int exactCount = dedupePairs(b.h1, b.h2);
        int exactOnlyCount = dedupePairs(b.fullH1, b.fullH2);
        int keyedCount = b.records.size;
        if (keyedCount > 1) {
            Arrays.sort(b.records.data, 0, keyedCount);
        }
        java.util.LinkedHashSet<String> uniqueRegexes = new java.util.LinkedHashSet<>(b.regexes);
        ByteList regexBlob = new ByteList();
        IntList regexOffsets = new IntList();
        regexOffsets.add(0);
        for (String pattern : uniqueRegexes) {
            byte[] utf8 = pattern.getBytes(StandardCharsets.UTF_8);
            regexBlob.add(utf8, 0, utf8.length);
            regexOffsets.add(regexBlob.size);
        }
        return new Built(
                sourceSize, sourceMtime, geoFingerprint, b.sourceEntryCount,
                exactCount, exactOnlyCount, b.patternCount,
                b.unicodePatternIndex.size, b.unbounded.size, uniqueRegexes.size(), keyedCount,
                b.hasUnicode,
                b.h1.data, b.h2.data, b.fullH1.data, b.fullH2.data,
                b.offsets.data, b.flags.data, b.unbounded.data,
                b.blob.data, b.blob.size, b.records.data,
                b.unicodePatternIndex.data, b.unicodeOffsets.data,
                b.unicodeBlob.data, b.unicodeBlob.size,
                regexOffsets.data, regexBlob.data, regexBlob.size);
    }

    private static void writeIndex(OutputStream out, Built b) throws IOException {
        DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(out, 64 * 1024));
        int exactOffset = HEADER_SIZE;
        int exactOnlyOffset = exactOffset + b.exactCount * 16;
        int wildcardOffset = exactOnlyOffset + b.exactOnlyCount * 16;
        int wildcardSize = 4 + 4 + 4 * (b.wildcardCount + 1) + b.wildcardCount
                + 4 * b.unboundedCount + b.blobLength;
        int recordsOffset = wildcardOffset + wildcardSize;
        int unicodeOffset = recordsOffset + b.keyedCount * 8;
        int unicodeSize = 4 + 4 + 4 * b.unicodeCount + 4 * (b.unicodeCount + 1) + b.unicodeBlobLength;
        int regexOffset = unicodeOffset + unicodeSize;
        int regexSize = 4 + 4 + 4 * (b.regexCount + 1) + b.regexBlobLength;
        int totalSize = regexOffset + regexSize;

        dos.writeInt(MAGIC);
        dos.writeInt(VERSION);
        dos.writeLong(b.sourceSize);
        dos.writeLong(b.sourceMtime);
        dos.writeInt(b.exactCount);
        dos.writeInt(b.wildcardCount);
        dos.writeInt(b.unicodeCount);
        dos.writeInt(b.unboundedCount);
        dos.writeInt(b.hasUnicode ? 1 : 0);
        dos.writeInt(b.exactOnlyCount);
        dos.writeInt(b.regexCount);
        dos.writeInt(b.sourceEntryCount);
        dos.writeLong(b.geoFingerprint);
        dos.writeLong(exactOffset);
        dos.writeLong(wildcardOffset);
        dos.writeLong(recordsOffset);
        dos.writeLong(unicodeOffset);
        dos.writeLong(regexOffset);
        dos.writeLong(totalSize);

        for (int i = 0; i < b.exactCount; i++) {
            dos.writeLong(b.h1[i]);
            dos.writeLong(b.h2[i]);
        }
        for (int i = 0; i < b.exactOnlyCount; i++) {
            dos.writeLong(b.fullH1[i]);
            dos.writeLong(b.fullH2[i]);
        }

        dos.writeInt(b.wildcardCount);
        dos.writeInt(b.blobLength);
        for (int i = 0; i <= b.wildcardCount; i++) {
            dos.writeInt(b.offsets[i]);
        }
        dos.write(b.flags, 0, b.wildcardCount);
        for (int i = 0; i < b.unboundedCount; i++) {
            dos.writeInt(b.unbounded[i]);
        }
        dos.write(b.blob, 0, b.blobLength);

        for (int i = 0; i < b.keyedCount; i++) {
            dos.writeLong(b.records[i]);
        }

        dos.writeInt(b.unicodeCount);
        dos.writeInt(b.unicodeBlobLength);
        for (int i = 0; i < b.unicodeCount; i++) {
            dos.writeInt(b.unicodePatternIndex[i]);
        }
        for (int i = 0; i <= b.unicodeCount; i++) {
            dos.writeInt(b.unicodeOffsets[i]);
        }
        dos.write(b.unicodeBlob, 0, b.unicodeBlobLength);

        dos.writeInt(b.regexCount);
        dos.writeInt(b.regexBlobLength);
        for (int i = 0; i <= b.regexCount; i++) {
            dos.writeInt(b.regexOffsets[i]);
        }
        dos.write(b.regexBlob, 0, b.regexBlobLength);
        dos.flush();
    }

    private static DomainListIndex buildFromFile(Context context, File raw, long size, long mtime,
                                                 File indexFile, String sourceName,
                                                 long geoFingerprint, IndexBuildListener listener) {
        long startedAt = System.currentTimeMillis();
        try {
            if (listener != null) {
                listener.onProgress(0);
            }
            Built built;
            try (InputStream in = new FileInputStream(raw)) {
                InputStream progressIn = listener != null
                        ? new ProgressInputStream(in, size, listener) : in;
                built = readRules(context, progressIn, size, mtime, geoFingerprint);
            }
            if (listener != null) {
                listener.onProgress(100);
            }
            File tmp = new File(indexFile.getParentFile(), indexFile.getName() + ".tmp");
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp), 64 * 1024)) {
                writeIndex(out, built);
            }
            if (!tmp.renameTo(indexFile)) {
                indexFile.delete();
                if (!tmp.renameTo(indexFile)) {
                    tmp.delete();
                    return fromBuiltInMemory(built, sourceName);
                }
            }
            DomainListIndex mapped = tryMap(indexFile, size, mtime, sourceName, geoFingerprint);
            if (mapped != null) {
                XLog.tag(TAG).i("Built %s index [exact=%d, exactOnly=%d, wildcards=%d, regex=%d, ms=%d]",
                        raw.getName(), built.exactCount, built.exactOnlyCount,
                        built.wildcardCount, built.regexCount,
                        System.currentTimeMillis() - startedAt);
                return mapped;
            }
            return fromBuiltInMemory(built, sourceName);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            XLog.tag(TAG).w("Failed to build index for %s: %s", raw.getName(), e.getMessage());
            return EMPTY;
        }
    }

    private static DomainListIndex buildFromText(Context context, String text, long fingerprint,
                                                 long geoFingerprint) {
        try {
            Built built = readRules(context,
                    new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),
                    -1, fingerprint, geoFingerprint);
            return fromBuiltInMemory(built, null);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            XLog.tag(TAG).w("Failed to build default index: %s", e.getMessage());
            return EMPTY;
        }
    }

    private static DomainListIndex fromBuiltInMemory(Built built, String sourceName) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            writeIndex(bos, built);
            DomainListIndex index = fromBuffer(ByteBuffer.wrap(bos.toByteArray()),
                    built.sourceSize, built.sourceMtime, built.geoFingerprint, sourceName);
            return index != null ? index : EMPTY;
        } catch (IOException e) {
            return EMPTY;
        }
    }

    private static DomainListIndex tryMap(File indexFile, long size, long mtime, String sourceName,
                                          long geoFingerprint) {
        if (!indexFile.exists() || indexFile.length() < HEADER_SIZE) {
            return null;
        }
        try (RandomAccessFile raf = new RandomAccessFile(indexFile, "r")) {
            long length = raf.length();
            MappedByteBuffer mapped = raf.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, length);
            return fromBuffer(mapped, size, mtime, geoFingerprint, sourceName);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static DomainListIndex fromBuffer(ByteBuffer buf, long expectedSize, long expectedMtime,
                                              long expectedGeoFingerprint, String sourceName) {
        if (buf.capacity() < HEADER_SIZE) {
            return null;
        }
        if (buf.getInt(0) != MAGIC || buf.getInt(4) != VERSION) {
            return null;
        }
        long sourceSize = buf.getLong(8);
        long sourceMtime = buf.getLong(16);
        if (sourceSize != expectedSize || sourceMtime != expectedMtime) {
            return null;
        }
        int exactCount = buf.getInt(24);
        int wildcardCount = buf.getInt(28);
        int unicodeCount = buf.getInt(32);
        int unboundedCount = buf.getInt(36);
        int flags = buf.getInt(40);
        int exactOnlyCount = buf.getInt(44);
        int regexCount = buf.getInt(48);
        int sourceEntryCount = buf.getInt(52);
        long geoFingerprint = buf.getLong(56);
        long exactOffsetL = buf.getLong(64);
        long wildcardOffsetL = buf.getLong(72);
        long recordsOffsetL = buf.getLong(80);
        long unicodeOffsetL = buf.getLong(88);
        long regexOffsetL = buf.getLong(96);
        long totalSize = buf.getLong(104);
        if (geoFingerprint != expectedGeoFingerprint) {
            return null;
        }
        if (totalSize != buf.capacity()) {
            return null;
        }
        if (exactCount < 0 || exactOnlyCount < 0 || wildcardCount < 0 || unicodeCount < 0
                || unboundedCount < 0 || unboundedCount > wildcardCount || regexCount < 0
                || sourceEntryCount < 0) {
            return null;
        }
        long exactOnlyOffsetL = exactOffsetL + (long) exactCount * 16;
        if (exactOffsetL < HEADER_SIZE || exactOffsetL > Integer.MAX_VALUE
                || wildcardOffsetL < exactOnlyOffsetL + (long) exactOnlyCount * 16
                || wildcardOffsetL > Integer.MAX_VALUE
                || recordsOffsetL > Integer.MAX_VALUE || unicodeOffsetL > Integer.MAX_VALUE
                || regexOffsetL > Integer.MAX_VALUE) {
            return null;
        }
        int exactOffset = (int) exactOffsetL;
        int exactOnlyOffset = (int) exactOnlyOffsetL;
        int wildcardOffset = (int) wildcardOffsetL;
        int recordsOffset = (int) recordsOffsetL;
        int unicodeOffset = (int) unicodeOffsetL;
        int regexOffset = (int) regexOffsetL;
        if (buf.getInt(wildcardOffset) != wildcardCount) {
            return null;
        }
        int blobLength = buf.getInt(wildcardOffset + 4);
        long offsetsOffsetL = wildcardOffset + 8L;
        long flagsOffsetL = offsetsOffsetL + 4L * (wildcardCount + 1);
        long unboundedOffsetL = flagsOffsetL + wildcardCount;
        long blobOffsetL = unboundedOffsetL + 4L * unboundedCount;
        if (blobLength < 0 || blobOffsetL + blobLength > buf.capacity()
                || recordsOffsetL < blobOffsetL + blobLength) {
            return null;
        }
        int keyedCount = wildcardCount - unboundedCount;
        long recordsEnd = recordsOffsetL + 8L * keyedCount;
        if (recordsEnd > buf.capacity() || unicodeOffsetL < recordsEnd) {
            return null;
        }
        if (unicodeOffsetL + 8 > buf.capacity() || buf.getInt(unicodeOffset) != unicodeCount) {
            return null;
        }
        int unicodeBlobLength = buf.getInt(unicodeOffset + 4);
        long unicodePatternIndexOffsetL = unicodeOffset + 8L;
        long unicodeOffsetsOffsetL = unicodePatternIndexOffsetL + 4L * unicodeCount;
        long unicodeBlobOffsetL = unicodeOffsetsOffsetL + 4L * (unicodeCount + 1);
        if (unicodeBlobLength < 0 || unicodeBlobOffsetL + unicodeBlobLength > buf.capacity()) {
            return null;
        }
        if (regexOffsetL < unicodeBlobOffsetL + unicodeBlobLength
                || regexOffsetL + 8 > buf.capacity()
                || buf.getInt(regexOffset) != regexCount) {
            return null;
        }
        int regexBlobLength = buf.getInt(regexOffset + 4);
        long regexOffsetsOffsetL = regexOffset + 8L;
        long regexBlobOffsetL = regexOffsetsOffsetL + 4L * (regexCount + 1);
        if (regexBlobLength < 0 || regexBlobOffsetL + regexBlobLength > buf.capacity()
                || regexBlobOffsetL + regexBlobLength != totalSize) {
            return null;
        }
        if (regexCount > 0) {
            if (buf.getInt((int) regexOffsetsOffsetL) != 0
                    || buf.getInt((int) regexOffsetsOffsetL + regexCount * 4) != regexBlobLength) {
                return null;
            }
        }
        return new DomainListIndex(buf, sourceName, sourceSize, sourceMtime,
                geoFingerprint, sourceEntryCount,
                exactCount, exactOnlyCount, wildcardCount, unicodeCount, unboundedCount, regexCount,
                (flags & 1) != 0,
                exactOffset, exactOnlyOffset, recordsOffset,
                (int) offsetsOffsetL, (int) flagsOffsetL, (int) unboundedOffsetL, (int) blobOffsetL,
                (int) unicodePatternIndexOffsetL, (int) unicodeOffsetsOffsetL, (int) unicodeBlobOffsetL,
                regexOffset, keyedCount);
    }

    private static void sortPairs(long[] a, long[] b, int lo, int hi) {
        while (lo < hi) {
            if (hi - lo < 16) {
                for (int i = lo + 1; i <= hi; i++) {
                    long ka = a[i];
                    long kb = b[i];
                    int j = i - 1;
                    while (j >= lo && a[j] > ka) {
                        a[j + 1] = a[j];
                        b[j + 1] = b[j];
                        j--;
                    }
                    a[j + 1] = ka;
                    b[j + 1] = kb;
                }
                return;
            }
            long pivot = median(a[lo], a[(lo + hi) >>> 1], a[hi]);
            int i = lo;
            int j = hi;
            while (i <= j) {
                while (a[i] < pivot) {
                    i++;
                }
                while (a[j] > pivot) {
                    j--;
                }
                if (i <= j) {
                    long ta = a[i];
                    a[i] = a[j];
                    a[j] = ta;
                    long tb = b[i];
                    b[i] = b[j];
                    b[j] = tb;
                    i++;
                    j--;
                }
            }
            if (j - lo < hi - i) {
                sortPairs(a, b, lo, j);
                lo = i;
            } else {
                sortPairs(a, b, i, hi);
                hi = j;
            }
        }
    }

    private static long median(long a, long b, long c) {
        if (a < b) {
            if (b < c) return b;
            return a < c ? c : a;
        }
        if (a < c) return a;
        return b < c ? c : b;
    }
}
