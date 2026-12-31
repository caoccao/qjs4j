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

package com.caoccao.qjs4j.builtins.buffer;

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSBigInt;
import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSDataView;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.IJSArrayBuffer;
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.core.function.NumberMethod;
import com.caoccao.qjs4j.core.function.NumberStore;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.utils.Float16;

import java.util.function.DoubleToLongFunction;
import java.util.function.LongFunction;
import java.util.function.LongToDoubleFunction;

/**
 * Describes both directions of access for a DataView element type.
 *
 * @param name
 *            what the names of the two methods end with
 * @param size
 *            the number of bytes
 * @param bits
 *            the {@linkplain NumberMethod#bits() bits of the magnitude} of the element
 * @param decoder
 *            makes the number from the bits, or null for a BigInt
 * @param encoder
 *            makes the bits from a number, those that do not belong to the element included, or null for a BigInt
 * @param bigDecoder
 *            makes the BigInt from the bits, or null for a number
 */
record DataViewElement(String name, int size, int bits, LongToDoubleFunction decoder, DoubleToLongFunction encoder,
        LongFunction<JSBigInt> bigDecoder) {
    static final DataViewElement BIGINT64 = new DataViewElement("BigInt64", 8, NumberMethod.ANY, null, null,
            JSBigInt::new);
    static final DataViewElement BIGUINT64 = new DataViewElement("BigUint64", 8, NumberMethod.ANY, null, null,
            JSBigInt::fromUnsignedLong);
    static final DataViewElement FLOAT16 = new DataViewElement("Float16", 2, NumberMethod.ANY,
            bits -> Float16.toFloat((short) bits), Float16::toHalf, null);
    static final DataViewElement FLOAT32 = new DataViewElement("Float32", 4, NumberMethod.ANY,
            bits -> Float.intBitsToFloat((int) bits), value -> Float.floatToRawIntBits((float) value), null);
    static final DataViewElement FLOAT64 = new DataViewElement("Float64", 8, NumberMethod.ANY, Double::longBitsToDouble,
            Double::doubleToRawLongBits, null);
    static final DataViewElement INT16 = new DataViewElement("Int16", 2, 15, bits -> (short) bits,
            JSTypeConversions::toInt32, null);
    static final DataViewElement INT32 = new DataViewElement("Int32", 4, 31, bits -> (int) bits,
            JSTypeConversions::toInt32, null);
    static final DataViewElement INT8 = new DataViewElement("Int8", 1, 7, bits -> (byte) bits,
            JSTypeConversions::toInt32, null);
    static final DataViewElement UINT16 = new DataViewElement("Uint16", 2, 16, bits -> bits, JSTypeConversions::toInt32,
            null);
    static final DataViewElement UINT32 = new DataViewElement("Uint32", 4, 32, bits -> bits, JSTypeConversions::toInt32,
            null);
    static final DataViewElement UINT8 = new DataViewElement("Uint8", 1, 8, bits -> bits, JSTypeConversions::toInt32,
            null);

    /** The bits of the value of a store, or null after an exception. */
    private Long encode(JSContext context, JSValue value) {
        try {
            if (encoder == null) {
                JSBigInt integer = JSTypeConversions.toBigInt(context, value, true);
                return integer == null || context.hasPendingException() ? null : integer.value().longValue();
            }
            JSNumber number = JSTypeConversions.toNumber(context, value);
            return number == null || context.hasPendingException() ? null : encoder.applyAsLong(number.value());
        } catch (JSErrorException e) {
            context.throwError(e);
            return null;
        }
    }

    /**
     * Pre-validate a DataView access. Returns null on success, or a JS error value on failure.
     */
    private static JSValue checkAccess(JSContext context, JSDataView dataView, long byteOffset, int size,
            String method) {
        if (((IJSArrayBuffer) dataView.getBuffer()).isDetached() || dataView.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, method);
        }
        long effectiveByteLength = dataView.getByteLength();
        if (byteOffset < 0 || byteOffset + size > effectiveByteLength) {
            return context.throwRangeError(JSDataView.OFFSET_OUT_OF_BOUNDS);
        }
        return null;
    }

    static JSDataView requireDataView(JSContext context, JSValue thisArg, String method) {
        if (!(thisArg instanceof JSDataView dataView)) {
            return BuiltinErrors.rejectReceiver(context, method, thisArg);
        }
        return dataView;
    }

    private static long toDataViewIndex(JSContext context, JSValue value) {
        long index = JSTypeConversions.toIndexOrNegative(context, value);
        if (context.hasPendingException()) {
            return -1;
        }
        if (index < 0) {
            context.throwRangeError(JSDataView.OFFSET_OUT_OF_BOUNDS);
        }
        return index;
    }

    /** Reads a number in one byte order. */
    private record ElementLoad(DataViewElement element, boolean littleEndian) implements NumberMethod.Operation {
        @Override
        public double compute(JSValue receiver, double offset) {
            if (!(receiver instanceof JSDataView view)) {
                return JSArray.HOLE;
            }
            long place = view.locate(offset, element.size);
            return place < 0
                    ? JSArray.HOLE
                    : element.decoder.applyAsDouble(view.getBits(place, element.size, littleEndian));
        }
    }

    /** The method that reads the element. */
    record Getter(DataViewElement element, NumberMethod numberMethod) implements JSNativeCallback.Pure {
        Getter(DataViewElement element) {
            this(element, element.decoder == null ? null : method(element, false));
        }

        /**
         * GetViewValue: validate the receiver, convert the offset, then check the current buffer state.
         */
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            String name = "DataView.prototype.get" + element.name;
            JSDataView dataView = requireDataView(context, thisArg, name);
            if (dataView == null) {
                return context.getPendingException();
            }
            long byteOffset = toDataViewIndex(context, JSValue.argumentOrUndefined(args, 0));
            if (byteOffset < 0) {
                return context.getPendingException();
            }
            boolean littleEndian = isTrue(JSValue.argumentOrUndefined(args, 1));
            JSValue error = checkAccess(context, dataView, byteOffset, element.size, name);
            return error != null ? error : read(dataView, dataView.getByteOffset() + byteOffset, littleEndian);
        }

        @Override
        public Contract contract() {
            return Contract.SCANNING;
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            long place = receiver instanceof JSDataView view && first instanceof JSNumber offset
                    ? view.locate(offset.value(), element.size)
                    : -1;
            return place < 0 ? null : read((JSDataView) receiver, place, isTrue(second));
        }

        private static boolean isTrue(JSValue option) {
            return JSTypeConversions.toBoolean(option) == JSBoolean.TRUE;
        }

        private static NumberMethod method(DataViewElement element, boolean littleEndian) {
            return new NumberMethod(new ElementLoad(element, littleEndian), 1, element.bits,
                    littleEndian || element.size == 1 ? null : method(element, true));
        }

        private JSValue read(JSDataView view, long place, boolean littleEndian) {
            long bits = view.getBits(place, element.size, littleEndian);
            return element.decoder == null
                    ? element.bigDecoder.apply(bits)
                    : JSNumber.of(element.decoder.applyAsDouble(bits));
        }
    }

    /** The method that stores the element. */
    record Setter(DataViewElement element, NumberStore numberStore) implements JSNativeCallback.Direct {
        Setter(DataViewElement element) {
            this(element, element.encoder == null ? null : store(element, false));
        }

        /**
         * SetViewValue: offset and value conversion precede buffer bounds checks, since either conversion can resize or
         * detach the buffer.
         */
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            String name = "DataView.prototype.set" + element.name;
            JSDataView dataView = requireDataView(context, thisArg, name);
            if (dataView == null) {
                return context.getPendingException();
            }
            if (dataView.isImmutable()) {
                return context.throwTypeError(BuiltinErrors.describeImmutable(name));
            }
            long byteOffset = toDataViewIndex(context, JSValue.argumentOrUndefined(args, 0));
            if (byteOffset < 0) {
                return context.getPendingException();
            }
            Long bits = element.encode(context, JSValue.argumentOrUndefined(args, 1));
            if (bits == null) {
                return context.getPendingException();
            }
            boolean littleEndian = JSTypeConversions.toBoolean(JSValue.argumentOrUndefined(args, 2)) == JSBoolean.TRUE;
            JSValue error = checkAccess(context, dataView, byteOffset, element.size, name);
            if (error != null) {
                return error;
            }
            dataView.putBits(dataView.getByteOffset() + byteOffset, element.size, littleEndian, bits);
            return JSUndefined.INSTANCE;
        }

        private static NumberStore store(DataViewElement element, boolean littleEndian) {
            return new ElementStore(element, littleEndian,
                    littleEndian || element.size == 1 ? null : store(element, true));
        }

        @Override
        public JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            // The operands do not say what a third argument is.
            if (numberStore == null || arity > 2 || !(first instanceof JSNumber offset)
                    || !(second instanceof JSNumber value) || !numberStore.accepts(receiver, offset.value())) {
                return null;
            }
            context.getVirtualMachine().checkExecutionInterrupt();
            numberStore.store(receiver, offset.value(), value.value());
            return JSUndefined.INSTANCE;
        }
    }

    /** Stores a number in one byte order. */
    private record ElementStore(DataViewElement element, boolean littleEndian,
            NumberStore truthy) implements NumberStore {
        @Override
        public boolean accepts(JSValue receiver, double place) {
            // Another thread can see what a shared buffer has at any time.
            return receiver instanceof JSDataView view && view.locate(place, element.size) >= 0 && !view.isImmutable()
                    && !((IJSArrayBuffer) view.getBuffer()).isShared();
        }

        @Override
        public int size() {
            return element.size;
        }

        @Override
        public void store(JSValue receiver, double place, double value) {
            JSDataView view = (JSDataView) receiver;
            view.putBits(view.locate(place, element.size), element.size, littleEndian,
                    element.encoder.applyAsLong(value));
        }
    }
}
