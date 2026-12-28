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
 * Represents a JavaScript Float64Array. 64-bit floating point array.
 */
public final class JSFloat64Array extends JSTypedArray {
    public static final int BYTES_PER_ELEMENT = 8;
    public static final String NAME = "Float64Array";

    /**
     * Create a Float64Array view on an existing buffer.
     */
    public JSFloat64Array(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length) {
        super(context, buffer, byteOffset, length, JSTypedArrayKind.FLOAT64);
    }

    /**
     * Create a Float64Array with a new buffer.
     */
    public JSFloat64Array(JSContext context, long length) {
        super(context, length, JSTypedArrayKind.FLOAT64);
    }

    @Override
    double readElement(JSByteBuffer buffer, long index) {
        return buffer.getDouble(index * BYTES_PER_ELEMENT);
    }

    @Override
    void writeElement(JSByteBuffer buffer, long index, double value) {
        buffer.putDouble(index * BYTES_PER_ELEMENT, value);
    }

    public static JSObject create(JSContext context, JSValue... args) {
        return JSTypedArrayKind.FLOAT64.create(context, args);
    }
}
