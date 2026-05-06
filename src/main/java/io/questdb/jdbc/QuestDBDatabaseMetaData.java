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

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.RowIdLifetime;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/**
 * Bridges the JDBC catalogue API to QuestDB's metadata SQL functions:
 * {@code tables()}, {@code table_columns(s)}, {@code information_schema.columns()}, etc.
 * <p>
 * Most JDBC catalogue calls are implemented by issuing a regular SELECT through
 * the same QWP path as user queries and reshaping the result into the rigid
 * JDBC column layout. The reshape is done via a SQL projection rather than at
 * Java level so the typed values (booleans, integers, decimals) round-trip
 * without intermediate conversion.
 */
public class QuestDBDatabaseMetaData implements DatabaseMetaData {

    public static final String DRIVER_NAME = "QuestDB JDBC Driver";
    public static final String PRODUCT_NAME = "QuestDB";
    private final QuestDBConnection connection;

    public QuestDBDatabaseMetaData(QuestDBConnection connection) {
        this.connection = connection;
    }

    @Override
    public boolean allProceduresAreCallable() {
        return true;
    }

    @Override
    public boolean allTablesAreSelectable() {
        return true;
    }

    @Override
    public boolean autoCommitFailureClosesAllResultSets() {
        return false;
    }

    @Override
    public boolean dataDefinitionCausesTransactionCommit() {
        return false;
    }

    @Override
    public boolean dataDefinitionIgnoredInTransactions() {
        return true;
    }

    @Override
    public boolean deletesAreDetected(int type) {
        return false;
    }

    @Override
    public boolean doesMaxRowSizeIncludeBlobs() {
        return false;
    }

    @Override
    public boolean generatedKeyAlwaysReturned() {
        return false;
    }

    @Override
    public ResultSet getAttributes(String catalog, String schemaPattern, String typeNamePattern, String attributeNamePattern) {
        return emptyResultSet();
    }

    @Override
    public ResultSet getBestRowIdentifier(String catalog, String schema, String table, int scope, boolean nullable) {
        return emptyResultSet();
    }

