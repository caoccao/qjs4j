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

package com.caoccao.qjs4j.core.buffer;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.utils.Float16;

import java.math.BigInteger;
import java.util.List;

/** Intrinsic metadata for the concrete typed arrays. */
public enum JSTypedArrayKind {
    /** Signed 64-bit BigInt elements. */
    BIGINT64(JSBigInt64Array.NAME, JSBigInt64Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_BIGINT64,
            JSContext::createJSBigInt64Array, JSContext::createJSBigInt64Array, JSBigInt64Array::new, true, true),
    /** Unsigned 64-bit BigInt elements. */
    BIGUINT64(JSBigUint64Array.NAME, JSBigUint64Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_BIGUINT64,
            JSContext::createJSBigUint64Array, JSContext::createJSBigUint64Array, JSBigUint64Array::new, true, false),
    /** Half-precision floating-point elements. */
    FLOAT16(JSFloat16Array.NAME, JSFloat16Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_FLOAT16,
            JSContext::createJSFloat16Array, JSContext::createJSFloat16Array, JSFloat16Array::new, false, false),
    /** Single-precision floating-point elements. */
    FLOAT32(JSFloat32Array.NAME, JSFloat32Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_FLOAT32,
            JSContext::createJSFloat32Array, JSContext::createJSFloat32Array, JSFloat32Array::new, false, false),
    /** Double-precision floating-point elements. */
    FLOAT64(JSFloat64Array.NAME, JSFloat64Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_FLOAT64,
            JSContext::createJSFloat64Array, JSContext::createJSFloat64Array, JSFloat64Array::new, false, false),
    /** Signed 16-bit integers. */
    INT16(JSInt16Array.NAME, JSInt16Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_INT16,
            JSContext::createJSInt16Array, JSContext::createJSInt16Array, JSInt16Array::new, true, false),
    /** Signed 32-bit integers. */
    INT32(JSInt32Array.NAME, JSInt32Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_INT32,
            JSContext::createJSInt32Array, JSContext::createJSInt32Array, JSInt32Array::new, true, true),
    /** Signed 8-bit integers. */
    INT8(JSInt8Array.NAME, JSInt8Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_INT8,
            JSContext::createJSInt8Array, JSContext::createJSInt8Array, JSInt8Array::new, true, false),
    /** Unsigned 16-bit integers. */
    UINT16(JSUint16Array.NAME, JSUint16Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_UINT16,
            JSContext::createJSUint16Array, JSContext::createJSUint16Array, JSUint16Array::new, true, false),
    /** Unsigned 32-bit integers. */
    UINT32(JSUint32Array.NAME, JSUint32Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_UINT32,
            JSContext::createJSUint32Array, JSContext::createJSUint32Array, JSUint32Array::new, true, false),
    /** Unsigned 8-bit integers. */
    UINT8(JSUint8Array.NAME, JSUint8Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_UINT8,
            JSContext::createJSUint8Array, JSContext::createJSUint8Array, JSUint8Array::new, true, false),
    /** Unsigned 8-bit elements with clamping on writes. */
    UINT8_CLAMPED(JSUint8ClampedArray.NAME, JSUint8ClampedArray.BYTES_PER_ELEMENT,
            JSConstructorType.TYPED_ARRAY_UINT8_CLAMPED, JSContext::createJSUint8ClampedArray,
            JSContext::createJSUint8ClampedArray, JSUint8ClampedArray::new, false, false);

    /** Global property insertion order is observable through Reflect.ownKeys(globalThis). */
    public static final List<JSTypedArrayKind> INSTALLATION_ORDER = List.of(INT8, UINT8, UINT8_CLAMPED, INT16, UINT16,
            INT32, UINT32, FLOAT16, FLOAT32, FLOAT64, BIGINT64, BIGUINT64);
    private final LengthFactory arrays;
    public final boolean atomic;
    private final ViewFactory bufferViews;
    public final int bytesPerElement;
    public final JSNativeCallback callback;
    public final String name;
    public final String objectTag;
    private final ViewFactory rawViews;
    public final JSConstructorType type;
    public final boolean waitable;

    JSTypedArrayKind(String name, int bytesPerElement, JSConstructorType type, LengthFactory arrays,
            ViewFactory bufferViews, ViewFactory rawViews, boolean atomic, boolean waitable) {
        this.name = name;
        this.objectTag = "[object " + name + "]";
        this.bytesPerElement = bytesPerElement;
        this.type = type;
        this.arrays = arrays;
        this.bufferViews = bufferViews;
        this.rawViews = rawViews;
        this.callback = (context, thisArg, args) -> create(context, args);
        this.atomic = atomic;
        this.waitable = waitable;
    }

