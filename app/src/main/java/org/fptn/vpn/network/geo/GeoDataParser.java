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

package org.fptn.vpn.network.geo;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Universal reader for V2Ray/Xray geo databases: {@code geoip.dat} (GeoIPList)
 * and {@code geosite.dat} (GeoSiteList), including {@code dlc.dat} and files
 * produced by other rule-database projects.
 *
 * The parser works on the protobuf wire format directly, ignores unknown
 * fields, tolerates duplicate category names (their records are merged) and
 * accepts both the standard list wrapper and a single bare GeoIP/GeoSite
 * message. Gzip-compressed files are decompressed transparently.
 *
 * Scanning a file builds a compact category index (name + byte ranges +
 * counters) without retaining the records in memory; a category is parsed on
 * demand when a list directive references it.
 */
public final class GeoDataParser {
    public enum DataType {
        GEOIP,
        GEOSITE
    }

    public static final int DOMAIN_PLAIN = 0;
    public static final int DOMAIN_REGEX = 1;
    public static final int DOMAIN_SUFFIX = 2;
    public static final int DOMAIN_FULL = 3;

    private static final int WIRE_VARINT = 0;
    private static final int WIRE_64BIT = 1;
    private static final int WIRE_LENGTH_DELIMITED = 2;
    private static final int WIRE_32BIT = 5;

    private GeoDataParser() {
    }

    public static final class GeoFormatException extends Exception {
        public GeoFormatException(String message) {
            super(message);
        }
    }

    /** One category (or several merged ranges with the same name). */
    public static final class CategoryInfo {
        public final String name;
        public final long[] offsets;
        public final int[] lengths;
        public final int recordCount;
        public final int suffixCount;
        public final int fullCount;
        public final int regexCount;
        public final int plainCount;
        public final int ipv4Count;
        public final int ipv6Count;
        public final boolean reverseMatch;

        CategoryInfo(String name, long[] offsets, int[] lengths,
                     int recordCount, int suffixCount, int fullCount, int regexCount, int plainCount,
                     int ipv4Count, int ipv6Count, boolean reverseMatch) {
            this.name = name;
            this.offsets = offsets;
            this.lengths = lengths;
            this.recordCount = recordCount;
            this.suffixCount = suffixCount;
            this.fullCount = fullCount;
            this.regexCount = regexCount;
            this.plainCount = plainCount;
            this.ipv4Count = ipv4Count;
            this.ipv6Count = ipv6Count;
            this.reverseMatch = reverseMatch;
        }
    }

    /** Result of a full scan of one geo file. */
    public static final class GeoFileIndex {
        public final DataType type;
        public final long fileSize;
        public final long fileMtime;
        public final Map<String, CategoryInfo> byName;
        public final List<CategoryInfo> categories;
        public final int totalCategories;
        public final int totalRecords;
        public final int skippedRecords;
        public final int reverseCategories;
        public final int totalSuffix;
        public final int totalFull;
        public final int totalRegex;
        public final int totalPlain;
        public final int totalIpv4;
        public final int totalIpv6;

        GeoFileIndex(DataType type, long fileSize, long fileMtime,
                     Map<String, CategoryInfo> byName, List<CategoryInfo> categories,
                     int totalRecords, int skippedRecords, int reverseCategories,
                     int totalSuffix, int totalFull, int totalRegex, int totalPlain,
                     int totalIpv4, int totalIpv6) {
            this.type = type;
            this.fileSize = fileSize;
            this.fileMtime = fileMtime;
            this.byName = Collections.unmodifiableMap(byName);
            this.categories = Collections.unmodifiableList(categories);
            this.totalCategories = categories.size();
            this.totalRecords = totalRecords;
            this.skippedRecords = skippedRecords;
            this.reverseCategories = reverseCategories;
            this.totalSuffix = totalSuffix;
            this.totalFull = totalFull;
            this.totalRegex = totalRegex;
            this.totalPlain = totalPlain;
            this.totalIpv4 = totalIpv4;
            this.totalIpv6 = totalIpv6;
        }

