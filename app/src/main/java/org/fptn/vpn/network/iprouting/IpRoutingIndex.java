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
 * Compiled, immutable lookup index for one IPv4 routing list (Direct IP, VPN IP
 * or Blocked IP). Built once from the raw list file and cached on disk as a
 * binary file that is memory-mapped, so a list of millions of rules costs almost
 * no heap and loads in milliseconds on every connection.
 *
 * Rules are parsed into inclusive IPv4 intervals and merged (overlapping and
 * adjacent ranges collapse), then stored sorted as 8-byte entries (start, end).
 * A lookup is a binary search over the mapped table, O(log n).
 *
 * Binary format (big-endian):
 *   header (48 bytes): magic, version, sourceSize, sourceMtime, ruleCount,
 *     intervalCount, intervalsOffset, totalSize
 *   intervals section: intervalCount × (int start, int end)
 */
public final class IpRoutingIndex {
    private static final String TAG = IpRoutingIndex.class.getSimpleName();

    private static final int MAGIC = 0x46504950;   // "FPIP"
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 48;
    private static final int ENTRY_SIZE = 8;

    // Slot 0: Direct IP, slot 1: VPN IP, slot 2: Blocked IP.
    private static final Object[] LOCKS = {new Object(), new Object(), new Object()};
    private static final AtomicReferenceArray<IpRoutingIndex> CACHE = new AtomicReferenceArray<>(3);
    private static final AtomicIntegerArray GENERATIONS = new AtomicIntegerArray(3);

    private static final IpRoutingIndex EMPTY =
            new IpRoutingIndex(null, null, 0L, 0L, 0, 0, 0);

    private final ByteBuffer buf;
    private final String sourceName;
    private final long sourceSize;
    private final long sourceMtime;
    private final int ruleCount;
    private final int intervalCount;
    private final int intervalsOffset;

    private IpRoutingIndex(ByteBuffer buf, String sourceName, long sourceSize, long sourceMtime,
                           int ruleCount, int intervalCount, int intervalsOffset) {
        this.buf = buf;
        this.sourceName = sourceName;
        this.sourceSize = sourceSize;
        this.sourceMtime = sourceMtime;
        this.ruleCount = ruleCount;
        this.intervalCount = intervalCount;
        this.intervalsOffset = intervalsOffset;
    }

    public static IpRoutingIndex empty() {
        return EMPTY;
    }

    public static void invalidate(IpRoutingStore.ListId id) {
        int slot = id.ordinal();
        GENERATIONS.incrementAndGet(slot);
        CACHE.set(slot, null);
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
        File raw = IpRoutingStore.listFile(context, id);
        if (!raw.exists()) {
            return EMPTY;
        }
        return loadOrBuildFromFile(slot, raw, IpRoutingStore.indexFile(context, id), listener);
    }

    private static IpRoutingIndex loadOrBuildFromFile(int slot, File raw, File indexFile,
                                                      IndexBuildListener listener) {
        long size = raw.length();
        long mtime = raw.lastModified();
        String sourceName = raw.getName();
        IpRoutingIndex cached = CACHE.get(slot);
        if (cached != null && cached.matchesSource(size, mtime, sourceName)) {
            return cached;
        }
        synchronized (LOCKS[slot]) {
            int generation = GENERATIONS.get(slot);
            cached = CACHE.get(slot);
            if (cached != null && cached.matchesSource(size, mtime, sourceName)) {
                return cached;
            }
            IpRoutingIndex loaded = tryMap(indexFile, size, mtime, sourceName);
            if (loaded == null) {
                loaded = buildFromFile(raw, size, mtime, indexFile, sourceName, listener);
            }
            if (GENERATIONS.get(slot) == generation) {
                CACHE.set(slot, loaded);
            }
            return loaded;
        }
    }

    private boolean matchesSource(long size, long mtime, String name) {
        return sourceSize == size && sourceMtime == mtime
                && (sourceName == null ? name == null : sourceName.equals(name));
    }

    public int ruleCount() {
        return ruleCount;
    }

    public int intervalCount() {
        return intervalCount;
    }

    public boolean isEmpty() {
        return intervalCount == 0;
    }

