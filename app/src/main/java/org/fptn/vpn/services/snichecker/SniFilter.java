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

package org.fptn.vpn.services.snichecker;

import java.util.Locale;

/**
 * Guards SNI lists and the manual SNI picker against routing geo directives.
 *
 * {@code russia.sni} / {@code global.sni} are plain SNI host lists. If a geo directive such as
 * {@code import_geosite:cn} or {@code import_geoip:ru} accidentally ends up in one of them (or in
 * a user-imported list), it is not a hostname and must never be checked, suggested or saved as
 * an SNI value.
 */
public final class SniFilter {
    private static final String[] GEO_DIRECTIVE_PREFIXES = {
            "import_geosite",
            "import_geoip",
    };

    private SniFilter() {
    }

    public static boolean isGeoDirective(String value) {
        if (value == null) {
            return false;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("\uFEFF")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty()) {
            return false;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        for (String prefix : GEO_DIRECTIVE_PREFIXES) {
            if (lower.equals(prefix)
                    || lower.startsWith(prefix + ":")
                    || lower.startsWith(prefix + " ")
                    || lower.startsWith(prefix + "\t")) {
                return true;
            }
        }
        return false;
    }

    public static boolean isAllowedSniLine(String value) {
        if (value == null) {
            return false;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("\uFEFF")) {
            trimmed = trimmed.substring(1).trim();
        }
        return !trimmed.isEmpty()
                && !trimmed.startsWith("#")
                && !isGeoDirective(trimmed);
    }
}
