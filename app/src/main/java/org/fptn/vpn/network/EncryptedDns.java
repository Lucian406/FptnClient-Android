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

package org.fptn.vpn.network;

import java.net.InetAddress;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Recognizes encrypted DNS transports (DoT and DoH) that bypass the plain
 * UDP/53 filter. When the user blacklist is active these endpoints are blocked
 * so a browser cannot resolve blacklisted domains through an encrypted channel.
 */
public final class EncryptedDns {
    public static final int DOT_PORT = 853;
    private static final String ECH_FRONT = "cloudflare-ech.com";

    private static final Set<String> RESOLVER_DOMAINS = Set.of(
            "cloudflare-dns.com",
            "mozilla.cloudflare-dns.com",
            "chrome.cloudflare-dns.com",
            "dns.google",
            "dns.google.com",
            "dns.quad9.net",
            "doh.opendns.com",
            "dns.adguard-dns.com",
            "dns.nextdns.io",
            "doh.dns.sb",
            "dns.sb",
            "doh.sb",
            "dns.alidns.com",
            "doh.pub",
            "doh.360.cn",
            "dns.tuna.tsinghua.edu.cn",
            "dns.umbrella.com",
            "dns.mullvad.net",
            "doh.mullvad.net",
            "dns.cleanbrowsing.org",
            "doh.cleanbrowsing.org",
            "dns.controld.com",
            "freedns.controld.com",
            "dns.yandex.com",
            "dns.yandex.ru",
            "dns.kaspersky.com",
            "dns.comss.one",
            "dns.dns4all.eu",
            "doh.dns4all.eu",
            "dns.nic.cz",
            "doh.nic.cz",
            "dns.bortzmeyer.fr",
            "doh.bortzmeyer.fr",
            "dns.tiar.app",
            "doh.tiar.app",
            "dns.42l.fr",
            "doh.42l.fr",
            "dns.digitale-gesellschaft.ch",
            "doh.digitale-gesellschaft.ch",
            "dns.ffmuc.net",
            "doh.ffmuc.net",
            "dns.libredns.gr",
            "doh.libredns.gr",
            "dns.rubyfish.cn",
            "dns.hostux.net",
            "doh.hostux.net",
            "dns.applied-privacy.net",
            "doh.applied-privacy.net",
            "dns.dnswarden.com",
            "doh.dnswarden.com"
    );

    private static final Set<String> RESOLVER_IPS = new HashSet<>();

    static {
        String[] ips = {
                // Cloudflare / Mozilla DoH
                "1.1.1.1", "1.0.0.1",
                "104.16.248.249", "104.16.249.249",
                "162.159.61.4", "172.64.41.4",
                "104.18.10.118", "104.18.11.118",
                "2606:4700:4700::1111", "2606:4700:4700::1001",
                // Google
                "8.8.8.8", "8.8.4.4",
                "2001:4860:4860::8888", "2001:4860:4860::8844",
                // Quad9
                "9.9.9.9", "149.112.112.112",
                "2620:fe::fe", "2620:fe::9",
                // OpenDNS / Cisco
                "208.67.222.222", "208.67.220.220",
                "2620:119:35::35", "2620:119:53::53",
                // AdGuard
                "94.140.14.14", "94.140.15.15", "94.140.14.15", "94.140.15.16",
                "2a10:50c0::ad1:ff", "2a10:50c0::ad2:ff",
                // NextDNS
                "45.90.28.0", "45.90.30.0",
                "2a07:a8c0::", "2a07:a8c1::",
                // CleanBrowsing
                "185.228.168.9", "185.228.169.9", "185.228.168.10", "185.228.169.11",
                // Mullvad
                "194.242.2.2", "194.242.2.3",
                // Control D
                "76.76.2.0", "76.76.10.0",
                // DNS.SB
                "185.222.222.222", "45.11.45.11",
                // Yandex
                "77.88.8.8", "77.88.8.1",
                // AliDNS / DNSPod / 360 / Baidu
                "223.5.5.5", "223.6.6.6",
                "119.29.29.29", "182.254.116.116",
                "101.226.4.6", "218.30.118.6",
                "180.76.76.76",
                // Comodo / Level3 / Verisign
                "8.26.56.26", "8.20.247.20",
                "4.2.2.1", "4.2.2.2",
                "64.6.64.6", "64.6.65.6",
                // DNS0 / Applied Privacy / Digitale Gesellschaft / FFmuc / LibreDNS
                "193.110.81.0", "185.253.5.0",
                "146.255.56.98",
                "185.95.218.42", "185.95.218.43",
                "5.1.66.255", "185.150.99.255",
                "116.202.176.26",
                // Tuna / Kaspersky / Comss
                "101.6.6.6",
                "185.230.126.0",
                "92.223.109.31"
        };
        for (String ip : ips) {
            try {
                RESOLVER_IPS.add(InetAddress.getByName(ip).getHostAddress());
            } catch (Exception ignored) {
            }
        }
    }

    private EncryptedDns() {
    }

    public static boolean isResolverDomain(String domain) {
        if (domain == null) {
            return false;
        }
        String d = domain.trim().toLowerCase(Locale.ROOT);
        if (d.endsWith(".")) {
            d = d.substring(0, d.length() - 1);
        }
        if (d.isEmpty()) {
            return false;
        }
        if (RESOLVER_DOMAINS.contains(d)) {
            return true;
        }
        for (String resolver : RESOLVER_DOMAINS) {
            if (d.endsWith("." + resolver)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isResolverIp(InetAddress address) {
        return address != null && RESOLVER_IPS.contains(address.getHostAddress());
    }

    public static boolean isEchFront(String sni) {
        return sni != null && ECH_FRONT.equals(sni.trim().toLowerCase(Locale.ROOT));
    }
}
