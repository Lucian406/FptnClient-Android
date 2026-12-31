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

import android.content.Context;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.network.IndexBuildListener;
import org.fptn.vpn.network.geo.GeoDataParser;
import org.fptn.vpn.network.geo.GeoDataParser.CategoryInfo;
import org.fptn.vpn.network.geo.GeoDataParser.DataType;
import org.fptn.vpn.network.geo.GeoDataParser.GeoFileIndex;
import org.fptn.vpn.network.geo.GeoDataParser.GeoFormatException;
import org.fptn.vpn.network.geo.GeoDataStore;
import org.fptn.vpn.network.geo.GeoDirectives;
import org.fptn.vpn.network.ProgressInputStream;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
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
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Compiled, immutable lookup index for one IP routing list (Direct IP or
 * Blocked IP), covering both IPv4 and IPv6 rules. Built once from the raw list
 * file and cached on disk as a binary file that is memory-mapped, so a list of
 * millions of rules costs almost no heap and loads in milliseconds on every
 * connection.
 *
 * Rules are parsed into inclusive intervals and merged (overlapping and
 * adjacent ranges collapse), then stored sorted: IPv4 as 8-byte entries
 * (start, end) and IPv6 as 32-byte entries (start, end). A lookup is a binary
 * search over the mapped table, O(log n).
 *
 * Binary format (big-endian):
 *   header (64 bytes): magic, version, sourceSize, sourceMtime, ruleCount,
 *     intervalCount, ipv6IntervalCount, intervalsOffset, ipv6Offset, totalSize
 *   IPv4 intervals section: ipv4IntervalCount × (int start, int end)
 *   IPv6 intervals section: ipv6IntervalCount × (16-byte start, 16-byte end)
 */
public final class IpRoutingIndex {
    private static final String TAG = IpRoutingIndex.class.getSimpleName();

    private static final int MAGIC = 0x46504950;   // "FPIP"
    private static final int VERSION = 3;
    private static final int HEADER_SIZE = 72;
    private static final int ENTRY_SIZE = 8;
    private static final int IPV6_ENTRY_SIZE = 32;

    // Slot 0: Direct IP, slot 1: Blocked IP.
    private static final Object[] LOCKS = {new Object(), new Object()};
    private static final AtomicReferenceArray<IpRoutingIndex> CACHE = new AtomicReferenceArray<>(2);
    private static final AtomicIntegerArray GENERATIONS = new AtomicIntegerArray(2);

    private static final IpRoutingIndex EMPTY =
            new IpRoutingIndex(null, null, 0L, 0L, 0L, 0, 0, 0, 0, 0, 0, 0);

    private final ByteBuffer buf;
    private final String sourceName;
    private final long sourceSize;
    private final long sourceMtime;
    private final long geoFingerprint;
    private final int sourceEntryCount;
    private final int ruleCount;
    private final int intervalCount;
    private final int ipv4IntervalCount;
    private final int ipv6IntervalCount;
    private final int intervalsOffset;
    private final int ipv6Offset;

    private IpRoutingIndex(ByteBuffer buf, String sourceName, long sourceSize, long sourceMtime,
                           long geoFingerprint, int sourceEntryCount,
                           int ruleCount, int intervalCount, int ipv4IntervalCount,
                           int ipv6IntervalCount, int intervalsOffset, int ipv6Offset) {
        this.buf = buf;
        this.sourceName = sourceName;
        this.sourceSize = sourceSize;
        this.sourceMtime = sourceMtime;
        this.geoFingerprint = geoFingerprint;
        this.sourceEntryCount = sourceEntryCount;
        this.ruleCount = ruleCount;
        this.intervalCount = intervalCount;
        this.ipv4IntervalCount = ipv4IntervalCount;
        this.ipv6IntervalCount = ipv6IntervalCount;
        this.intervalsOffset = intervalsOffset;
        this.ipv6Offset = ipv6Offset;
    }

    public static IpRoutingIndex empty() {
        return EMPTY;
    }

    public static void invalidate(IpRoutingStore.ListId id) {
        int slot = id.ordinal();
        GENERATIONS.incrementAndGet(slot);
        CACHE.set(slot, null);
    }

    /** Drops every cached index and its on-disk file after a geo database change. */
    public static void invalidateAll(Context context) {
        for (int slot = 0; slot < CACHE.length(); slot++) {
            GENERATIONS.incrementAndGet(slot);
            CACHE.set(slot, null);
        }
        for (IpRoutingStore.ListId id : IpRoutingStore.ListId.values()) {
            deleteIndexFile(IpRoutingStore.indexFile(context, id));
            File defaultIndex = IpRoutingStore.defaultIndexFile(context, id);
            if (defaultIndex != null) {
                deleteIndexFile(defaultIndex);
            }
        }
    }

