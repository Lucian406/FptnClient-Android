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

package org.fptn.vpn.utils.token;

import com.elvishew.xlog.XLog;

import com.google.common.io.BaseEncoding;

import com.google.gson.Gson;

import org.fptn.vpn.database.entity.ServerEntity;
import org.fptn.vpn.database.security.SecureString;
import org.fptn.vpn.utils.BrotliUtils;
import org.fptn.vpn.utils.CountryFlags;
import org.fptn.vpn.vpnclient.exception.ErrorCode;
import org.fptn.vpn.vpnclient.exception.PVNClientException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class TokenUtils {
    private static final String TAG = TokenUtils.class.getSimpleName();

    private static final Gson GSON = new Gson();

    private TokenUtils() {
    }

    /**
     * Token parsing result: metadata + list of servers.
     */
    public static class ParsedToken {
        public final String serviceName;
        public final String username;
        public final String password;
        public final List<ServerEntity> servers;

        public ParsedToken(String serviceName, String username, String password, List<ServerEntity> servers) {
            this.serviceName = serviceName;
            this.username = username;
            this.password = password;
            this.servers = servers;
        }
    }

    /**
     * Parses the token and returns its metadata + list of servers.
     *
     * @return ParsedToken containing serviceName, username, password, and servers.
     *         If the token does not contain serviceName, it will be null (the calling code can use username).
     */
    public static ParsedToken parseToken(String token) throws PVNClientException {
        List<ServerEntity> serverDtoList = new ArrayList<>();

        // removes all whitespaces and non-visible characters (e.g., tab, \n) and prefixes fptn://  fptn: fptnb:
        final String clearedToken = token.replaceAll("\\s+", "")
                .replace("fptn://", "")
                .replace("fptn:", "")
                .replace("fptnb:", "");
        try {
            String decodedToken;
            if (token.contains("fptnb:")) {
                decodedToken = BrotliUtils.decodeBrotliString(clearedToken);
            } else {
                decodedToken = new String(BaseEncoding.base64().decode(clearedToken));
            }

            Token fptnToken = GSON.fromJson(decodedToken, Token.class);
            TokenValidationUtils.validate(fptnToken);

            String username = fptnToken.getUsername();
            String password = fptnToken.getPassword();
            String serviceName = fptnToken.getServiceName();  // may be null

            // add normal servers
            List<ServerFromToken> servers = fptnToken.getServers();
            if (servers != null && !servers.isEmpty()) {
                for (int i = 0; i < servers.size(); i++) {
                    ServerEntity serverEntity = createServerEntity(servers.get(i), username, password, false, i);
                    serverDtoList.add(serverEntity);
                    XLog.tag(TAG).d("Server parsed from token [index=%d]", i);
                }
            }
            // add censured servers
            List<ServerFromToken> censoredServers = fptnToken.getCensoredServers();
            if (censoredServers != null && !censoredServers.isEmpty()) {
                for (int i = 0; i < censoredServers.size(); i++) {
                    ServerEntity serverEntity = createServerEntity(censoredServers.get(i), username, password, true, i);
                    serverDtoList.add(serverEntity);
                    XLog.tag(TAG).d("Censored server parsed from token [index=%d]", i);
                }
            }

            return new ParsedToken(serviceName, username, password, serverDtoList);
        } catch (Exception e) {
            // Never log the exception message here: decoder/parser errors may echo token bytes.
            XLog.tag(TAG).e("Failed to decode/parse FPTN token [type=%s]", e.getClass().getSimpleName());
            throw new PVNClientException(ErrorCode.ACCESS_TOKEN_FORMAT_ERROR);
        }
    }

    private static ServerEntity createServerEntity(ServerFromToken server, String username, String password, boolean censured, int sortIndex) {
        String countryCode = Optional.ofNullable(server.getCountryCode())
                .orElse(CountryFlags.getCountryCodeFromHostName(server.getName()));

        return ServerEntity.builder()
                .id(0)
                .name(server.getName())
                .host(server.getHost())
                .port(server.getPort())
                .countryCode(countryCode)
                .username(username)
                .password(SecureString.of(password))
                .md5ServerFingerprint(server.getMd5Fingerprint())
                .selected(false)
                .censured(censured)
                .sortIndex(sortIndex)
                .build();
    }
}