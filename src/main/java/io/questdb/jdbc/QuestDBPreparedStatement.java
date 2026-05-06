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

import io.questdb.client.cutlass.qwp.client.QwpBindSetter;
import io.questdb.client.cutlass.qwp.client.QwpBindValues;
import io.questdb.client.cutlass.qwp.protocol.QwpConstants;

import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URL;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Date;
import java.sql.NClob;
import java.sql.ParameterMetaData;
import java.sql.PreparedStatement;
import java.sql.Ref;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.RowId;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLXML;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.UUID;

/**
 * PreparedStatement that translates JDBC bind setters into typed QWP binds.
 * <p>
 * QWP placeholders are positional ({@code $1, $2, ...}) and the underlying
 * encoder requires binds to be supplied in strictly ascending order with no
 * gaps. We collect setters into a 0-indexed list and validate the contract
 * at execute time, surfacing any gap as a {@link SQLException} rather than
 * letting the encoder's IllegalStateException leak through.
 */
public class QuestDBPreparedStatement extends QuestDBStatement implements PreparedStatement {

    private final List<List<Bind>> batchedBinds = new ArrayList<>();
    private final List<Bind> binds = new ArrayList<>();
    private final String sql;

    public QuestDBPreparedStatement(QuestDBConnection connection, String sql) {
        super(connection);
        this.sql = sql;
    }

    @Override
    public void addBatch() {
        batchedBinds.add(new ArrayList<>(binds));
    }

    @Override
    public void clearParameters() {
        binds.clear();
    }

    @Override
    public boolean execute() throws SQLException {
        runQuery(sql, buildSetter(binds));
        java.sql.ResultSet rs = getResultSet();
        return rs != null && rs.getMetaData().getColumnCount() > 0;
    }

    @Override
    public int[] executeBatch() throws SQLException {
        ensureOpen();
        int[] counts = new int[batchedBinds.size()];
        for (int i = 0; i < batchedBinds.size(); i++) {
            runQuery(sql, buildSetter(batchedBinds.get(i)));
            counts[i] = getUpdateCount();
        }
        batchedBinds.clear();
        return counts;
    }

    @Override
    public ResultSet executeQuery() throws SQLException {
        runQuery(sql, buildSetter(binds));
        return getResultSet();
    }

    @Override
    public int executeUpdate() throws SQLException {
        runQuery(sql, buildSetter(binds));
        return getUpdateCount();
    }

    @Override
    public ResultSetMetaData getMetaData() {
        // QWP does not currently expose result-set metadata before execution.
        // Returning null is permitted by the JDBC contract.
        return null;
    }

    @Override
    public ParameterMetaData getParameterMetaData() throws SQLException {
        throw new SQLFeatureNotSupportedException("getParameterMetaData is not implemented");
    }

    @Override
    public void setArray(int parameterIndex, Array x) throws SQLException {
        throw new SQLFeatureNotSupportedException("setArray is not supported");
    }

    @Override
    public void setAsciiStream(int parameterIndex, InputStream x) throws SQLException {
        throw new SQLFeatureNotSupportedException("setAsciiStream is not supported");
    }

    @Override
    public void setAsciiStream(int parameterIndex, InputStream x, int length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setAsciiStream is not supported");
    }

    @Override
    public void setAsciiStream(int parameterIndex, InputStream x, long length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setAsciiStream is not supported");
    }

    @Override
    public void setBigDecimal(int parameterIndex, BigDecimal x) throws SQLException {
        if (x == null) {
            setBind(parameterIndex, Bind.ofNullDecimal128(0));
            return;
        }
        BigInteger unscaled = x.unscaledValue();
        int scale = x.scale();
        int bits = unscaled.bitLength();
        if (bits <= 63) {
            setBind(parameterIndex, Bind.ofDecimal64(scale, unscaled.longValueExact()));
        } else if (bits <= 127) {
            long[] limbs = toTwoLongs(unscaled);
            setBind(parameterIndex, Bind.ofDecimal128(scale, limbs[0], limbs[1]));
        } else if (bits <= 255) {
            long[] limbs = toFourLongs(unscaled);
            setBind(parameterIndex, Bind.ofDecimal256(scale, limbs[0], limbs[1], limbs[2], limbs[3]));
        } else {
            throw new SQLException("BigDecimal too large to encode (max 256-bit unscaled): " + x);
        }
    }

