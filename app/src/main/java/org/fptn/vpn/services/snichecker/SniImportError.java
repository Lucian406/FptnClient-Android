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

/**
 * File-level errors when loading an SNI list from a .txt / .sni file.
 */
public enum SniImportError {
    /** User pressed Back in the file picker — silent, no dialog. */
    CANCELLED,
    /** Selected file is neither .txt nor .sni */
    NOT_SUPPORTED_EXTENSION,
    /** SecurityException or FileNotFoundException when opening the stream. */
    FILE_NOT_READABLE,
    /** File content is empty after trimming. */
    FILE_EMPTY,
    /** No usable sites after skipping empty lines and '#' comments. */
    NO_VALID_SITES,
    /** A line holds more than one site — the format requires one site per line. */
    SITES_NOT_ONE_PER_LINE,
    /** IOException or other error while reading. */
    IO_ERROR,
}
