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

import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSTypeErrorException;
import com.caoccao.qjs4j.utils.Float16;

import java.nio.ByteOrder;

/**
 * Represents a JavaScript DataView object. Based on ES2020 DataView specification.
 * <p>
 * DataView provides a low-level interface for reading and writing multiple number types in an ArrayBuffer.
 */
public final class JSDataView extends JSObject {
    /** What V8 calls the operation in the constructor's errors for a detached buffer. */
    private static final String CONSTRUCTOR = "DataView constructor";
    public static final String NAME = "DataView";
    /** The text of the RangeError for an access outside the view. */
    public static final String OFFSET_OUT_OF_BOUNDS = "Offset is outside the bounds of the DataView";
    private final IJSArrayBuffer buffer;
    private final long byteLength;
    private final long byteOffset;
    private final boolean lengthTracking;

    /**
     * Create a DataView for the entire buffer.
     */
    public JSDataView(JSContext context, IJSArrayBuffer buffer) {
        this(context, buffer, 0, buffer.getByteLength());
    }

    /**
     * Create a DataView for a portion of the buffer.
     */
    public JSDataView(JSContext context, IJSArrayBuffer buffer, long byteOffset, long byteLength) {
        this(context, buffer, byteOffset, byteLength, false);
    }

    /**
     * Create a DataView with optional length-tracking semantics on resizable/growable buffers.
     */
    public JSDataView(JSContext context, IJSArrayBuffer buffer, long byteOffset, long byteLength,
            boolean lengthTracking) {
        super(context);
        if (buffer == null || buffer.isDetached()) {
            throw new JSTypeErrorException(BuiltinErrors.describeDetached(CONSTRUCTOR));
        }
        if (byteOffset < 0 || byteOffset > buffer.getByteLength()) {
            throw new JSRangeErrorException(JSTypedArray.describeInvalidOffset(String.valueOf(byteOffset)));
        }
        if (byteLength < 0) {
            throw new JSRangeErrorException(describeInvalidLength(byteLength));
        }
        // Subtract rather than add: a Java caller can pass a length near Long.MAX_VALUE that ToIndex never produces.
        if (!lengthTracking && byteLength > buffer.getByteLength() - byteOffset) {
            throw new JSRangeErrorException(describeInvalidLength(byteLength));
        }

        this.buffer = buffer;
        this.byteOffset = byteOffset;
        this.byteLength = byteLength;
        this.lengthTracking = lengthTracking;
    }

    private void checkOffset(long offset, int size) {
        if (buffer.isDetached()) {
            throw new JSTypeErrorException("ArrayBuffer is detached");
        }
        if (isOutOfBounds()) {
            throw new JSTypeErrorException("DataView is out of bounds");
        }
        long effectiveByteLength = getByteLength();
        if (offset < 0 || offset > effectiveByteLength - size) {
            throw new JSRangeErrorException(OFFSET_OUT_OF_BOUNDS);
        }
    }

    public JSBigInt getBigInt64(long byteOffset, boolean littleEndian) {
        return new JSBigInt(getInt64(byteOffset, littleEndian));
    }

    public JSBigInt getBigUint64(long byteOffset, boolean littleEndian) {
        return JSBigInt.fromUnsignedLong(getInt64(byteOffset, littleEndian));
    }

    /**
     * Read the bits of an element that starts at a {@linkplain #locate place in the buffer}, as an unsigned value. It
     * takes the least work if the size and the order are constants.
     */
    public long getBits(long place, int size, boolean littleEndian) {
        return buffer.getBuffer().getBits(place, size, littleEndian);
    }

    public JSObject getBuffer() {
        return (JSObject) buffer;
    }

    public long getByteLength() {
        if (lengthTracking) {
            if (buffer.isDetached()) {
                return 0;
            }
            long currentByteLength = buffer.getByteLength();
            if (byteOffset > currentByteLength) {
                return 0;
            }
            return currentByteLength - byteOffset;
        }
        return byteLength;
    }

    public long getByteOffset() {
        return byteOffset;
    }

    public float getFloat16(long byteOffset, boolean littleEndian) {
        int halfFloat = getUint16(byteOffset, littleEndian);
        return Float16.toFloat((short) halfFloat);
    }

    public float getFloat32(long byteOffset, boolean littleEndian) {
        return Float.intBitsToFloat(getInt32(byteOffset, littleEndian));
    }

    public double getFloat64(long byteOffset, boolean littleEndian) {
        return Double.longBitsToDouble(getInt64(byteOffset, littleEndian));
    }