    @Override
    public void setBinaryStream(int parameterIndex, InputStream x) throws SQLException {
        throw new SQLFeatureNotSupportedException("setBinaryStream is not supported");
    }

    @Override
    public void setBinaryStream(int parameterIndex, InputStream x, int length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setBinaryStream is not supported");
    }

    @Override
    public void setBinaryStream(int parameterIndex, InputStream x, long length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setBinaryStream is not supported");
    }

    @Override
    public void setBlob(int parameterIndex, Blob x) throws SQLException {
        throw new SQLFeatureNotSupportedException("setBlob is not supported");
    }

    @Override
    public void setBlob(int parameterIndex, InputStream inputStream) throws SQLException {
        throw new SQLFeatureNotSupportedException("setBlob is not supported");
    }

    @Override
    public void setBlob(int parameterIndex, InputStream inputStream, long length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setBlob is not supported");
    }

    @Override
    public void setBoolean(int parameterIndex, boolean x) throws SQLException {
        setBind(parameterIndex, Bind.ofBoolean(x));
    }

    @Override
    public void setByte(int parameterIndex, byte x) throws SQLException {
        setBind(parameterIndex, Bind.ofByte(x));
    }

    @Override
    public void setBytes(int parameterIndex, byte[] x) throws SQLException {
        // QWP does not currently support BINARY as a bind type.
        throw new SQLFeatureNotSupportedException("BINARY bind parameters are not supported by QWP");
    }

    @Override
    public void setCharacterStream(int parameterIndex, Reader reader) throws SQLException {
        throw new SQLFeatureNotSupportedException("setCharacterStream is not supported");
    }

    @Override
    public void setCharacterStream(int parameterIndex, Reader reader, int length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setCharacterStream is not supported");
    }

    @Override
    public void setCharacterStream(int parameterIndex, Reader reader, long length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setCharacterStream is not supported");
    }

    @Override
    public void setClob(int parameterIndex, Clob x) throws SQLException {
        throw new SQLFeatureNotSupportedException("setClob is not supported");
    }

    @Override
    public void setClob(int parameterIndex, Reader reader) throws SQLException {
        throw new SQLFeatureNotSupportedException("setClob is not supported");
    }

    @Override
    public void setClob(int parameterIndex, Reader reader, long length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setClob is not supported");
    }

    @Override
    public void setDate(int parameterIndex, Date x) throws SQLException {
        if (x == null) {
            setBind(parameterIndex, Bind.ofNull(QwpConstants.TYPE_DATE));
        } else {
            setBind(parameterIndex, Bind.ofDate(x.getTime()));
        }
    }

    @Override
    public void setDate(int parameterIndex, Date x, Calendar cal) throws SQLException {
        setDate(parameterIndex, x);
    }

    @Override
    public void setDouble(int parameterIndex, double x) throws SQLException {
        setBind(parameterIndex, Bind.ofDouble(x));
    }

    @Override
    public void setFloat(int parameterIndex, float x) throws SQLException {
        setBind(parameterIndex, Bind.ofFloat(x));
    }

    @Override
    public void setInt(int parameterIndex, int x) throws SQLException {
        setBind(parameterIndex, Bind.ofInt(x));
    }

    @Override
    public void setLong(int parameterIndex, long x) throws SQLException {
        setBind(parameterIndex, Bind.ofLong(x));
    }

