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

/**
 * Schema-level facts about a single result-set column. Captured from the
 * server's first batch and reused for every row.
 */
public final class ColumnDescriptor {

    private final String name;
    // Unsigned interpretation of the QWP wire-type byte. Stored as int so the
    // switch sites can use the same form as QwpConstants.TYPE_*.
    private final int precisionBits; // valid for GEOHASH only; 0 otherwise
    private final int scale;         // valid for DECIMAL* only; 0 otherwise
    private final byte wireType;

    public ColumnDescriptor(String name, byte wireType, int scale, int precisionBits) {
        this.name = name;
        this.wireType = wireType;
        this.scale = scale;
        this.precisionBits = precisionBits;
    }

    public String getName() {
        return name;
    }

    public int getPrecisionBits() {
        return precisionBits;
    }

    public int getScale() {
        return scale;
    }

    public byte getWireType() {
        return wireType;
    }

    @Override
    public String toString() {
        return "ColumnDescriptor{name=" + name + ", wireType=0x"
                + Integer.toHexString(wireType & 0xFF)
                + ", scale=" + scale
                + ", precisionBits=" + precisionBits + '}';
    }
}