    public boolean contains(int ipv4) {
        if (intervalCount == 0) {
            return false;
        }
        long ip = ipv4 & 0xFFFFFFFFL;
        int lo = 0;
        int hi = intervalCount - 1;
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

    // ---------------------------------------------------------------- building

    private static final class Built {
        final long sourceSize;
        final long sourceMtime;
        final int ruleCount;
        final int intervalCount;
        final long[] intervals;

        Built(long sourceSize, long sourceMtime, int ruleCount, int intervalCount, long[] intervals) {
            this.sourceSize = sourceSize;
            this.sourceMtime = sourceMtime;
            this.ruleCount = ruleCount;
            this.intervalCount = intervalCount;
            this.intervals = intervals;
        }
    }

    private static Built readRules(InputStream in, long sourceSize, long sourceMtime) throws IOException {
        IpIntervalSet.Builder builder = new IpIntervalSet.Builder();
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
                    if (entry.isEmpty()) {
                        continue;
                    }
                    IpRule.Range range = IpRule.parse(entry);
                    if (range != null) {
                        builder.add(range.start, range.end);
                    }
                }
            }
        }
        IpIntervalSet set = builder.build();
        return new Built(sourceSize, sourceMtime, set.ruleCount(), set.intervalCount(),
                set.packedIntervals());
    }

    private static void writeIndex(OutputStream out, Built b) throws IOException {
        DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(out, 64 * 1024));
        long intervalsOffset = HEADER_SIZE;
        long totalSize = HEADER_SIZE + (long) b.intervalCount * ENTRY_SIZE;
        dos.writeInt(MAGIC);
        dos.writeInt(VERSION);
        dos.writeLong(b.sourceSize);
        dos.writeLong(b.sourceMtime);
        dos.writeInt(b.ruleCount);
        dos.writeInt(b.intervalCount);
        dos.writeLong(intervalsOffset);
        dos.writeLong(totalSize);
        for (int i = 0; i < b.intervalCount; i++) {
            long packed = b.intervals[i];
            dos.writeInt((int) (packed >>> 32));
            dos.writeInt((int) packed);
        }
        dos.flush();
    }

    private static IpRoutingIndex buildFromFile(File raw, long size, long mtime, File indexFile,
                                                String sourceName, IndexBuildListener listener) {
        long startedAt = System.currentTimeMillis();
        try {
            if (listener != null) {
                listener.onProgress(0);
            }
            Built built;
            try (InputStream in = new FileInputStream(raw)) {
                InputStream progressIn = listener != null
                        ? new ProgressInputStream(in, size, listener) : in;
                built = readRules(progressIn, size, mtime);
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
            IpRoutingIndex mapped = tryMap(indexFile, size, mtime, sourceName);
            if (mapped != null) {
                XLog.tag(TAG).i("Built %s index [rules=%d, ranges=%d, ms=%d]",
                        raw.getName(), built.ruleCount, built.intervalCount,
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
                    built.sourceSize, built.sourceMtime, sourceName);
            return index != null ? index : EMPTY;
        } catch (IOException e) {
            return EMPTY;
        }
    }

    private static IpRoutingIndex tryMap(File indexFile, long size, long mtime, String sourceName) {
        if (!indexFile.exists() || indexFile.length() < HEADER_SIZE) {
            return null;
        }
        try (RandomAccessFile raf = new RandomAccessFile(indexFile, "r")) {
            long length = raf.length();
            MappedByteBuffer mapped = raf.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, length);
            return fromBuffer(mapped, size, mtime, sourceName);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static IpRoutingIndex fromBuffer(ByteBuffer buf, long expectedSize, long expectedMtime,
                                     String sourceName) {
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
        long intervalsOffsetL = buf.getLong(32);
        long totalSize = buf.getLong(40);
        if (ruleCount < 0 || intervalCount < 0) {
            return null;
        }
        if (intervalsOffsetL != HEADER_SIZE) {
            return null;
        }
        long expectedTotal = HEADER_SIZE + (long) intervalCount * ENTRY_SIZE;
        if (totalSize != buf.capacity() || totalSize != expectedTotal) {
            return null;
        }
        return new IpRoutingIndex(buf, sourceName, sourceSize, sourceMtime,
                ruleCount, intervalCount, HEADER_SIZE);
    }
}