    @Override
    public void setNCharacterStream(int parameterIndex, Reader value) throws SQLException {
        throw new SQLFeatureNotSupportedException("setNCharacterStream is not supported");
    }

    @Override
    public void setNCharacterStream(int parameterIndex, Reader value, long length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setNCharacterStream is not supported");
    }

    @Override
    public void setNClob(int parameterIndex, NClob value) throws SQLException {
        throw new SQLFeatureNotSupportedException("setNClob is not supported");
    }

    @Override
    public void setNClob(int parameterIndex, Reader reader) throws SQLException {
        throw new SQLFeatureNotSupportedException("setNClob is not supported");
    }

    @Override
    public void setNClob(int parameterIndex, Reader reader, long length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setNClob is not supported");
    }

    @Override
    public void setNString(int parameterIndex, String value) throws SQLException {
        setString(parameterIndex, value);
    }

    @Override
    public void setNull(int parameterIndex, int sqlType) throws SQLException {
        setBind(parameterIndex, Bind.ofNull(jdbcTypeToQwpType(sqlType)));
    }

    @Override
    public void setNull(int parameterIndex, int sqlType, String typeName) throws SQLException {
        setNull(parameterIndex, sqlType);
    }

    @Override
    public void setObject(int parameterIndex, Object x) throws SQLException {
        if (x == null) {
            setBind(parameterIndex, Bind.ofNull(QwpConstants.TYPE_VARCHAR));
            return;
        }
        if (x instanceof Boolean) setBoolean(parameterIndex, (Boolean) x);
        else if (x instanceof Byte) setByte(parameterIndex, (Byte) x);
        else if (x instanceof Short) setShort(parameterIndex, (Short) x);
        else if (x instanceof Integer) setInt(parameterIndex, (Integer) x);
        else if (x instanceof Long) setLong(parameterIndex, (Long) x);
        else if (x instanceof Float) setFloat(parameterIndex, (Float) x);
        else if (x instanceof Double) setDouble(parameterIndex, (Double) x);
        else if (x instanceof BigDecimal) setBigDecimal(parameterIndex, (BigDecimal) x);
        else if (x instanceof BigInteger) setBigDecimal(parameterIndex, new BigDecimal((BigInteger) x));
        else if (x instanceof Character) setString(parameterIndex, x.toString());
        else if (x instanceof String) setString(parameterIndex, (String) x);
        else if (x instanceof java.util.UUID) setBind(parameterIndex, Bind.ofUuid((UUID) x));
        else if (x instanceof Timestamp) setTimestamp(parameterIndex, (Timestamp) x);
        else if (x instanceof Date) setDate(parameterIndex, (Date) x);
        else if (x instanceof Time) setBind(parameterIndex, Bind.ofDate(((Time) x).getTime()));
        else if (x instanceof java.time.Instant) {
            java.time.Instant inst = (java.time.Instant) x;
            long micros = Math.multiplyExact(inst.getEpochSecond(), 1_000_000L) + (inst.getNano() / 1000L);
            setBind(parameterIndex, Bind.ofTimestampMicros(micros));
        } else {
            throw new SQLFeatureNotSupportedException("unsupported parameter type: " + x.getClass());
        }
    }

    @Override
    public void setObject(int parameterIndex, Object x, int targetSqlType) throws SQLException {
        setObject(parameterIndex, x);
    }

    @Override
    public void setObject(int parameterIndex, Object x, int targetSqlType, int scaleOrLength) throws SQLException {
        setObject(parameterIndex, x);
    }

    @Override
    public void setRef(int parameterIndex, Ref x) throws SQLException {
        throw new SQLFeatureNotSupportedException("setRef is not supported");
    }

    @Override
    public void setRowId(int parameterIndex, RowId x) throws SQLException {
        throw new SQLFeatureNotSupportedException("setRowId is not supported");
    }

    @Override
    public void setSQLXML(int parameterIndex, SQLXML xmlObject) throws SQLException {
        throw new SQLFeatureNotSupportedException("setSQLXML is not supported");
    }

