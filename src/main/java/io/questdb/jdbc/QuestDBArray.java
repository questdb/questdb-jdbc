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

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Map;

/**
 * Heap-resident {@link Array} holding the flattened elements of a QuestDB
 * array column. Multidimensional shape is dropped on materialisation -- the
 * client API in 1.2.0 returns elements in row-major order without the
 * dimensionality, and that is what we surface here.
 */
public class QuestDBArray implements Array {

    private final int baseType;
    private final String baseTypeName;
    private final Object[] elements;
    private boolean freed;

    public QuestDBArray(int baseType, String baseTypeName, Object[] elements) {
        this.baseType = baseType;
        this.baseTypeName = baseTypeName;
        this.elements = elements;
    }

    @Override
    public void free() {
        freed = true;
    }

    @Override
    public Object getArray() throws SQLException {
        ensureLive();
        return elements == null ? null : elements.clone();
    }

    @Override
    public Object getArray(long index, int count) throws SQLException {
        ensureLive();
        if (elements == null) {
            return null;
        }
        if (index < 1 || index - 1 + count > elements.length) {
            throw new SQLException("array slice out of range: index=" + index + " count=" + count);
        }
        Object[] slice = new Object[count];
        System.arraycopy(elements, (int) (index - 1), slice, 0, count);
        return slice;
    }

    @Override
    public Object getArray(long index, int count, Map<String, Class<?>> map) throws SQLException {
        return getArray(index, count);
    }

    @Override
    public Object getArray(Map<String, Class<?>> map) throws SQLException {
        return getArray();
    }

    @Override
    public int getBaseType() {
        return baseType;
    }

    @Override
    public String getBaseTypeName() {
        return baseTypeName;
    }

    @Override
    public ResultSet getResultSet() throws SQLException {
        throw new SQLFeatureNotSupportedException("Array.getResultSet is not implemented");
    }

    @Override
    public ResultSet getResultSet(long index, int count) throws SQLException {
        throw new SQLFeatureNotSupportedException("Array.getResultSet is not implemented");
    }

    @Override
    public ResultSet getResultSet(long index, int count, Map<String, Class<?>> map) throws SQLException {
        throw new SQLFeatureNotSupportedException("Array.getResultSet is not implemented");
    }

    @Override
    public ResultSet getResultSet(Map<String, Class<?>> map) throws SQLException {
        throw new SQLFeatureNotSupportedException("Array.getResultSet is not implemented");
    }

    public Object[] getElements() {
        return elements;
    }

    private void ensureLive() throws SQLException {
        if (freed) {
            throw new SQLException("array has been freed");
        }
    }
}