        /** Case-insensitive category lookup. */
        public CategoryInfo find(String name) {
            if (name == null) {
                return null;
            }
            return byName.get(name.trim().toUpperCase(Locale.ROOT));
        }
    }

    public interface CidrConsumer {
        void accept(byte[] ip, int prefix) throws IOException;
    }

    public interface DomainConsumer {
        void accept(int type, String value, String[] attributes) throws IOException;
    }

    private static final class RawCategory {
        String name;
        long offset;
        int length;
        int recordCount;
        int suffixCount;
        int fullCount;
        int regexCount;
        int plainCount;
        int ipv4Count;
        int ipv6Count;
        int skipped;
        boolean reverseMatch;
    }

    // ---------------------------------------------------------------- scanning

    /**
     * Scans the whole file, validates every record and returns the category
     * index. Never retains record payloads.
     */
    public static GeoFileIndex scan(File file, DataType type)
            throws IOException, GeoFormatException {
        if (file == null || !file.isFile()) {
            throw new IOException("Geo file not found");
        }
        long size = file.length();
        long mtime = file.lastModified();
        byte[] data = readAllBytes(file);
        if (data.length == 0) {
            throw new GeoFormatException("Empty geo file");
        }

        List<RawCategory> raw = new ArrayList<>();
        int skipped = 0;
        boolean listOk = false;
        try {
            ProtoReader r = new ProtoReader(data, 0, data.length);
            while (r.hasMore()) {
                int tag = r.readTag();
                int field = tag >>> 3;
                int wire = tag & 7;
                if (field == 1 && wire == WIRE_LENGTH_DELIMITED) {
                    int len = r.readLength();
                    int start = r.pos;
                    int end = start + len;
                    try {
                        RawCategory cat = parseCategory(data, start, end, type, null, null);
                        if (cat.name != null && !cat.name.isEmpty()) {
                            cat.offset = start;
                            cat.length = len;
                            raw.add(cat);
                            skipped += cat.skipped;
                        } else {
                            skipped++;
                        }
                    } catch (GeoFormatException e) {
                        skipped++;
                    }
                    r.pos = end;
                } else {
                    r.skip(wire);
                }
            }
            listOk = !raw.isEmpty();
        } catch (GeoFormatException e) {
            listOk = false;
        }

        int records = 0;
        for (RawCategory c : raw) {
            records += c.recordCount;
        }
        if (!listOk || records == 0) {
            // Some tools emit a bare GeoIP/GeoSite message instead of the list wrapper.
            RawCategory single = parseCategory(data, 0, data.length, type, null, null);
            if (single.name == null || single.name.isEmpty() || single.recordCount == 0) {
                throw new GeoFormatException("No geo categories found");
            }
            single.offset = 0;
            single.length = data.length;
            raw.clear();
            raw.add(single);
            skipped = single.skipped;
        }

        Map<String, List<RawCategory>> grouped = new LinkedHashMap<>();
        for (RawCategory c : raw) {
            String key = c.name.toUpperCase(Locale.ROOT);
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(c);
        }

        Map<String, CategoryInfo> byName = new LinkedHashMap<>();
        List<CategoryInfo> categories = new ArrayList<>(grouped.size());
        int totalRecords = 0;
        int totalSuffix = 0;
        int totalFull = 0;
        int totalRegex = 0;
        int totalPlain = 0;
        int totalIpv4 = 0;
        int totalIpv6 = 0;
        int reverseCategories = 0;
        for (Map.Entry<String, List<RawCategory>> entry : grouped.entrySet()) {
            List<RawCategory> parts = entry.getValue();
            long[] offsets = new long[parts.size()];
            int[] lengths = new int[parts.size()];
            int rec = 0;
            int suffix = 0;
            int full = 0;
            int regex = 0;
            int plain = 0;
            int ipv4 = 0;
            int ipv6 = 0;
            boolean reverse = false;
            for (int i = 0; i < parts.size(); i++) {
                RawCategory c = parts.get(i);
                offsets[i] = c.offset;
                lengths[i] = c.length;
                rec += c.recordCount;
                suffix += c.suffixCount;
                full += c.fullCount;
                regex += c.regexCount;
                plain += c.plainCount;
                ipv4 += c.ipv4Count;
                ipv6 += c.ipv6Count;
                reverse |= c.reverseMatch;
            }
            CategoryInfo info = new CategoryInfo(entry.getKey(), offsets, lengths,
                    rec, suffix, full, regex, plain, ipv4, ipv6, reverse);
            byName.put(entry.getKey(), info);
            categories.add(info);
            totalRecords += rec;
            totalSuffix += suffix;
            totalFull += full;
            totalRegex += regex;
            totalPlain += plain;
            totalIpv4 += ipv4;
            totalIpv6 += ipv6;
            if (reverse) {
                reverseCategories++;
            }
        }
        Collections.sort(categories, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return new GeoFileIndex(type, size, mtime, byName, categories,
                totalRecords, skipped, reverseCategories,
                totalSuffix, totalFull, totalRegex, totalPlain, totalIpv4, totalIpv6);
    }

    // ---------------------------------------------------------------- category parsing

    /** Streams all CIDRs of a GeoIP category to the consumer. */
    public static void parseGeoIpCategory(File file, CategoryInfo info, CidrConsumer consumer)
            throws IOException, GeoFormatException {
        if (info == null) {
            return;
        }
        for (int i = 0; i < info.offsets.length; i++) {
            byte[] range = readRange(file, info.offsets[i], info.lengths[i]);
            parseCategory(range, 0, range.length, DataType.GEOIP, null, consumer);
        }
    }

    /** Streams all domains of a GeoSite category to the consumer. */
    public static void parseGeoSiteCategory(File file, CategoryInfo info, DomainConsumer consumer)
            throws IOException, GeoFormatException {
        parseGeoSiteCategory(file, info, null, consumer);
    }

    /**
     * Streams all domains of a GeoSite category, optionally keeping only
     * entries carrying the given attribute key (the {@code category@attr}
     * syntax of Xray).
     */
    public static void parseGeoSiteCategory(File file, CategoryInfo info,
                                            String attributeFilter, DomainConsumer consumer)
            throws IOException, GeoFormatException {
        if (info == null) {
            return;
        }
        for (int i = 0; i < info.offsets.length; i++) {
            byte[] range = readRange(file, info.offsets[i], info.lengths[i]);
            parseCategory(range, 0, range.length, DataType.GEOSITE, attributeFilter, consumer);
        }
    }

    // ---------------------------------------------------------------- wire parsing

    private static RawCategory parseCategory(byte[] data, int start, int end, DataType type,
                                             String attributeFilter, Object consumer)
            throws GeoFormatException {
        RawCategory cat = new RawCategory();
        ProtoReader r = new ProtoReader(data, start, end);
        while (r.hasMore()) {
            int tag = r.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1 && wire == WIRE_LENGTH_DELIMITED) {
                int len = r.readLength();
                if (cat.name == null) {
                    cat.name = new String(data, r.pos, len, StandardCharsets.UTF_8);
                }
                r.pos += len;
            } else if (field == 2 && wire == WIRE_LENGTH_DELIMITED) {
                int len = r.readLength();
                int cstart = r.pos;
                int cend = cstart + len;
                if (type == DataType.GEOIP) {
                    parseCidr(data, cstart, cend, cat, (CidrConsumer) consumer);
                } else {
                    parseDomain(data, cstart, cend, cat, attributeFilter, (DomainConsumer) consumer);
                }
                r.pos = cend;
            } else if (type == DataType.GEOIP && field == 3 && wire == WIRE_VARINT) {
                cat.reverseMatch = r.readVarint() != 0;
            } else {
                r.skip(wire);
            }
        }
        return cat;
    }

