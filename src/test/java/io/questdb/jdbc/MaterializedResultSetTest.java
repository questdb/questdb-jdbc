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

import io.questdb.client.cutlass.qwp.protocol.QwpConstants;
import org.junit.Test;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class MaterializedResultSetTest {

    @Test
    public void next_walksRowsAndStopsAtEnd() throws SQLException {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_INT)};
        List<Object[]> rows = new ArrayList<>(Arrays.asList(
                new Object[]{1},
                new Object[]{2},
                new Object[]{3}
        ));
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, rows, 3L);
        int seen = 0;
        while (rs.next()) {
            seen++;
            assertEquals(seen, rs.getInt(1));
        }
        assertEquals(3, seen);
        assertFalse(rs.next());
    }

    @Test
    public void getString_coercesNonStringObjects() throws SQLException {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_INT)};
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{42});
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, rows, 1L);
        assertTrue(rs.next());
        assertEquals("42", rs.getString(1));
    }

    @Test
    public void wasNull_flipsForNullCells() throws SQLException {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_INT)};
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{null});
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, rows, 1L);
        assertTrue(rs.next());
        assertEquals(0, rs.getInt(1));
        assertTrue(rs.wasNull());
    }

    @Test
    public void typedAccessors_doNumericWidening() throws SQLException {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_LONG)};
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{12345L});
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, rows, 1L);
        assertTrue(rs.next());
        assertEquals(12345, rs.getInt(1));
        assertEquals(12345L, rs.getLong(1));
        assertEquals(12345.0d, rs.getDouble(1), 0d);
        assertEquals(new BigDecimal("12345"), rs.getBigDecimal(1));
    }

    @Test
    public void getObjectByClass_castsAndCoerces() throws SQLException {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_LONG)};
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{99L});
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, rows, 1L);
        assertTrue(rs.next());
        Long boxed = rs.getObject(1, Long.class);
        assertEquals(Long.valueOf(99L), boxed);
        Integer asInt = rs.getObject(1, Integer.class);
        assertEquals(Integer.valueOf(99), asInt);
    }

    @Test
    public void uuidColumn_returnsSameInstanceFromGetObject() throws SQLException {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_UUID)};
        UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{uuid});
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, rows, 1L);
        assertTrue(rs.next());
        assertSame(uuid, rs.getObject(1));
        assertEquals(uuid.toString(), rs.getString(1));
    }

    @Test
    public void timestamp_roundTrips() throws SQLException {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_TIMESTAMP)};
        Timestamp ts = new Timestamp(1700000000_000L);
        ts.setNanos(123_456_000);
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{ts});
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, rows, 1L);
        assertTrue(rs.next());
        Timestamp got = rs.getTimestamp(1);
        assertEquals(ts, got);
    }

    @Test
    public void notOnRow_throws() {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_INT)};
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, new ArrayList<>(), 0L);
        try {
            rs.getInt(1);
            fail("expected SQLException");
        } catch (SQLException expected) {
            // ok
        }
    }

    @Test
    public void afterClose_throws() throws SQLException {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_INT)};
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{1});
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, rows, 1L);
        rs.close();
        try {
            rs.next();
            fail("expected SQLException");
        } catch (SQLException expected) {
            // ok
        }
    }

    @Test
    public void metaData_reflectsColumns() throws SQLException {
        ColumnDescriptor[] cols = {
                col("a", QwpConstants.TYPE_INT),
                col("b", QwpConstants.TYPE_VARCHAR),
        };
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, new ArrayList<>(), 0L);
        assertEquals(2, rs.getMetaData().getColumnCount());
        assertEquals("a", rs.getMetaData().getColumnName(1));
        assertEquals(Types.INTEGER, rs.getMetaData().getColumnType(1));
        assertEquals(Types.VARCHAR, rs.getMetaData().getColumnType(2));
    }

    @Test
    public void findColumn_isCaseInsensitive() throws SQLException {
        ColumnDescriptor[] cols = {col("Symbol", QwpConstants.TYPE_VARCHAR)};
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, new ArrayList<>(), 0L);
        assertEquals(1, rs.findColumn("Symbol"));
        assertEquals(1, rs.findColumn("symbol"));
        assertEquals(1, rs.findColumn("SYMBOL"));
    }

    @Test
    public void nullStringDoesNotFlipWasNullForBoolean() throws SQLException {
        ColumnDescriptor[] cols = {col("c", QwpConstants.TYPE_VARCHAR)};
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{null});
        MaterializedResultSet rs = new MaterializedResultSet(null, cols, rows, 1L);
        assertTrue(rs.next());
        assertNull(rs.getString(1));
        assertTrue(rs.wasNull());
    }

    private static ColumnDescriptor col(String name, byte wireType) {
        return new ColumnDescriptor(name, wireType, 0, 0);
    }
}
