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

package io.questdb.jdbc;

import io.questdb.client.cutlass.qwp.client.QwpQueryClient;
import io.questdb.jdbc.util.JdbcUrlParser;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * JDBC driver for QuestDB on top of the QWP egress wire protocol.
 * <p>
 * Accepted JDBC URL forms:
 * <ul>
 *   <li>{@code jdbc:questdb://host[:port][,host[:port]...][/path][?k=v&...]} -- defaults to {@code ws}.</li>
 *   <li>{@code jdbc:questdb:ws://...} -- explicit plain WebSocket.</li>
 *   <li>{@code jdbc:questdb:wss://...} -- WebSocket over TLS.</li>
 * </ul>
 * URL query parameters and {@link Properties} entries map onto QwpQueryClient
 * configuration keys ({@code path}, {@code target}, {@code failover},
 * {@code username}, {@code password}, {@code token}, {@code auth},
 * {@code client_id}, {@code compression}, {@code compression_level},
 * {@code buffer_pool_size}, {@code max_batch_rows},
 * {@code tls_verify}, {@code tls_roots}, {@code tls_roots_password}).
 */
public class QuestDBDriver implements Driver {

    public static final int MAJOR_VERSION = 0;
    public static final int MINOR_VERSION = 1;
    public static final String VERSION = MAJOR_VERSION + "." + MINOR_VERSION;
    private static final QuestDBDriver INSTANCE = new QuestDBDriver();

    static {
        try {
            DriverManager.registerDriver(INSTANCE);
        } catch (SQLException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public static QuestDBDriver getInstance() {
        return INSTANCE;
    }

    @Override
    public boolean acceptsURL(String url) {
        return JdbcUrlParser.acceptsUrl(url);
    }

    @Override
    public Connection connect(String url, Properties info) throws SQLException {
        if (!acceptsURL(url)) {
            return null;
        }
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(url, info);
        QwpQueryClient client;
        try {
            client = QwpQueryClient.fromConfig(parsed.toQwpConfigString());
        } catch (RuntimeException e) {
            throw new SQLException("invalid QuestDB JDBC configuration: " + e.getMessage(), e);
        }
        try {
            client.connect();
        } catch (RuntimeException e) {
            client.close();
            throw new SQLException("could not connect to QuestDB: " + e.getMessage(), e);
        }
        return new QuestDBConnection(client, url, parsed);
    }

    @Override
    public int getMajorVersion() {
        return MAJOR_VERSION;
    }

    @Override
    public int getMinorVersion() {
        return MINOR_VERSION;
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        // QuestDB's client uses SLF4J, not java.util.logging. Per JDBC spec,
        // throwing SQLFeatureNotSupportedException is the right answer when the
        // driver does not expose a JUL logger tree.
        throw new SQLFeatureNotSupportedException("QuestDB JDBC driver uses SLF4J, not java.util.logging");
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
        // The QwpQueryClient validates configuration aggressively at connect
        // time, so the most useful thing we can hand back is the canonical list
        // of recognised keys with their defaults. None are strictly required
        // beyond what the URL itself carries (host:port).
        DriverPropertyInfo[] out = new DriverPropertyInfo[]{
                propInfo("path", "/read/v1", info, "WebSocket endpoint path on the QuestDB server."),
                propInfo("target", "any", info, "Endpoint role filter: any | primary | replica."),
                propInfo("failover", "on", info, "Transparent failover on transport faults: on | off."),
                propInfo("username", null, info, "HTTP Basic auth username (paired with password)."),
                propInfo("password", null, info, "HTTP Basic auth password (paired with username)."),
                propInfo("token", null, info, "OIDC bearer token; mutually exclusive with username/password and auth."),
                propInfo("auth", null, info, "Verbatim Authorization header value."),
                propInfo("client_id", null, info, "Sent as the X-QWP-Client-Id header."),
                propInfo("buffer_pool_size", "4", info, "Depth of the I/O buffer pool."),
                propInfo("compression", "raw", info, "Compression preference: raw | zstd | auto."),
                propInfo("compression_level", "3", info, "zstd compression level [1, 22]."),
                propInfo("max_batch_rows", null, info, "Per-batch row cap hint sent to the server."),
                propInfo("tls_verify", "on", info, "TLS validation: on | unsafe_off (wss only)."),
                propInfo("tls_roots", null, info, "Path to a custom trust store (wss only)."),
                propInfo("tls_roots_password", null, info, "Trust store password (wss only)."),
        };
        // The url is currently unused for the static catalogue, but a future
        // version could enrich the list with the parsed host/port for tooling.
        return out;
    }

    @Override
    public boolean jdbcCompliant() {
        // QuestDB's SQL dialect is intentionally not full SQL-92 (no DELETE,
        // limited transaction semantics over QWP, etc.), so we cannot honestly
        // claim compliance. Tools should consult getDatabaseMetaData() instead.
        return false;
    }

    private static DriverPropertyInfo propInfo(String name, String defaultValue, Properties info, String description) {
        DriverPropertyInfo p = new DriverPropertyInfo(name, info != null ? info.getProperty(name, defaultValue) : defaultValue);
        p.required = false;
        p.description = description;
        return p;
    }
}
