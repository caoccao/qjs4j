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

/** Unaligned byte-array operands. VM bytecode is big-endian and RegExp bytecode is little-endian. */
public final class ByteArrayAccess {
    private ByteArrayAccess() {
    }

    private static void checkWriteRange(byte[] bytes, int offset, int width) {
        if (offset < 0 || offset > bytes.length - width) {
            throw new IndexOutOfBoundsException("Invalid byte-array offset: " + offset);
        }
    }

    public static int readBig16(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) << 8 | (bytes[offset + 1] & 0xFF);
    }

    public static int readBig32(byte[] bytes, int offset) {
        return readBig16(bytes, offset) << 16 | readBig16(bytes, offset + 2);
    }

    public static int readLittle16(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | (bytes[offset + 1] & 0xFF) << 8;
    }

    public static int readLittle32(byte[] bytes, int offset) {
        return readLittle16(bytes, offset) | readLittle16(bytes, offset + 2) << 16;
    }

    public static void writeBig16(byte[] bytes, int offset, int value) {
        checkWriteRange(bytes, offset, 2);
        bytes[offset] = (byte) (value >>> 8);
        bytes[offset + 1] = (byte) value;
    }

    public static void writeBig32(byte[] bytes, int offset, int value) {
        checkWriteRange(bytes, offset, 4);
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }

    public static void writeLittle16(byte[] bytes, int offset, int value) {
        checkWriteRange(bytes, offset, 2);
        bytes[offset] = (byte) value;
        bytes[offset + 1] = (byte) (value >>> 8);
    }

    public static void writeLittle32(byte[] bytes, int offset, int value) {
        checkWriteRange(bytes, offset, 4);
        bytes[offset] = (byte) value;
        bytes[offset + 1] = (byte) (value >>> 8);
        bytes[offset + 2] = (byte) (value >>> 16);
        bytes[offset + 3] = (byte) (value >>> 24);
    }
}
