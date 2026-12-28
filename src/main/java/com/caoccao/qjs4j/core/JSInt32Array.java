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
 * Represents a JavaScript Int32Array. 32-bit signed integer array.
 */
public final class JSInt32Array extends JSTypedArray {
    public static final int BYTES_PER_ELEMENT = 4;
    public static final String NAME = "Int32Array";

    /**
     * Create an Int32Array view on an existing buffer.
     */
    public JSInt32Array(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length) {
        super(context, buffer, byteOffset, length, JSTypedArrayKind.INT32);
    }

    /**
     * Create an Int32Array with a new buffer.
     */
    public JSInt32Array(JSContext context, long length) {
        super(context, length, JSTypedArrayKind.INT32);
    }

    @Override
    double readElement(JSByteBuffer buffer, long index) {
        return buffer.getInt(index * BYTES_PER_ELEMENT);
    }

    @Override
    void writeElement(JSByteBuffer buffer, long index, double value) {
        buffer.putInt(index * BYTES_PER_ELEMENT, JSTypeConversions.toInt32(value));
    }

    public static JSObject create(JSContext context, JSValue... args) {
        return JSTypedArrayKind.INT32.create(context, args);
    }
}
