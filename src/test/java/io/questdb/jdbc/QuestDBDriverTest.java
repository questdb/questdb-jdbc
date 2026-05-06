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

import org.junit.Test;

import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.Enumeration;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class QuestDBDriverTest {

    @Test
    public void connect_returnsNullForNonQuestdbUrl() throws SQLException {
        Driver d = QuestDBDriver.getInstance();
        assertNull(d.connect("jdbc:postgresql://localhost", null));
    }

    @Test
    public void driverIsRegisteredWithDriverManager() {
        boolean found = false;
        Enumeration<Driver> drivers = DriverManager.getDrivers();
        while (drivers.hasMoreElements()) {
            Driver d = drivers.nextElement();
            if (d instanceof QuestDBDriver) {
                found = true;
                break;
            }
        }
        assertTrue("QuestDBDriver should be auto-registered", found);
    }

    @Test
    public void driver_acceptsExpectedUrlForms() throws SQLException {
        Driver d = QuestDBDriver.getInstance();
        assertTrue(d.acceptsURL("jdbc:questdb://localhost:9000"));
        assertTrue(d.acceptsURL("jdbc:questdb:ws://localhost:9000"));
        assertTrue(d.acceptsURL("jdbc:questdb:wss://localhost:9000"));
        assertFalse(d.acceptsURL("jdbc:other://localhost"));
        assertFalse(d.acceptsURL(null));
    }

    @Test
    public void driver_isNotJdbcCompliant() {
        // QuestDB's SQL dialect intentionally does not match SQL-92 in full.
        // Expose that honestly.
        assertFalse(QuestDBDriver.getInstance().jdbcCompliant());
    }

    @Test
    public void driver_versionMatchesConstants() {
        Driver d = QuestDBDriver.getInstance();
        assertEquals(QuestDBDriver.MAJOR_VERSION, d.getMajorVersion());
        assertEquals(QuestDBDriver.MINOR_VERSION, d.getMinorVersion());
    }

    @Test
    public void getPropertyInfo_returnsKnownKeys() throws SQLException {
        Driver d = QuestDBDriver.getInstance();
        DriverPropertyInfo[] info = d.getPropertyInfo("jdbc:questdb://localhost:9000", new Properties());
        boolean foundPath = false;
        for (DriverPropertyInfo p : info) {
            if ("path".equals(p.name)) {
                foundPath = true;
                assertEquals("/read/v1", p.value);
            }
        }
        assertTrue(foundPath);
    }
}
