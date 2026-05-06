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
import io.questdb.jdbc.util.SqlTypeMapping;
import org.junit.Test;

import java.sql.Timestamp;
import java.sql.Types;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SqlTypeMappingTest {

    @Test
    public void scalarsMapToExpectedJdbcCodes() {
        assertEquals(Types.BOOLEAN, SqlTypeMapping.sqlType(QwpConstants.TYPE_BOOLEAN));
        assertEquals(Types.TINYINT, SqlTypeMapping.sqlType(QwpConstants.TYPE_BYTE));
        assertEquals(Types.SMALLINT, SqlTypeMapping.sqlType(QwpConstants.TYPE_SHORT));
        assertEquals(Types.INTEGER, SqlTypeMapping.sqlType(QwpConstants.TYPE_INT));
        assertEquals(Types.BIGINT, SqlTypeMapping.sqlType(QwpConstants.TYPE_LONG));
        assertEquals(Types.REAL, SqlTypeMapping.sqlType(QwpConstants.TYPE_FLOAT));
        assertEquals(Types.DOUBLE, SqlTypeMapping.sqlType(QwpConstants.TYPE_DOUBLE));
        assertEquals(Types.VARCHAR, SqlTypeMapping.sqlType(QwpConstants.TYPE_VARCHAR));
        assertEquals(Types.VARCHAR, SqlTypeMapping.sqlType(QwpConstants.TYPE_SYMBOL));
        assertEquals(Types.CHAR, SqlTypeMapping.sqlType(QwpConstants.TYPE_CHAR));
        assertEquals(Types.DATE, SqlTypeMapping.sqlType(QwpConstants.TYPE_DATE));
        assertEquals(Types.TIMESTAMP, SqlTypeMapping.sqlType(QwpConstants.TYPE_TIMESTAMP));
        assertEquals(Types.TIMESTAMP, SqlTypeMapping.sqlType(QwpConstants.TYPE_TIMESTAMP_NANOS));
        assertEquals(Types.DECIMAL, SqlTypeMapping.sqlType(QwpConstants.TYPE_DECIMAL64));
        assertEquals(Types.DECIMAL, SqlTypeMapping.sqlType(QwpConstants.TYPE_DECIMAL128));
        assertEquals(Types.DECIMAL, SqlTypeMapping.sqlType(QwpConstants.TYPE_DECIMAL256));
        assertEquals(Types.VARBINARY, SqlTypeMapping.sqlType(QwpConstants.TYPE_BINARY));
        assertEquals(Types.ARRAY, SqlTypeMapping.sqlType(QwpConstants.TYPE_DOUBLE_ARRAY));
        assertEquals(Types.ARRAY, SqlTypeMapping.sqlType(QwpConstants.TYPE_LONG_ARRAY));
        assertEquals(Types.OTHER, SqlTypeMapping.sqlType(QwpConstants.TYPE_UUID));
        assertEquals(Types.OTHER, SqlTypeMapping.sqlType(QwpConstants.TYPE_LONG256));
        assertEquals(Types.OTHER, SqlTypeMapping.sqlType(QwpConstants.TYPE_GEOHASH));
        assertEquals(Types.OTHER, SqlTypeMapping.sqlType(QwpConstants.TYPE_IPv4));
    }

    @Test
    public void timestampMicros_preservesSubMillisecondPrecision() {
        // 1700000000000123 microseconds == 1700000000.000_123 seconds since epoch.
        long micros = 1_700_000_000_000_123L;
        Timestamp ts = SqlTypeMapping.timestampFromMicros(micros);
        // Expect millisecond floor of the input (1700000000000) plus 123 us in the
        // sub-millisecond nanos field.
        assertEquals(1_700_000_000_000L, ts.getTime());
        assertEquals(123_000, ts.getNanos());
    }

    @Test
    public void timestampNanos_preservesSubMillisecondPrecision() {
        long nanos = 1_700_000_000_123_456_789L;
        Timestamp ts = SqlTypeMapping.timestampFromNanos(nanos);
        assertEquals(1_700_000_000_123L, ts.getTime());
        assertEquals(456_789, ts.getNanos() % 1_000_000);
    }

    @Test
    public void numericTypesAreSigned() {
        assertTrue(SqlTypeMapping.isSigned(QwpConstants.TYPE_INT));
        assertTrue(SqlTypeMapping.isSigned(QwpConstants.TYPE_LONG));
        assertTrue(SqlTypeMapping.isSigned(QwpConstants.TYPE_DOUBLE));
        assertFalse(SqlTypeMapping.isSigned(QwpConstants.TYPE_VARCHAR));
        assertFalse(SqlTypeMapping.isSigned(QwpConstants.TYPE_BOOLEAN));
    }

    @Test
    public void textualTypesAreCaseSensitive() {
        assertTrue(SqlTypeMapping.isCaseSensitive(QwpConstants.TYPE_VARCHAR));
        assertTrue(SqlTypeMapping.isCaseSensitive(QwpConstants.TYPE_SYMBOL));
        assertFalse(SqlTypeMapping.isCaseSensitive(QwpConstants.TYPE_INT));
    }
}