    private JSTypedArray allocate(JSContext context, long length) {
        return arrays.create(context, length);
    }

    public JSTypedArray create(JSContext context, JSValue[] args) {
        if (args.length == 0) {
            return allocate(context, 0);
        }
        JSValue source = normalizeConstructorSource(context, args[0]);
        if (context.hasPendingException()) {
            return null;
        }
        if (source instanceof IJSArrayBuffer buffer) {
            long offset = args.length < 2 ? 0 : resolveAndValidateByteOffset(context, args[1], bytesPerElement, name);
            if (context.hasPendingException()) {
                return null;
            }
            long count = args.length < 3 || args[2] instanceof JSUndefined
                    ? -1
                    : toTypedArrayIndex(context, args[2], bytesPerElement);
            return context.hasPendingException() ? null : view(context, buffer, offset, count);
        }
        if (source instanceof JSNumber) {
            return allocate(context, toTypedArrayIndex(context, source, bytesPerElement));
        }
        long count;
        if (source instanceof JSTypedArray array) {
            if (array.isOutOfBounds()) {
                return context.rejectTypeError("source TypedArray is out of bounds");
            }
            count = array.getLength();
        } else if (source instanceof JSArray array) {
            count = toTypedArrayLength(array.getLength(), bytesPerElement);
        } else if (source instanceof JSObject object) {
            // InitializeTypedArrayFromArrayLike reads the length once.
            count = toTypedArrayLength(context, object.get(JSPropertyKey.LENGTH), bytesPerElement);
            JSTypedArray result = allocate(context, count);
            result.setElements(object, 0, count);
            return result;
        } else {
            return allocate(context, toTypedArrayLength(context, source, bytesPerElement));
        }
        JSTypedArray result = allocate(context, count);
        result.setArray(source, 0);
        return result;
    }

    public JSTypedArray createRawView(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length) {
        return rawViews.create(context, buffer, byteOffset, length);
    }

    /** Whether the elements are floating-point numbers, which have two zeros and many NaNs. */
    public boolean isFloatingPoint() {
        return this == FLOAT16 || this == FLOAT32 || this == FLOAT64;
    }

    /**
     * Whether an element of this kind can equal a BigInt.
     *
     * @param value
     *            the BigInt
     * @return false for the element kinds that hold numbers
     */
    public boolean represents(BigInteger value) {
        return switch (this) {
            case BIGINT64 -> value.bitLength() < Long.SIZE;
            case BIGUINT64 -> value.signum() >= 0 && value.bitLength() <= Long.SIZE;
            default -> false;
        };
    }

    /**
     * Whether an element of this kind can equal a number: no conversion is needed to store it, except that an integer
     * element has one zero.
     *
     * @param value
     *            the number
     * @return false for NaN, and for the element kinds that hold BigInts
     */
    public boolean represents(double value) {
        return switch (this) {
            case INT8 -> (byte) value == value;
            case UINT8, UINT8_CLAMPED -> ((int) value & 0xFF) == value;
            case INT16 -> (short) value == value;
            case UINT16 -> ((int) value & 0xFFFF) == value;
            case INT32 -> (int) value == value;
            case UINT32 -> ((long) value & 0xFFFF_FFFFL) == value;
            case FLOAT16 -> Float16.toFloat(Float16.toHalf(value)) == value;
            case FLOAT32 -> (float) value == value;
            case FLOAT64 -> !Double.isNaN(value);
            case BIGINT64, BIGUINT64 -> false;
        };
    }

    /**
     * The bits of the element that stores a number this kind can {@linkplain #represents(double) represent}.
     *
     * @param value
     *            the number
     * @return the bits, zero-extended
     */
    public long toBits(double value) {
        return switch (this) {
            case INT8, UINT8, UINT8_CLAMPED -> (long) value & 0xFFL;
            case INT16, UINT16 -> (long) value & 0xFFFFL;
            case INT32, UINT32 -> (long) value & 0xFFFF_FFFFL;
            case FLOAT16 -> Short.toUnsignedLong(Float16.toHalf(value));
            case FLOAT32 -> Integer.toUnsignedLong(Float.floatToRawIntBits((float) value));
            case FLOAT64 -> Double.doubleToRawLongBits(value);
            case BIGINT64, BIGUINT64 -> (long) value;
        };
    }

    private JSTypedArray view(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length) {
        return bufferViews.create(context, buffer, byteOffset, length);
    }

