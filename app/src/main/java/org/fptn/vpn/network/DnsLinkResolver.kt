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

package org.fptn.vpn.network

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Resolves a DNS link or hostname into IPv4 and IPv6 addresses for the
 * custom DNS fields. Only the host part of a URL is used; the URL itself is
 * never fetched.
 */
object DnsLinkResolver {
    data class Result(
        val host: String,
        val ipv4: List<String>,
        val ipv6: List<String>,
    )

    sealed interface Outcome {
        data class Success(val result: Result) : Outcome
        data object EmptyInput : Outcome
        data object InvalidLink : Outcome
        data object ResolveFailed : Outcome
    }

    fun resolve(input: String): Outcome {
        if (input.isBlank()) {
            return Outcome.EmptyInput
        }
        val host = extractHost(input) ?: return Outcome.InvalidLink
        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (e: Exception) {
            return Outcome.ResolveFailed
        }
        val ipv4 = addresses.filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .distinct()
        val ipv6 = addresses.filterIsInstance<Inet6Address>()
            .mapNotNull { it.hostAddress }
            .distinct()
        if (ipv4.isEmpty() && ipv6.isEmpty()) {
            return Outcome.ResolveFailed
        }
        return Outcome.Success(Result(host, ipv4, ipv6))
    }

    internal fun extractHost(raw: String): String? {
        var value = raw.trim()
        if (value.isEmpty()) {
            return null
        }
        val schemeIndex = value.indexOf("://")
        if (schemeIndex >= 0) {
            value = value.substring(schemeIndex + 3)
        }
        value = value.substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        value = value.substringAfterLast('@')
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end <= 1) {
                return null
            }
            value = value.substring(1, end)
        } else {
            val colon = value.lastIndexOf(':')
            if (colon > 0 && value.indexOf(':') == colon
                && value.substring(colon + 1).all { it.isDigit() }) {
                value = value.substring(0, colon)
            }
        }
        value = value.trim().trimEnd('.')
        if (value.isEmpty() || value.any { it.isWhitespace() }) {
            return null
        }
        return value
    }
}
