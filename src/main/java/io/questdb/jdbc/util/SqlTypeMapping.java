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

import io.questdb.client.cutlass.qwp.protocol.QwpConstants;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.UUID;

/**
 * Translates between QWP wire-type codes and {@link java.sql.Types} JDBC type codes,
 * and answers a few small questions JDBC ResultSetMetaData consumers ask
 * (display sizes, signed-ness, type names) without having to scatter the
 * mapping across the rest of the code base.
 */
public final class SqlTypeMapping {

    private SqlTypeMapping() {
    }

    public static int displaySize(byte wireType) {
        switch (wireType) {
            case QwpConstants.TYPE_BOOLEAN:
                return 5;            // "false"
            case QwpConstants.TYPE_BYTE:
                return 4;
            case QwpConstants.TYPE_SHORT:
                return 6;
            case QwpConstants.TYPE_CHAR:
                return 1;
            case QwpConstants.TYPE_INT:
            case QwpConstants.TYPE_IPv4:
                return 11;
            case QwpConstants.TYPE_LONG:
                return 20;
            case QwpConstants.TYPE_FLOAT:
                return 15;
            case QwpConstants.TYPE_DOUBLE:
                return 25;
            case QwpConstants.TYPE_DATE:
                return 10;           // YYYY-MM-DD
            case QwpConstants.TYPE_TIMESTAMP:
                return 26;           // YYYY-MM-DD HH:MM:SS.uuuuuu
            case QwpConstants.TYPE_TIMESTAMP_NANOS:
                return 29;           // YYYY-MM-DD HH:MM:SS.nnnnnnnnn
            case QwpConstants.TYPE_UUID:
                return 36;
            case QwpConstants.TYPE_LONG256:
                return 64;
            case QwpConstants.TYPE_DECIMAL64:
                return 21;
            case QwpConstants.TYPE_DECIMAL128:
                return 41;
            case QwpConstants.TYPE_DECIMAL256:
                return 80;
            case QwpConstants.TYPE_GEOHASH:
                return 12;
            case QwpConstants.TYPE_BINARY:
                return Integer.MAX_VALUE;
            default:
                return Integer.MAX_VALUE;
        }
    }

    public static Class<?> javaClass(byte wireType) {
        switch (wireType) {
            case QwpConstants.TYPE_BOOLEAN:
                return Boolean.class;
            case QwpConstants.TYPE_BYTE:
                return Byte.class;
            case QwpConstants.TYPE_SHORT:
                return Short.class;
            case QwpConstants.TYPE_INT:
                return Integer.class;
            case QwpConstants.TYPE_LONG:
                return Long.class;
            case QwpConstants.TYPE_FLOAT:
                return Float.class;
            case QwpConstants.TYPE_DOUBLE:
                return Double.class;
            case QwpConstants.TYPE_CHAR:
                return Character.class;
            case QwpConstants.TYPE_DATE:
                return Date.class;
            case QwpConstants.TYPE_TIMESTAMP:
            case QwpConstants.TYPE_TIMESTAMP_NANOS:
                return Timestamp.class;
            case QwpConstants.TYPE_DECIMAL64:
            case QwpConstants.TYPE_DECIMAL128:
            case QwpConstants.TYPE_DECIMAL256:
                return BigDecimal.class;
            case QwpConstants.TYPE_UUID:
                return UUID.class;
            case QwpConstants.TYPE_VARCHAR:
            case QwpConstants.TYPE_SYMBOL:
            case QwpConstants.TYPE_LONG256:
            case QwpConstants.TYPE_GEOHASH:
            case QwpConstants.TYPE_IPv4:
                return String.class;
            case QwpConstants.TYPE_BINARY:
                return byte[].class;
            case QwpConstants.TYPE_DOUBLE_ARRAY:
                return Double[].class;
            case QwpConstants.TYPE_LONG_ARRAY:
                return Long[].class;
            default:
                return Object.class;
        }
    }

    public static int precision(byte wireType, int scaleOrPrecisionBits) {
        switch (wireType) {
            case QwpConstants.TYPE_DECIMAL64:
                return 18;
            case QwpConstants.TYPE_DECIMAL128:
                return 38;
            case QwpConstants.TYPE_DECIMAL256:
                return 76;
            case QwpConstants.TYPE_GEOHASH:
                return scaleOrPrecisionBits;
            case QwpConstants.TYPE_FLOAT:
                return 7;
            case QwpConstants.TYPE_DOUBLE:
                return 15;
            case QwpConstants.TYPE_INT:
            case QwpConstants.TYPE_IPv4:
                return 10;
            case QwpConstants.TYPE_LONG:
                return 19;
            case QwpConstants.TYPE_SHORT:
                return 5;
            case QwpConstants.TYPE_BYTE:
                return 3;
            case QwpConstants.TYPE_BOOLEAN:
                return 1;
            case QwpConstants.TYPE_CHAR:
                return 1;
            default:
                return 0;
        }
    }

