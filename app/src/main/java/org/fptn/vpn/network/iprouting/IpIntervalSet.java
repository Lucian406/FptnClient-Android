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

import java.util.Arrays;

/**
 * Immutable set of inclusive IPv4 intervals, built by sorting and merging
 * overlapping or adjacent ranges. Each merged interval is packed into one long
 * (start in the high 32 bits, end in the low 32 bits), so a list of millions of
 * rules collapses into a compact sorted table suitable for binary search and
 * memory-mapped storage.
 */
public final class IpIntervalSet {
    private final long[] intervals;
    private final int intervalCount;
    private final int ruleCount;

    private IpIntervalSet(long[] intervals, int intervalCount, int ruleCount) {
        this.intervals = intervals;
        this.intervalCount = intervalCount;
        this.ruleCount = ruleCount;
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

    public long start(int index) {
        return (intervals[index] >>> 32) & 0xFFFFFFFFL;
    }

    public long end(int index) {
        return intervals[index] & 0xFFFFFFFFL;
    }

    /** Packed merged intervals, length equals {@link #intervalCount()}. */
    public long[] packedIntervals() {
        return intervals;
    }

    public boolean contains(long ip) {
        long value = ip & 0xFFFFFFFFL;
        int lo = 0;
        int hi = intervalCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long packed = intervals[mid];
            long s = (packed >>> 32) & 0xFFFFFFFFL;
            long e = packed & 0xFFFFFFFFL;
            if (value < s) {
                hi = mid - 1;
            } else if (value > e) {
                lo = mid + 1;
            } else {
                return true;
            }
        }
        return false;
    }

    static long packForSort(long start, long end) {
        return (((start & 0xFFFFFFFFL) ^ 0x80000000L) << 32) | (end & 0xFFFFFFFFL);
    }

    static long unpackStart(long key) {
        return ((key >>> 32) ^ 0x80000000L) & 0xFFFFFFFFL;
    }

    static long unpackEnd(long key) {
        return key & 0xFFFFFFFFL;
    }

    public static final class Builder {
        private long[] keys = new long[16];
        private int size;
        private int ruleCount;

        public void add(long start, long end) {
            long s = start & 0xFFFFFFFFL;
            long e = end & 0xFFFFFFFFL;
            if (s > e) {
                return;
            }
            if (size == keys.length) {
                keys = Arrays.copyOf(keys, size * 2);
            }
            keys[size++] = packForSort(s, e);
            ruleCount++;
        }

        public IpIntervalSet build() {
            if (size == 0) {
                return new IpIntervalSet(new long[0], 0, ruleCount);
            }
            Arrays.sort(keys, 0, size);
            int count = 0;
            long curStart = unpackStart(keys[0]);
            long curEnd = unpackEnd(keys[0]);
            for (int i = 1; i < size; i++) {
                long s = unpackStart(keys[i]);
                long e = unpackEnd(keys[i]);
                if (s <= curEnd + 1) {
                    if (e > curEnd) {
                        curEnd = e;
                    }
                } else {
                    keys[count++] = (curStart << 32) | curEnd;
                    curStart = s;
                    curEnd = e;
                }
            }
            keys[count++] = (curStart << 32) | curEnd;
            long[] result = count == keys.length ? keys : Arrays.copyOf(keys, count);
            return new IpIntervalSet(result, count, ruleCount);
        }
    }
}