    public short getInt16(long byteOffset, boolean littleEndian) {
        checkOffset(byteOffset, 2);
        JSByteBuffer byteBuffer = buffer.getBuffer();
        short bits = byteBuffer.getShort(this.byteOffset + byteOffset);
        return littleEndian == (byteBuffer.order() == ByteOrder.LITTLE_ENDIAN) ? bits : Short.reverseBytes(bits);
    }

    public int getInt32(long byteOffset, boolean littleEndian) {
        checkOffset(byteOffset, 4);
        JSByteBuffer byteBuffer = buffer.getBuffer();
        int bits = byteBuffer.getInt(this.byteOffset + byteOffset);
        return littleEndian == (byteBuffer.order() == ByteOrder.LITTLE_ENDIAN) ? bits : Integer.reverseBytes(bits);
    }

    private long getInt64(long byteOffset, boolean littleEndian) {
        checkOffset(byteOffset, 8);
        JSByteBuffer byteBuffer = buffer.getBuffer();
        long bits = byteBuffer.getLong(this.byteOffset + byteOffset);
        return littleEndian == (byteBuffer.order() == ByteOrder.LITTLE_ENDIAN) ? bits : Long.reverseBytes(bits);
    }

    public byte getInt8(long byteOffset) {
        checkOffset(byteOffset, 1);
        return buffer.getBuffer().get(this.byteOffset + byteOffset);
    }

    public int getUint16(long byteOffset, boolean littleEndian) {
        return getInt16(byteOffset, littleEndian) & 0xFFFF;
    }

    public long getUint32(long byteOffset, boolean littleEndian) {
        return getInt32(byteOffset, littleEndian) & 0xFFFFFFFFL;
    }