    private static void parseCidr(byte[] data, int start, int end, RawCategory cat,
                                  CidrConsumer consumer) throws GeoFormatException {
        ProtoReader r = new ProtoReader(data, start, end);
        int ipStart = -1;
        int ipLen = -1;
        int prefix = -1;
        boolean hasPrefix = false;
        while (r.hasMore()) {
            int tag = r.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1 && wire == WIRE_LENGTH_DELIMITED) {
                int len = r.readLength();
                ipStart = r.pos;
                ipLen = len;
                r.pos += len;
            } else if (field == 2 && wire == WIRE_VARINT) {
                long p = r.readVarint();
                if (p < 0 || p > 128) {
                    prefix = -1;
                    hasPrefix = true;
                } else {
                    prefix = (int) p;
                    hasPrefix = true;
                }
            } else {
                r.skip(wire);
            }
        }
        if (ipLen != 4 && ipLen != 16) {
            cat.skipped++;
            return;
        }
        int maxPrefix = ipLen == 4 ? 32 : 128;
        if (!hasPrefix) {
            prefix = maxPrefix;
        }
        if (prefix < 0 || prefix > maxPrefix) {
            cat.skipped++;
            return;
        }
        cat.recordCount++;
        if (ipLen == 4) {
            cat.ipv4Count++;
        } else {
            cat.ipv6Count++;
        }
        if (consumer != null) {
            byte[] ip = Arrays.copyOfRange(data, ipStart, ipStart + ipLen);
            try {
                consumer.accept(ip, prefix);
            } catch (IOException e) {
                throw new GeoFormatException("Failed to consume CIDR: " + e.getMessage());
            }
        }
    }

    private static void parseDomain(byte[] data, int start, int end, RawCategory cat,
                                    String attributeFilter, DomainConsumer consumer)
            throws GeoFormatException {
        ProtoReader r = new ProtoReader(data, start, end);
        int type = DOMAIN_PLAIN;
        int valueStart = -1;
        int valueLen = -1;
        String[] attributes = null;
        while (r.hasMore()) {
            int tag = r.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1 && wire == WIRE_VARINT) {
                long t = r.readVarint();
                type = (t >= 0 && t <= Integer.MAX_VALUE) ? (int) t : -1;
            } else if (field == 2 && wire == WIRE_LENGTH_DELIMITED) {
                int len = r.readLength();
                valueStart = r.pos;
                valueLen = len;
                r.pos += len;
            } else if (field == 3 && wire == WIRE_LENGTH_DELIMITED) {
                int len = r.readLength();
                int astart = r.pos;
                int aend = astart + len;
                if (attributeFilter != null) {
                    String key = parseAttributeKey(data, astart, aend);
                    if (key != null) {
                        if (attributes == null) {
                            attributes = new String[]{key};
                        } else {
                            String[] next = Arrays.copyOf(attributes, attributes.length + 1);
                            next[attributes.length] = key;
                            attributes = next;
                        }
                    }
                }
                r.pos = aend;
            } else {
                r.skip(wire);
            }
        }
        if (type < DOMAIN_PLAIN || type > DOMAIN_FULL || valueLen <= 0) {
            cat.skipped++;
            return;
        }
        if (attributeFilter != null) {
            boolean matched = false;
            if (attributes != null) {
                for (String key : attributes) {
                    if (attributeFilter.equalsIgnoreCase(key)) {
                        matched = true;
                        break;
                    }
                }
            }
            if (!matched) {
                return;
            }
        }
        cat.recordCount++;
        switch (type) {
            case DOMAIN_SUFFIX -> cat.suffixCount++;
            case DOMAIN_FULL -> cat.fullCount++;
            case DOMAIN_REGEX -> cat.regexCount++;
            default -> cat.plainCount++;
        }
        if (consumer != null) {
            String value = new String(data, valueStart, valueLen, StandardCharsets.UTF_8);
            try {
                consumer.accept(type, value, attributes);
            } catch (IOException e) {
                throw new GeoFormatException("Failed to consume domain: " + e.getMessage());
            }
        }
    }

    private static String parseAttributeKey(byte[] data, int start, int end)
            throws GeoFormatException {
        ProtoReader r = new ProtoReader(data, start, end);
        String key = null;
        boolean boolValue = false;
        boolean hasBool = false;
        long intValue = 0;
        boolean hasInt = false;
        while (r.hasMore()) {
            int tag = r.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1 && wire == WIRE_LENGTH_DELIMITED) {
                int len = r.readLength();
                key = new String(data, r.pos, len, StandardCharsets.UTF_8);
                r.pos += len;
            } else if (field == 2 && wire == WIRE_VARINT) {
                boolValue = r.readVarint() != 0;
                hasBool = true;
            } else if (field == 3 && wire == WIRE_VARINT) {
                intValue = r.readVarint();
                hasInt = true;
            } else {
                r.skip(wire);
            }
        }
        if (key == null || key.isEmpty()) {
            return null;
        }
        if (hasBool && boolValue) {
            return key;
        }
        if (hasInt && intValue != 0) {
            return key;
        }
        return null;
    }

    private static final class ProtoReader {
        final byte[] data;
        int pos;
        final int limit;

        ProtoReader(byte[] data, int start, int limit) {
            this.data = data;
            this.pos = start;
            this.limit = limit;
        }

        boolean hasMore() {
            return pos < limit;
        }

        long readVarint() throws GeoFormatException {
            long result = 0;
            int shift = 0;
            while (true) {
                if (pos >= limit) {
                    throw new GeoFormatException("Truncated varint");
                }
                int b = data[pos++] & 0xFF;
                result |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    return result;
                }
                shift += 7;
                if (shift >= 64) {
                    throw new GeoFormatException("Varint too long");
                }
            }
        }

        int readTag() throws GeoFormatException {
            long key = readVarint();
            int field = (int) (key >>> 3);
            int wire = (int) (key & 7);
            if (field <= 0) {
                throw new GeoFormatException("Invalid field number");
            }
            return (field << 3) | wire;
        }

        int readLength() throws GeoFormatException {
            long len = readVarint();
            if (len < 0 || len > limit - pos) {
                throw new GeoFormatException("Invalid length");
            }
            return (int) len;
        }

        void skip(int wire) throws GeoFormatException {
            switch (wire) {
                case WIRE_VARINT -> readVarint();
                case WIRE_64BIT -> {
                    if (limit - pos < 8) {
                        throw new GeoFormatException("Truncated 64-bit field");
                    }
                    pos += 8;
                }
                case WIRE_LENGTH_DELIMITED -> {
                    int len = readLength();
                    pos += len;
                }
                case WIRE_32BIT -> {
                    if (limit - pos < 4) {
                        throw new GeoFormatException("Truncated 32-bit field");
                    }
                    pos += 4;
                }
                default -> throw new GeoFormatException("Unsupported wire type " + wire);
            }
        }
    }

    // ---------------------------------------------------------------- file helpers

    private static byte[] readRange(File file, long offset, int length) throws IOException {
        if (offset < 0 || length < 0) {
            throw new IOException("Invalid geo range");
        }
        if (isGzip(file)) {
            byte[] all = readAllBytes(file);
            if (offset > all.length || offset + length > all.length) {
                throw new IOException("Geo range out of bounds");
            }
            return Arrays.copyOfRange(all, (int) offset, (int) offset + length);
        }
        byte[] out = new byte[length];
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            raf.seek(offset);
            raf.readFully(out);
        }
        return out;
    }

    private static boolean isGzip(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            int b1 = in.read();
            int b2 = in.read();
            return b1 == 0x1F && b2 == 0x8B;
        }
    }

    private static byte[] readAllBytes(File file) throws IOException {
        try (InputStream raw = new BufferedInputStream(new FileInputStream(file), 64 * 1024)) {
            raw.mark(2);
            int b1 = raw.read();
            int b2 = raw.read();
            raw.reset();
            if (b1 == 0x1F && b2 == 0x8B) {
                try (InputStream in = new GZIPInputStream(raw)) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream(
                            (int) Math.min(Math.max(file.length(), 64), 32 * 1024 * 1024));
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        bos.write(buffer, 0, read);
                    }
                    return bos.toByteArray();
                }
            }
            long length = file.length();
            if (length > Integer.MAX_VALUE - 8) {
                throw new IOException("Geo file too large");
            }
            byte[] data = new byte[(int) length];
            int offset = 0;
            while (offset < data.length) {
                int read = raw.read(data, offset, data.length - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
            return offset == data.length ? data : Arrays.copyOf(data, offset);
        }
    }
}
