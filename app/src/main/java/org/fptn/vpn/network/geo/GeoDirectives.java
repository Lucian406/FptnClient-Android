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

import java.util.Locale;

/**
 * Parsing and canonicalization of the geo import directives accepted in the
 * user-editable lists:
 *
 * <ul>
 *   <li>{@code import_geosite:<category>[@attr]} — domain lists</li>
 *   <li>{@code import_geoip:<category>} — IP lists</li>
 * </ul>
 *
 * Directives are kept verbatim in the raw list file and expanded while the
 * lookup index is built, so updating a geo file automatically refreshes every
 * list that references it.
 */
public final class GeoDirectives {
    public enum ListKind {
        DOMAIN,
        IP
    }

    public enum Kind {
        IMPORT_GEOSITE("import_geosite:"),
        IMPORT_GEOIP("import_geoip:");

        public final String prefix;

        Kind(String prefix) {
            this.prefix = prefix;
        }
    }

    public static final class Parsed {
        public final Kind kind;
        public final String value;
        public final String canonical;

        Parsed(Kind kind, String value, String canonical) {
            this.kind = kind;
            this.value = value;
            this.canonical = canonical;
        }
    }

    public static final class CategorySpec {
        public final String category;
        public final String attribute;

        CategorySpec(String category, String attribute) {
            this.category = category;
            this.attribute = attribute;
        }
    }

    private GeoDirectives() {
    }

    /** Parses a directive entry, or returns null when the entry is not a directive. */
    public static Parsed parse(String entry) {
        if (entry == null) {
            return null;
        }
        String s = entry.trim();
        if (s.isEmpty()) {
            return null;
        }
        String lower = s.toLowerCase(Locale.ROOT);
        for (Kind kind : Kind.values()) {
            if (!lower.startsWith(kind.prefix)) {
                continue;
            }
            String value = s.substring(kind.prefix.length()).trim();
            if (value.isEmpty() || containsWhitespace(value) || value.indexOf(',') >= 0) {
                return null;
            }
            if (kind == Kind.IMPORT_GEOSITE || kind == Kind.IMPORT_GEOIP) {
                value = value.toUpperCase(Locale.ROOT);
            }
            return new Parsed(kind, value, kind.prefix + value);
        }
        return null;
    }

    public static boolean isAllowed(ListKind listKind, Kind kind) {
        if (listKind == ListKind.DOMAIN) {
            return kind == Kind.IMPORT_GEOSITE;
        }
        return kind == Kind.IMPORT_GEOIP;
    }

    /** Canonical directive for the given list kind, or null when invalid/not allowed. */
    public static String normalize(String entry, ListKind listKind) {
        Parsed parsed = parse(entry);
        if (parsed == null || !isAllowed(listKind, parsed.kind)) {
            return null;
        }
        return parsed.canonical;
    }

    /** Splits {@code CATEGORY@attr} into category and optional attribute filter. */
    public static CategorySpec splitCategorySpec(String value) {
        if (value == null) {
            return null;
        }
        String s = value.trim();
        if (s.isEmpty()) {
            return null;
        }
        int at = s.lastIndexOf('@');
        if (at > 0 && at < s.length() - 1) {
            return new CategorySpec(s.substring(0, at).toUpperCase(Locale.ROOT),
                    s.substring(at + 1));
        }
        return new CategorySpec(s.toUpperCase(Locale.ROOT), null);
    }

    private static boolean containsWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
