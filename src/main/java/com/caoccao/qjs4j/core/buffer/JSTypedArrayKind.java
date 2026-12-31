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
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.utils.Float16;

import java.math.BigInteger;
import java.util.List;

/** Intrinsic metadata for the concrete typed arrays. */
public enum JSTypedArrayKind {
    /** Signed 64-bit BigInt elements. */
    BIGINT64(JSBigInt64Array.NAME, JSBigInt64Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_BIGINT64,
            JSContext::createJSBigInt64Array, JSContext::createJSBigInt64Array, JSBigInt64Array::new, true, true, null),
    /** Unsigned 64-bit BigInt elements. */
    BIGUINT64(JSBigUint64Array.NAME, JSBigUint64Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_BIGUINT64,
            JSContext::createJSBigUint64Array, JSContext::createJSBigUint64Array, JSBigUint64Array::new, true, false,
            null),
    /** Half-precision floating-point elements. */
    FLOAT16(JSFloat16Array.NAME, JSFloat16Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_FLOAT16,
            JSContext::createJSFloat16Array, JSContext::createJSFloat16Array, JSFloat16Array::new, false, false,
            NumberFunction.unary(value -> Float16.toFloat(Float16.toHalf(value)))),
    /** Single-precision floating-point elements. */
    FLOAT32(JSFloat32Array.NAME, JSFloat32Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_FLOAT32,
            JSContext::createJSFloat32Array, JSContext::createJSFloat32Array, JSFloat32Array::new, false, false,
            NumberFunction.unary(value -> (float) value)),
    /** Double-precision floating-point elements. */
    FLOAT64(JSFloat64Array.NAME, JSFloat64Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_FLOAT64,
            JSContext::createJSFloat64Array, JSContext::createJSFloat64Array, JSFloat64Array::new, false, false,
            NumberFunction.CONVERSION),
    /** Signed 16-bit integers. */
    INT16(JSInt16Array.NAME, JSInt16Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_INT16,
            JSContext::createJSInt16Array, JSContext::createJSInt16Array, JSInt16Array::new, true, false,
            NumberFunction.integer((int value) -> (short) value)),
    /** Signed 32-bit integers. */
    INT32(JSInt32Array.NAME, JSInt32Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_INT32,
            JSContext::createJSInt32Array, JSContext::createJSInt32Array, JSInt32Array::new, true, true,
            NumberFunction.integer((int value) -> value)),
    /** Signed 8-bit integers. */
    INT8(JSInt8Array.NAME, JSInt8Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_INT8,
            JSContext::createJSInt8Array, JSContext::createJSInt8Array, JSInt8Array::new, true, false,
            NumberFunction.integer((int value) -> (byte) value)),
    /** Unsigned 16-bit integers. */
    UINT16(JSUint16Array.NAME, JSUint16Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_UINT16,
            JSContext::createJSUint16Array, JSContext::createJSUint16Array, JSUint16Array::new, true, false,
            NumberFunction.integer((int value) -> value & 0xFFFF)),
    /** Unsigned 32-bit integers. */
    UINT32(JSUint32Array.NAME, JSUint32Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_UINT32,
            JSContext::createJSUint32Array, JSContext::createJSUint32Array, JSUint32Array::new, true, false,
            NumberFunction.unary(value -> Integer.toUnsignedLong(JSTypeConversions.toInt32(value)))),
    /** Unsigned 8-bit integers. */
    UINT8(JSUint8Array.NAME, JSUint8Array.BYTES_PER_ELEMENT, JSConstructorType.TYPED_ARRAY_UINT8,
            JSContext::createJSUint8Array, JSContext::createJSUint8Array, JSUint8Array::new, true, false,
            NumberFunction.integer((int value) -> value & 0xFF)),
    /** Unsigned 8-bit elements with clamping on writes. */
    UINT8_CLAMPED(JSUint8ClampedArray.NAME, JSUint8ClampedArray.BYTES_PER_ELEMENT,
            JSConstructorType.TYPED_ARRAY_UINT8_CLAMPED, JSContext::createJSUint8ClampedArray,
            JSContext::createJSUint8ClampedArray, JSUint8ClampedArray::new, false, false,
            NumberFunction.unary(JSTypeConversions::toUint8Clamp));

    /** Global property insertion order is observable through Reflect.ownKeys(globalThis). */
    public static final List<JSTypedArrayKind> INSTALLATION_ORDER = List.of(UINT8, INT8, UINT16, INT16, UINT32, INT32,
            BIGUINT64, BIGINT64, UINT8_CLAMPED, FLOAT32, FLOAT64, FLOAT16);
    private final LengthFactory arrays;
    public final boolean atomic;
    private final ViewFactory bufferViews;
    public final int bytesPerElement;
    public final JSNativeCallback callback;
    /** What an element reads as after a store of a number, or null for a BigInt. */
    public final NumberFunction conversion;
    public final String name;
    private final ViewFactory rawViews;
    public final JSConstructorType type;
    public final boolean waitable;