    @Override
    public void setShort(int parameterIndex, short x) throws SQLException {
        setBind(parameterIndex, Bind.ofShort(x));
    }

    @Override
    public void setString(int parameterIndex, String x) throws SQLException {
        if (x == null) {
            setBind(parameterIndex, Bind.ofNull(QwpConstants.TYPE_VARCHAR));
        } else {
            setBind(parameterIndex, Bind.ofVarchar(x));
        }
    }

    @Override
    public void setTime(int parameterIndex, Time x) throws SQLException {
        if (x == null) {
            setBind(parameterIndex, Bind.ofNull(QwpConstants.TYPE_DATE));
        } else {
            setBind(parameterIndex, Bind.ofDate(x.getTime()));
        }
    }

    @Override
    public void setTime(int parameterIndex, Time x, Calendar cal) throws SQLException {
        setTime(parameterIndex, x);
    }

    @Override
    public void setTimestamp(int parameterIndex, Timestamp x) throws SQLException {
        if (x == null) {
            setBind(parameterIndex, Bind.ofNull(QwpConstants.TYPE_TIMESTAMP));
            return;
        }
        long millisPart = (x.getTime() / 1_000L) * 1_000_000L; // seconds-aligned -> us
        long nanoFraction = x.getNanos();                       // sub-second nanos
        long micros = millisPart + (nanoFraction / 1_000L);
        // x.getTime() drops sub-millisecond precision; we recover the missing
        // fraction from the dedicated nanos field.
        setBind(parameterIndex, Bind.ofTimestampMicros(micros));
    }

    @Override
    public void setTimestamp(int parameterIndex, Timestamp x, Calendar cal) throws SQLException {
        setTimestamp(parameterIndex, x);
    }

    @Override
    public void setURL(int parameterIndex, URL x) throws SQLException {
        setString(parameterIndex, x == null ? null : x.toString());
    }

    @Override
    @Deprecated
    public void setUnicodeStream(int parameterIndex, InputStream x, int length) throws SQLException {
        throw new SQLFeatureNotSupportedException("setUnicodeStream is deprecated and not supported");
    }

    /**
     * Translate a {@link Types} JDBC code into the closest QWP wire type. Only
     * used by {@code setNull(idx, sqlType)} -- everything else picks a wire
     * type from the actual Java value.
     */
    private static byte jdbcTypeToQwpType(int sqlType) throws SQLException {
        switch (sqlType) {
            case Types.BIT:
            case Types.BOOLEAN:
                return QwpConstants.TYPE_BOOLEAN;
            case Types.TINYINT:
                return QwpConstants.TYPE_BYTE;
            case Types.SMALLINT:
                return QwpConstants.TYPE_SHORT;
            case Types.INTEGER:
                return QwpConstants.TYPE_INT;
            case Types.BIGINT:
                return QwpConstants.TYPE_LONG;
            case Types.REAL:
            case Types.FLOAT:
                return QwpConstants.TYPE_FLOAT;
            case Types.DOUBLE:
                return QwpConstants.TYPE_DOUBLE;
            case Types.CHAR:
            case Types.VARCHAR:
            case Types.LONGVARCHAR:
            case Types.NCHAR:
            case Types.NVARCHAR:
            case Types.LONGNVARCHAR:
            case Types.OTHER:
                return QwpConstants.TYPE_VARCHAR;
            case Types.DATE:
                return QwpConstants.TYPE_DATE;
            case Types.TIME:
                return QwpConstants.TYPE_DATE;
            case Types.TIMESTAMP:
            case Types.TIMESTAMP_WITH_TIMEZONE:
                return QwpConstants.TYPE_TIMESTAMP;
            case Types.NUMERIC:
            case Types.DECIMAL:
                return QwpConstants.TYPE_DECIMAL128;
            default:
                throw new SQLException("cannot translate JDBC type code " + sqlType + " to a QWP bind type");
        }
    }

