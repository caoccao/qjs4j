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
 * Represents a JavaScript BigUint64Array. 64-bit unsigned integer array.
 */
public final class JSBigUint64Array extends JSTypedArray {
    public static final int BYTES_PER_ELEMENT = 8;
    public static final String NAME = "BigUint64Array";

    /**
     * Create a BigUint64Array view on an existing buffer.
     */
    public JSBigUint64Array(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length) {
        super(context, buffer, byteOffset, length, JSTypedArrayKind.BIGUINT64);
    }

    /**
     * Create a BigUint64Array with a new buffer.
     */
    public JSBigUint64Array(JSContext context, long length) {
        super(context, length, JSTypedArrayKind.BIGUINT64);
    }

    @Override
    protected void integerIndexedElementSet(long index, JSValue value) {
        setIndexedBigInt(index, value);
    }

    @Override
    double readElement(JSByteBuffer buffer, long index) {
        long value = buffer.getLong(index * BYTES_PER_ELEMENT);
        // Convert unsigned long to double (may lose precision for very large values)
        return Long.compareUnsigned(value, 0) < 0
                ? (double) (value & Long.MAX_VALUE) + Math.pow(2, 63)
                : (double) value;
    }

    @Override
    JSValue readJSElement(JSByteBuffer buffer, long index) {
        return JSBigInt.fromUnsignedLong(buffer.getLong(index * BYTES_PER_ELEMENT));
    }

    @Override
    protected void setJSElement(long index, JSValue value) {
        setBigIntElement(index, value);
    }

    @Override
    void writeElement(JSByteBuffer buffer, long index, double value) {
        buffer.putLong(index * BYTES_PER_ELEMENT, (long) value);
    }

    public static JSObject create(JSContext context, JSValue... args) {
        return JSTypedArrayKind.BIGUINT64.create(context, args);
    }
}
