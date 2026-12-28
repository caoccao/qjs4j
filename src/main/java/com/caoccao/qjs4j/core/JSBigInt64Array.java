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

import java.math.BigInteger;

/**
 * Represents a JavaScript BigInt64Array. 64-bit signed integer array.
 */
public final class JSBigInt64Array extends JSTypedArray {
    public static final int BYTES_PER_ELEMENT = 8;
    public static final String NAME = "BigInt64Array";

    /**
     * Create a BigInt64Array view on an existing buffer.
     */
    public JSBigInt64Array(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length) {
        super(context, buffer, byteOffset, length, JSTypedArrayKind.BIGINT64);
    }

    /**
     * Create a BigInt64Array with a new buffer.
     */
    public JSBigInt64Array(JSContext context, long length) {
        super(context, length, JSTypedArrayKind.BIGINT64);
    }

    @Override
    protected void integerIndexedElementSet(long index, JSValue value) {
        setIndexedBigInt(index, value);
    }

    @Override
    double readElement(JSByteBuffer buffer, long index) {
        return buffer.getLong(index * BYTES_PER_ELEMENT);
    }

    @Override
    JSValue readJSElement(JSByteBuffer buffer, long index) {
        return new JSBigInt(BigInteger.valueOf(buffer.getLong(index * BYTES_PER_ELEMENT)));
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
        return JSTypedArrayKind.BIGINT64.create(context, args);
    }
}
