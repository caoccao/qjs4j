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
import com.caoccao.qjs4j.utils.Float16;

/**
 * Represents a JavaScript Float16Array. 16-bit half-precision floating point array.
 */
public final class JSFloat16Array extends JSTypedArray {
    public static final int BYTES_PER_ELEMENT = 2;
    public static final String NAME = "Float16Array";

    /**
     * Create a Float16Array view on an existing buffer.
     */
    public JSFloat16Array(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length) {
        super(context, buffer, byteOffset, length, JSTypedArrayKind.FLOAT16);
    }

    /**
     * Create a Float16Array with a new buffer.
     */
    public JSFloat16Array(JSContext context, long length) {
        super(context, length, JSTypedArrayKind.FLOAT16);
    }

    @Override
    double readElement(JSByteBuffer buffer, long index) {
        short halfFloat = buffer.getShort(index * BYTES_PER_ELEMENT);
        return Float16.toFloat(halfFloat);
    }

    @Override
    void writeElement(JSByteBuffer buffer, long index, double value) {
        buffer.putShort(index * BYTES_PER_ELEMENT, Float16.toHalf(value));
    }

    public static JSObject create(JSContext context, JSValue... args) {
        return JSTypedArrayKind.FLOAT16.create(context, args);
    }
}