    /** Store the low bits for integer elements, or the rounded value for floating-point elements. */
    public void writeNumber(JSByteBuffer buffer, long index, double value) {
        long offset = index * bytesPerElement;
        switch (this) {
            case INT8, UINT8 -> buffer.put(offset, (byte) JSTypeConversions.toInt32(value));
            case INT16, UINT16 -> buffer.putShort(offset, (short) JSTypeConversions.toInt32(value));
            case INT32, UINT32 -> buffer.putInt(offset, JSTypeConversions.toInt32(value));
            case UINT8_CLAMPED -> buffer.put(offset, (byte) JSTypeConversions.toUint8Clamp(value));
            case FLOAT16 -> buffer.putShort(offset, Float16.toHalf(value));
            case FLOAT32 -> buffer.putFloat(offset, (float) value);
            case FLOAT64 -> buffer.putDouble(offset, value);
            case BIGINT64, BIGUINT64 -> buffer.putLong(offset, (long) value);
        }
    }

    /**
     * TypedArray constructor source normalization for object arguments.
     *
     * <p>
     * If @@iterator exists and is callable, constructors must consume the iterable. If @@iterator exists but is not
     * callable, throw TypeError. If absent/nullish, keep array-like semantics.
     * </p>
     */
    private static JSValue normalizeConstructorSource(JSContext context, JSValue source) {
        if (!(source instanceof JSObject sourceObject) || source instanceof JSTypedArray
                || source instanceof IJSArrayBuffer) {
            return source;
        }

        // An engine iterator is iterated like any other iterable, through the next its record reads, and the method
        // read here is the one called: a getter for it runs once.
        JSValue iteratorMethod = sourceObject.get(JSPropertyKey.SYMBOL_ITERATOR);
        if (context.hasPendingException()) {
            return source;
        }
        if (JSTypeChecking.isNullish(iteratorMethod)) {
            return source;
        }
        if (!JSTypeChecking.isCallable(iteratorMethod)) {
            context.throwTypeError("TypedArray's constructor requires that the property of the first argument, "
                    + "items[Symbol.iterator], when exists, be a function");
            return source;
        }

        JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIteratorFromMethod(context, source,
                iteratorMethod);
        JSArray iterableValues = iterator == null ? null : iterator.toList(context);
        return iterableValues == null ? source : iterableValues;
    }

    /**
     * ES2024 InitializeTypedArrayFromArrayBuffer steps 2-3: Resolve byteOffset via ToIndex, then check alignment before
     * ToIndex(length). Returns the validated byteOffset, or -1 if a pending exception was set.
     */
    private static long resolveAndValidateByteOffset(JSContext context, JSValue value, int bytesPerElement,
            String typedArrayName) {
        long byteOffset = toTypedArrayByteOffset(context, value);
        if (context.hasPendingException()) {
            return -1;
        }
        if (bytesPerElement > 1 && byteOffset % bytesPerElement != 0) {
            context.throwRangeError(
                    "start offset of " + typedArrayName + " should be a multiple of " + bytesPerElement);
            return -1;
        }
        return byteOffset;
    }

    private static long toTypedArrayByteOffset(JSContext context, JSValue value) {
        long offset = JSTypeConversions.toIndex(context, value);
        if (offset > JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH) {
            throw new JSRangeErrorException("invalid offset");
        }
        return offset;
    }

    private static long toTypedArrayIndex(JSContext context, JSValue value, int bytesPerElement) {
        long length;
        try {
            length = JSTypeConversions.toIndex(context, value);
        } catch (JSRangeErrorException notAnIndex) {
            throw new JSRangeErrorException("Invalid typed array length: " + JSCall.describeValue(value));
        }
        return toTypedArrayLength(length, bytesPerElement);
    }

    private static long toTypedArrayLength(JSContext context, JSValue value, int bytesPerElement) {
        return toTypedArrayLength(JSTypeConversions.toLength(context, JSTypeConversions.toNumber(context, value)),
                bytesPerElement);
    }

    private static long toTypedArrayLength(long length, int bytesPerElement) {
        if (length < 0 || length > JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH) {
            throw new JSRangeErrorException("invalid length");
        }
        if (length > JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH / (long) bytesPerElement) {
            throw new JSRangeErrorException("invalid array buffer length");
        }
        return length;
    }

    @FunctionalInterface
    private interface LengthFactory {
        JSTypedArray create(JSContext context, long length);
    }

    @FunctionalInterface
    private interface ViewFactory {
        JSTypedArray create(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length);
    }
}