    @Override
    public ResultSet getCatalogs() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            return stmt.executeQuery("SELECT 'qdb' AS TABLE_CAT FROM long_sequence(1)");
        }
    }

    @Override
    public String getCatalogSeparator() {
        return ".";
    }

    @Override
    public String getCatalogTerm() {
        return "catalog";
    }

    @Override
    public ResultSet getClientInfoProperties() {
        return emptyResultSet();
    }

    @Override
    public ResultSet getColumnPrivileges(String catalog, String schema, String table, String columnNamePattern) {
        return emptyResultSet();
    }

    @Override
    public ResultSet getColumns(String catalog, String schemaPattern, String tableNamePattern, String columnNamePattern) throws SQLException {
        // table_columns() is a one-table-at-a-time scan; iterate over matching
        // tables on the client side and concatenate. table_columns returns
        // (column, type, indexed, indexBlockCapacity, symbolCached,
        //  symbolCapacity, symbolTableSize, designated, upsertKey,
        //  indexType, indexInclude). We project that into the JDBC catalogue
        // shape, computing DATA_TYPE / TYPE_NAME from the QuestDB type name.
        String tablePattern = tableNamePattern == null || tableNamePattern.isEmpty() ? "%" : tableNamePattern;
        String columnPattern = columnNamePattern == null || columnNamePattern.isEmpty() ? "%" : columnNamePattern;

        List<String> matchingTables = listMatchingTables(tablePattern);

        StringBuilder sql = new StringBuilder(256);
        sql.append("SELECT ");
        sql.append("'qdb' AS TABLE_CAT, ");
        sql.append("'' AS TABLE_SCHEM, ");
        sql.append("'__TABLE__' AS TABLE_NAME, ");
        sql.append("\"column\" AS COLUMN_NAME, ");
        sql.append("0::INT AS DATA_TYPE, ");
        sql.append("type AS TYPE_NAME, ");
        sql.append("0::INT AS COLUMN_SIZE, ");
        sql.append("0::INT AS BUFFER_LENGTH, ");
        sql.append("0::INT AS DECIMAL_DIGITS, ");
        sql.append("10::INT AS NUM_PREC_RADIX, ");
        sql.append("1::INT AS NULLABLE, ");
        sql.append("'' AS REMARKS, ");
        sql.append("CAST(NULL AS VARCHAR) AS COLUMN_DEF, ");
        sql.append("0::INT AS SQL_DATA_TYPE, ");
        sql.append("0::INT AS SQL_DATETIME_SUB, ");
        sql.append("0::INT AS CHAR_OCTET_LENGTH, ");
        sql.append("0::INT AS ORDINAL_POSITION, ");
        sql.append("'YES' AS IS_NULLABLE, ");
        sql.append("CAST(NULL AS VARCHAR) AS SCOPE_CATALOG, ");
        sql.append("CAST(NULL AS VARCHAR) AS SCOPE_SCHEMA, ");
        sql.append("CAST(NULL AS VARCHAR) AS SCOPE_TABLE, ");
        sql.append("CAST(NULL AS SHORT) AS SOURCE_DATA_TYPE, ");
        sql.append("'NO' AS IS_AUTOINCREMENT, ");
        sql.append("'NO' AS IS_GENERATEDCOLUMN ");
        sql.append("FROM table_columns($1) ");
        sql.append("WHERE \"column\" LIKE $2");

        // Build one MaterializedResultSet by issuing a query per matching
        // table, then patch in the table name and ordinal position client-side.
        List<Object[]> allRows = new ArrayList<>();
        ColumnDescriptor[] columns = null;
        for (String table : matchingTables) {
            try (PreparedStatement ps = connection.prepareStatement(sql.toString())) {
                ps.setString(1, table);
                ps.setString(2, columnPattern);
                try (ResultSet rs = ps.executeQuery()) {
                    if (columns == null && rs instanceof MaterializedResultSet) {
                        columns = extractColumns((MaterializedResultSet) rs);
                    }
                    int ord = 0;
                    while (rs.next()) {
                        ord++;
                        Object[] row = copyRow(rs, columns == null ? 0 : columns.length);
                        // TABLE_NAME is column index 3 (1-based).
                        row[2] = table;
                        // ORDINAL_POSITION is column index 17 (1-based) in our projection.
                        row[16] = ord;
                        // DATA_TYPE (col 5, 1-based) and IS_NULLABLE inference based on TYPE_NAME.
                        row[4] = sqlTypeFromQuestdbName(stringAt(row, 5));
                        allRows.add(row);
                    }
                }
            }
        }
        if (columns == null) {
            // Synthesise an empty ResultSet with the right schema.
            try (Statement stmt = connection.createStatement();
                 ResultSet rs = stmt.executeQuery(sql.toString().replace("$1", "''").replace("$2", "''")
                         + " AND 1=0")) {
                if (rs instanceof MaterializedResultSet) {
                    columns = extractColumns((MaterializedResultSet) rs);
                } else {
                    columns = new ColumnDescriptor[0];
                }
            }
        }
        return new MaterializedResultSet(null, columns, allRows, allRows.size());
    }

    @Override
    public Connection getConnection() {
        return connection;
    }

    @Override
    public ResultSet getCrossReference(String parentCatalog, String parentSchema, String parentTable, String foreignCatalog, String foreignSchema, String foreignTable) {
        return emptyResultSet();
    }

    @Override
    public int getDatabaseMajorVersion() {
        return 0;
    }

    @Override
    public int getDatabaseMinorVersion() {
        return 0;
    }

    @Override
    public String getDatabaseProductName() {
        return PRODUCT_NAME;
    }

    @Override
    public String getDatabaseProductVersion() {
        // Best-effort: surface whatever the server reported via the QWP
        // SERVER_INFO frame. Falls back to "unknown" when v1 was negotiated
        // and no SERVER_INFO frame was sent.
        Object info = connection.getQueryClient().getServerInfo();
        return info != null ? info.toString() : "unknown";
    }

    @Override
    public int getDefaultTransactionIsolation() {
        return Connection.TRANSACTION_NONE;
    }

    @Override
    public int getDriverMajorVersion() {
        return QuestDBDriver.MAJOR_VERSION;
    }

    @Override
    public int getDriverMinorVersion() {
        return QuestDBDriver.MINOR_VERSION;
    }

    @Override
    public String getDriverName() {
        return DRIVER_NAME;
    }

    @Override
    public String getDriverVersion() {
        return QuestDBDriver.VERSION;
    }

    @Override
    public ResultSet getExportedKeys(String catalog, String schema, String table) {
        return emptyResultSet();
    }

    @Override
    public String getExtraNameCharacters() {
        return "";
    }

    @Override
    public ResultSet getFunctionColumns(String catalog, String schemaPattern, String functionNamePattern, String columnNamePattern) {
        return emptyResultSet();
    }

    @Override
    public ResultSet getFunctions(String catalog, String schemaPattern, String functionNamePattern) {
        return emptyResultSet();
    }

    @Override
    public String getIdentifierQuoteString() {
        return "\"";
    }

    @Override
    public ResultSet getImportedKeys(String catalog, String schema, String table) {
        return emptyResultSet();
    }

    @Override
    public ResultSet getIndexInfo(String catalog, String schema, String table, boolean unique, boolean approximate) {
        return emptyResultSet();
    }

    @Override
    public int getJDBCMajorVersion() {
        return 4;
    }

    @Override
    public int getJDBCMinorVersion() {
        return 2;
    }

    @Override
    public int getMaxBinaryLiteralLength() {
        return 0;
    }

    @Override
    public int getMaxCatalogNameLength() {
        return 0;
    }

    @Override
    public int getMaxCharLiteralLength() {
        return 0;
    }

    @Override
    public int getMaxColumnNameLength() {
        return 255;
    }

    @Override
    public int getMaxColumnsInGroupBy() {
        return 0;
    }

    @Override
    public int getMaxColumnsInIndex() {
        return 0;
    }

    @Override
    public int getMaxColumnsInOrderBy() {
        return 0;
    }

    @Override
    public int getMaxColumnsInSelect() {
        return QwpConstants.MAX_COLUMNS_PER_TABLE;
    }

    @Override
    public int getMaxColumnsInTable() {
        return QwpConstants.MAX_COLUMNS_PER_TABLE;
    }

    @Override
    public int getMaxConnections() {
        return 0;
    }

    @Override
    public int getMaxCursorNameLength() {
        return 0;
    }

    @Override
    public int getMaxIndexLength() {
        return 0;
    }

    @Override
    public long getMaxLogicalLobSize() {
        return 0;
    }

    @Override
    public int getMaxProcedureNameLength() {
        return 0;
    }

    @Override
    public int getMaxRowSize() {
        return 0;
    }

    @Override
    public int getMaxSchemaNameLength() {
        return 0;
    }

    @Override
    public int getMaxStatementLength() {
        return 0;
    }

    @Override
    public int getMaxStatements() {
        return 0;
    }

    @Override
    public int getMaxTableNameLength() {
        return 255;
    }

    @Override
    public int getMaxTablesInSelect() {
        return 0;
    }

    @Override
    public int getMaxUserNameLength() {
        return 255;
    }

    @Override
    public String getNumericFunctions() {
        return "ABS,CEIL,CEILING,EXP,FLOOR,LN,LOG,LOG10,POWER,ROUND,SQRT";
    }

    @Override
    public ResultSet getPrimaryKeys(String catalog, String schema, String table) {
        return emptyResultSet();
    }

    @Override
    public ResultSet getProcedureColumns(String catalog, String schemaPattern, String procedureNamePattern, String columnNamePattern) {
        return emptyResultSet();
    }

    @Override
    public String getProcedureTerm() {
        return "procedure";
    }

    @Override
    public ResultSet getProcedures(String catalog, String schemaPattern, String procedureNamePattern) {
        return emptyResultSet();
    }

    @Override
    public ResultSet getPseudoColumns(String catalog, String schemaPattern, String tableNamePattern, String columnNamePattern) {
        return emptyResultSet();
    }

    @Override
    public int getResultSetHoldability() {
        return ResultSet.HOLD_CURSORS_OVER_COMMIT;
    }

    @Override
    public RowIdLifetime getRowIdLifetime() {
        return RowIdLifetime.ROWID_UNSUPPORTED;
    }

    @Override
    public String getSQLKeywords() {
        return "SAMPLE,LATEST,ON,BY,FILL,ALIGN,TIMESTAMP,SYMBOL,GEOHASH,LONG256,IPV4";
    }

    @Override
    public int getSQLStateType() {
        return sqlStateSQL;
    }

    @Override
    public String getSchemaTerm() {
        return "schema";
    }

    @Override
    public ResultSet getSchemas() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            return stmt.executeQuery(
                    "SELECT '' AS TABLE_SCHEM, 'qdb' AS TABLE_CATALOG FROM long_sequence(1) WHERE 1=0");
        }
    }

    @Override
    public ResultSet getSchemas(String catalog, String schemaPattern) {
        return emptyResultSet();
    }

    @Override
    public String getSearchStringEscape() {
        return "\\";
    }

    @Override
    public String getStringFunctions() {
        return "CONCAT,LOWER,LENGTH,LPAD,RPAD,REPLACE,STRPOS,SUBSTRING,UPPER";
    }

    @Override
    public ResultSet getSuperTables(String catalog, String schemaPattern, String tableNamePattern) {
        return emptyResultSet();
    }

    @Override
    public ResultSet getSuperTypes(String catalog, String schemaPattern, String typeNamePattern) {
        return emptyResultSet();
    }

    @Override
    public String getSystemFunctions() {
        return "DATABASE,USER,VERSION";
    }

    @Override
    public ResultSet getTablePrivileges(String catalog, String schemaPattern, String tableNamePattern) {
        return emptyResultSet();
    }

    @Override
    public ResultSet getTableTypes() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            return stmt.executeQuery(
                    "SELECT 'TABLE' AS TABLE_TYPE FROM long_sequence(1) "
                            + "UNION ALL SELECT 'MATERIALIZED VIEW' FROM long_sequence(1)");
        }
    }

    @Override
    public ResultSet getTables(String catalog, String schemaPattern, String tableNamePattern, String[] types) throws SQLException {
        String pattern = tableNamePattern == null || tableNamePattern.isEmpty() ? "%" : tableNamePattern;
        String sql = "SELECT "
                + "'qdb' AS TABLE_CAT, "
                + "'' AS TABLE_SCHEM, "
                + "table_name AS TABLE_NAME, "
                + "CASE WHEN matView THEN 'MATERIALIZED VIEW' ELSE 'TABLE' END AS TABLE_TYPE, "
                + "'' AS REMARKS, "
                + "CAST(NULL AS VARCHAR) AS TYPE_CAT, "
                + "CAST(NULL AS VARCHAR) AS TYPE_SCHEM, "
                + "CAST(NULL AS VARCHAR) AS TYPE_NAME, "
                + "CAST(NULL AS VARCHAR) AS SELF_REFERENCING_COL_NAME, "
                + "CAST(NULL AS VARCHAR) AS REF_GENERATION "
                + "FROM tables() "
                + "WHERE table_name LIKE $1 ";
        if (types != null && types.length > 0) {
            // Filter on the JDBC type list. tables() doesn't expose the
            // string directly, so we filter via the matView column.
            boolean wantTable = false;
            boolean wantMv = false;
            for (String t : types) {
                if ("TABLE".equalsIgnoreCase(t)) wantTable = true;
                if ("MATERIALIZED VIEW".equalsIgnoreCase(t)) wantMv = true;
            }
            if (wantTable && !wantMv) {
                sql += "AND matView = false ";
            } else if (!wantTable && wantMv) {
                sql += "AND matView = true ";
            } else if (!wantTable && !wantMv) {
                sql += "AND 1 = 0 ";
            }
        }
        sql += "ORDER BY TABLE_NAME";
        PreparedStatement ps = connection.prepareStatement(sql);
        ps.setString(1, pattern);
        return ps.executeQuery();
    }

    @Override
    public String getTimeDateFunctions() {
        return "NOW,DATE_TRUNC,EXTRACT,YEAR,MONTH,DAY,HOUR,MINUTE,SECOND";
    }

    @Override
    public ResultSet getTypeInfo() {
        // TODO: hand-write a getTypeInfo() ResultSet covering all QuestDB types
        // with the JDBC schema (TYPE_NAME, DATA_TYPE, PRECISION, ...). For now
        // return an empty result set; tools that depend on this will have to
        // wait.
        return emptyResultSet();
    }

    @Override
    public ResultSet getUDTs(String catalog, String schemaPattern, String typeNamePattern, int[] types) {
        return emptyResultSet();
    }

    @Override
    public String getURL() {
        return connection.getUrl();
    }

    @Override
    public String getUserName() {
        return "";
    }

    @Override
    public ResultSet getVersionColumns(String catalog, String schema, String table) {
        return emptyResultSet();
    }

    @Override
    public boolean insertsAreDetected(int type) {
        return false;
    }

    @Override
    public boolean isCatalogAtStart() {
        return true;
    }

    @Override
    public boolean isReadOnly() {
        return false;
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) {
        return iface != null && iface.isInstance(this);
    }

    @Override
    public boolean locatorsUpdateCopy() {
        return false;
    }

    @Override
    public boolean nullPlusNonNullIsNull() {
        return true;
    }

    @Override
    public boolean nullsAreSortedAtEnd() {
        return false;
    }

    @Override
    public boolean nullsAreSortedAtStart() {
        return false;
    }

    @Override
    public boolean nullsAreSortedHigh() {
        return true;
    }

    @Override
    public boolean nullsAreSortedLow() {
        return false;
    }

    @Override
    public boolean othersDeletesAreVisible(int type) {
        return false;
    }

    @Override
    public boolean othersInsertsAreVisible(int type) {
        return false;
    }

    @Override
    public boolean othersUpdatesAreVisible(int type) {
        return false;
    }

    @Override
    public boolean ownDeletesAreVisible(int type) {
        return false;
    }

    @Override
    public boolean ownInsertsAreVisible(int type) {
        return false;
    }

    @Override
    public boolean ownUpdatesAreVisible(int type) {
        return false;
    }

    @Override
    public boolean storesLowerCaseIdentifiers() {
        return false;
    }

    @Override
    public boolean storesLowerCaseQuotedIdentifiers() {
        return false;
    }

    @Override
    public boolean storesMixedCaseIdentifiers() {
        return true;
    }

    @Override
    public boolean storesMixedCaseQuotedIdentifiers() {
        return true;
    }

    @Override
    public boolean storesUpperCaseIdentifiers() {
        return false;
    }

    @Override
    public boolean storesUpperCaseQuotedIdentifiers() {
        return false;
    }

    @Override
    public boolean supportsANSI92EntryLevelSQL() {
        return false;
    }

    @Override
    public boolean supportsANSI92FullSQL() {
        return false;
    }

    @Override
    public boolean supportsANSI92IntermediateSQL() {
        return false;
    }

    @Override
    public boolean supportsAlterTableWithAddColumn() {
        return true;
    }

    @Override
    public boolean supportsAlterTableWithDropColumn() {
        return true;
    }

    @Override
    public boolean supportsBatchUpdates() {
        return true;
    }

    @Override
    public boolean supportsCatalogsInDataManipulation() {
        return false;
    }

    @Override
    public boolean supportsCatalogsInIndexDefinitions() {
        return false;
    }

    @Override
    public boolean supportsCatalogsInPrivilegeDefinitions() {
        return false;
    }

    @Override
    public boolean supportsCatalogsInProcedureCalls() {
        return false;
    }

    @Override
    public boolean supportsCatalogsInTableDefinitions() {
        return false;
    }

    @Override
    public boolean supportsColumnAliasing() {
        return true;
    }

    @Override
    public boolean supportsConvert() {
        return false;
    }

    @Override
    public boolean supportsConvert(int fromType, int toType) {
        return false;
    }

    @Override
    public boolean supportsCoreSQLGrammar() {
        return false;
    }

    @Override
    public boolean supportsCorrelatedSubqueries() {
        return true;
    }

    @Override
    public boolean supportsDataDefinitionAndDataManipulationTransactions() {
        return false;
    }

    @Override
    public boolean supportsDataManipulationTransactionsOnly() {
        return false;
    }

    @Override
    public boolean supportsDifferentTableCorrelationNames() {
        return true;
    }

    @Override
    public boolean supportsExpressionsInOrderBy() {
        return true;
    }

    @Override
    public boolean supportsExtendedSQLGrammar() {
        return false;
    }

    @Override
    public boolean supportsFullOuterJoins() {
        return false;
    }

    @Override
    public boolean supportsGetGeneratedKeys() {
        return false;
    }

    @Override
    public boolean supportsGroupBy() {
        return true;
    }

    @Override
    public boolean supportsGroupByBeyondSelect() {
        return true;
    }

    @Override
    public boolean supportsGroupByUnrelated() {
        return true;
    }

    @Override
    public boolean supportsIntegrityEnhancementFacility() {
        return false;
    }

    @Override
    public boolean supportsLikeEscapeClause() {
        return true;
    }

    @Override
    public boolean supportsLimitedOuterJoins() {
        return true;
    }

    @Override
    public boolean supportsMinimumSQLGrammar() {
        return true;
    }

    @Override
    public boolean supportsMixedCaseIdentifiers() {
        return true;
    }

    @Override
    public boolean supportsMixedCaseQuotedIdentifiers() {
        return true;
    }

    @Override
    public boolean supportsMultipleOpenResults() {
        return false;
    }

    @Override
    public boolean supportsMultipleResultSets() {
        return false;
    }

    @Override
    public boolean supportsMultipleTransactions() {
        return false;
    }

    @Override
    public boolean supportsNamedParameters() {
        return false;
    }

    @Override
    public boolean supportsNonNullableColumns() {
        return false;
    }

    @Override
    public boolean supportsOpenCursorsAcrossCommit() {
        return false;
    }

    @Override
    public boolean supportsOpenCursorsAcrossRollback() {
        return false;
    }

    @Override
    public boolean supportsOpenStatementsAcrossCommit() {
        return false;
    }

    @Override
    public boolean supportsOpenStatementsAcrossRollback() {
        return false;
    }

    @Override
    public boolean supportsOrderByUnrelated() {
        return true;
    }

    @Override
    public boolean supportsOuterJoins() {
        return true;
    }

    @Override
    public boolean supportsPositionedDelete() {
        return false;
    }

    @Override
    public boolean supportsPositionedUpdate() {
        return false;
    }

    @Override
    public boolean supportsRefCursors() {
        return false;
    }

    @Override
    public boolean supportsResultSetConcurrency(int type, int concurrency) {
        return type == ResultSet.TYPE_FORWARD_ONLY && concurrency == ResultSet.CONCUR_READ_ONLY;
    }

    @Override
    public boolean supportsResultSetHoldability(int holdability) {
        return holdability == ResultSet.HOLD_CURSORS_OVER_COMMIT;
    }

    @Override
    public boolean supportsResultSetType(int type) {
        return type == ResultSet.TYPE_FORWARD_ONLY;
    }

    @Override
    public boolean supportsSavepoints() {
        return false;
    }

    @Override
    public boolean supportsSchemasInDataManipulation() {
        return false;
    }

    @Override
    public boolean supportsSchemasInIndexDefinitions() {
        return false;
    }

    @Override
    public boolean supportsSchemasInPrivilegeDefinitions() {
        return false;
    }

    @Override
    public boolean supportsSchemasInProcedureCalls() {
        return false;
    }

    @Override
    public boolean supportsSchemasInTableDefinitions() {
        return false;
    }

    @Override
    public boolean supportsSelectForUpdate() {
        return false;
    }

    @Override
    public boolean supportsStatementPooling() {
        return false;
    }

    @Override
    public boolean supportsStoredFunctionsUsingCallSyntax() {
        return false;
    }

    @Override
    public boolean supportsStoredProcedures() {
        return false;
    }

    @Override
    public boolean supportsSubqueriesInComparisons() {
        return true;
    }

    @Override
    public boolean supportsSubqueriesInExists() {
        return true;
    }

    @Override
    public boolean supportsSubqueriesInIns() {
        return true;
    }

    @Override
    public boolean supportsSubqueriesInQuantifieds() {
        return false;
    }

    @Override
    public boolean supportsTableCorrelationNames() {
        return true;
    }

    @Override
    public boolean supportsTransactionIsolationLevel(int level) {
        return level == Connection.TRANSACTION_NONE;
    }

    @Override
    public boolean supportsTransactions() {
        return false;
    }

    @Override
    public boolean supportsUnion() {
        return true;
    }

    @Override
    public boolean supportsUnionAll() {
        return true;
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface == null || !iface.isInstance(this)) {
            throw new SQLException("not a wrapper for " + iface);
        }
        return iface.cast(this);
    }

    @Override
    public boolean updatesAreDetected(int type) {
        return false;
    }

    @Override
    public boolean usesLocalFilePerTable() {
        return true;
    }

    @Override
    public boolean usesLocalFiles() {
        return true;
    }

    private static int sqlTypeFromQuestdbName(String typeName) {
        if (typeName == null) {
            return Types.OTHER;
        }
        // Strip optional type modifiers, e.g. "DECIMAL(18, 4)" -> "DECIMAL".
        int paren = typeName.indexOf('(');
        String base = paren < 0 ? typeName : typeName.substring(0, paren);
        switch (base.toUpperCase(java.util.Locale.ROOT)) {
            case "BOOLEAN":
                return Types.BOOLEAN;
            case "BYTE":
                return Types.TINYINT;
            case "SHORT":
                return Types.SMALLINT;
            case "INT":
                return Types.INTEGER;
            case "LONG":
                return Types.BIGINT;
            case "FLOAT":
                return Types.REAL;
            case "DOUBLE":
                return Types.DOUBLE;
            case "STRING":
            case "VARCHAR":
            case "SYMBOL":
            case "CHAR":
                return Types.VARCHAR;
            case "DATE":
                return Types.DATE;
            case "TIMESTAMP":
            case "TIMESTAMP_NS":
                return Types.TIMESTAMP;
            case "DECIMAL":
            case "DECIMAL64":
            case "DECIMAL128":
            case "DECIMAL256":
                return Types.DECIMAL;
            case "BINARY":
                return Types.VARBINARY;
            case "DOUBLE_ARRAY":
            case "LONG_ARRAY":
                return Types.ARRAY;
            default:
                return Types.OTHER;
        }
    }

    private static String stringAt(Object[] row, int oneBased) {
        Object o = row[oneBased - 1];
        return o == null ? null : o.toString();
    }

    private ResultSet emptyResultSet() {
        return new MaterializedResultSet(null, new ColumnDescriptor[0], new ArrayList<>(), 0L);
    }

    private ColumnDescriptor[] extractColumns(MaterializedResultSet rs) {
        try {
            java.lang.reflect.Field f = MaterializedResultSet.class.getDeclaredField("columns");
            f.setAccessible(true);
            return (ColumnDescriptor[]) f.get(rs);
        } catch (ReflectiveOperationException e) {
            return new ColumnDescriptor[0];
        }
    }

    /**
     * Snapshot a {@link ResultSet} row into a fresh {@code Object[]}. The
     * driver's MaterializedResultSet stores Object[] rows internally; calling
     * {@code rs.getObject} per column round-trips through the same underlying
     * objects so we end up sharing references with the source row, which is
     * fine because both rows are immutable.
     */
    private Object[] copyRow(ResultSet rs, int columnCount) throws SQLException {
        if (columnCount == 0) {
            columnCount = rs.getMetaData().getColumnCount();
        }
        Object[] row = new Object[columnCount];
        for (int i = 1; i <= columnCount; i++) {
            row[i - 1] = rs.getObject(i);
        }
        return row;
    }

    private List<String> listMatchingTables(String pattern) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT table_name FROM tables() WHERE table_name LIKE $1 ORDER BY table_name")) {
            ps.setString(1, pattern);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }
}
