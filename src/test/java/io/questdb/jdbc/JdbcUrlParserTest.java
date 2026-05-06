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

import io.questdb.jdbc.util.JdbcUrlParser;
import org.junit.Test;

import java.sql.SQLException;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class JdbcUrlParserTest {

    @Test
    public void acceptsUrl_recognisesQuestDbPrefix() {
        assertTrue(JdbcUrlParser.acceptsUrl("jdbc:questdb://localhost:9000"));
        assertTrue(JdbcUrlParser.acceptsUrl("jdbc:questdb:ws://localhost:9000"));
        assertTrue(JdbcUrlParser.acceptsUrl("jdbc:questdb:wss://localhost:9000"));
        assertFalse(JdbcUrlParser.acceptsUrl("jdbc:postgresql://localhost:5432"));
        assertFalse(JdbcUrlParser.acceptsUrl(null));
    }

    @Test
    public void parse_defaultSchemeIsWs() throws SQLException {
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse("jdbc:questdb://localhost:9000", null);
        assertEquals("ws", parsed.getScheme());
        assertEquals("localhost:9000", parsed.getHostList());
    }

    @Test
    public void parse_explicitWss() throws SQLException {
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse("jdbc:questdb:wss://db.example.com:9443", null);
        assertEquals("wss", parsed.getScheme());
        assertEquals("db.example.com:9443", parsed.getHostList());
    }

    @Test
    public void parse_multipleHostsAreCarriedThrough() throws SQLException {
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(
                "jdbc:questdb://h1:9000,h2:9000,h3:9000?target=primary", null);
        assertEquals("h1:9000,h2:9000,h3:9000", parsed.getHostList());
        assertEquals("primary", parsed.getParams().get("target"));
    }

    @Test
    public void parse_pathSetsPathParam() throws SQLException {
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(
                "jdbc:questdb://localhost/read/v2", null);
        assertEquals("/read/v2", parsed.getParams().get("path"));
    }

    @Test
    public void parse_propertiesOverrideQueryParams() throws SQLException {
        Properties props = new Properties();
        props.setProperty("target", "replica");
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(
                "jdbc:questdb://localhost:9000?target=primary", props);
        assertEquals("replica", parsed.getParams().get("target"));
    }

    @Test
    public void parse_decodesUrlEncodedValues() throws SQLException {
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(
                "jdbc:questdb://localhost:9000?auth=Bearer%20abc%20def", null);
        assertEquals("Bearer abc def", parsed.getParams().get("auth"));
    }

    @Test
    public void parse_rejectsUnknownPrefix() {
        try {
            JdbcUrlParser.parse("jdbc:postgresql://localhost", null);
            fail("expected SQLException");
        } catch (SQLException expected) {
            // ok
        }
    }

    @Test
    public void parse_rejectsMalformedScheme() {
        try {
            JdbcUrlParser.parse("jdbc:questdb:http://localhost:9000", null);
            fail("expected SQLException");
        } catch (SQLException expected) {
            // ok
        }
    }

    @Test
    public void parse_rejectsMissingHost() {
        try {
            JdbcUrlParser.parse("jdbc:questdb://", null);
            fail("expected SQLException");
        } catch (SQLException expected) {
            // ok
        }
    }

    @Test
    public void parse_rejectsParamWithoutValue() {
        try {
            JdbcUrlParser.parse("jdbc:questdb://localhost:9000?broken", null);
            fail("expected SQLException");
        } catch (SQLException expected) {
            // ok
        }
    }

    @Test
    public void toQwpConfigString_buildsValidConfig() throws SQLException {
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(
                "jdbc:questdb:wss://h1:9000,h2:9000?target=primary&compression=zstd", null);
        String cfg = parsed.toQwpConfigString();
        assertTrue(cfg.startsWith("wss::addr=h1:9000,h2:9000;"));
        assertTrue(cfg.contains("target=primary;"));
        assertTrue(cfg.contains("compression=zstd;"));
    }

    @Test
    public void toQwpConfigString_escapesSemicolonsInValues() throws SQLException {
        Properties props = new Properties();
        props.setProperty("auth", "weird;value");
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(
                "jdbc:questdb://localhost:9000", props);
        String cfg = parsed.toQwpConfigString();
        assertTrue(cfg.contains("auth=weird;;value;"));
    }

    @Test
    public void parse_doesNotCarryAddrFromQuery() throws SQLException {
        // Sanity guard: an explicit `addr=` query param must not override the
        // host part of the URL when we build the config string. We strip it
        // out in toQwpConfigString.
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(
                "jdbc:questdb://primary:9000?addr=secret:9000", null);
        assertEquals("primary:9000", parsed.getHostList());
        // The 'addr' param is still in the parsed map; toQwpConfigString
        // is the layer that decides not to emit it.
        assertTrue(parsed.toQwpConfigString().startsWith("ws::addr=primary:9000;"));
        assertFalse(parsed.toQwpConfigString().contains("addr=secret"));
    }

    @Test
    public void parse_pathDoesNotOverrideExplicitParam() throws SQLException {
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(
                "jdbc:questdb://localhost/read/v1?path=/read/v2", null);
        assertEquals("/read/v2", parsed.getParams().get("path"));
    }

    @Test
    public void parse_emptyPathSegmentBecomesSlashOnly() throws SQLException {
        JdbcUrlParser.ParsedUrl parsed = JdbcUrlParser.parse(
                "jdbc:questdb://localhost/", null);
        assertEquals("/", parsed.getParams().get("path"));
    }
}