    /**
     * Returns the compiled index for the list, reusing the in-memory cache, the
     * on-disk index file or building it from the raw list when either is stale
     * or missing. Never throws: a broken list degrades to an empty index.
     */
    public static IpRoutingIndex loadOrBuild(Context context, IpRoutingStore.ListId id) {
        return loadOrBuild(context, id, null);
    }

    public static IpRoutingIndex loadOrBuild(Context context, IpRoutingStore.ListId id,
                                             IndexBuildListener listener) {
        int slot = id.ordinal();
        File custom = IpRoutingStore.listFile(context, id);
        File raw = custom.exists() ? custom : IpRoutingStore.ensureDefaultFile(context, id);
        if (raw == null || !raw.exists()) {
            return EMPTY;
        }
        File indexFile = raw.equals(custom)
                ? IpRoutingStore.indexFile(context, id)
                : IpRoutingStore.defaultIndexFile(context, id);
        return loadOrBuildFromFile(context, slot, raw, indexFile, listener);
    }

    private static void deleteIndexFile(File index) {
        if (index == null) {
            return;
        }
        if (index.exists()) {
            //noinspection ResultOfMethodCallIgnored
            index.delete();
        }
        File tmp = new File(index.getParentFile(), index.getName() + ".tmp");
        if (tmp.exists()) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static IpRoutingIndex loadOrBuildFromFile(Context context, int slot, File raw, File indexFile,
                                                      IndexBuildListener listener) {
        long size = raw.length();
        long mtime = raw.lastModified();
        String sourceName = raw.getName();
        long geoFingerprint = GeoDataStore.fingerprint(context);
        IpRoutingIndex cached = CACHE.get(slot);
        if (cached != null && cached.matchesSource(size, mtime, sourceName, geoFingerprint)) {
            return cached;
        }
        synchronized (LOCKS[slot]) {
            int generation = GENERATIONS.get(slot);
            cached = CACHE.get(slot);
            if (cached != null && cached.matchesSource(size, mtime, sourceName, geoFingerprint)) {
                return cached;
            }
            IpRoutingIndex loaded = tryMap(indexFile, size, mtime, sourceName, geoFingerprint);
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

    public int ruleCount() {
        return ruleCount;
    }

    public int sourceEntryCount() {
        return sourceEntryCount;
    }

    public int intervalCount() {
        return intervalCount;
    }

    public boolean isEmpty() {
        return intervalCount == 0;
    }

    public boolean contains(int ipv4) {
        if (ipv4IntervalCount == 0) {
            return false;
        }
        long ip = ipv4 & 0xFFFFFFFFL;
        int lo = 0;
        int hi = ipv4IntervalCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int off = intervalsOffset + mid * ENTRY_SIZE;
            long start = buf.getInt(off) & 0xFFFFFFFFL;
            long end = buf.getInt(off + 4) & 0xFFFFFFFFL;
            if (ip < start) {
                hi = mid - 1;
            } else if (ip > end) {
                lo = mid + 1;
            } else {
                return true;
            }
        }
        return false;
    }

    public boolean contains(byte[] ipv6) {
        if (ipv6IntervalCount == 0 || ipv6 == null || ipv6.length != 16) {
            return false;
        }
        int lo = 0;
        int hi = ipv6IntervalCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int off = ipv6Offset + mid * IPV6_ENTRY_SIZE;
            if (compareIpv6(ipv6, off) < 0) {
                hi = mid - 1;
            } else if (compareIpv6(ipv6, off + 16) > 0) {
                lo = mid + 1;
            } else {
                return true;
            }
        }
        return false;
    }

    private int compareIpv6(byte[] ipv6, int offset) {
        for (int i = 0; i < 16; i++) {
            int diff = (ipv6[i] & 0xFF) - (buf.get(offset + i) & 0xFF);
            if (diff != 0) {
                return diff;
            }
        }
        return 0;
    }

    // ---------------------------------------------------------------- building

    private static final class Built {
        final long sourceSize;
        final long sourceMtime;
        final long geoFingerprint;
        final int sourceEntryCount;
        final int ruleCount;
        final int ipv4IntervalCount;
        final long[] ipv4Intervals;
        final int ipv6IntervalCount;
        final byte[] ipv6Intervals;

        Built(long sourceSize, long sourceMtime, long geoFingerprint, int sourceEntryCount,
              int ruleCount, int ipv4IntervalCount, long[] ipv4Intervals,
              int ipv6IntervalCount, byte[] ipv6Intervals) {
            this.sourceSize = sourceSize;
            this.sourceMtime = sourceMtime;
            this.geoFingerprint = geoFingerprint;
            this.sourceEntryCount = sourceEntryCount;
            this.ruleCount = ruleCount;
            this.ipv4IntervalCount = ipv4IntervalCount;
            this.ipv4Intervals = ipv4Intervals;
            this.ipv6IntervalCount = ipv6IntervalCount;
            this.ipv6Intervals = ipv6Intervals;
        }
    }

    private static final class RuleBuilder {
        final Context context;
        final IpIntervalSet.Builder builder = new IpIntervalSet.Builder();
        final Ipv6IntervalSet.Builder builder6 = new Ipv6IntervalSet.Builder();
        int sourceEntryCount;

        RuleBuilder(Context context) {
            this.context = context;
        }

        void addEntry(String entry) {
            sourceEntryCount++;
            GeoDirectives.Parsed directive = GeoDirectives.parse(entry);
            if (directive != null) {
                if (!GeoDirectives.isAllowed(GeoDirectives.ListKind.IP, directive.kind)) {
                    XLog.tag(TAG).w("Ignoring %s in IP list", directive.canonical);
                    return;
                }
                if (directive.kind == GeoDirectives.Kind.IMPORT_GEOIP) {
                    expandGeoip(directive.value);
                }
                return;
            }
            IpRule.Range range = IpRule.parse(entry);
            if (range != null) {
                builder.add(range.start, range.end);
                return;
            }
            IpRule.Ipv6Range range6 = IpRule.parseIpv6(entry);
            if (range6 != null) {
                builder6.add(range6.start, range6.end);
            }
        }

        void expandGeoip(String value) {
            if (context == null) {
                return;
            }
            if (!GeoDataStore.isActive(context)) {
                XLog.tag(TAG).i("Geo data is disabled or source not selected; ignoring import_geoip:%s", value);
                return;
            }
            GeoDirectives.CategorySpec spec = GeoDirectives.splitCategorySpec(value);
            if (spec == null) {
                return;
            }
            GeoFileIndex index = GeoDataStore.getIndex(context, DataType.GEOIP);
            if (index == null) {
                XLog.tag(TAG).w("GeoIP database is not loaded; cannot expand %s", value);
                return;
            }
            CategoryInfo info = index.find(spec.category);
            if (info == null) {
                XLog.tag(TAG).w("GeoIP category not found: %s", spec.category);
                return;
            }
            if (info.reverseMatch) {
                XLog.tag(TAG).w("Skipping reverse-match GeoIP category: %s", spec.category);
                return;
            }
            try {
                GeoDataParser.parseGeoIpCategory(GeoDataStore.geoipFile(context), info,
                        (ip, prefix) -> {
                            if (ip.length == 4) {
                                long addr = ((long) (ip[0] & 0xFF) << 24)
                                        | ((long) (ip[1] & 0xFF) << 16)
                                        | ((long) (ip[2] & 0xFF) << 8)
                                        | (ip[3] & 0xFF);
                                long mask = prefix == 0 ? 0L
                                        : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
                                long start = addr & mask;
                                long end = start | (~mask & 0xFFFFFFFFL);
                                builder.add(start, end);
                            } else if (ip.length == 16) {
                                addIpv6Cidr(builder6, ip, prefix);
                            }
                        });
            } catch (IOException | GeoFormatException | RuntimeException e) {
                XLog.tag(TAG).w("Failed to expand GeoIP %s: %s", value, e.getMessage());
            }
        }
    }

    private static void addIpv6Cidr(Ipv6IntervalSet.Builder builder, byte[] ip, int prefix) {
        if (ip == null || ip.length != 16 || prefix < 0 || prefix > 128) {
            return;
        }
        byte[] start = ip.clone();
        byte[] end = ip.clone();
        int fullBytes = prefix / 8;
        int remBits = prefix % 8;
        if (remBits > 0) {
            int mask = (0xFF << (8 - remBits)) & 0xFF;
            start[fullBytes] = (byte) (start[fullBytes] & mask);
            end[fullBytes] = (byte) (end[fullBytes] | (~mask & 0xFF));
            fullBytes++;
        }
        for (int i = fullBytes; i < 16; i++) {
            start[i] = 0;
            end[i] = (byte) 0xFF;
        }
        builder.add(start, end);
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
                if (line.startsWith("\uFEFF")) {
                    line = line.substring(1);
                }
                first = false;
            }
            int comment = line.indexOf('#');
            if (comment >= 0) {
                line = line.substring(0, comment);
            }
            line = line.trim();
            if (line.isEmpty() || line.startsWith("!")) {
                continue;
            }
            int start = 0;
            for (int i = 0; i <= line.length(); i++) {
                if (i == line.length() || line.charAt(i) == ',') {
                    String entry = line.substring(start, i).trim();
                    start = i + 1;
                    if (!entry.isEmpty()) {
                        b.addEntry(entry);
                    }
                }
            }
        }
        IpIntervalSet set = b.builder.build();
        Ipv6IntervalSet set6 = b.builder6.build();
        return new Built(sourceSize, sourceMtime, geoFingerprint, b.sourceEntryCount,
                set.ruleCount() + set6.ruleCount(),
                set.intervalCount(), set.packedIntervals(),
                set6.intervalCount(), set6.packedIntervals());
    }

    private static void writeIndex(OutputStream out, Built b) throws IOException {
        DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(out, 64 * 1024));
        long intervalsOffset = HEADER_SIZE;
        long ipv6Offset = HEADER_SIZE + (long) b.ipv4IntervalCount * ENTRY_SIZE;
        long totalSize = ipv6Offset + (long) b.ipv6IntervalCount * IPV6_ENTRY_SIZE;
        int totalIntervals = b.ipv4IntervalCount + b.ipv6IntervalCount;
        dos.writeInt(MAGIC);
        dos.writeInt(VERSION);
        dos.writeLong(b.sourceSize);
        dos.writeLong(b.sourceMtime);
        dos.writeInt(b.ruleCount);
        dos.writeInt(totalIntervals);
        dos.writeInt(b.ipv6IntervalCount);
        dos.writeInt(b.sourceEntryCount);
        dos.writeLong(b.geoFingerprint);
        dos.writeLong(intervalsOffset);
        dos.writeLong(ipv6Offset);
        dos.writeLong(totalSize);
        for (int i = 0; i < b.ipv4IntervalCount; i++) {
            long packed = b.ipv4Intervals[i];
            dos.writeInt((int) (packed >>> 32));
            dos.writeInt((int) packed);
        }
        if (b.ipv6IntervalCount > 0) {
            dos.write(b.ipv6Intervals, 0, b.ipv6IntervalCount * IPV6_ENTRY_SIZE);
        }
        dos.flush();
    }

    private static IpRoutingIndex buildFromFile(Context context, File raw, long size, long mtime,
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
            IpRoutingIndex mapped = tryMap(indexFile, size, mtime, sourceName, geoFingerprint);
            if (mapped != null) {
                XLog.tag(TAG).i("Built %s index [rules=%d, ranges=%d, ipv6Ranges=%d, ms=%d]",
                        raw.getName(), built.ruleCount,
                        built.ipv4IntervalCount + built.ipv6IntervalCount,
                        built.ipv6IntervalCount,
                        System.currentTimeMillis() - startedAt);
                return mapped;
            }
            return fromBuiltInMemory(built, sourceName);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            XLog.tag(TAG).w("Failed to build index for %s: %s", raw.getName(), e.getMessage());
            return EMPTY;
        }
    }

    private static IpRoutingIndex fromBuiltInMemory(Built built, String sourceName) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            writeIndex(bos, built);
            IpRoutingIndex index = fromBuffer(ByteBuffer.wrap(bos.toByteArray()),
                    built.sourceSize, built.sourceMtime, built.geoFingerprint, sourceName);
            return index != null ? index : EMPTY;
        } catch (IOException e) {
            return EMPTY;
        }
    }

    private static IpRoutingIndex tryMap(File indexFile, long size, long mtime, String sourceName,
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

    static IpRoutingIndex fromBuffer(ByteBuffer buf, long expectedSize, long expectedMtime,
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
        int ruleCount = buf.getInt(24);
        int intervalCount = buf.getInt(28);
        int ipv6IntervalCount = buf.getInt(32);
        int sourceEntryCount = buf.getInt(36);
        long geoFingerprint = buf.getLong(40);
        long intervalsOffsetL = buf.getLong(48);
        long ipv6OffsetL = buf.getLong(56);
        long totalSize = buf.getLong(64);
        if (geoFingerprint != expectedGeoFingerprint) {
            return null;
        }
        if (ruleCount < 0 || intervalCount < 0 || ipv6IntervalCount < 0
                || ipv6IntervalCount > intervalCount || sourceEntryCount < 0) {
            return null;
        }
        if (intervalsOffsetL != HEADER_SIZE) {
            return null;
        }
        int ipv4IntervalCount = intervalCount - ipv6IntervalCount;
        long expectedIpv6Offset = HEADER_SIZE + (long) ipv4IntervalCount * ENTRY_SIZE;
        if (ipv6OffsetL != expectedIpv6Offset) {
            return null;
        }
        long expectedTotal = expectedIpv6Offset + (long) ipv6IntervalCount * IPV6_ENTRY_SIZE;
        if (totalSize != buf.capacity() || totalSize != expectedTotal) {
            return null;
        }
        return new IpRoutingIndex(buf, sourceName, sourceSize, sourceMtime,
                geoFingerprint, sourceEntryCount,
                ruleCount, intervalCount, ipv4IntervalCount, ipv6IntervalCount,
                HEADER_SIZE, (int) ipv6OffsetL);
    }
}
