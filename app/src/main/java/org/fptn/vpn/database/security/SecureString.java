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

package org.fptn.vpn.database.security;

import java.util.Objects;

/**
 * Wrapper for credentials persisted in Room. Its Room type converter encrypts the value
 * with an Android Keystore key before writing to SQLite and decrypts it on read.
 */
public final class SecureString {
    private final String value;

    private SecureString(String value) {
        this.value = value;
    }

    public static SecureString of(String value) {
        return value == null ? null : new SecureString(value);
    }

    public String getValue() {
        return value;
    }

    @Override
    public String toString() {
        return "SecureString(***)";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SecureString)) return false;
        return Objects.equals(value, ((SecureString) o).value);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(value);
    }
}
