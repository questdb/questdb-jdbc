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

import io.questdb.jdbc.util.SqlTypeMapping;

import java.sql.ResultSetMetaData;
import java.sql.SQLException;

public class QuestDBResultSetMetaData implements ResultSetMetaData {

    private final ColumnDescriptor[] columns;

    public QuestDBResultSetMetaData(ColumnDescriptor[] columns) {
        this.columns = columns;
    }

    @Override
    public String getCatalogName(int column) throws SQLException {
        check(column);
        return "qdb";
    }

    @Override
    public String getColumnClassName(int column) throws SQLException {
        check(column);
        return SqlTypeMapping.javaClass(columns[column - 1].getWireType()).getName();
    }

    @Override
    public int getColumnCount() {
        return columns.length;
    }

    @Override
    public int getColumnDisplaySize(int column) throws SQLException {
        check(column);
        return SqlTypeMapping.displaySize(columns[column - 1].getWireType());
    }

    @Override
    public String getColumnLabel(int column) throws SQLException {
        return getColumnName(column);
    }

    @Override
    public String getColumnName(int column) throws SQLException {
        check(column);
        return columns[column - 1].getName();
    }

    @Override
    public int getColumnType(int column) throws SQLException {
        check(column);
        return SqlTypeMapping.sqlType(columns[column - 1].getWireType());
    }

    @Override
    public String getColumnTypeName(int column) throws SQLException {
        check(column);
        return SqlTypeMapping.typeName(columns[column - 1].getWireType());
    }

    @Override
    public int getPrecision(int column) throws SQLException {
        check(column);
        ColumnDescriptor c = columns[column - 1];
        return SqlTypeMapping.precision(c.getWireType(),
                c.getPrecisionBits() != 0 ? c.getPrecisionBits() : c.getScale());
    }

    @Override
    public int getScale(int column) throws SQLException {
        check(column);
        ColumnDescriptor c = columns[column - 1];
        return SqlTypeMapping.scale(c.getWireType(), c.getScale());
    }

    @Override
    public String getSchemaName(int column) throws SQLException {
        check(column);
        return "";
    }

    @Override
    public String getTableName(int column) throws SQLException {
        check(column);
        return "";
    }

    @Override
    public boolean isAutoIncrement(int column) throws SQLException {
        check(column);
        return false;
    }

    @Override
    public boolean isCaseSensitive(int column) throws SQLException {
        check(column);
        return SqlTypeMapping.isCaseSensitive(columns[column - 1].getWireType());
    }

    @Override
    public boolean isCurrency(int column) throws SQLException {
        check(column);
        return false;
    }

    @Override
    public boolean isDefinitelyWritable(int column) throws SQLException {
        check(column);
        return false;
    }

    @Override
    public int isNullable(int column) throws SQLException {
        check(column);
        return columnNullable;
    }

    @Override
    public boolean isReadOnly(int column) throws SQLException {
        check(column);
        return true;
    }

    @Override
    public boolean isSearchable(int column) throws SQLException {
        check(column);
        return true;
    }

    @Override
    public boolean isSigned(int column) throws SQLException {
        check(column);
        return SqlTypeMapping.isSigned(columns[column - 1].getWireType());
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) {
        return iface != null && iface.isInstance(this);
    }

    @Override
    public boolean isWritable(int column) throws SQLException {
        check(column);
        return false;
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface == null || !iface.isInstance(this)) {
            throw new SQLException("not a wrapper for " + iface);
        }
        return iface.cast(this);
    }

    private void check(int column) throws SQLException {
        if (column < 1 || column > columns.length) {
            throw new SQLException("column index out of range: " + column);
        }
    }
}