    public int getUint8(long byteOffset) {
        return getInt8(byteOffset) & 0xFF;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    public boolean isImmutable() {
        return buffer.isImmutable();
    }

    public boolean isOutOfBounds() {
        return buffer.isViewOutOfBounds(byteOffset, byteLength, lengthTracking);
    }

    /**
     * Find an element without raising an exception.
     *
     * @param offset
     *            where it starts in the view
     * @return where it starts in the buffer, or -1 if the offset is not an integer or the view does not have the
     *         element
     */
    public long locate(double offset, int size) {
        long index = (long) offset;
        // A detached buffer has no bytes.
        long available = buffer.getByteLength() - byteOffset;
        long length = lengthTracking ? available : byteLength;
        return index == offset && index >= 0 && length <= available && index <= length - size ? byteOffset + index : -1;
    }

    /** Store the bits of an element at a {@linkplain #locate place in the buffer}. */
    public void putBits(long place, int size, boolean littleEndian, long bits) {
        buffer.getBuffer().putBits(place, size, littleEndian, bits);
    }

    public void setBigInt64(long byteOffset, JSBigInt value, boolean littleEndian) {
        setInt64(byteOffset, value.value().longValue(), littleEndian);
    }

    public void setBigUint64(long byteOffset, JSBigInt value, boolean littleEndian) {
        setBigInt64(byteOffset, value, littleEndian);
    }

    public void setFloat16(long byteOffset, double value, boolean littleEndian) {
        setUint16(byteOffset, Float16.toHalf(value), littleEndian);
    }

    public void setFloat32(long byteOffset, float value, boolean littleEndian) {
        setInt32(byteOffset, Float.floatToRawIntBits(value), littleEndian);
    }

    public void setFloat64(long byteOffset, double value, boolean littleEndian) {
        setInt64(byteOffset, Double.doubleToRawLongBits(value), littleEndian);
    }

    public void setInt16(long byteOffset, short value, boolean littleEndian) {
        checkOffset(byteOffset, 2);
        JSByteBuffer byteBuffer = buffer.getBuffer();
        byteBuffer.putShort(this.byteOffset + byteOffset,
                littleEndian == (byteBuffer.order() == ByteOrder.LITTLE_ENDIAN) ? value : Short.reverseBytes(value));
    }

    public void setInt32(long byteOffset, int value, boolean littleEndian) {
        checkOffset(byteOffset, 4);
        JSByteBuffer byteBuffer = buffer.getBuffer();
        byteBuffer.putInt(this.byteOffset + byteOffset,
                littleEndian == (byteBuffer.order() == ByteOrder.LITTLE_ENDIAN) ? value : Integer.reverseBytes(value));
    }

    private void setInt64(long byteOffset, long value, boolean littleEndian) {
        checkOffset(byteOffset, 8);
        JSByteBuffer byteBuffer = buffer.getBuffer();
        byteBuffer.putLong(this.byteOffset + byteOffset,
                littleEndian == (byteBuffer.order() == ByteOrder.LITTLE_ENDIAN) ? value : Long.reverseBytes(value));
    }

    public void setInt8(long byteOffset, byte value) {
        checkOffset(byteOffset, 1);
        buffer.getBuffer().put(this.byteOffset + byteOffset, value);
    }

    public void setUint16(long byteOffset, int value, boolean littleEndian) {
        setInt16(byteOffset, (short) value, littleEndian);
    }

    public void setUint32(long byteOffset, long value, boolean littleEndian) {
        setInt32(byteOffset, (int) value, littleEndian);
    }

    public void setUint8(long byteOffset, int value) {
        setInt8(byteOffset, (byte) value);
    }

    @Override
    public String toString() {
        return "[object DataView]";
    }

    /**
     * Revalidate DataView bounds after constructor prototype resolution. QuickJS performs a second detached/range check
     * because user code may run while reading newTarget.prototype.
     */
    public boolean validateConstructorState(JSContext context) {
        if (buffer.isDetached()) {
            context.throwTypeError(BuiltinErrors.describeDetached(CONSTRUCTOR));
            return false;
        }
        long currentByteLength = buffer.getByteLength();
        if (byteOffset > currentByteLength) {
            context.throwRangeError(JSTypedArray.describeInvalidOffset(String.valueOf(byteOffset)));
            return false;
        }
        if (!lengthTracking && byteLength > currentByteLength - byteOffset) {
            context.throwRangeError(describeInvalidLength(byteLength));
            return false;
        }
        return true;
    }

    /**
     * DataView constructor implementation. new DataView(buffer [, byteOffset [, byteLength]])
     * <p>
     * Based on ES2020 24.3.2.1
     */
    public static JSObject create(JSContext context, JSValue... args) {
        if (!(JSValue.argumentOrUndefined(args, 0) instanceof IJSArrayBuffer buffer)) {
            return context.throwTypeError("First argument to DataView constructor must be an ArrayBuffer");
        }
        double byteOffset = toInteger(context, JSValue.argumentOrUndefined(args, 1));
        if (context.hasPendingException()) {
            return null;
        }
        if (!isIndex(byteOffset)) {
            return context.throwRangeError(JSTypedArray.describeInvalidOffset(describeNumber(byteOffset)));
        }
        if (buffer.isDetached()) {
            return context.throwTypeError(BuiltinErrors.describeDetached(CONSTRUCTOR));
        }
        if (byteOffset > buffer.getByteLength()) {
            return context.throwRangeError(JSTypedArray.describeInvalidOffset(describeNumber(byteOffset)));
        }
        JSValue lengthValue = JSValue.argumentOrUndefined(args, 2);
        boolean toEnd = lengthValue instanceof JSUndefined;
        double byteLength = toEnd ? buffer.getByteLength() - byteOffset : toInteger(context, lengthValue);
        if (context.hasPendingException()) {
            return null;
        }
        if (!isIndex(byteLength)) {
            return context.throwRangeError(describeInvalidLength(byteLength));
        }
        if (buffer.isDetached()) {
            return context.throwTypeError(BuiltinErrors.describeDetached(CONSTRUCTOR));
        }
        if (byteOffset + byteLength > buffer.getByteLength()) {
            return context.throwRangeError(byteOffset > buffer.getByteLength()
                    ? JSTypedArray.describeInvalidOffset(describeNumber(byteOffset))
                    : describeInvalidLength(byteLength));
        }
        JSDataView dataView = new JSDataView(context, buffer, (long) byteOffset, (long) byteLength,
                toEnd && buffer.supportsLengthTracking());
        context.transferPrototype(dataView, NAME);
        return dataView;
    }

    private static String describeInvalidLength(double length) {
        return "Invalid DataView length " + describeNumber(length);
    }

    private static String describeNumber(double number) {
        return JSCall.describeValue(JSNumber.of(number));
    }

    /** Whether a converted number is an index that a buffer can have. */
    private static boolean isIndex(double number) {
        return number >= 0 && number <= NumberPrototype.MAX_SAFE_INTEGER;
    }

    private static double toInteger(JSContext context, JSValue value) {
        return value instanceof JSUndefined ? 0 : JSTypeConversions.toInteger(context, value);
    }
}
