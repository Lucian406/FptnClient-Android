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

/**
 * How domain rules and IP rules are combined for a connection whose domain is
 * known (from DNS or TLS SNI). Mode priority still decides which mode's rules
 * are checked first; this strategy only decides the order inside each mode.
 */
public enum DomainCheckStrategy {
    /** Domain rules only for domain connections; IP rules only for IP literals. */
    DOMAIN_ONLY,
    /** Within each mode: domain rule first, then IP rule. */
    DOMAIN_THEN_IP,
    /** Within each mode: IP rule first, then domain rule. */
    ALWAYS_IP
}
