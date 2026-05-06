/*+*****************************************************************************
 *     ___                  _   ____  ____
 *    / _ \ _   _  ___  ___| |_|  _ \| __ )
 *   | | | | | | |/ _ \/ __| __| | | |  _ \
 *   | |_| | |_| |  __/\__ \ |_| |_| | |_) |
 *    \__\_\\__,_|\___||___/\__|____/|____/
 *
 *  Copyright (c) 2014-2019 Appsicle
 *  Copyright (c) 2019-2026 QuestDB
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 *
 ******************************************************************************/

package io.questdb.jdbc.util;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Parses QuestDB JDBC URLs into a {@link QwpQueryClient}-compatible configuration string.
 * <p>
 * Accepted forms:
 * <ul>
 *   <li>{@code jdbc:questdb://host[:port][,host[:port]...][/path][?k=v&k=v...]}
 *       -- defaults to plain WebSocket ({@code ws}).</li>
 *   <li>{@code jdbc:questdb:ws://...} -- explicit plain WebSocket.</li>
 *   <li>{@code jdbc:questdb:wss://...} -- WebSocket over TLS.</li>
 * </ul>
 * The query string and the {@link Properties} bag map onto QwpQueryClient's
 * {@code key=value} configuration keys (e.g. {@code path}, {@code target},
 * {@code failover}, {@code username}, {@code password}, {@code token},
 * {@code auth}, {@code client_id}, {@code compression},
 * {@code compression_level}, {@code buffer_pool_size}, {@code max_batch_rows},
 * {@code tls_verify}, {@code tls_roots}, {@code tls_roots_password}). The
 * {@link Properties} bag wins over query parameters when both are set, so
 * runtime overrides supplied through {@code DriverManager.getConnection(url, props)}
 * take effect even when the URL also carries the key.
 */
public final class JdbcUrlParser {

    public static final String URL_PREFIX = "jdbc:questdb:";

    private JdbcUrlParser() {
    }

    public static boolean acceptsUrl(String url) {
        return url != null && url.startsWith(URL_PREFIX);
    }

    public static ParsedUrl parse(String url, Properties info) throws SQLException {
        if (!acceptsUrl(url)) {
            throw new SQLException("not a QuestDB JDBC URL: " + url);
        }
        String rest = url.substring(URL_PREFIX.length());

        String scheme;
        if (rest.startsWith("ws://")) {
            scheme = "ws";
            rest = rest.substring("ws://".length());
        } else if (rest.startsWith("wss://")) {
            scheme = "wss";
            rest = rest.substring("wss://".length());
        } else if (rest.startsWith("//")) {
            scheme = "ws";
            rest = rest.substring(2);
        } else {
            throw new SQLException("malformed QuestDB JDBC URL: " + url
                    + " (expected jdbc:questdb://, jdbc:questdb:ws://, or jdbc:questdb:wss://)");
        }

        String hostPart;
        String pathPart = null;
        String queryPart = null;

        int qIdx = rest.indexOf('?');
        if (qIdx >= 0) {
            queryPart = rest.substring(qIdx + 1);
            rest = rest.substring(0, qIdx);
        }
        int slashIdx = rest.indexOf('/');
        if (slashIdx >= 0) {
            pathPart = rest.substring(slashIdx); // keep leading slash
            hostPart = rest.substring(0, slashIdx);
        } else {
            hostPart = rest;
        }
        if (hostPart.isEmpty()) {
            throw new SQLException("malformed QuestDB JDBC URL: missing host in " + url);
        }

        Map<String, String> params = new LinkedHashMap<>();
        if (queryPart != null && !queryPart.isEmpty()) {
            parseQueryString(queryPart, params, url);
        }
        if (pathPart != null && !pathPart.isEmpty()) {
            params.putIfAbsent("path", pathPart);
        }
        if (info != null) {
            for (String name : info.stringPropertyNames()) {
                String v = info.getProperty(name);
                if (v != null) {
                    params.put(name, v);
                }
            }
        }

        return new ParsedUrl(scheme, hostPart, params);
    }

    private static void parseQueryString(String query, Map<String, String> out, String url) throws SQLException {
        int from = 0;
        int len = query.length();
        for (int i = 0; i <= len; i++) {
            if (i == len || query.charAt(i) == '&') {
                if (i == from) {
                    from = i + 1;
                    continue;
                }
                String pair = query.substring(from, i);
                int eq = pair.indexOf('=');
                if (eq < 0) {
                    throw new SQLException("malformed QuestDB JDBC URL: query parameter without value: "
                            + pair + " in " + url);
                }
                String key = decode(pair.substring(0, eq));
                String value = decode(pair.substring(eq + 1));
                if (key.isEmpty()) {
                    throw new SQLException("malformed QuestDB JDBC URL: empty parameter name in " + url);
                }
                out.put(key, value);
                from = i + 1;
            }
        }
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    public static final class ParsedUrl {

        private final String hostList;
        private final Map<String, String> params;
        private final String scheme;

        ParsedUrl(String scheme, String hostList, Map<String, String> params) {
            this.scheme = scheme;
            this.hostList = hostList;
            this.params = params;
        }

        public String getHostList() {
            return hostList;
        }

        public Map<String, String> getParams() {
            return params;
        }

        public String getScheme() {
            return scheme;
        }

        public String toQwpConfigString() {
            StringBuilder sb = new StringBuilder(64);
            sb.append(scheme).append("::addr=").append(hostList).append(';');
            for (Map.Entry<String, String> e : params.entrySet()) {
                String key = e.getKey();
                if ("addr".equals(key)) {
                    continue;
                }
                sb.append(key).append('=').append(escape(e.getValue())).append(';');
            }
            return sb.toString();
        }

        // The QuestDB ConfStringParser uses ';' as the entry separator and treats
        // ';;' as an escaped literal ';'. Mirror that minimal escape so values that
        // contain ';' (auth headers, custom paths, passwords) round-trip.
        private static String escape(String value) {
            if (value.indexOf(';') < 0) {
                return value;
            }
            StringBuilder out = new StringBuilder(value.length() + 4);
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == ';') {
                    out.append(';').append(';');
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }
    }
}
