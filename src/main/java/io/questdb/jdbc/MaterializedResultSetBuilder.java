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

import io.questdb.client.cutlass.qwp.client.QwpColumnBatch;
import io.questdb.client.cutlass.qwp.protocol.QwpConstants;
import io.questdb.client.std.str.DirectUtf8Sequence;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Converts a stream of {@link QwpColumnBatch} batches into a heap-resident
 * row buffer that {@link MaterializedResultSet} can walk.
 * <p>
 * Each cell is materialised into a Java object whose runtime class matches
 * {@link io.questdb.jdbc.util.SqlTypeMapping#javaClass(byte)}. NULLs stay as
 * Java {@code null} -- ResultSet's typed accessors translate that to the
 * type-specific zero / empty value while flipping {@code wasNull}.
 * <p>
 * Materialisation has obvious memory implications: every row stays resident
 * for the lifetime of the {@code ResultSet}. The streaming alternative is
 * tracked in the project TODO.
 */
final class MaterializedResultSetBuilder {

    private static final char[] BASE32 = {
            '0', '1', '2', '3', '4', '5', '6', '7',
            '8', '9', 'b', 'c', 'd', 'e', 'f', 'g',
            'h', 'j', 'k', 'm', 'n', 'p', 'q', 'r',
            's', 't', 'u', 'v', 'w', 'x', 'y', 'z'
    };
    private final List<Object[]> rows = new ArrayList<>(64);
    private ColumnDescriptor[] columns;
    private boolean execDone;
    private long execRowsAffected;
    private short execOpType;
    private byte errorStatus;
    private String errorMessage;
    private boolean errored;
    private boolean ended;
    private long totalRows;

    void appendBatch(QwpColumnBatch batch) {
        if (columns == null) {
            captureSchema(batch);
        }
        int rowCount = batch.getRowCount();
        int colCount = columns.length;
        for (int r = 0; r < rowCount; r++) {
            Object[] row = new Object[colCount];
            for (int c = 0; c < colCount; c++) {
                row[c] = batch.isNull(c, r) ? null : decodeCell(batch, c, r, columns[c]);
            }
            rows.add(row);
        }
    }

    void checkForError() throws SQLException {
        if (errored) {
            throw new SQLException("query failed: " + errorMessage
                    + " (status=0x" + Integer.toHexString(errorStatus & 0xFF) + ')',
                    "QDB", errorStatus & 0xFF);
        }
    }

    short getExecOpType() {
        return execOpType;
    }

    long getExecRowsAffected() {
        return execRowsAffected;
    }

    boolean isExecDone() {
        return execDone;
    }

    void markEnd(long totalRows) {
        this.ended = true;
        this.totalRows = totalRows;
    }

    void markError(byte status, String message) {
        this.errored = true;
        this.errorStatus = status;
        this.errorMessage = message != null ? message : "";
    }

    void markExecDone(short opType, long rowsAffected) {
        this.execDone = true;
        this.execOpType = opType;
        this.execRowsAffected = rowsAffected;
    }

    MaterializedResultSet toResultSet(QuestDBStatement statement) {
        if (columns == null) {
            // No batch was emitted: e.g. EXEC_DONE for a non-SELECT, or an
            // empty SELECT that the server signalled with onEnd-only. Synthesise
            // an empty schema; ResultSetMetaData reports zero columns.
            columns = new ColumnDescriptor[0];
        }
        long reportedRows;
        if (execDone) {
            reportedRows = execRowsAffected;
        } else if (ended) {
            reportedRows = totalRows;
        } else {
            reportedRows = rows.size();
        }
        return new MaterializedResultSet(statement, columns, rows, reportedRows);
    }

    private static String formatGeohash(long bits, int precisionBits) {
        if (precisionBits % 5 == 0) {
            int chars = precisionBits / 5;
            char[] buf = new char[chars];
            for (int i = chars - 1; i >= 0; i--) {
                buf[i] = BASE32[(int) ((bits >>> ((chars - 1 - i) * 5)) & 0x1F)];
            }
            return new String(buf);
        }
        StringBuilder sb = new StringBuilder(precisionBits);
        for (int i = precisionBits - 1; i >= 0; i--) {
            sb.append(((bits >>> i) & 1L) == 1L ? '1' : '0');
        }
        return sb.toString();
    }

    private static String formatIPv4(int packed) {
        return ((packed >>> 24) & 0xFF) + "." + ((packed >>> 16) & 0xFF) + "."
                + ((packed >>> 8) & 0xFF) + "." + (packed & 0xFF);
    }

    /**
     * Format the four 64-bit words of a LONG256 into a 64-char hex string.
     * Word 0 is least significant on the wire; the rendered string is the
     * conventional big-endian hex.
     */
    private static String formatLong256(long w0, long w1, long w2, long w3) {
        StringBuilder sb = new StringBuilder(2 + 64);
        sb.append("0x");
        appendHex(sb, w3);
        appendHex(sb, w2);
        appendHex(sb, w1);
        appendHex(sb, w0);
        return sb.toString();
    }

    private static void appendHex(StringBuilder sb, long value) {
        for (int i = 60; i >= 0; i -= 4) {
            int nibble = (int) ((value >>> i) & 0xF);
            sb.append(nibble < 10 ? (char) ('0' + nibble) : (char) ('a' + nibble - 10));
        }
    }

    private static String utf8(DirectUtf8Sequence seq) {
        if (seq == null) {
            return null;
        }
        int n = seq.size();
        byte[] bytes = new byte[n];
        for (int i = 0; i < n; i++) {
            bytes[i] = seq.byteAt(i);
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private void captureSchema(QwpColumnBatch batch) {
        int n = batch.getColumnCount();
        columns = new ColumnDescriptor[n];
        for (int c = 0; c < n; c++) {
            byte wt = batch.getColumnWireType(c);
            int scale = (wt == QwpConstants.TYPE_DECIMAL64
                    || wt == QwpConstants.TYPE_DECIMAL128
                    || wt == QwpConstants.TYPE_DECIMAL256)
                    ? batch.getDecimalScale(c) : 0;
            int precisionBits = (wt == QwpConstants.TYPE_GEOHASH)
                    ? batch.getGeohashPrecisionBits(c) : 0;
            columns[c] = new ColumnDescriptor(batch.getColumnName(c), wt, scale, precisionBits);
        }
    }

    private Object decodeCell(QwpColumnBatch batch, int c, int r, ColumnDescriptor desc) {
        byte wt = desc.getWireType();
        switch (wt) {
            case QwpConstants.TYPE_BOOLEAN:
                return batch.getBoolValue(c, r);
            case QwpConstants.TYPE_BYTE:
                return batch.getByteValue(c, r);
            case QwpConstants.TYPE_SHORT:
                return batch.getShortValue(c, r);
            case QwpConstants.TYPE_CHAR:
                return batch.getCharValue(c, r);
            case QwpConstants.TYPE_INT:
                return batch.getIntValue(c, r);
            case QwpConstants.TYPE_IPv4:
                return formatIPv4(batch.getIntValue(c, r));
            case QwpConstants.TYPE_LONG:
                return batch.getLongValue(c, r);
            case QwpConstants.TYPE_FLOAT:
                return batch.getFloatValue(c, r);
            case QwpConstants.TYPE_DOUBLE:
                return batch.getDoubleValue(c, r);
            case QwpConstants.TYPE_DATE:
                // QuestDB DATE is milliseconds since epoch.
                return new java.sql.Date(batch.getLongValue(c, r));
            case QwpConstants.TYPE_TIMESTAMP:
                return io.questdb.jdbc.util.SqlTypeMapping.timestampFromMicros(batch.getLongValue(c, r));
            case QwpConstants.TYPE_TIMESTAMP_NANOS:
                return io.questdb.jdbc.util.SqlTypeMapping.timestampFromNanos(batch.getLongValue(c, r));
            case QwpConstants.TYPE_VARCHAR:
            case QwpConstants.TYPE_SYMBOL:
                return utf8(batch.getStrA(c, r));
            case QwpConstants.TYPE_BINARY:
                return batch.getBinary(c, r);
            case QwpConstants.TYPE_UUID: {
                long lo = batch.getUuidLo(c, r);
                long hi = batch.getUuidHi(c, r);
                return new UUID(hi, lo);
            }
            case QwpConstants.TYPE_LONG256:
                return formatLong256(
                        batch.getLong256Word(c, r, 0),
                        batch.getLong256Word(c, r, 1),
                        batch.getLong256Word(c, r, 2),
                        batch.getLong256Word(c, r, 3));
            case QwpConstants.TYPE_GEOHASH:
                return formatGeohash(batch.getGeohashValue(c, r), desc.getPrecisionBits());
            case QwpConstants.TYPE_DECIMAL64:
                return BigDecimal.valueOf(batch.getLongValue(c, r), desc.getScale());
            case QwpConstants.TYPE_DECIMAL128: {
                long lo = batch.getDecimal128Low(c, r);
                long hi = batch.getDecimal128High(c, r);
                return new BigDecimal(toBigInteger128(hi, lo), desc.getScale());
            }
            case QwpConstants.TYPE_DECIMAL256: {
                long w0 = batch.getLong256Word(c, r, 0);
                long w1 = batch.getLong256Word(c, r, 1);
                long w2 = batch.getLong256Word(c, r, 2);
                long w3 = batch.getLong256Word(c, r, 3);
                return new BigDecimal(toBigInteger256(w3, w2, w1, w0), desc.getScale());
            }
            case QwpConstants.TYPE_DOUBLE_ARRAY:
                return new QuestDBArray(java.sql.Types.DOUBLE, "DOUBLE",
                        boxDoubles(batch.getDoubleArrayElements(c, r)));
            case QwpConstants.TYPE_LONG_ARRAY:
                // The 1.2.0 client does not expose a public LONG_ARRAY accessor;
                // surface a placeholder string so callers see something rather
                // than a hard NPE. Tracked as a TODO in the README.
                return "<long_array unsupported in client 1.2.0>";
            default:
                return null;
        }
    }

    private static Double[] boxDoubles(double[] in) {
        if (in == null) {
            return null;
        }
        Double[] out = new Double[in.length];
        for (int i = 0; i < in.length; i++) {
            out[i] = in[i];
        }
        return out;
    }

    /**
     * Reconstruct a signed 128-bit BigInteger from the high / low 64-bit limbs
     * the wire delivers. Sign comes from the high limb, matching two's-complement.
     */
    private static BigInteger toBigInteger128(long hi, long lo) {
        byte[] buf = new byte[16];
        for (int i = 0; i < 8; i++) {
            buf[i] = (byte) (hi >>> (56 - i * 8));
        }
        for (int i = 0; i < 8; i++) {
            buf[8 + i] = (byte) (lo >>> (56 - i * 8));
        }
        return new BigInteger(buf);
    }

    /**
     * Reconstruct a signed 256-bit BigInteger from the four little-endian
     * 64-bit limbs the wire delivers.
     * <p>
     * On the wire word 0 is least significant; we receive that mapping from
     * the caller as ({@code w3}, {@code w2}, {@code w1}, {@code w0}) -- most
     * significant first -- and lay them out big-endian for {@link BigInteger}.
     */
    private static BigInteger toBigInteger256(long w3, long w2, long w1, long w0) {
        byte[] buf = new byte[32];
        long[] words = {w3, w2, w1, w0};
        for (int w = 0; w < 4; w++) {
            long word = words[w];
            for (int i = 0; i < 8; i++) {
                buf[w * 8 + i] = (byte) (word >>> (56 - i * 8));
            }
        }
        return new BigInteger(buf);
    }
}
