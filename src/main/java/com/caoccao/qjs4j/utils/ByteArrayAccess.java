/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.caoccao.qjs4j.utils;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Unaligned byte-array operands. VM bytecode is big-endian and RegExp bytecode is little-endian. */
public final class ByteArrayAccess {
    private static final VarHandle BIG_INT = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle BIG_SHORT = MethodHandles.byteArrayViewVarHandle(short[].class,
            ByteOrder.BIG_ENDIAN);
    private static final VarHandle LITTLE_INT = MethodHandles.byteArrayViewVarHandle(int[].class,
            ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle LITTLE_SHORT = MethodHandles.byteArrayViewVarHandle(short[].class,
            ByteOrder.LITTLE_ENDIAN);

    private ByteArrayAccess() {
    }

    public static int readBig16(byte[] bytes, int offset) {
        return Short.toUnsignedInt((short) BIG_SHORT.get(bytes, offset));
    }

    public static int readBig32(byte[] bytes, int offset) {
        return (int) BIG_INT.get(bytes, offset);
    }

    public static int readLittle16(byte[] bytes, int offset) {
        return Short.toUnsignedInt((short) LITTLE_SHORT.get(bytes, offset));
    }

    public static int readLittle32(byte[] bytes, int offset) {
        return (int) LITTLE_INT.get(bytes, offset);
    }

    public static void writeBig16(byte[] bytes, int offset, int value) {
        BIG_SHORT.set(bytes, offset, (short) value);
    }

    public static void writeBig32(byte[] bytes, int offset, int value) {
        BIG_INT.set(bytes, offset, value);
    }

    public static void writeLittle16(byte[] bytes, int offset, int value) {
        LITTLE_SHORT.set(bytes, offset, (short) value);
    }

    public static void writeLittle32(byte[] bytes, int offset, int value) {
        LITTLE_INT.set(bytes, offset, value);
    }
}
