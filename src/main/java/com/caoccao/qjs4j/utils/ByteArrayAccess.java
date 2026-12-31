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

/** Unaligned little-endian operands for VM bytecode, RegExp bytecode, and array-buffer atomics. */
public final class ByteArrayAccess {
    private ByteArrayAccess() {
    }

    private static void checkWriteRange(byte[] bytes, int offset, int width) {
        if (offset < 0 || offset > bytes.length - width) {
            throw new IndexOutOfBoundsException("Invalid byte-array offset: " + offset);
        }
    }

    public static int read16(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | (bytes[offset + 1] & 0xFF) << 8;
    }

    public static int read32(byte[] bytes, int offset) {
        return read16(bytes, offset) | read16(bytes, offset + 2) << 16;
    }

    public static long read64(byte[] bytes, int offset) {
        return (read32(bytes, offset) & 0xFFFFFFFFL) | ((long) read32(bytes, offset + 4) << 32);
    }

    public static void write16(byte[] bytes, int offset, int value) {
        checkWriteRange(bytes, offset, 2);
        bytes[offset] = (byte) value;
        bytes[offset + 1] = (byte) (value >>> 8);
    }

    public static void write32(byte[] bytes, int offset, int value) {
        checkWriteRange(bytes, offset, 4);
        bytes[offset] = (byte) value;
        bytes[offset + 1] = (byte) (value >>> 8);
        bytes[offset + 2] = (byte) (value >>> 16);
        bytes[offset + 3] = (byte) (value >>> 24);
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
        checkWriteRange(bytes, offset, Long.BYTES);
        write32(bytes, offset, (int) value);
        write32(bytes, offset + Integer.BYTES, (int) (value >>> Integer.SIZE));
    }
}
