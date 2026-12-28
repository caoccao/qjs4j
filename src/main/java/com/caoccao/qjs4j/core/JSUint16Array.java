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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.buffer.JSTypedArrayKind;

/**
 * Represents a JavaScript Uint16Array. 16-bit unsigned integer array.
 */
public final class JSUint16Array extends JSTypedArray {
    public static final int BYTES_PER_ELEMENT = 2;
    public static final String NAME = "Uint16Array";

    /**
     * Create a Uint16Array view on an existing buffer.
     */
    public JSUint16Array(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length) {
        super(context, buffer, byteOffset, length, JSTypedArrayKind.UINT16);
    }

    /**
     * Create a Uint16Array with a new buffer.
     */
    public JSUint16Array(JSContext context, long length) {
        super(context, length, JSTypedArrayKind.UINT16);
    }

    @Override
    double readElement(JSByteBuffer buffer, long index) {
        return buffer.getShort(index * BYTES_PER_ELEMENT) & 0xFFFF; // Convert to unsigned
    }

    @Override
    void writeElement(JSByteBuffer buffer, long index, double value) {
        buffer.putShort(index * BYTES_PER_ELEMENT, (short) JSTypeConversions.toInt32(value));
    }

    public static JSObject create(JSContext context, JSValue... args) {
        return JSTypedArrayKind.UINT16.create(context, args);
    }
}