    /**
     * BigInteger -> two 64-bit limbs (lo first).
     */
    private static long[] toTwoLongs(BigInteger value) {
        BigInteger mask = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);
        long lo = value.and(mask).longValue();
        long hi = value.shiftRight(64).longValue();
        return new long[]{lo, hi};
    }

    /**
     * BigInteger -> four 64-bit limbs in little-endian limb order (limb 0 is
     * least significant), matching the QWP Decimal256 wire layout.
     */
    private static long[] toFourLongs(BigInteger value) {
        BigInteger mask = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);
        long[] out = new long[4];
        BigInteger v = value;
        for (int i = 0; i < 4; i++) {
            out[i] = v.and(mask).longValue();
            v = v.shiftRight(64);
        }
        return out;
    }

    private QwpBindSetter buildSetter(List<Bind> snapshot) throws SQLException {
        // Validate no gaps before handing the encoder a partial sequence.
        for (int i = 0; i < snapshot.size(); i++) {
            if (snapshot.get(i) == null) {
                throw new SQLException("missing bind for parameter " + (i + 1));
            }
        }
        List<Bind> ordered = new ArrayList<>(snapshot);
        return values -> {
            for (int i = 0; i < ordered.size(); i++) {
                ordered.get(i).apply(values, i);
            }
        };
    }

    private void setBind(int parameterIndex, Bind bind) throws SQLException {
        if (parameterIndex < 1) {
            throw new SQLException("parameter index must be >= 1: " + parameterIndex);
        }
        int idx0 = parameterIndex - 1;
        while (binds.size() <= idx0) {
            binds.add(null);
        }
        binds.set(idx0, bind);
    }

    /**
     * Encapsulates a typed bind so the QwpBindSetter we hand to the client can
     * iterate them in ascending order without further dispatch.
     */
    private interface Bind {
        void apply(QwpBindValues values, int idx);

        static Bind ofBoolean(boolean v) {
            return (values, idx) -> values.setBoolean(idx, v);
        }

        static Bind ofByte(byte v) {
            return (values, idx) -> values.setByte(idx, v);
        }

        static Bind ofDate(long millis) {
            return (values, idx) -> values.setDate(idx, millis);
        }

        static Bind ofDecimal128(int scale, long lo, long hi) {
            return (values, idx) -> values.setDecimal128(idx, scale, lo, hi);
        }

        static Bind ofDecimal256(int scale, long ll, long lh, long hl, long hh) {
            return (values, idx) -> values.setDecimal256(idx, scale, ll, lh, hl, hh);
        }

        static Bind ofDecimal64(int scale, long unscaled) {
            return (values, idx) -> values.setDecimal64(idx, scale, unscaled);
        }

        static Bind ofDouble(double v) {
            return (values, idx) -> values.setDouble(idx, v);
        }

        static Bind ofFloat(float v) {
            return (values, idx) -> values.setFloat(idx, v);
        }

        static Bind ofInt(int v) {
            return (values, idx) -> values.setInt(idx, v);
        }

        static Bind ofLong(long v) {
            return (values, idx) -> values.setLong(idx, v);
        }

        static Bind ofNull(byte qwpType) {
            return (values, idx) -> values.setNull(idx, qwpType);
        }

        static Bind ofNullDecimal128(int scale) {
            return (values, idx) -> values.setNullDecimal128(idx, scale);
        }

        static Bind ofShort(short v) {
            return (values, idx) -> values.setShort(idx, v);
        }

        static Bind ofTimestampMicros(long micros) {
            return (values, idx) -> values.setTimestampMicros(idx, micros);
        }

        static Bind ofUuid(UUID uuid) {
            return (values, idx) -> values.setUuid(idx, uuid);
        }

        static Bind ofVarchar(String v) {
            return (values, idx) -> values.setVarchar(idx, v);
        }
    }
}