    JSTypedArrayKind(String name, int bytesPerElement, JSConstructorType type, LengthFactory arrays,
            ViewFactory bufferViews, ViewFactory rawViews, boolean atomic, boolean waitable,
            NumberFunction conversion) {
        this.name = name;
        this.bytesPerElement = bytesPerElement;
        this.type = type;
        this.arrays = arrays;
        this.bufferViews = bufferViews;
        this.rawViews = rawViews;
        this.callback = (context, thisArg, args) -> create(context, args);
        this.atomic = atomic;
        this.waitable = waitable;
        this.conversion = conversion;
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
            return createView(context, buffer, JSValue.argumentOrUndefined(args, 1),
                    JSValue.argumentOrUndefined(args, 2));
        }
        long count;
        if (source instanceof JSTypedArray array) {
            if (array.isOutOfBounds()) {
                return context.rejectTypeError(BuiltinErrors.describeInvalidView("Construct"));
            }
            if (array.hasBigIntElements() != (this == BIGINT64 || this == BIGUINT64)) {
                return context.rejectTypeError("Cannot mix BigInt and other types, use explicit conversions");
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
            long length = JSTypeConversions.toIndexOrNegative(context, source);
            if (context.hasPendingException()) {
                return null;
            }
            if (length < 0 || length > maxLength()) {
                return context.rejectRangeError(JSTypedArray.describeInvalidLength(JSCall.describeValue(source)));
            }
            return allocate(context, length);
        }
        JSTypedArray result = allocate(context, count);
        result.setArray(source, 0);
        return result;
    }

    public JSTypedArray createRawView(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length) {
        return rawViews.create(context, buffer, byteOffset, length);
    }

    /**
     * InitializeTypedArrayFromArrayBuffer (ES2024 23.2.5.1.3). The errors name the arguments as the script passed them.
     */
    private JSTypedArray createView(JSContext context, IJSArrayBuffer buffer, JSValue offsetValue,
            JSValue lengthValue) {
        long offset = JSTypeConversions.toIndexOrNegative(context, offsetValue);
        if (context.hasPendingException()) {
            return null;
        }
        if (offset < 0) {
            return context.rejectRangeError(JSTypedArray.describeInvalidOffset(JSCall.describeValue(offsetValue)));
        }
        if (offset % bytesPerElement != 0) {
            return context.rejectRangeError("start offset of " + name + " should be a multiple of " + bytesPerElement);
        }
        boolean toEnd = lengthValue instanceof JSUndefined;
        long count = JSTypeConversions.toIndexOrNegative(context, lengthValue);
        if (context.hasPendingException()) {
            return null;
        }
        if (count >= 0 && buffer.isDetached()) {
            return context.rejectTypeError(BuiltinErrors.describeDetached("Construct"));
        }
        long available = buffer.getByteLength() - offset;
        if (toEnd) {
            if (!buffer.supportsLengthTracking() && buffer.getByteLength() % bytesPerElement != 0) {
                return context
                        .rejectRangeError("byte length of " + name + " should be a multiple of " + bytesPerElement);
            }
            if (available < 0) {
                return context.rejectRangeError(JSTypedArray.describeInvalidOffset(JSCall.describeValue(offsetValue)));
            }
        } else if (count < 0 || count > maxLength() || count * bytesPerElement > available) {
            return context.rejectRangeError(JSTypedArray.describeInvalidLength(JSCall.describeValue(lengthValue)));
        }
        return view(context, buffer, offset, toEnd ? -1 : count);
    }

    /** Whether the elements are floating-point numbers, which have two zeros and many NaNs. */
    public boolean isFloatingPoint() {
        return this == FLOAT16 || this == FLOAT32 || this == FLOAT64;
    }

    private long maxLength() {
        return JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH / bytesPerElement;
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

    private static long toTypedArrayLength(JSContext context, JSValue value, int bytesPerElement) {
        return toTypedArrayLength(JSTypeConversions.toLength(context, JSTypeConversions.toNumber(context, value)),
                bytesPerElement);
    }

    private static long toTypedArrayLength(long length, int bytesPerElement) {
        if (length < 0 || length > JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH / (long) bytesPerElement) {
            throw new JSRangeErrorException(JSTypedArray.describeInvalidLength(String.valueOf(length)));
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