    public static int scale(byte wireType, int scaleField) {
        switch (wireType) {
            case QwpConstants.TYPE_DECIMAL64:
            case QwpConstants.TYPE_DECIMAL128:
            case QwpConstants.TYPE_DECIMAL256:
                return scaleField;
            case QwpConstants.TYPE_TIMESTAMP:
                return 6;
            case QwpConstants.TYPE_TIMESTAMP_NANOS:
                return 9;
            case QwpConstants.TYPE_DATE:
                return 3;
            default:
                return 0;
        }
    }

    public static boolean isCaseSensitive(byte wireType) {
        switch (wireType) {
            case QwpConstants.TYPE_VARCHAR:
            case QwpConstants.TYPE_SYMBOL:
            case QwpConstants.TYPE_CHAR:
            case QwpConstants.TYPE_LONG256:
            case QwpConstants.TYPE_UUID:
            case QwpConstants.TYPE_GEOHASH:
            case QwpConstants.TYPE_IPv4:
                return true;
            default:
                return false;
        }
    }

    public static boolean isSigned(byte wireType) {
        switch (wireType) {
            case QwpConstants.TYPE_BYTE:
            case QwpConstants.TYPE_SHORT:
            case QwpConstants.TYPE_INT:
            case QwpConstants.TYPE_LONG:
            case QwpConstants.TYPE_FLOAT:
            case QwpConstants.TYPE_DOUBLE:
            case QwpConstants.TYPE_DECIMAL64:
            case QwpConstants.TYPE_DECIMAL128:
            case QwpConstants.TYPE_DECIMAL256:
                return true;
            default:
                return false;
        }
    }

    public static int sqlType(byte wireType) {
        switch (wireType) {
            case QwpConstants.TYPE_BOOLEAN:
                return Types.BOOLEAN;
            case QwpConstants.TYPE_BYTE:
                return Types.TINYINT;
            case QwpConstants.TYPE_SHORT:
                return Types.SMALLINT;
            case QwpConstants.TYPE_INT:
                return Types.INTEGER;
            case QwpConstants.TYPE_LONG:
                return Types.BIGINT;
            case QwpConstants.TYPE_FLOAT:
                return Types.REAL;
            case QwpConstants.TYPE_DOUBLE:
                return Types.DOUBLE;
            case QwpConstants.TYPE_CHAR:
                return Types.CHAR;
            case QwpConstants.TYPE_VARCHAR:
            case QwpConstants.TYPE_SYMBOL:
                return Types.VARCHAR;
            case QwpConstants.TYPE_DATE:
                return Types.DATE;
            case QwpConstants.TYPE_TIMESTAMP:
            case QwpConstants.TYPE_TIMESTAMP_NANOS:
                return Types.TIMESTAMP;
            case QwpConstants.TYPE_DECIMAL64:
            case QwpConstants.TYPE_DECIMAL128:
            case QwpConstants.TYPE_DECIMAL256:
                return Types.DECIMAL;
            case QwpConstants.TYPE_BINARY:
                return Types.VARBINARY;
            case QwpConstants.TYPE_DOUBLE_ARRAY:
            case QwpConstants.TYPE_LONG_ARRAY:
                return Types.ARRAY;
            case QwpConstants.TYPE_UUID:
            case QwpConstants.TYPE_LONG256:
            case QwpConstants.TYPE_GEOHASH:
            case QwpConstants.TYPE_IPv4:
            default:
                return Types.OTHER;
        }
    }

    public static String typeName(byte wireType) {
        return QwpConstants.getTypeName(wireType);
    }

    /**
     * Convert a raw long carrying microseconds-since-epoch (TIMESTAMP) into a
     * {@link Timestamp} preserving microsecond precision. Returns {@code null}
     * when the row is null at the call site.
     */
    public static Timestamp timestampFromMicros(long micros) {
        long millis = Math.floorDiv(micros, 1_000L);
        int microsRemainder = (int) Math.floorMod(micros, 1_000L);
        Timestamp ts = new Timestamp(millis);
        // Combine ms-aligned fractional with extra microseconds. floorMod handles
        // negative epoch values correctly (pre-1970 timestamps).
        ts.setNanos((int) (Math.floorMod(millis, 1_000L) * 1_000_000L) + microsRemainder * 1_000);
        return ts;
    }

    public static Timestamp timestampFromNanos(long nanos) {
        long millis = Math.floorDiv(nanos, 1_000_000L);
        int nanosRemainder = (int) Math.floorMod(nanos, 1_000_000L);
        Timestamp ts = new Timestamp(millis);
        ts.setNanos((int) (Math.floorMod(millis, 1_000L) * 1_000_000L) + nanosRemainder);
        return ts;
    }

    public static Date dateFromMillis(long millis) {
        return new Date(millis);
    }

    public static Time timeFromMillis(long millis) {
        return new Time(millis);
    }
}
