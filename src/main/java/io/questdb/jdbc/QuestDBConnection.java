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
import io.questdb.client.cutlass.qwp.client.QwpColumnBatchHandler;
import io.questdb.client.cutlass.qwp.client.QwpQueryClient;
import io.questdb.jdbc.util.JdbcUrlParser;

import java.sql.Array;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.SQLClientInfoException;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLWarning;
import java.sql.SQLXML;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Struct;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * JDBC {@link Connection} implementation backed by a single {@link QwpQueryClient}.
 * <p>
 * The underlying QWP client is single-threaded -- one query at a time per
 * connection -- so this class serialises {@code execute*} calls against an
 * internal monitor. Callers that need parallelism should open multiple
 * {@code DriverManager.getConnection} connections.
 * <p>
 * Auto-commit is always {@code true}: QWP egress does not expose
 * client-driven transactions. Explicit {@code BEGIN}/{@code COMMIT} SQL
 * statements still work as far as the SQL compiler accepts them, but
 * {@link #setAutoCommit(boolean)} with {@code false} is rejected.
 */
public class QuestDBConnection implements Connection {

    private final QuestDBDatabaseMetaData databaseMetaData;
    private final QwpQueryClient queryClient;
    private final Object queryLock = new Object();
    // Keep a reference to the parsed URL so DatabaseMetaData and toString()
    // can show provenance without re-parsing.
    private final JdbcUrlParser.ParsedUrl parsedUrl;
    private final String url;
    private boolean autoCommit = true;
    private String catalog = "qdb";
    private final AtomicBoolean closed = new AtomicBoolean();
    private int holdability = ResultSetHoldability.HOLD_CURSORS_OVER_COMMIT;
    private boolean readOnly = false;
    private String schema = "main";
    private SQLWarning warnings;

    QuestDBConnection(QwpQueryClient client, String url, JdbcUrlParser.ParsedUrl parsed) {
        this.queryClient = client;
        this.url = url;
        this.parsedUrl = parsed;
        this.databaseMetaData = new QuestDBDatabaseMetaData(this);
    }

    @Override
    public void abort(Executor executor) throws SQLException {
        if (executor == null) {
            throw new SQLException("executor must not be null");
        }
        executor.execute(this::closeQuietly);
    }

    @Override
    public void clearWarnings() {
        warnings = null;
    }

    @Override
    public void close() {
        closeQuietly();
    }

    @Override
    public void commit() throws SQLException {
        ensureOpen();
        if (autoCommit) {
            return;
        }
        // setAutoCommit(false) is rejected so we should not normally land here,
        // but JDBC requires we surface a clear error rather than silently no-op.
        throw new SQLFeatureNotSupportedException(
                "QuestDB JDBC driver does not support client-driven transactions over QWP");
    }

    @Override
    public Array createArrayOf(String typeName, Object[] elements) throws SQLException {
        throw new SQLFeatureNotSupportedException("createArrayOf is not implemented");
    }

    @Override
    public Blob createBlob() throws SQLException {
        throw new SQLFeatureNotSupportedException("createBlob is not implemented");
    }

    @Override
    public Clob createClob() throws SQLException {
        throw new SQLFeatureNotSupportedException("createClob is not implemented");
    }

    @Override
    public NClob createNClob() throws SQLException {
        throw new SQLFeatureNotSupportedException("createNClob is not implemented");
    }

    @Override
    public SQLXML createSQLXML() throws SQLException {
        throw new SQLFeatureNotSupportedException("createSQLXML is not implemented");
    }

    @Override
    public Statement createStatement() throws SQLException {
        ensureOpen();
        return new QuestDBStatement(this);
    }

    @Override
    public Statement createStatement(int resultSetType, int resultSetConcurrency) throws SQLException {
        checkResultSetType(resultSetType);
        checkResultSetConcurrency(resultSetConcurrency);
        return createStatement();
    }

    @Override
    public Statement createStatement(int resultSetType, int resultSetConcurrency, int resultSetHoldability) throws SQLException {
        checkResultSetType(resultSetType);
        checkResultSetConcurrency(resultSetConcurrency);
        checkHoldability(resultSetHoldability);
        return createStatement();
    }

    @Override
    public Struct createStruct(String typeName, Object[] attributes) throws SQLException {
        throw new SQLFeatureNotSupportedException("createStruct is not implemented");
    }

    @Override
    public boolean getAutoCommit() {
        return autoCommit;
    }

    @Override
    public String getCatalog() {
        return catalog;
    }

    @Override
    public Properties getClientInfo() {
        // The driver does not currently track per-connection client-info
        // properties beyond what the QWP layer carries internally.
        return new Properties();
    }

    @Override
    public String getClientInfo(String name) {
        return null;
    }

    @Override
    public int getHoldability() {
        return holdability;
    }

    @Override
    public DatabaseMetaData getMetaData() throws SQLException {
        ensureOpen();
        return databaseMetaData;
    }

    @Override
    public int getNetworkTimeout() {
        return 0;
    }

    @Override
    public String getSchema() {
        return schema;
    }

    @Override
    public int getTransactionIsolation() {
        return TRANSACTION_NONE;
    }

    @Override
    public Map<String, Class<?>> getTypeMap() {
        return java.util.Collections.emptyMap();
    }

    public String getUrl() {
        return url;
    }

    @Override
    public SQLWarning getWarnings() {
        return warnings;
    }

    @Override
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public boolean isReadOnly() {
        return readOnly;
    }

    @Override
    public boolean isValid(int timeout) throws SQLException {
        if (timeout < 0) {
            throw new SQLException("timeout must be non-negative");
        }
        if (closed.get()) {
            return false;
        }
        return queryClient.isConnected();
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) {
        return iface != null && iface.isInstance(this);
    }

    @Override
    public String nativeSQL(String sql) {
        return sql;
    }

    @Override
    public CallableStatement prepareCall(String sql) throws SQLException {
        throw new SQLFeatureNotSupportedException("CallableStatement is not supported by QuestDB");
    }

    @Override
    public CallableStatement prepareCall(String sql, int resultSetType, int resultSetConcurrency) throws SQLException {
        throw new SQLFeatureNotSupportedException("CallableStatement is not supported by QuestDB");
    }

    @Override
    public CallableStatement prepareCall(String sql, int resultSetType, int resultSetConcurrency, int resultSetHoldability) throws SQLException {
        throw new SQLFeatureNotSupportedException("CallableStatement is not supported by QuestDB");
    }

    @Override
    public PreparedStatement prepareStatement(String sql) throws SQLException {
        ensureOpen();
        return new QuestDBPreparedStatement(this, sql);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int resultSetType, int resultSetConcurrency) throws SQLException {
        checkResultSetType(resultSetType);
        checkResultSetConcurrency(resultSetConcurrency);
        return prepareStatement(sql);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int resultSetType, int resultSetConcurrency, int resultSetHoldability) throws SQLException {
        checkResultSetType(resultSetType);
        checkResultSetConcurrency(resultSetConcurrency);
        checkHoldability(resultSetHoldability);
        return prepareStatement(sql);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int autoGeneratedKeys) throws SQLException {
        if (autoGeneratedKeys != Statement.NO_GENERATED_KEYS) {
            throw new SQLFeatureNotSupportedException("auto-generated keys are not supported by QuestDB");
        }
        return prepareStatement(sql);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int[] columnIndexes) throws SQLException {
        throw new SQLFeatureNotSupportedException("auto-generated keys are not supported by QuestDB");
    }

    @Override
    public PreparedStatement prepareStatement(String sql, String[] columnNames) throws SQLException {
        throw new SQLFeatureNotSupportedException("auto-generated keys are not supported by QuestDB");
    }

    @Override
    public void releaseSavepoint(Savepoint savepoint) throws SQLException {
        throw new SQLFeatureNotSupportedException("savepoints are not supported by QuestDB");
    }

    @Override
    public void rollback() throws SQLException {
        ensureOpen();
        if (autoCommit) {
            return;
        }
        throw new SQLFeatureNotSupportedException(
                "QuestDB JDBC driver does not support client-driven transactions over QWP");
    }

    @Override
    public void rollback(Savepoint savepoint) throws SQLException {
        throw new SQLFeatureNotSupportedException("savepoints are not supported by QuestDB");
    }

    @Override
    public void setAutoCommit(boolean autoCommit) throws SQLException {
        ensureOpen();
        if (!autoCommit) {
            throw new SQLFeatureNotSupportedException(
                    "QuestDB JDBC driver requires autoCommit=true (no client-driven transactions over QWP)");
        }
        this.autoCommit = true;
    }

    @Override
    public void setCatalog(String catalog) throws SQLException {
        ensureOpen();
        if (catalog != null) {
            this.catalog = catalog;
        }
    }

    @Override
    public void setClientInfo(Properties properties) {
        // No-op: QuestDB does not expose per-session client-info storage.
    }

    @Override
    public void setClientInfo(String name, String value) throws SQLClientInfoException {
        // No-op: QuestDB does not expose per-session client-info storage.
    }

    @Override
    public void setHoldability(int holdability) throws SQLException {
        checkHoldability(holdability);
        this.holdability = holdability;
    }

    @Override
    public void setNetworkTimeout(Executor executor, int milliseconds) throws SQLException {
        throw new SQLFeatureNotSupportedException("setNetworkTimeout is not implemented");
    }

    @Override
    public void setReadOnly(boolean readOnly) throws SQLException {
        ensureOpen();
        this.readOnly = readOnly;
    }

    @Override
    public void setSchema(String schema) throws SQLException {
        ensureOpen();
        if (schema != null) {
            this.schema = schema;
        }
    }

    @Override
    public Savepoint setSavepoint() throws SQLException {
        throw new SQLFeatureNotSupportedException("savepoints are not supported by QuestDB");
    }

    @Override
    public Savepoint setSavepoint(String name) throws SQLException {
        throw new SQLFeatureNotSupportedException("savepoints are not supported by QuestDB");
    }

    @Override
    public void setTransactionIsolation(int level) throws SQLException {
        if (level != TRANSACTION_NONE) {
            throw new SQLFeatureNotSupportedException("only TRANSACTION_NONE is supported by QuestDB JDBC driver");
        }
    }

    @Override
    public void setTypeMap(Map<String, Class<?>> map) throws SQLException {
        throw new SQLFeatureNotSupportedException("type map is not supported");
    }

    @Override
    public String toString() {
        return "QuestDBConnection{url=" + url + ", closed=" + closed.get() + '}';
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface == null || !iface.isInstance(this)) {
            throw new SQLException("not a wrapper for " + iface);
        }
        return iface.cast(this);
    }

    private static void checkHoldability(int holdability) throws SQLException {
        if (holdability != ResultSetHoldability.HOLD_CURSORS_OVER_COMMIT
                && holdability != ResultSetHoldability.CLOSE_CURSORS_AT_COMMIT) {
            throw new SQLException("invalid holdability: " + holdability);
        }
    }

    private static void checkResultSetConcurrency(int concurrency) throws SQLException {
        if (concurrency != java.sql.ResultSet.CONCUR_READ_ONLY) {
            throw new SQLFeatureNotSupportedException("only CONCUR_READ_ONLY result sets are supported");
        }
    }

    private static void checkResultSetType(int type) throws SQLException {
        if (type != java.sql.ResultSet.TYPE_FORWARD_ONLY) {
            throw new SQLFeatureNotSupportedException("only TYPE_FORWARD_ONLY result sets are supported");
        }
    }

    void addWarning(SQLWarning w) {
        if (warnings == null) {
            warnings = w;
        } else {
            warnings.setNextWarning(w);
        }
    }

    void ensureOpen() throws SQLException {
        if (closed.get()) {
            throw new SQLException("connection is closed");
        }
    }

    /**
     * Run a QWP query against the underlying client while holding the
     * connection-level lock that serialises concurrent statements.
     */
    void execute(String sql, QwpColumnBatchHandler handler) throws SQLException {
        ensureOpen();
        synchronized (queryLock) {
            try {
                queryClient.execute(sql, handler);
            } catch (RuntimeException e) {
                throw new SQLException("query failed: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Run a QWP query with bind parameters.
     */
    void execute(String sql, io.questdb.client.cutlass.qwp.client.QwpBindSetter binds, QwpColumnBatchHandler handler) throws SQLException {
        ensureOpen();
        synchronized (queryLock) {
            try {
                queryClient.execute(sql, binds, handler);
            } catch (RuntimeException e) {
                throw new SQLException("query failed: " + e.getMessage(), e);
            }
        }
    }

    JdbcUrlParser.ParsedUrl getParsedUrl() {
        return parsedUrl;
    }

    QwpQueryClient getQueryClient() {
        return queryClient;
    }

    /**
     * Helper to suppress checked exceptions on close path. Idempotent.
     */
    private void closeQuietly() {
        if (closed.compareAndSet(false, true)) {
            try {
                queryClient.close();
            } catch (RuntimeException ignored) {
                // Best-effort close; the QwpQueryClient already logs internally.
            }
        }
    }

    /**
     * Tiny holder so we don't drag in {@code java.sql.ResultSet} constants into
     * every comparison site.
     */
    private static final class ResultSetHoldability {
        static final int CLOSE_CURSORS_AT_COMMIT = java.sql.ResultSet.CLOSE_CURSORS_AT_COMMIT;
        static final int HOLD_CURSORS_OVER_COMMIT = java.sql.ResultSet.HOLD_CURSORS_OVER_COMMIT;
    }

    /**
     * Submit a batch handler that materialises rows into a heap-resident
     * {@link MaterializedResultSet}. Used by Statement / PreparedStatement.
     */
    MaterializedResultSet runQuery(String sql, io.questdb.client.cutlass.qwp.client.QwpBindSetter binds, QuestDBStatement statement) throws SQLException {
        MaterializedResultSetBuilder builder = new MaterializedResultSetBuilder();
        QwpColumnBatchHandler handler = new QwpColumnBatchHandler() {
            @Override
            public void onBatch(QwpColumnBatch batch) {
                builder.appendBatch(batch);
            }

            @Override
            public void onEnd(long totalRows) {
                builder.markEnd(totalRows);
            }

            @Override
            public void onError(byte status, String message) {
                builder.markError(status, message);
            }

            @Override
            public void onExecDone(short opType, long rowsAffected) {
                builder.markExecDone(opType, rowsAffected);
            }
        };
        if (binds != null) {
            execute(sql, binds, handler);
        } else {
            execute(sql, handler);
        }
        builder.checkForError();
        return builder.toResultSet(statement);
    }
}
