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

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Immutable set of inclusive IPv6 intervals, built by sorting and merging
 * overlapping or adjacent ranges. Each merged interval is stored as 32 bytes
 * (16-byte start followed by 16-byte end), sorted for binary search.
 */
public final class Ipv6IntervalSet {
    private static final int ADDRESS_BYTES = 16;
    private static final int ENTRY_BYTES = ADDRESS_BYTES * 2;

    private final byte[] data;
    private final int intervalCount;
    private final int ruleCount;

    private Ipv6IntervalSet(byte[] data, int intervalCount, int ruleCount) {
        this.data = data;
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

    public byte[] packedIntervals() {
        return data;
    }

    public boolean contains(byte[] ip) {
        if (intervalCount == 0 || ip == null || ip.length != ADDRESS_BYTES) {
            return false;
        }
        int lo = 0;
        int hi = intervalCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int off = mid * ENTRY_BYTES;
            if (compareUnsigned(ip, 0, data, off) < 0) {
                hi = mid - 1;
            } else if (compareUnsigned(ip, 0, data, off + ADDRESS_BYTES) > 0) {
                lo = mid + 1;
            } else {
                return true;
            }
        }
        return false;
    }

    static int compareUnsigned(byte[] a, int aOff, byte[] b, int bOff) {
        for (int i = 0; i < ADDRESS_BYTES; i++) {
            int diff = (a[aOff + i] & 0xFF) - (b[bOff + i] & 0xFF);
            if (diff != 0) {
                return diff;
            }
        }
        return 0;
    }

    private static byte[] toFixed16(BigInteger value) {
        byte[] raw = value.toByteArray();
        byte[] out = new byte[ADDRESS_BYTES];
        if (raw.length > ADDRESS_BYTES) {
            System.arraycopy(raw, raw.length - ADDRESS_BYTES, out, 0, ADDRESS_BYTES);
        } else {
            System.arraycopy(raw, 0, out, ADDRESS_BYTES - raw.length, raw.length);
        }
        return out;
    }

    public static final class Builder {
        private final List<BigInteger[]> ranges = new ArrayList<>();
        private int ruleCount;

        public void add(byte[] start, byte[] end) {
            if (start == null || end == null || start.length != ADDRESS_BYTES
                    || end.length != ADDRESS_BYTES) {
                return;
            }
            BigInteger s = new BigInteger(1, start);
            BigInteger e = new BigInteger(1, end);
            if (s.compareTo(e) > 0) {
                return;
            }
            ranges.add(new BigInteger[] {s, e});
            ruleCount++;
        }

        public Ipv6IntervalSet build() {
            if (ranges.isEmpty()) {
                return new Ipv6IntervalSet(new byte[0], 0, ruleCount);
            }
            ranges.sort(Comparator.comparing(r -> r[0]));
            List<BigInteger[]> merged = new ArrayList<>();
            BigInteger curStart = ranges.get(0)[0];
            BigInteger curEnd = ranges.get(0)[1];
            for (int i = 1; i < ranges.size(); i++) {
                BigInteger s = ranges.get(i)[0];
                BigInteger e = ranges.get(i)[1];
                if (s.compareTo(curEnd.add(BigInteger.ONE)) <= 0) {
                    if (e.compareTo(curEnd) > 0) {
                        curEnd = e;
                    }
                } else {
                    merged.add(new BigInteger[] {curStart, curEnd});
                    curStart = s;
                    curEnd = e;
                }
            }
            merged.add(new BigInteger[] {curStart, curEnd});
            byte[] data = new byte[merged.size() * ENTRY_BYTES];
            for (int i = 0; i < merged.size(); i++) {
                byte[] start = toFixed16(merged.get(i)[0]);
                byte[] end = toFixed16(merged.get(i)[1]);
                System.arraycopy(start, 0, data, i * ENTRY_BYTES, ADDRESS_BYTES);
                System.arraycopy(end, 0, data, i * ENTRY_BYTES + ADDRESS_BYTES, ADDRESS_BYTES);
            }
            return new Ipv6IntervalSet(data, merged.size(), ruleCount);
        }
    }
}
