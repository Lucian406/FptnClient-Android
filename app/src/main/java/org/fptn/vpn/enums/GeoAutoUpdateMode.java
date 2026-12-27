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

package org.fptn.vpn.enums;

/** Automatic refresh policy for the downloaded geoip.dat/geosite.dat files. */
public enum GeoAutoUpdateMode {
    NEVER(0L),
    EVERY_1_HOUR(60L * 60L * 1000L),
    EVERY_6_HOURS(6L * 60L * 60L * 1000L),
    EVERY_12_HOURS(12L * 60L * 60L * 1000L),
    EVERY_24_HOURS(24L * 60L * 60L * 1000L);

    public final long intervalMillis;

    GeoAutoUpdateMode(long intervalMillis) {
        this.intervalMillis = intervalMillis;
    }
}
