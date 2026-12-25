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

/**
 * Parser and canonical formatter for IPv4 routing rules: a single address
 * ({@code 1.1.1.1}), a CIDR subnet ({@code 192.168.1.0/24}) or an inclusive
 * range ({@code 1.1.1.1-1.1.1.10}). IPv6, hostnames, leading-zero octets and
 * malformed input are rejected (parse returns null).
 */
public final class IpRule {
    private IpRule() {
    }

    /** Inclusive IPv4 address range, addresses as unsigned 32-bit values in a long. */
    public static final class Range {
        public final long start;
        public final long end;

        public Range(long start, long end) {
            this.start = start;
            this.end = end;
        }
    }

    public static Range parse(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty() || s.indexOf(':') >= 0) {
            return null;
        }
        int slash = s.indexOf('/');
        if (slash >= 0) {
            if (s.indexOf('/', slash + 1) >= 0) {
                return null;
            }
            long ip = parseIpv4(s.substring(0, slash).trim());
            if (ip < 0) {
                return null;
            }
            int prefix = parsePrefix(s.substring(slash + 1).trim());
            if (prefix < 0) {
                return null;
            }
            long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
            long start = ip & mask;
            long end = start | (~mask & 0xFFFFFFFFL);
            return new Range(start, end);
        }
        int dash = s.indexOf('-');
        if (dash >= 0) {
            if (s.indexOf('-', dash + 1) >= 0) {
                return null;
            }
            long start = parseIpv4(s.substring(0, dash).trim());
            long end = parseIpv4(s.substring(dash + 1).trim());
            if (start < 0 || end < 0 || start > end) {
                return null;
            }
            return new Range(start, end);
        }
        long ip = parseIpv4(s);
        if (ip < 0) {
            return null;
        }
        return new Range(ip, ip);
    }

    /** Canonical text form of a valid rule, or null when the rule is invalid. */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty() || s.indexOf(':') >= 0) {
            return null;
        }
        int slash = s.indexOf('/');
        if (slash >= 0) {
            if (s.indexOf('/', slash + 1) >= 0) {
                return null;
            }
            long ip = parseIpv4(s.substring(0, slash).trim());
            if (ip < 0) {
                return null;
            }
            int prefix = parsePrefix(s.substring(slash + 1).trim());
            if (prefix < 0) {
                return null;
            }
            long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
            return formatIpv4(ip & mask) + "/" + prefix;
        }
        int dash = s.indexOf('-');
        if (dash >= 0) {
            if (s.indexOf('-', dash + 1) >= 0) {
                return null;
            }
            long start = parseIpv4(s.substring(0, dash).trim());
            long end = parseIpv4(s.substring(dash + 1).trim());
            if (start < 0 || end < 0 || start > end) {
                return null;
            }
            if (start == end) {
                return formatIpv4(start);
            }
            return formatIpv4(start) + "-" + formatIpv4(end);
        }
        long ip = parseIpv4(s);
        return ip < 0 ? null : formatIpv4(ip);
    }

    /** Parses a dotted-quad IPv4 address into an unsigned 32-bit long, or -1 when invalid. */
    public static long parseIpv4(String s) {
        if (s == null) {
            return -1;
        }
        int len = s.length();
        if (len < 7 || len > 15) {
            return -1;
        }
        long result = 0;
        int part = 0;
        int value = 0;
        int digits = 0;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c == '.') {
                if (digits == 0 || part >= 3) {
                    return -1;
                }
                result = (result << 8) | value;
                part++;
                value = 0;
                digits = 0;
            } else if (c >= '0' && c <= '9') {
                if (digits == 0 && c == '0' && i + 1 < len && s.charAt(i + 1) != '.') {
                    return -1;
                }
                if (digits >= 3) {
                    return -1;
                }
                value = value * 10 + (c - '0');
                digits++;
                if (value > 255) {
                    return -1;
                }
            } else {
                return -1;
            }
        }
        if (part != 3 || digits == 0) {
            return -1;
        }
        return (result << 8) | value;
    }

    private static int parsePrefix(String s) {
        if (s == null || s.isEmpty() || s.length() > 2) {
            return -1;
        }
        if (s.length() > 1 && s.charAt(0) == '0') {
            return -1;
        }
        int value = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            value = value * 10 + (c - '0');
        }
        return value <= 32 ? value : -1;
    }

    public static String formatIpv4(long ip) {
        return ((ip >>> 24) & 0xFF) + "."
                + ((ip >>> 16) & 0xFF) + "."
                + ((ip >>> 8) & 0xFF) + "."
                + (ip & 0xFF);
    }
}
