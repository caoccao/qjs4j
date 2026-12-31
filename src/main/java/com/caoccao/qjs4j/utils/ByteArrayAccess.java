/*
 * Copyright (c) 2025-2027. caoccao.com Sam Cao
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

/**
 * Unaligned 16-, 32- and 64-bit values in a byte array, little-endian: the operands of VM and RegExp bytecode, the
 * elements {@code Atomics} reads and writes in an array buffer, and the words a search compares. One order for every
 * internal format, the one QuickJS's bytecode has on the hosts it runs on, so an operand reads the same whichever
 * format it is in, and the hosts Java runs on read it without swapping bytes.
 */
public final class ByteArrayAccess {
    private static final VarHandle INT = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle SHORT = MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.LITTLE_ENDIAN);

    private ByteArrayAccess() {
    }

    /**
     * Read an unsigned 16-bit value.
     *
     * @param bytes
     *            the bytes
     * @param offset
     *            the offset of its first byte
     * @return the value, from 0 to 65535
     */
    public static int read16(byte[] bytes, int offset) {
        return Short.toUnsignedInt((short) SHORT.get(bytes, offset));
    }

    /**
     * Read a 32-bit value.
     *
     * @param bytes
     *            the bytes
     * @param offset
     *            the offset of its first byte
     * @return the value
     */
    public static int read32(byte[] bytes, int offset) {
        return (int) INT.get(bytes, offset);
    }

    /**
     * Read a 64-bit value.
     *
     * @param bytes
     *            the bytes
     * @param offset
     *            the offset of its first byte
     * @return the value
     */
    public static long read64(byte[] bytes, int offset) {
        return (long) LONG.get(bytes, offset);
    }

    /**
     * Write the low 16 bits of a value.
     *
     * @param bytes
     *            the bytes
     * @param offset
     *            the offset of its first byte
     * @param value
     *            the value
     */
    public static void write16(byte[] bytes, int offset, int value) {
        SHORT.set(bytes, offset, (short) value);
    }

    /**
     * Write a 32-bit value.
     *
     * @param bytes
     *            the bytes
     * @param offset
     *            the offset of its first byte
     * @param value
     *            the value
     */
    public static void write32(byte[] bytes, int offset, int value) {
        INT.set(bytes, offset, value);
    }

    /**
     * Write a 64-bit value.
     *
     * @param bytes
     *            the bytes
     * @param offset
     *            the offset of its first byte
     * @param value
     *            the value
     */
    public static void write64(byte[] bytes, int offset, long value) {
        LONG.set(bytes, offset, value);
    }
}
