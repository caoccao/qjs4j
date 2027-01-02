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

import com.caoccao.qjs4j.core.interop.JavaObjectConverter;
import com.caoccao.qjs4j.core.property.ElementStore;
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;

import java.util.*;

/**
 * Represents a JavaScript Array object. Based on QuickJS array implementation.
 * <p>
 * Uses dual storage strategy: - Dense array for consecutive indices [0, 1, 2, ...] - Element store (inherited from
 * JSObject) for gaps or large indices
 * <p>
 * Automatically switches between dense and sparse based on usage patterns.
 */
public final class JSArray extends JSObject {
    /** Consecutive appends can reuse the writable length slot while no other store can affect the receiver. */
    public static final JSNativeCallback.PreparedStore APPEND = new JSNativeCallback.PreparedStore() {
        @Override
        public int prepare(JSValue receiver) {
            return ((JSArray) receiver).fastElementLengthOffset();
        }

        @Override
        public JSValue put(JSContext context, JSValue receiver, JSValue first, JSValue second) {
            return ((JSArray) receiver).tryAppendDense(context, first);
        }

        @Override
        public boolean putNumber(JSValue receiver, double value) {
            return ((JSArray) receiver).appendDenseNumber(value);
        }

        @Override
        public boolean putPrepared(JSValue receiver, int slot, double value) {
            return ((JSArray) receiver).appendDenseNumber(value, slot);
        }

        @Override
        public boolean putPrepared(JSValue receiver, int slot, JSValue value) {
            return ((JSArray) receiver).appendDenseValue(value, slot);
        }
    };
    /**
     * What stands for a missing element among unboxed ones. It is a number for which {@link #isDenseNumber} is false.
     */
    public static final double HOLE;
    /**
     * Bits of the NaN that marks a hole in {@link #doubleArray}. A stored NaN is always canonicalized, so no element
     * value has these bits.
     */
    public static final long HOLE_BITS = 0x7FFC_0DEA_DBEE_F001L;
    public static final int INITIAL_CAPACITY = 8;
    /**
     * Elements a dense loop handles between two polls for a host interrupt or an expired execution deadline. It is the
     * interpreter's opcode poll interval, so a long bulk operation is cancelled about as promptly as a script loop.
     */
    private static final int INTERRUPT_POLL_ELEMENTS = 1 << 16;
    private static final long MAX_ARRAY_LENGTH = 0xFFFF_FFFFL; // 2^32 - 1
    /**
     * Largest dense storage a JVM array can hold.
     */
    private static final int MAX_DENSE_CAPACITY = Integer.MAX_VALUE - 8;
    /**
     * Dense storage of up to this many elements is used for any index, however sparse the array; the bound on a
     * capacity hint, and on how far an isolated write may grow dense storage.
     */
    public static final int MAX_DENSE_SIZE = 10000;
    /**
     * Bound on the prototype chain walk performed before an indexed write to a hole. A real Array prototype chain is
     * two links; the bound only stops a cyclic chain.
     */
    private static final int MAX_PROTOTYPE_SET_DEPTH = 1000;
    public static final String NAME = "Array";
    /** The storage of an array that has never had an element: shared, and never written, since it has no slots. */
    private static final double[] NO_DOUBLES = new double[0];
    private static final double UINT32_MAX_DOUBLE = 4_294_967_295d;
    private static final double UINT32_MODULO = 4_294_967_296d;

    static {
        HOLE = Double.longBitsToDouble(HOLE_BITS);
    }

    private JSValue[] denseArray;
    /**
     * Dense elements of an array that has held only numbers, unboxed, or null once any other value is stored. Exactly
     * one of this and {@link #denseArray} is non-null.
     * <p>
     * Elements are stored as doubles until the first non-number arrives, when the storage turns into references for
     * good, as V8's element kinds do. A {@link JSNumber} reference per element — a 24-byte object plus the reference
     * for each number — would make an array of 3e7 numbers need more than 1 GB where V8 needs about 240 MB.
     */
    private double[] doubleArray;
    private long length;
    /**
     * Index of the non-configurable element that stopped the most recent length truncation, or -1.
     */
    private long lengthTruncationBlockedIndex = -1;

    /**
     * Create an empty array.
     */
    public JSArray(JSContext context) {
        this(context, 0);
    }

    /**
     * Create an array of numbers from values that are not boxed. Takes ownership of the storage.
     */
    JSArray(JSContext context, double[] ownedNumbers) {
        super(context);
        initializeArray(ownedNumbers.length);
        for (int i = 0; i < ownedNumbers.length; i++) {
            ownedNumbers[i] = toStoredDouble(ownedNumbers[i]);
        }
        doubleArray = ownedNumbers;
    }

    /**
     * Create an array that starts with other named properties than {@code length}. Takes ownership of both arrays.
     *
     * @param context
     *            the owning context
     * @param layout
     *            the shape, derived from the realm's initial array shape
     * @param properties
     *            the value of each property in the shape; the first is the number of elements
     * @param elements
     *            the elements
     */
    JSArray(JSContext context, JSShape layout, JSValue[] properties, JSValue[] elements) {
        super(context);
        initializeArray(elements.length, layout, properties);
        if (!storeNumbers(elements, 0, elements.length)) {
            denseArray = elements;
        }
    }

    /**
     * Create an array from consecutive values of a larger array, such as the operand stack or a call's arguments. The
     * values go straight into storage that fits them exactly, and {@code source} stays the caller's.
     *
     * @param context
     *            the owning context
     * @param source
     *            the array to read
     * @param start
     *            the index of the first value
     * @param count
     *            how many values the array gets
     */
    public JSArray(JSContext context, JSStackValue[] source, int start, int count) {
        super(context);
        initializeArray(count);
        if (!storeNumbers(source, start, count)) {
            JSValue[] values = new JSValue[count];
            for (int i = 0; i < count; i++) {
                values[i] = (JSValue) source[start + i];
            }
            denseArray = values;
        }
    }

    /**
     * Create an array from values.
     */
    public JSArray(JSContext context, JSValue... values) {
        this(context, values, 0, values.length);
    }

    /**
     * Create an array from values taking ownership of the provided dense storage. Internal fast path: caller must not
     * reuse or mutate {@code ownedValues}.
     * <p>
     * An array of a subclass, such as a {@code JSString[]}, is always copied: it cannot hold the other values that a
     * script may store later.
     */
    public JSArray(JSContext context, JSValue[] ownedValues, boolean takeOwnership) {
        super(context);
        initializeArray(ownedValues.length);
        if (!storeNumbers(ownedValues, 0, ownedValues.length)) {
            denseArray = takeOwnership && ownedValues.getClass() == JSValue[].class
                    ? ownedValues
                    : Arrays.copyOf(ownedValues, ownedValues.length, JSValue[].class);
        }
    }

    /**
     * Create an array with a specific initial length.
     */
    public JSArray(JSContext context, long length) {
        this(context, length, INITIAL_CAPACITY);
    }

    /**
     * Create an array with a specific initial length and a dense-storage capacity hint.
     * <p>
     * The hint is clamped into {@code [INITIAL_CAPACITY, MAX_DENSE_SIZE]}. Clamping it down to {@code INITIAL_CAPACITY}
     * with {@code Math.min} made every capacity hint in the engine a no-op, and let a negative hint — produced by
     * narrowing a length above {@code 2^31} to {@code int} — reach {@code new JSValue[capacity]} as a
     * {@link NegativeArraySizeException}.
     *
     * @param context
     *            the owning context
     * @param length
     *            the array length; must be a valid ECMAScript array length
     * @param capacity
     *            the dense-storage capacity hint
     * @throws JSRangeErrorException
     *             when {@code length} is not in {@code [0, 2^32 - 1]}
     */
    public JSArray(JSContext context, long length, int capacity) {
        super(context);
        // Validate the semantic length, not only the capacity hint. Clamping the hint alone avoids
        // the NegativeArraySizeException a negative length would cause, but hides the invalid state
        // rather than rejecting it: createJSArray(-1) would produce an array reporting length -1,
        // and createJSArray(2^32) one reporting 4294967296. Neither is an ECMAScript array length,
        // and every later operation on such an array is undefined behaviour.
        requireValidLength(length);
        initializeArray(length);
        if (length == 0 && capacity <= INITIAL_CAPACITY) {
            // An empty array allocates its storage on its first write, sized to it: many stay empty.
            this.doubleArray = NO_DOUBLES;
        } else {
            capacity = Math.max(INITIAL_CAPACITY, Math.min(capacity, MAX_DENSE_SIZE));
            this.doubleArray = new double[capacity];
            Arrays.fill(this.doubleArray, HOLE);
        }
    }

    /**
     * Whether {@link #setDenseElement} stores a value at an index now. Storing another element, there or in another
     * array, does not change that.
     */
    public boolean acceptsDenseElement(int index) {
        if ((objectFlags & FROZEN) != 0 || shape.hasIndexProperties()) {
            return false;
        }
        return index < length
                ? hasDenseValue(index) || canFillHole(index)
                : index == length ? canAppendDense() : canExtendDense(index);
    }

    /**
     * Append a number without boxing it.
     *
     * @return false, with nothing changed, when that takes more than a new element
     */
    public boolean appendDenseNumber(double value) {
        int offset = fastElementLengthOffset();
        return offset >= 0 && appendDenseNumber(value, offset);
    }

    /** Growth can move the elements without moving the length slot. */
    private boolean appendDenseNumber(double value, int offset) {
        double[] numbers = doubleArray;
        // A length beyond the dense capacity does not fit in a storage index. Only narrow it after the check.
        long size = length;
        if (numbers == null || size >= numbers.length) {
            return appendDenseValue(JSNumber.of(value), offset);
        }
        int index = (int) size;
        numbers[index] = toStoredDouble(value);
        length = index + 1L;
        propertyValues[offset] = JSNumber.of(index + 1);
        return true;
    }

    /** The same for values held by reference, including the first one that changes the storage kind. */
    private boolean appendDenseValue(JSValue value, int offset) {
        int capacity = denseCapacity();
        long size = length;
        if (size > capacity || size >= MAX_DENSE_CAPACITY) {
            return false;
        }
        int index = (int) size;
        if (index == capacity) {
            growAndAppend(index, value);
        } else {
            setDenseValue(index, value);
        }
        length = index + 1L;
        propertyValues[offset] = JSNumber.of(index + 1);
        return true;
    }

    /** Append one value or more to an array with fast elements. The caller updates the length property. */
    private void appendDenseValues(JSValue[] values, int count) {
        int start = (int) length;
        if (start == 0 && doubleArray != null && !(values[0] instanceof JSNumber)) {
            // The elements need storage for references from the first one on.
            boxDenseStorage(doubleArray.length);
        }
        ensureDenseCapacity(start + count);
        setDenseValues(start, values, count);
        length = start + count;
    }

    /**
     * Append a value to an array that nothing else knows of yet. Until {@link #publishLength}, it does not have the
     * right length as a property.
     */
    public boolean appendHidden(JSValue value) {
        JSValue[] references = denseArray;
        int index = (int) length;
        if (references == null || index >= references.length) {
            return tryAppendDense(null, value) != null;
        }
        references[index] = value;
        length = index + 1L;
        return true;
    }

    /** The same for a number, which needs no object. */
    public boolean appendHiddenNumber(double value) {
        double[] numbers = doubleArray;
        int index = (int) length;
        if (numbers == null || index >= numbers.length) {
            return tryAppendDense(null, JSNumber.of(value)) != null;
        }
        numbers[index] = toStoredDouble(value);
        length = index + 1L;
        return true;
    }

    /**
     * Turn dense storage into references for good, the first time a value other than a number is stored.
     */
    private void boxDenseStorage(int capacity) {
        double[] doubles = doubleArray;
        JSValue[] values = new JSValue[capacity];
        for (int i = 0, count = doubles.length; i < count; i++) {
            double value = doubles[i];
            if (Double.doubleToRawLongBits(value) != HOLE_BITS) {
                values[i] = JSNumber.of(value);
            }
        }
        denseArray = values;
        doubleArray = null;
    }

    /** Whether {@link #tryAppendDense} appends an element now. */
    public boolean canAppendDense() {
        return length <= denseCapacity() && length < MAX_DENSE_CAPACITY && fastElementLengthOffset() >= 0;
    }

    /** Whether an element past the end, which leaves a hole before it, can go into dense storage. */
    private boolean canExtendDense(int index) {
        return length <= denseCapacity() && isDenseIndex(index) && index < MAX_DENSE_CAPACITY
                && fastElementLengthOffset() >= 0;
    }

    /** Whether a missing element below the length can go into dense storage, and no setter is due instead. */
    private boolean canFillHole(int index) {
        return isDenseIndex(index) && index < MAX_DENSE_CAPACITY && fastElementLengthOffset() >= 0;
    }

    /**
     * Make the dense slots in {@code [from, to)} holes.
     */
    private void clearDense(int from, int to) {
        if (from >= to) {
            return;
        }
        if (doubleArray != null) {
            Arrays.fill(doubleArray, from, to, HOLE);
        } else {
            Arrays.fill(denseArray, from, to, null);
        }
    }

    /**
     * Take the index that last blocked a length truncation, clearing it.
     * <p>
     * Set by {@link #defineProperty(JSPropertyKey, JSPropertyDescriptor)} and read by whichever caller is going to
     * throw, so that a non-throwing caller such as {@code Reflect.defineProperty} is unaffected.
     *
     * @return the blocking index, or -1 when the last length truncation was not blocked
     */
    private long consumeLengthTruncationBlockedIndex() {
        long blockedIndex = lengthTruncationBlockedIndex;
        lengthTruncationBlockedIndex = -1;
        return blockedIndex;
    }

    /**
     * Copy consecutive elements as an iteration reads them, up to the first one that can run script to read.
     *
     * @param start
     *            the index of the first element
     * @param target
     *            receives the elements, from its start
     * @return the number of elements copied, zero when the array has none from there on
     */
    int copyDense(long start, JSValue[] target) {
        long available = Math.min(length, denseCapacity()) - start;
        if (available <= 0 || shape.hasIndexProperties()) {
            return 0;
        }
        int count = (int) Math.min(target.length, available);
        int first = (int) start;
        for (int i = 0; i < count; i++) {
            JSValue element = denseValue(first + i);
            if (element == null) {
                element = getMissingElement(first + i);
                if (element == null) {
                    return i;
                }
            }
            target[i] = element;
        }
        return count;
    }

    /**
     * A new array with a part of the elements. A hole stays one.
     *
     * @param caller
     *            the realm of the new array
     * @return null when {@link #hasFastElements} does not hold, or when copying takes so long that it has to poll
     */
    public JSArray copyRange(JSContext caller, long start, long count) {
        if (count > INTERRUPT_POLL_ELEMENTS || !hasFastElements()) {
            return null;
        }
        JSArray copy = caller.createJSArray();
        if (count > 0) {
            int from = (int) start;
            int to = (int) (start + count);
            if (doubleArray != null) {
                copy.doubleArray = Arrays.copyOfRange(doubleArray, from, to);
            } else {
                copy.doubleArray = null;
                copy.denseArray = Arrays.copyOfRange(denseArray, from, to);
            }
            copy.length = count;
            copy.publishLength();
        }
        return copy;
    }

    /**
     * A new array with the elements of a short one, for a sort to work on.
     *
     * @param caller
     *            the realm of the new array
     * @param most
     *            the most elements to copy
     * @return null if there are more, or if one is missing or undefined, because a sort does not compare these
     */
    public JSArray copySortable(JSContext caller, int most) {
        if (length > most || length > denseCapacity() || shape.hasIndexProperties()) {
            return null;
        }
        int count = (int) length;
        // An array that takes the storage of the copy can still have some room to grow.
        int capacity = Math.min(denseCapacity(), most);
        JSArray copy = caller.createJSArray();
        if (doubleArray != null) {
            if (findHole(doubleArray, 0, count) < count) {
                return null;
            }
            copy.doubleArray = Arrays.copyOf(doubleArray, capacity);
        } else {
            for (int i = 0; i < count; i++) {
                if (denseArray[i] == null || denseArray[i] == JSUndefined.INSTANCE) {
                    return null;
                }
            }
            copy.doubleArray = null;
            copy.denseArray = Arrays.copyOf(denseArray, capacity);
        }
        copy.length = count;
        copy.publishLength();
        return copy;
    }

    /**
     * Copy consecutive elements like {@link #copyDense(long, JSValue[])} if the array keeps them unboxed.
     *
     * @return the numbers, with one for which {@link #isDenseNumber} is false in place of a hole, or null if the array
     *         does not keep its elements in this form
     */
    double[] copyUnboxed(long start, int count) {
        return doubleArray == null || shape.hasIndexProperties() || start + count > Math.min(length, doubleArray.length)
                ? null
                : Arrays.copyOfRange(doubleArray, (int) start, (int) start + count);
    }

    /**
     * {@code Array.prototype.copyWithin} on dense storage, after its arguments have been converted.
     *
     * @param expectedLength
     *            the length the builtin read on entry; argument conversion can run script that changes it
     * @param target
     *            the first index written
     * @param start
     *            the first index read
     * @param count
     *            how many elements are copied; all of them lie below the length
     * @return true when the elements were copied, false when {@link #hasFastElements()} does not hold or the length
     *         changed, and the caller must run the generic algorithm instead
     */
    public boolean copyWithinDense(long expectedLength, long target, long start, long count) {
        if (length != expectedLength || !hasFastElements()) {
            return false;
        }
        moveDense((int) start, (int) target, (int) count);
        return true;
    }

    /**
     * CreateDataProperty for consecutive elements, which another array begins with. As in
     * {@link #tryDefineDenseDataProperty}, only the initial shape guarantees ordinary elements.
     *
     * @param index
     *            the index of the first element, at most the length of this array
     * @param source
     *            an array without holes, which is not this one
     * @param count
     *            the number of elements
     * @return false when the caller must define the elements one by one
     */
    public boolean defineDenseElements(long index, JSArray source, int count) {
        long end = index + count;
        if (index > length || index > denseCapacity() || end > MAX_DENSE_CAPACITY
                || shape != context.getInitialArrayShape() || (objectFlags & NOT_EXTENSIBLE) != 0
                || storedElements != null) {
            return false;
        }
        int start = (int) index;
        JSValue[] references = source.denseArray;
        if (doubleArray != null && references != null && count > 0 && !(references[0] instanceof JSNumber)) {
            boxDenseStorage(Math.max(doubleArray.length, (int) end));
        }
        ensureDenseCapacity((int) end);
        if (doubleArray != null && references == null) {
            System.arraycopy(source.doubleArray, 0, doubleArray, start, count);
        } else if (doubleArray == null && references != null) {
            System.arraycopy(references, 0, denseArray, start, count);
        } else {
            for (int i = 0; i < count; i++) {
                setDenseValue(start + i, source.denseValue(i));
            }
        }
        if (end > length) {
            length = end;
            updateLengthProperty();
        }
        return true;
    }

    /**
     * Define {@code count} elements of {@code source}, starting at {@code start}, as this array's elements from index
     * 0, skipping holes: the element loop of {@code Array.prototype.slice} and {@code splice} when the source keeps its
     * elements in dense storage and this array can take plain data elements directly.
     * <p>
     * Defining an element ({@code CreateDataPropertyOrThrow}) does not consult the prototype chain, so this array only
     * has to be extensible (sealing and freezing make it non-extensible first), with a writable length and every
     * existing element in dense storage. The caller still sets the final length.
     *
     * @param source
     *            the array copied from; not this array
     * @param start
     *            the first source index copied
     * @param count
     *            how many source indices are copied; all of them lie below the source length
     * @return true when the elements were copied, false when the fast path does not apply
     */
    public boolean defineDenseElementsFrom(JSArray source, long start, long count) {
        if (source == this || !source.hasFastElements() || source.length < start + count
                || (objectFlags & NOT_EXTENSIBLE) != 0 || storedElements != null || shape.hasIndexProperties()
                || !isLengthWritable()) {
            return false;
        }
        int sourceStart = (int) start;
        int elementCount = (int) count;
        ensureDenseCapacity(elementCount);
        for (int chunkStart = 0, chunkEnd; chunkStart < elementCount; chunkStart = chunkEnd) {
            context.getVirtualMachine().checkExecutionInterrupt();
            chunkEnd = pollChunkEnd(chunkStart, elementCount);
            if (doubleArray != null && source.doubleArray != null) {
                copyNumbers(source.doubleArray, sourceStart + chunkStart, doubleArray, chunkStart, chunkEnd);
                continue;
            }
            for (int i = chunkStart; i < chunkEnd; i++) {
                JSValue value = source.denseValue(sourceStart + i);
                if (value != null) {
                    setDenseValue(i, value);
                }
            }
        }
        if (elementCount > length) {
            length = elementCount;
            updateLengthProperty();
        }
        return true;
    }

    @Override
    public boolean defineProperty(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        // Per ES spec ArraySetLength (10.4.2.4) / QuickJS set_array_length:
        // When defining "length" with a value, coerce BEFORE descriptor validation
        if (key.isString() && "length".equals(key.asString()) && descriptor.hasValue()) {
            Long newLength = toArrayLengthForLengthProperty(this.context, descriptor.getValue());
            if (newLength == null) {
                return false; // coercion error (RangeError pending)
            }
            descriptor.setValue(JSNumber.of(newLength));

            // Step 7-9: Get old length descriptor
            JSPropertyDescriptor oldLengthDescriptor = getOwnPropertyDescriptor(key);

            // Validate non-value attributes against non-configurable length property.
            // Array length is always non-configurable (ES2024 10.4.2.4 step 9).
            if (oldLengthDescriptor != null && !oldLengthDescriptor.isConfigurable()) {
                if (descriptor.hasConfigurable() && descriptor.isConfigurable()) {
                    return false;
                }
                if (descriptor.hasEnumerable() && descriptor.isEnumerable() != oldLengthDescriptor.isEnumerable()) {
                    return false;
                }
            }

            // Step 12: If oldLengthDescriptor.[[Writable]] is false, return false
            if (oldLengthDescriptor != null && !oldLengthDescriptor.isWritable()) {
                if (descriptor.hasWritable() && descriptor.isWritable()) {
                    return false;
                }
                long oldLength = this.length;
                if (newLength != oldLength) {
                    return false;
                }
                super.defineProperty(key, descriptor);
                return true;
            }

            long oldLength = this.length;

            // Step 11: If newLen >= oldLen, just apply
            if (newLength >= oldLength) {
                setLength(newLength);
                super.defineProperty(key, descriptor);
                return true;
            }

            // Step 13-14: Defer writable:false
            boolean newWritable = !descriptor.hasWritable() || descriptor.isWritable();

            // Step 17: Delete elements from oldLen-1 down to newLen.
            // Non-configurable elements stop deletion (QuickJS set_array_length).
            // Scan shape properties to find the highest non-configurable index >= newLen.
            long actualNewLength = newLength;
            long blockingIndex = -1;
            if ((objectFlags & SEALED) != 0) {
                long last = lastStoredIndex();
                if (last >= newLength) {
                    blockingIndex = last;
                    actualNewLength = last + 1;
                }
            }
            for (JSPropertyKey shapeKey : shape.getPropertyKeys()) {
                long index = shapeKey.toArrayIndex();
                if (index >= newLength && index < oldLength) {
                    JSPropertyDescriptor elementDescriptor = super.getOwnPropertyDescriptorRaw(shapeKey);
                    if (elementDescriptor != null && !elementDescriptor.isConfigurable()) {
                        if (index + 1 > actualNewLength) {
                            blockingIndex = index;
                        }
                        actualNewLength = Math.max(actualNewLength, index + 1);
                    }
                }
            }
            // Remember which element stopped the truncation. A throwing caller reports that, the
            // way V8 does — the delete is the operation that actually failed, so "Cannot delete
            // property 'N' of [object Array]" says what went wrong where a message about the
            // length assignment does not. Recorded rather than thrown here because
            // Reflect.defineProperty must return false without an exception.
            lengthTruncationBlockedIndex = blockingIndex;

            // Truncate to the actual achievable length
            setLength(actualNewLength);

            // Apply the length descriptor with the actual length
            JSPropertyDescriptor lengthDescriptor = new JSPropertyDescriptor();
            lengthDescriptor.setValue(JSNumber.of(actualNewLength));
            if (!newWritable) {
                lengthDescriptor.setWritable(false);
            }
            super.defineProperty(key, lengthDescriptor);

            // Step 17.b: If non-configurable element prevented full truncation, return false
            return actualNewLength <= newLength;

            // Step 18: If newWritable is false, apply writable:false
            // (already applied above in lengthDescriptor)
        }
        // Per ES spec 10.4.2.1 [[DefineOwnProperty]] / QuickJS JS_CreateProperty:
        // When defining a property at an array index >= current length,
        // update the length to index + 1 (if length is writable).
        long index = key.toArrayIndex();
        if (index >= 0 && index >= this.length) {
            if (!isLengthWritable()) {
                return false;
            }
            boolean result = super.defineProperty(key, descriptor);
            if (result) {
                setLength(index + 1);
            }
            return result;
        }
        return super.defineProperty(key, descriptor);
    }

    @Override
    protected void definePropertyInternal(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        long index = key.toArrayIndex();
        if (index >= 0 && index <= Integer.MAX_VALUE) {
            int intIndex = (int) index;
            // An element with the attributes that all of them have is in array storage (dense storage or elements)
            // rather than in the shape.
            if (isElement(descriptor)) {
                if (index >= length) {
                    if (isLengthWritable()) {
                        setLength(index + 1);
                    } else {
                        // Can't extend length, fall through to shape-based storage.
                        super.definePropertyInternal(key, descriptor);
                        return;
                    }
                }
                JSPropertyKey shapeKey = getOwnShapeKey(key);
                if (shapeKey != null) {
                    int shapeOffset = shape.getPropertyOffset(shapeKey);
                    if ((shape.getFlagsAt(shapeOffset) & JSShape.CONFIGURABLE) != 0) {
                        removeShapePropertyAt(shapeOffset);
                    }
                }
                putElement(intIndex, descriptor.getValue());
                return;
            }
            // Non-default descriptor: clear dense entry so shape storage takes precedence.
            if (intIndex < denseCapacity()) {
                setDenseValue(intIndex, null);
            }
        }
        super.definePropertyInternal(key, descriptor);
    }

    @Override
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        long index = key.toArrayIndex();
        if (index < 0) {
            return super.delete(key, throwOnFailure);
        }

        if ((objectFlags & (SEALED | FROZEN)) != 0) {
            if (hasElement(index)) {
                return failDelete(key, throwOnFailure);
            }
            JSPropertyKey stringKey = key.isString() ? key : JSPropertyKey.fromIndexString(index);
            return super.delete(stringKey, throwOnFailure);
        }

        if (index <= Integer.MAX_VALUE) {
            int intIndex = (int) index;
            if (hasDenseValue(intIndex)) {
                setDenseValue(intIndex, null);
                return true;
            }
            if (removeOutlier(intIndex)) {
                return true;
            }
        }

        return super.delete(key, throwOnFailure);
    }

    private int denseCapacity() {
        return doubleArray != null ? doubleArray.length : denseArray.length;
    }

    /**
     * The dense element at an index, or null for a hole or an index beyond the dense capacity.
     */
    private JSValue denseValue(int index) {
        if (doubleArray != null) {
            if (index < doubleArray.length) {
                double value = doubleArray[index];
                if (Double.doubleToRawLongBits(value) != HOLE_BITS) {
                    return JSNumber.of(value);
                }
            }
            return null;
        }
        return index < denseArray.length ? denseArray[index] : null;
    }

    /**
     * Ensure dense array has sufficient capacity, moving any element stored sparsely below the new capacity into it so
     * that an index lives in one storage.
     */
    private void ensureDenseCapacity(int requiredCapacity) {
        int capacity = denseCapacity();
        if (requiredCapacity > capacity) {
            growDenseStorage(capacity, requiredCapacity);
        }
    }

    @Override
    public JSPropertyKey[] enumerableKeys() {
        return getOwnPropertyKeysInternal(true).toArray(new JSPropertyKey[0]);
    }

    /**
     * Exchange the elements with another array that has as many of them.
     *
     * @param other
     *            an array that no script has seen
     * @return false, with nothing changed, if a store into this array can take more than that
     */
    public boolean exchangeElements(JSArray other) {
        if (length != other.length || !hasFastElements()) {
            return false;
        }
        double[] numbers = doubleArray;
        JSValue[] references = denseArray;
        doubleArray = other.doubleArray;
        denseArray = other.denseArray;
        other.doubleArray = numbers;
        other.denseArray = references;
        return true;
    }

    /** Store an element past the end. The indices in between are holes. */
    private boolean extendDense(int index, JSValue value) {
        if (!canExtendDense(index)) {
            return false;
        }
        ensureDenseCapacity(index + 1);
        setDenseValue(index, value);
        length = index + 1L;
        updateLengthProperty();
        return true;
    }

    /**
     * Return the writable length slot when dense operations need no inherited setter, proxy or descriptor handling.
     * Callers check that the dense capacity covers the length, or grow the storage before writing.
     */
    private int fastElementLengthOffset() {
        if ((objectFlags & NOT_EXTENSIBLE) != 0 || storedElements != null) {
            return -1;
        }
        // The initial shape is immutable. It has no indexed descriptors and its only slot is writable length.
        int offset = 0;
        if (shape != context.getInitialArrayShape()) {
            if (shape.hasIndexProperties()) {
                return -1;
            }
            offset = lengthOffset();
            if (offset < 0 || (shape.getFlagsAt(offset) & JSShape.WRITABLE) == 0) {
                return -1;
            }
        }
        return inheritsElements() ? -1 : offset;
    }

    /**
     * {@code Array.prototype.fill} on dense storage, after its arguments have been converted.
     *
     * @param expectedLength
     *            the length the builtin read on entry
     * @param value
     *            the value stored
     * @param start
     *            the first index filled
     * @param end
     *            the index after the last one filled; not above the length
     * @return true when the range was filled, false when the caller must run the generic algorithm
     */
    public boolean fillDense(long expectedLength, JSValue value, long start, long end) {
        // The filled range may extend past the dense capacity — `new Array(n).fill(x)` is the common case — since
        // every index past it is a hole that the fill turns into an element.
        if (length != expectedLength || end > MAX_DENSE_CAPACITY || fastElementLengthOffset() < 0) {
            return false;
        }
        if (start < end) {
            // Grow the storage only where a write at the first index would be dense, or where the fill writes at
            // least half of the slots it adds: a short fill far past the capacity is left to the generic algorithm,
            // which stores it sparsely, rather than allocating every hole before it.
            int capacity = denseCapacity();
            if (end > capacity && !isDenseIndex((int) start) && (end - start) * 2 < end - capacity) {
                return false;
            }
            ensureDenseCapacity((int) end);
            if (doubleArray != null && value instanceof JSNumber number) {
                Arrays.fill(doubleArray, (int) start, (int) end, toStoredDouble(number.value()));
            } else {
                if (doubleArray != null) {
                    boxDenseStorage(doubleArray.length);
                }
                Arrays.fill(denseArray, (int) start, (int) end, value);
            }
        }
        return true;
    }

    /**
     * Store a number in place of a missing element below the length, where {@link #setDenseNumber} does not. An array
     * whose elements are references or that has a setter for the index needs {@link #setDenseElement}.
     */
    public boolean fillHole(int index, double value) {
        if (doubleArray == null || index < 0 || index >= length || hasDenseValue(index) || !makeRoomInHole(index)) {
            return false;
        }
        doubleArray[index] = toStoredDouble(value);
        return true;
    }

    @Override
    public JSValue get(int index) {
        return get((long) index);
    }

    /**
     * Override get by JSPropertyKey to handle array indices.
     */
    @Override
    public JSValue get(JSPropertyKey key) {
        long index = key.toArrayIndex();
        if (index >= 0) {
            // Check shape for accessor properties first (e.g., Object.defineProperty with getter)
            JSPropertyDescriptor descriptor = super.getOwnPropertyDescriptorRaw(key);
            if (descriptor != null && descriptor.hasGetter()) {
                return super.get(key);
            }
            JSValue value = storedElement(index);
            if (value != null) {
                return value;
            }
        }
        return super.get(key);
    }

    /**
     * Get element at index.
     */
    public JSValue get(long index) {
        if (index < 0) {
            return JSUndefined.INSTANCE;
        }

        JSValue value = storedElement(index);
        return value != null ? value : super.get(JSPropertyKey.fromIndexString(index));
    }

    /**
     * {@code array[index]} when the element is a plain element in dense storage: what {@code GET_ARRAY_EL} reads before
     * building a property key.
     *
     * @param index
     *            a non-negative index
     * @return the element, or null when the index is a hole, is out of range, or the array keeps some element in its
     *         shape (an accessor or non-default attributes), and the caller must do an ordinary {@code [[Get]]}
     */
    public JSValue getDenseElement(int index) {
        return index < length && !shape.hasIndexProperties() ? denseValue(index) : null;
    }

    /**
     * What {@link #getDenseElement} returns if it is a number, without an object for it.
     *
     * @param index
     *            the index, which must not be negative
     * @return the number, or a value for which {@link #isDenseNumber} is false
     */
    public double getDenseNumber(int index) {
        if (index >= length || shape.hasIndexProperties()) {
            return HOLE;
        }
        double[] numbers = doubleArray;
        if (numbers != null) {
            return index < numbers.length ? numbers[index] : HOLE;
        }
        return index < denseArray.length ? toDenseNumber(denseArray[index]) : HOLE;
    }

    /**
     * Get the array length.
     */
    public long getLength() {
        return length;
    }

    /**
     * What an ordinary read gives for an index at which {@link #getDenseElement} has found nothing. In a hole and past
     * the end of an array, that is undefined, unless something that it inherits from has the element.
     *
     * @return null for an accessor, or if the ordinary read has to find out
     */
    public JSValue getMissingElement(int index) {
        JSValue outlier = storedElements == null ? null : storedElements.get(index);
        if (outlier != null) {
            return outlier;
        }
        return shape.hasIndexProperties() || inheritsElements() ? null : JSUndefined.INSTANCE;
    }

    @Override
    protected JSPropertyDescriptor getOwnPropertyDescriptorRaw(JSPropertyKey key) {
        JSPropertyDescriptor descriptor = super.getOwnPropertyDescriptorRaw(key);
        if (descriptor != null) {
            return descriptor;
        }

        long index = key.toArrayIndex();
        if (index < 0) {
            return null;
        }

        if (index <= Integer.MAX_VALUE) {
            int intIndex = (int) index;
            JSValue denseValue = denseValue(intIndex);
            if (denseValue != null) {
                return describeElement(denseValue);
            }
            JSValue outlier = storedElements == null ? null : storedElements.get(intIndex);
            if (outlier != null) {
                return describeElement(outlier);
            }
        } else {
            // getOwnPropertyDescriptorRaw, not getOwnPropertyDescriptor: the public method
            // dispatches back to this override, so `super.` on it recurses forever.
            return super.getOwnPropertyDescriptorRaw(JSPropertyKey.fromIndexString(index));
        }

        return null;
    }

    @Override
    public List<JSPropertyKey> getOwnPropertyKeys() {
        return getOwnPropertyKeysInternal(false);
    }

    private List<JSPropertyKey> getOwnPropertyKeysInternal(boolean enumerableOnly) {
        if (storedElements == null && shape.getDeletedPropertyCount() == 0 && shape.getPropertyCount() == 1
                && JSPropertyKey.LENGTH.equals(shape.getPropertyKeyAt(0))) {
            long denseLimit = Math.min(length, denseCapacity());
            boolean packedDenseRange = denseLimit == length;
            if (packedDenseRange) {
                for (int index = 0; index < denseLimit; index++) {
                    if (!hasDenseValue(index)) {
                        packedDenseRange = false;
                        break;
                    }
                }
            }
            if (packedDenseRange && denseLimit <= Integer.MAX_VALUE) {
                int ownKeyCount = (int) denseLimit + (enumerableOnly ? 0 : 1);
                List<JSPropertyKey> ownKeys = new ArrayList<>(ownKeyCount);
                for (int index = 0; index < denseLimit; index++) {
                    ownKeys.add(JSPropertyKey.fromIndex(index));
                }
                if (!enumerableOnly) {
                    ownKeys.add(JSPropertyKey.LENGTH);
                }
                return ownKeys;
            }
        }

        List<Map.Entry<Long, JSPropertyKey>> numericKeys = new ArrayList<>();
        Set<Long> seenNumericIndices = new HashSet<>();
        List<JSPropertyKey> stringKeys = new ArrayList<>();
        List<JSPropertyKey> symbolKeys = new ArrayList<>();
        Set<JSPropertyKey> seenPropertyKeys = new HashSet<>();

        long denseLimit = Math.min(length, denseCapacity());
        for (int i = 0; i < denseLimit; i++) {
            if (hasDenseValue(i)) {
                long numericIndex = Integer.toUnsignedLong(i);
                if (seenNumericIndices.add(numericIndex)) {
                    numericKeys.add(Map.entry(numericIndex, JSPropertyKey.fromIndex(i)));
                }
            }
        }
        for (int index : getElementIndices()) {
            if (index < length && seenNumericIndices.add((long) index)) {
                numericKeys.add(Map.entry((long) index, JSPropertyKey.fromIndex(index)));
            }
        }

        for (JSPropertyKey key : shape.getPropertyKeys()) {
            long index = key.toArrayIndex();
            if (index >= 0) {
                if (!seenNumericIndices.contains(index)) {
                    JSPropertyDescriptor descriptor = super.getOwnPropertyDescriptorRaw(key);
                    if (descriptor != null && (!enumerableOnly || descriptor.isEnumerable())) {
                        if (seenNumericIndices.add(index)) {
                            if (index <= Integer.MAX_VALUE) {
                                numericKeys.add(Map.entry(index, JSPropertyKey.fromIndex((int) index)));
                            } else {
                                numericKeys.add(Map.entry(index, JSPropertyKey.fromIndexString(index)));
                            }
                        }
                    }
                }
                continue;
            }
            if (isPrivateSymbolKey(key)) {
                continue;
            }
            if (key.isSymbol()) {
                if (!enumerableOnly) {
                    if (seenPropertyKeys.add(key)) {
                        symbolKeys.add(key);
                    }
                } else {
                    JSPropertyDescriptor descriptor = super.getOwnPropertyDescriptorRaw(key);
                    if (descriptor != null && descriptor.isEnumerable() && seenPropertyKeys.add(key)) {
                        symbolKeys.add(key);
                    }
                }
                continue;
            }
            if (!enumerableOnly) {
                if (seenPropertyKeys.add(key)) {
                    stringKeys.add(key);
                }
            } else {
                JSPropertyDescriptor descriptor = super.getOwnPropertyDescriptorRaw(key);
                if (descriptor != null && descriptor.isEnumerable() && seenPropertyKeys.add(key)) {
                    stringKeys.add(key);
                }
            }
        }

        numericKeys.sort(Comparator.comparingLong(Map.Entry::getKey));

        List<JSPropertyKey> keys = new ArrayList<>(numericKeys.size() + stringKeys.size() + symbolKeys.size());
        for (Map.Entry<Long, JSPropertyKey> entry : numericKeys) {
            keys.add(entry.getValue());
        }
        keys.addAll(stringKeys);
        keys.addAll(symbolKeys);
        return keys;
    }

    /** The fast append check rules out sparse elements. Grow directly into the storage needed by the new value. */
    private void growAndAppend(int capacity, JSValue value) {
        // A single extra slot fits in twice any nonzero capacity.
        int next = (int) Math.min(Math.max(capacity * 2L, INITIAL_CAPACITY), MAX_DENSE_CAPACITY);
        if (doubleArray == null) {
            denseArray = Arrays.copyOf(denseArray, next);
        } else if (value instanceof JSNumber number) {
            double[] numbers = Arrays.copyOf(doubleArray, next);
            numbers[capacity] = toStoredDouble(number.value());
            Arrays.fill(numbers, capacity + 1, next, HOLE);
            doubleArray = numbers;
            return;
        } else if (value == null) {
            growDenseStorage(capacity, capacity + 1);
            return;
        } else {
            boxDenseStorage(next);
        }
        denseArray[capacity] = value;
    }

    /** Keep allocation and the move of outliers out of the common capacity check. */
    private void growDenseStorage(int capacity, int requiredCapacity) {
        int newCapacity = (int) Math.min(Math.max(Math.max(capacity * 2L, requiredCapacity), INITIAL_CAPACITY),
                MAX_DENSE_CAPACITY);
        if (doubleArray != null) {
            doubleArray = Arrays.copyOf(doubleArray, newCapacity);
            Arrays.fill(doubleArray, capacity, newCapacity, HOLE);
        } else {
            denseArray = Arrays.copyOf(denseArray, newCapacity);
        }
        if (storedElements != null) {
            for (int index : storedElements.getIndices()) {
                if (index >= newCapacity) {
                    break;
                }
                JSValue outlier = storedElements.get(index);
                removeOutlier(index);
                if (!hasDenseValue(index)) {
                    setDenseValue(index, outlier);
                }
            }
        }
    }

    private boolean hasDenseValue(int index) {
        if (doubleArray != null) {
            return index < doubleArray.length && Double.doubleToRawLongBits(doubleArray[index]) != HOLE_BITS;
        }
        return index < denseArray.length && denseArray[index] != null;
    }

    /**
     * Check whether an index has an own element (distinguishes holes from undefined values).
     */
    public boolean hasElement(long index) {
        if (index < 0 || index >= length) {
            return false;
        }

        if (index <= Integer.MAX_VALUE) {
            int intIndex = (int) index;
            if (hasDenseValue(intIndex)) {
                return true;
            }
            return storedElements != null && storedElements.contains(intIndex);
        }
        return super.hasOwnProperty(JSPropertyKey.fromIndexString(index));
    }

    /**
     * Whether the array builtins may operate on this array's dense storage directly instead of running
     * {@code [[HasProperty]]}, {@code [[Get]]}, {@code [[Set]]} and {@code [[Delete]]} once per element. This is
     * QuickJS's {@code js_get_fast_array} guard, widened to allow holes.
     * <p>
     * It holds when every own element is a plain data element in dense storage (none is in the element store, and none
     * is a shape property, which is where accessors and non-default attributes live), the array is extensible (sealing
     * and freezing make it non-extensible first), its {@code length} is writable, and nothing on its prototype chain
     * has an indexed property or is an exotic object. Each per-element operation of the generic algorithms is then an
     * own dense-storage access that runs no script and cannot fail, and a hole reads as {@code undefined} because no
     * prototype can supply the index, so moving, writing and removing elements in bulk has the same result.
     *
     * @return true when the dense fast paths apply
     */
    public boolean hasFastElements() {
        return length <= denseCapacity() && fastElementLengthOffset() >= 0;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    @Override
    public boolean hasOwnProperty(JSPropertyKey key) {
        if (super.hasOwnProperty(key)) {
            return true;
        }

        long index = key.toArrayIndex();
        if (index < 0) {
            return false;
        }

        if (index <= Integer.MAX_VALUE) {
            return hasDenseValue((int) index);
        }
        return super.hasOwnProperty(JSPropertyKey.fromIndexString(index));
    }

    private boolean hasPrototypeSetInterference(JSPropertyKey key) {
        // Runs on every element write to a hole, which includes every write that grows an array,
        // so it allocates nothing: a depth bound guards against cycles rather than a HashSet<JSObject>
        // per call, and the raw descriptor accessor is null-checked without a defensive copy.
        //
        // The two answers are not symmetric. False means "nothing on the chain can observe this
        // write", which licenses the dense fast path and skips ordinary [[Set]]; true only costs a
        // slower, fully specification-compliant write. So running out of depth must answer true.
        // Answering false there would mean a setter 1,001 links up is never called and an own element
        // is created instead — `array[0] = 1` silently diverging from [[Set]] by prototype depth.
        JSObject prototypeObject = getPrototype();
        for (int depth = 0; prototypeObject != null; depth++) {
            if (depth >= MAX_PROTOTYPE_SET_DEPTH) {
                return true;
            }
            if (prototypeObject instanceof JSTypedArray || prototypeObject instanceof JSProxy) {
                return true;
            }
            if (prototypeObject.getOwnPropertyDescriptorRaw(key) != null) {
                return true;
            }
            prototypeObject = prototypeObject.getPrototype();
        }
        return false;
    }

    /** A push into the spare slot and a subsequent pop cannot grow the storage or invoke script. */
    public boolean hasSpareDenseSlot() {
        return length < MAX_DENSE_CAPACITY && length < denseCapacity() && fastElementLengthOffset() >= 0;
    }

    /** Whether the array has only held numbers so far and keeps them unboxed. */
    @Override
    public boolean hasUnboxedElements() {
        return doubleArray != null;
    }

    /** A copy for arrays alone. HotSpot has a profile for each, and they do not inherit from the same objects. */
    @Override
    boolean inheritsElements() {
        JSObject link = prototype;
        if (link == null) {
            return false;
        }
        if (link.mayHaveIndexedProperties()) {
            return true;
        }
        link = link.prototype;
        return link != null && (link.mayHaveIndexedProperties() || haveElements(link.prototype));
    }

    /**
     * Make a new object an array of the given length: its class, and {@code length} as its only own property. Few
     * arrays get another named property, so there is no room for one yet.
     */
    private void initializeArray(long initialLength) {
        initializeArray(initialLength, context.getInitialArrayShape(), new JSValue[]{JSNumber.of(initialLength)});
    }

    private void initializeArray(long initialLength, JSShape layout, JSValue[] properties) {
        length = initialLength;
        // Mark as array class (equivalent to QuickJS class_id == JS_CLASS_ARRAY)
        objectFlags |= ARRAY_OBJECT;
        shape = layout;
        propertyValues = properties;
    }

    /**
     * Insert elements into dense storage. A hole among them stays one.
     *
     * @param elements
     *            an array with dense elements
     */
    public void insertElements(int start, JSArray elements) {
        int count = (int) elements.length;
        ensureDenseCapacity((int) length + count);
        moveDense(start, start + count, (int) length - start);
        length += count;
        updateLengthProperty();
        replaceElements(start, elements);
    }

    /**
     * Whether an element at this index belongs in dense storage: below the capacity already allocated or
     * {@link #MAX_DENSE_SIZE}, or just past the allocated capacity, which is where appending and sequential filling
     * write. Stopping dense storage at {@link #MAX_DENSE_SIZE} for every array would put element 10,000 and every one
     * after it into a hash table, with a lookup per access.
     */
    private boolean isDenseIndex(int index) {
        int capacity = denseCapacity();
        return index < capacity || index < MAX_DENSE_SIZE || index - capacity < Math.max(MAX_DENSE_SIZE, capacity >> 1);
    }

    public boolean isLengthWritable() {
        int offset = lengthOffset();
        return offset < 0 || (shape.getFlagsAt(offset) & JSShape.WRITABLE) != 0;
    }

    /** Whether the dense storage has an element for each index. */
    public boolean isPacked() {
        if (length > denseCapacity()) {
            return false;
        }
        int count = (int) length;
        if (doubleArray != null) {
            return findHole(doubleArray, 0, count) == count;
        }
        for (int i = 0; i < count; i++) {
            if (denseArray[i] == null) {
                return false;
            }
        }
        return true;
    }

    /** The index of the last element that is not in the shape, or -1. */
    private long lastStoredIndex() {
        int[] outliers = getElementIndices();
        if (outliers.length > 0) {
            return outliers[outliers.length - 1];
        }
        int index = (int) Math.min(length, denseCapacity()) - 1;
        while (index >= 0 && !hasDenseValue(index)) {
            index--;
        }
        return index;
    }

    /** Arrays define their non-configurable length first. Check the slot before using it on a custom shape. */
    private int lengthOffset() {
        return shape.getPropertyKeyAt(0) == JSPropertyKey.LENGTH ? 0 : shape.getPropertyOffset(JSPropertyKey.LENGTH);
    }

    /**
     * Own-property lookup, so a prototype-chain walk finds dense array elements.
     * <p>
     * Adding the elements to the own lookup lets the iterative walk in {@link JSObject} handle arrays like any other
     * ordinary object. Overriding {@code getWithReceiver} instead would mean an array link in a prototype chain could
     * only be reached by recursing into it — one Java frame and one unit of the prototype-depth budget per link.
     *
     * @param key
     *            the property key
     * @param receiver
     *            the receiver a getter is called with
     * @return the value, or {@code null} when there is no own property
     */
    @Override
    protected JSValue lookupOwnForGet(JSPropertyKey key, JSValue receiver) {
        JSValue value = storedElement(key.toArrayIndex());
        return value != null ? value : super.lookupOwnForGet(key, receiver);
    }

    /** Prepare dense storage for an element that is missing below the length. Return false if it cannot go there. */
    private boolean makeRoomInHole(int index) {
        if (!canFillHole(index)) {
            return false;
        }
        ensureDenseCapacity(index + 1);
        return true;
    }

    /**
     * An array's elements, wherever they are stored, all lie below its length.
     */
    @Override
    boolean mayHaveIndexedProperties() {
        return length > 0;
    }

    /**
     * Copy {@code count} dense slots from {@code from} to {@code to}, holes included; the ranges may overlap.
     */
    private void moveDense(int from, int to, int count) {
        if (count <= 0 || from == to) {
            return;
        }
        if (doubleArray != null) {
            System.arraycopy(doubleArray, from, doubleArray, to, count);
        } else {
            System.arraycopy(denseArray, from, denseArray, to, count);
        }
    }

    /** Move an element to a lower index and those from there on up by one. The storage covers both indices. */
    public void moveElementDown(int from, int to) {
        if (doubleArray != null) {
            double[] numbers = doubleArray;
            double number = numbers[from];
            for (int i = from; i > to; i--) {
                numbers[i] = numbers[i - 1];
            }
            numbers[to] = number;
        } else {
            JSValue[] references = denseArray;
            JSValue value = references[from];
            for (int i = from; i > to; i--) {
                references[i] = references[i - 1];
            }
            references[to] = value;
        }
    }

    /**
     * Remove and return the last element.
     */
    public JSValue pop() {
        if (length == 0) {
            return JSUndefined.INSTANCE;
        }

        long lastIndex = length - 1;
        JSValue value = get(lastIndex);

        // Remove the element
        if (lastIndex < denseCapacity()) {
            setDenseValue((int) lastIndex, null);
        } else if (lastIndex <= Integer.MAX_VALUE && storedElements != null) {
            removeOutlier((int) lastIndex);
        } else {
            // Two-argument form so the call stays non-virtual: the one-argument delete now
            // routes back through the overridable [[Delete]], which would re-enter this class.
            super.delete(JSPropertyKey.fromIndexString(lastIndex), context.getRunningContext().isStrictMode());
        }

        setLength(lastIndex);
        return value;
    }

    /**
     * {@code Array.prototype.pop} on dense storage.
     *
     * @return the removed element ({@code undefined} for a hole), or null when the array is empty or
     *         {@link #hasFastElements()} does not hold, and the caller must run the generic algorithm
     */
    public JSValue popDense() {
        if (length == 0 || !hasFastElements()) {
            return null;
        }
        int lastIndex = (int) length - 1;
        JSValue value = denseValue(lastIndex);
        setDenseValue(lastIndex, null);
        length = lastIndex;
        updateLengthProperty();
        return value != null ? value : JSUndefined.INSTANCE;
    }

    /** Let the length property follow the elements that {@link #appendHidden} has added. */
    public void publishLength() {
        updateLengthProperty();
    }

    /**
     * Add element to the end of the array.
     */
    public void push(JSValue value) {
        // Extending the array defines an own element, whatever its prototypes have.
        if (tryAppendDataProperty(length, value)) {
            return;
        }
        long previousLength = length;
        set(length, value);

        // Array.prototype.push must throw when append fails because the array is not extensible
        // or length is read-only.
        if (!this.context.hasPendingException() && length == previousLength) {
            if ((objectFlags & NOT_EXTENSIBLE) != 0) {
                this.context.throwTypeError("Cannot add property " + previousLength + ", object is not extensible");
            } else if (!isLengthWritable()) {
                this.context.throwTypeError("Cannot assign to read only property 'length' of object '[object Array]'");
            }
        }
    }

    /**
     * Append the elements of another array, up to its first hole and the first element that it keeps in its shape. What
     * a spread does with an array whose iteration runs no script.
     *
     * @param source
     *            the array to read
     * @return the number of elements appended, zero when this array cannot take them in bulk
     */
    public int pushDense(JSArray source) {
        int count = (int) Math.min(source.length, source.denseCapacity());
        long newLength = length + count;
        if (count == 0 || source.shape.hasIndexProperties() || newLength > MAX_DENSE_CAPACITY || !hasFastElements()) {
            return 0;
        }
        int start = (int) length;
        if (start == 0 && doubleArray != null && !(source.denseValue(0) instanceof JSNumber)) {
            // The elements need storage for references from the first one on.
            boxDenseStorage(count);
        }
        int copied = 0;
        if (doubleArray != null && source.doubleArray != null) {
            if (doubleArray.length == 0) {
                // The copy becomes the storage, which then needs no holes in advance.
                doubleArray = Arrays.copyOf(source.doubleArray, count);
            } else {
                ensureDenseCapacity((int) newLength);
                System.arraycopy(source.doubleArray, 0, doubleArray, start, count);
            }
            copied = findHole(doubleArray, start, start + count) - start;
            clearDense(start + copied, start + count);
        } else {
            ensureDenseCapacity((int) newLength);
            for (JSValue element; copied < count && (element = source.denseValue(copied)) != null; copied++) {
                setDenseValue(start + copied, element);
            }
        }
        length = start + copied;
        updateLengthProperty();
        return copied;
    }

    /**
     * {@code Array.prototype.push} on dense storage.
     *
     * @param values
     *            the values appended
     * @return true when the values were appended, false when the caller must run the generic algorithm
     */
    public boolean pushDense(JSValue[] values) {
        return pushDenseAndGetLength(values) != null;
    }

    /**
     * Append values that an iterator gave ahead, as {@link #pushDense(JSValue[])} appends arguments.
     *
     * @param values
     *            the array that starts with the values
     * @param count
     *            the number of values to append
     * @return true when the values were appended, false when the caller must append them one at a time
     */
    public boolean pushDense(JSValue[] values, int count) {
        if (count == 0) {
            return true;
        }
        long newLength = length + count;
        if (newLength > MAX_DENSE_CAPACITY || !hasFastElements()) {
            return false;
        }
        appendDenseValues(values, count);
        updateLengthProperty();
        return true;
    }

    /** Return the updated length property itself, or null if push must use the generic algorithm. */
    public JSNumber pushDenseAndGetLength(JSValue[] values) {
        long newLength = length + values.length;
        if (newLength > MAX_DENSE_CAPACITY || !hasFastElements()) {
            return null;
        }
        if (values.length == 0) {
            return JSNumber.of(length);
        }
        appendDenseValues(values, values.length);
        return updateLengthProperty();
    }

    /**
     * Store an element in dense or sparse storage, never in both.
     */
    private void putElement(int index, JSValue value) {
        if (isDenseIndex(index)) {
            ensureDenseCapacity(index + 1);
            setDenseValue(index, value);
            removeOutlier(index);
        } else {
            if (storedElements == null) {
                storedElements = new ElementStore();
            }
            storedElements.put(index, value);
        }
    }

    /** Remove an element that is not in dense storage. Return false if there is none. */
    private boolean removeOutlier(int index) {
        if (storedElements == null || storedElements.remove(index) == null) {
            return false;
        }
        if (storedElements.isEmpty()) {
            storedElements = null;
        }
        return true;
    }

    /** Replace dense elements from an index on by those of another array. A hole among them stays one. */
    public void replaceElements(int start, JSArray elements) {
        int count = (int) elements.length;
        if (doubleArray != null && elements.doubleArray != null) {
            System.arraycopy(elements.doubleArray, 0, doubleArray, start, count);
            return;
        }
        for (int i = 0; i < count; i++) {
            setDenseValue(start + i, elements.denseValue(i));
        }
    }

    /** Overwrite an existing element of an array that keeps references. A hole can have an inherited setter. */
    public boolean replaceReference(int index, JSValue value) {
        JSValue[] references = denseArray;
        if (references == null || index < 0 || index >= length || index >= references.length
                || references[index] == null || (objectFlags & FROZEN) != 0 || shape.hasIndexProperties()) {
            return false;
        }
        references[index] = value;
        return true;
    }

    /**
     * {@code Array.prototype.reverse} on dense storage; a hole moves like an element.
     *
     * @return true when the array was reversed, false when the caller must run the generic algorithm
     */
    public boolean reverseDense() {
        if (!hasFastElements()) {
            return false;
        }
        int end = (int) length / 2;
        for (int start = 0, stop; start < end; start = stop) {
            context.getVirtualMachine().checkExecutionInterrupt();
            stop = pollChunkEnd(start, end);
            reverseElements(start, stop);
        }
        return true;
    }

    /** Exchange the dense elements in {@code [start, end)} with those that are as far from the other end. */
    public void reverseElements(int start, int end) {
        int upper = (int) length - 1 - start;
        if (doubleArray != null) {
            for (int lower = start; lower < end; lower++, upper--) {
                double value = doubleArray[lower];
                doubleArray[lower] = doubleArray[upper];
                doubleArray[upper] = value;
            }
        } else {
            for (int lower = start; lower < end; lower++, upper--) {
                JSValue value = denseArray[lower];
                denseArray[lower] = denseArray[upper];
                denseArray[upper] = value;
            }
        }
    }

    /**
     * Search dense storage for a value. Unlike {@link #hasFastElements()}, this only needs elements that can be read
     * without running script, so an array that is not extensible qualifies.
     *
     * @param caller
     *            the context of the running script, whose deadline a long search observes; the array may belong to
     *            another
     * @param search
     *            what is searched for
     * @param wanted
     *            the value searched for
     * @param start
     *            the first index searched
     * @param end
     *            the index after the last one searched; may lie beyond the current length
     * @return the index of the element found, {@link ElementSearch#NOT_FOUND}, or {@link ElementSearch#UNSUPPORTED}
     */
    public long searchDense(JSContext caller, ElementSearch search, JSValue wanted, long start, long end) {
        if (storedElements != null || shape.hasIndexProperties() || inheritsElements()) {
            return ElementSearch.UNSUPPORTED;
        }
        boolean reverse = search == ElementSearch.LAST_INDEX_OF;
        long stored = Math.min(length, denseCapacity());
        int from = (int) Math.min(start, stored);
        int to = (int) Math.min(end, stored);
        while (from < to) {
            int count = Math.min(INTERRUPT_POLL_ELEMENTS, to - from);
            int chunkStart = reverse ? to - count : from;
            int found = doubleArray != null
                    ? search.find(doubleArray, chunkStart, chunkStart + count, wanted)
                    : search.find(denseArray, chunkStart, chunkStart + count, wanted);
            int visited = found < 0 ? count : reverse ? to - found : found - from + 1;
            caller.getVirtualMachine().chargeExecutionInterrupt(visited);
            if (found >= 0) {
                return found;
            }
            if (reverse) {
                to = chunkStart;
            } else {
                from += count;
            }
        }
        // An index past the storage is a hole, and reading a hole is undefined.
        long hole = Math.max(start, stored);
        return search == ElementSearch.INCLUDES && wanted instanceof JSUndefined && hole < end
                ? hole
                : ElementSearch.NOT_FOUND;
    }

    @Override
    public void set(int index, JSValue value) {
        set((long) index, value);
    }

    /**
     * Override set by JSPropertyKey to handle array indices.
     */
    @Override
    public void set(JSPropertyKey key, JSValue value) {
        long index = key.toArrayIndex();
        if (index >= 0) {
            boolean hasOwnIndexedElement = hasElement(index);
            if (!hasOwnIndexedElement && hasPrototypeSetInterference(key)) {
                super.set(key, value);
            } else {
                set(index, value);
            }
        } else if (key.isString() && "length".equals(key.asString())) {
            // Route through ArraySetLength so internal `length` and element truncation
            // stay in sync with the observable length data property.
            boolean result = setWithResult(key, value, this);
            JSContext running = context.getRunningContext();
            if (!result && !this.context.hasPendingException() && !running.hasPendingException()
                    && running.isStrictMode() && throwBlockedLengthTruncation() == null) {
                running.throwTypeError("Cannot assign to read only property 'length' of object '[object Array]'");
            }
        } else {
            // Otherwise, use the shape-based storage from JSObject
            super.set(key, value);
        }
    }

    /**
     * Set element at index.
     */
    public void set(long index, JSValue value) {
        if (index < 0 || index > JSPropertyKey.MAX_ARRAY_INDEX) {
            // Negative indices are treated as string properties
            super.set(JSPropertyKey.fromIndexString(index), value);
            return;
        }

        // Check if we're adding a new element beyond current length
        boolean isAddingNewElement = index >= length;

        // A failed element assignment throws in strict code, in the realm of the code that performs it.
        JSContext running = context.getRunningContext();
        if (isAddingNewElement && (objectFlags & NOT_EXTENSIBLE) != 0) {
            if (running.isStrictMode()) {
                running.throwTypeError("Cannot add property " + index + ", object is not extensible");
            }
            return;
        }

        // Growing the array requires writable length.
        if (isAddingNewElement && !isLengthWritable()) {
            if (running.isStrictMode()) {
                running.throwTypeError("Cannot assign to read only property 'length' of object '[object Array]'");
            }
            return;
        }

        if (!isAddingNewElement && (objectFlags & FROZEN) != 0 && hasElement(index)) {
            if (running.isStrictMode()) {
                running.throwTypeError(
                        "Cannot assign to read only property '" + index + "' of object '[object Array]'");
            }
            return;
        }

        // If this index has a shape property (e.g., from Object.defineProperty),
        // delegate to JSObject.set which handles descriptor constraints (writable, accessor, etc.).
        // Following QuickJS which checks find_own_property before using the fast array path.
        if (!isAddingNewElement && index <= Integer.MAX_VALUE) {
            JSPropertyKey key = JSPropertyKey.fromIndexString(index);
            if (super.hasOwnShapeProperty(key)) {
                super.set(key, value);
                return;
            }
            // If this index is a hole (not present in own dense/sparse storage),
            // delegate to JSObject.set so inherited setters on the prototype chain
            // are correctly invoked per ES2024 OrdinarySet.
            boolean hasOwnElement = hasElement(index);
            if (!hasOwnElement) {
                super.set(key, value);
                return;
            }
        }

        // An array index is below the largest length, and extending the array removes nothing.
        if (isAddingNewElement) {
            length = index + 1;
            updateLengthProperty();
        }

        if (index <= Integer.MAX_VALUE) {
            putElement((int) index, value);
        } else {
            // Preserve semantics for very large array indices without integer overflow.
            super.set(JSPropertyKey.fromIndexString(index), value);
        }
    }

    /**
     * {@code array[index] = value} when that can be a plain dense-storage write: an existing plain element of an
     * unfrozen array, or a hole or a new element of an array whose {@link #hasFastElements()} holds. What
     * {@code PUT_ARRAY_EL} does before building a property key.
     *
     * @param index
     *            a non-negative index
     * @param value
     *            the value stored
     * @return true when the value was stored, false when the caller must do an ordinary {@code [[Set]]}
     */
    public boolean setDenseElement(int index, JSValue value) {
        if ((objectFlags & FROZEN) != 0 || shape.hasIndexProperties()) {
            return false;
        }
        if (index < length) {
            if (!hasDenseValue(index) && !makeRoomInHole(index)) {
                return false;
            }
            setDenseValue(index, value);
            return true;
        }
        return index == length ? tryAppendDense(null, value) != null : extendDense(index, value);
    }

    /**
     * Overwrite an existing numeric element without boxing. A loop that only does this keeps the fields of the array in
     * registers, so {@link #fillHole} is separate.
     */
    public boolean setDenseNumber(int index, double value) {
        double[] numbers = doubleArray;
        if (numbers == null || index < 0 || index >= length || index >= numbers.length
                || Double.doubleToRawLongBits(numbers[index]) == HOLE_BITS || (objectFlags & FROZEN) != 0
                || shape.hasIndexProperties()) {
            return false;
        }
        numbers[index] = toStoredDouble(value);
        return true;
    }

    /**
     * Store a dense element; null makes a hole. A value other than a number turns unboxed storage into references.
     */
    private void setDenseValue(int index, JSValue value) {
        if (doubleArray != null) {
            if (value == null) {
                doubleArray[index] = HOLE;
                return;
            }
            if (value instanceof JSNumber number) {
                doubleArray[index] = toStoredDouble(number.value());
                return;
            }
            boxDenseStorage(doubleArray.length);
        }
        denseArray[index] = value;
    }

    /** Store consecutive dense elements. Neither numbers nor references need a look at the storage for each one. */
    private void setDenseValues(int start, JSValue[] values, int count) {
        int stored = 0;
        if (doubleArray != null) {
            double[] numbers = doubleArray;
            while (stored < count && values[stored] instanceof JSNumber number) {
                numbers[start + stored++] = toStoredDouble(number.value());
            }
            if (stored == count) {
                return;
            }
            boxDenseStorage(numbers.length);
        }
        System.arraycopy(values, stored, denseArray, start + stored, count - stored);
    }

    /**
     * Set the array length. When length is reduced, elements beyond the new length are deleted.
     */
    public void setLength(long newLength) {
        requireValidLength(newLength);

        if (newLength < length) {
            // Truncate array - delete elements beyond new length
            int denseLimit = (int) Math.min(newLength, denseCapacity());
            clearDense(denseLimit, (int) Math.min(length, denseCapacity()));

            if (storedElements != null) {
                storedElements.removeFrom(newLength);
                if (storedElements.isEmpty()) {
                    storedElements = null;
                }
            }

            // Remove indexed string properties outside the new length range.
            for (JSPropertyKey key : shape.getPropertyKeys()) {
                long index = key.toArrayIndex();
                if (index >= newLength && index >= 0) {
                    super.delete(key, context.getRunningContext().isStrictMode());
                }
            }
        } else if (newLength <= INITIAL_CAPACITY) {
            // The dense operations need storage up to the length. Growing starts at this capacity anyway.
            ensureDenseCapacity((int) newLength);
        }

        this.length = newLength;
        updateLengthProperty();
    }

    @Override
    public boolean setWithResult(JSPropertyKey key, JSValue value) {
        return setWithResult(key, value, this);
    }

    @Override
    public boolean setWithResult(JSPropertyKey key, JSValue value, JSObject receiver) {
        long index = key.toArrayIndex();
        if (index >= 0 || !(key.isString() && "length".equals(key.asString()))) {
            // Non-length keys: delegate to JSObject which handles prototype chain
            return super.setWithResult(key, value, receiver);
        }
        // When receiver differs from this (e.g. proxy forwarding to target),
        // delegate to JSObject so that setOnReceiver invokes the receiver's
        // [[GetOwnPropertyDescriptor]] and [[DefineOwnProperty]] traps.
        if (receiver != this) {
            return super.setWithResult(key, value, receiver);
        }
        // [[Set]] semantics differ from [[DefineOwnProperty]] for non-writable data properties:
        // assignment to array.length must fail even when assigning the current value.
        JSPropertyDescriptor oldLengthDescriptor = getOwnPropertyDescriptor(JSPropertyKey.LENGTH);
        if (oldLengthDescriptor != null && !oldLengthDescriptor.isWritable()) {
            return false;
        }
        // Per ES spec ArraySetLength / QuickJS set_array_length:
        // Coerce value BEFORE descriptor updates.
        Long newLength = toArrayLengthForLengthProperty(this.context, value);
        if (newLength == null) {
            return false; // coercion error (pending exception)
        }
        JSPropertyDescriptor lengthDescriptor = new JSPropertyDescriptor();
        lengthDescriptor.setValue(JSNumber.of(newLength));
        return defineProperty(JSPropertyKey.LENGTH, lengthDescriptor);
    }

    /**
     * Remove and return the first element.
     */
    public JSValue shift() {
        if (length == 0) {
            return JSUndefined.INSTANCE;
        }

        JSValue first = get(0);

        // Shift all elements down
        shiftElementsLeft(0, 1);

        setLength(length - 1);
        return first;
    }

    /**
     * {@code Array.prototype.shift} on dense storage: one block move instead of a {@code [[Get]]} and a {@code [[Set]]}
     * per remaining element.
     *
     * @return the removed element ({@code undefined} for a hole), or null when the array is empty or
     *         {@link #hasFastElements()} does not hold, and the caller must run the generic algorithm
     */
    public JSValue shiftDense() {
        if (length == 0 || !hasFastElements()) {
            return null;
        }
        int lastIndex = (int) length - 1;
        JSValue first = denseValue(0);
        moveDense(1, 0, lastIndex);
        setDenseValue(lastIndex, null);
        length = lastIndex;
        updateLengthProperty();
        return first != null ? first : JSUndefined.INSTANCE;
    }

    /**
     * Shift elements left (for shift/splice operations).
     */
    private void shiftElementsLeft(int start, int count) {
        if (count <= 0) {
            return;
        }

        // Shift dense elements
        int denseEnd = (int) Math.min(length, denseCapacity());
        if (start + count < denseEnd) {
            if (doubleArray != null) {
                System.arraycopy(doubleArray, start + count, doubleArray, start, denseEnd - start - count);
            } else {
                System.arraycopy(denseArray, start + count, denseArray, start, denseEnd - start - count);
            }
        }

        // Clear the tail
        clearDense(Math.max(0, denseEnd - count), denseEnd);

        ElementStore outliers = storedElements;
        if (outliers != null) {
            storedElements = null;
            for (int index : outliers.getIndices()) {
                if (index < start || index >= start + count) {
                    if (storedElements == null) {
                        storedElements = new ElementStore();
                    }
                    storedElements.put(index < start ? index : index - count, outliers.get(index));
                }
            }
        }
    }

    /**
     * The element moves, deletions, insertions and length update of {@code Array.prototype.splice}, on dense storage.
     * The deleted elements have already been copied out by the caller, which may have run script.
     *
     * @param expectedLength
     *            the length the builtin read on entry
     * @param start
     *            the first index removed
     * @param deleteCount
     *            how many elements are removed
     * @param args
     *            the builtin's arguments; the items to insert start at index 2
     * @return true when the array was updated, false when the caller must run the generic algorithm
     */
    public boolean spliceDense(long expectedLength, long start, long deleteCount, JSValue[] args) {
        int insertCount = Math.max(0, args.length - 2);
        long newLength = length - deleteCount + insertCount;
        if (length != expectedLength || newLength > MAX_DENSE_CAPACITY || !hasFastElements()) {
            return false;
        }
        int startIndex = (int) start;
        int oldLength = (int) length;
        int removedCount = (int) deleteCount;
        if (newLength > denseCapacity()) {
            ensureDenseCapacity((int) newLength);
        }
        moveDense(startIndex + removedCount, startIndex + insertCount, oldLength - startIndex - removedCount);
        clearDense((int) newLength, oldLength);
        for (int i = 0; i < insertCount; i++) {
            setDenseValue(startIndex + i, args[i + 2]);
        }
        length = newLength;
        updateLengthProperty();
        return true;
    }

    /**
     * The own element at an index when it is plain data, found with one lookup whichever way it is stored.
     *
     * @param index
     *            the index
     * @return the element, or null for a hole, an accessor or an index out of range
     */
    public JSValue storedElement(long index) {
        if (index < 0 || index >= length || index > Integer.MAX_VALUE) {
            return null;
        }
        int intIndex = (int) index;
        JSValue value = denseValue(intIndex);
        return value != null || storedElements == null ? value : storedElements.get(intIndex);
    }

    /**
     * Take initial dense storage for values that are all numbers, unboxed.
     *
     * @return false when some value is not a number, and the array needs reference storage
     */
    private boolean storeNumbers(JSStackValue[] source, int start, int count) {
        for (int i = 0; i < count; i++) {
            if (!(source[start + i] instanceof JSNumber)) {
                return false;
            }
        }
        // An empty array allocates its storage on its first write, sized to it: many stay empty.
        double[] numbers = count == 0 ? NO_DOUBLES : new double[count];
        for (int i = 0; i < count; i++) {
            numbers[i] = toStoredDouble(((JSNumber) source[start + i]).value());
        }
        doubleArray = numbers;
        return true;
    }

    /** Replace the dense elements by those of another array, which nobody uses afterwards. */
    public void takeElements(JSArray other) {
        doubleArray = other.doubleArray;
        denseArray = other.denseArray;
        length = other.length;
        updateLengthProperty();
    }

    /**
     * Raise the {@code TypeError} for a length truncation a non-configurable element blocked.
     * <p>
     * V8 names the element rather than the length assignment, because the delete is the operation that actually failed.
     * Both throwing callers — a strict-mode {@code length} assignment and {@code Object.defineProperty} — report it
     * through here so the message stays in one place; a non-throwing caller such as {@code Reflect.defineProperty}
     * never calls it and still just sees {@code false}.
     *
     * @return the error value, or {@code null} when the last truncation was not blocked
     */
    public JSValue throwBlockedLengthTruncation() {
        long blockedIndex = consumeLengthTruncationBlockedIndex();
        if (blockedIndex < 0) {
            return null;
        }
        return context.throwTypeError(
                "Cannot delete property '" + blockedIndex + "' of " + getObjectDescriptionForError(true));
    }

    /**
     * Convert array to a Java array.
     * <p>
     * A JavaScript array length is a {@code uint32} and can exceed {@code Integer.MAX_VALUE}, which no Java array can
     * hold. Narrowing the length to {@code int} produced a negative size and a {@link NegativeArraySizeException}; the
     * range is checked explicitly instead.
     *
     * @return the array elements
     * @throws JSRangeErrorException
     *             when the length exceeds {@code Integer.MAX_VALUE}
     */
    public JSValue[] toArray() {
        if (length > Integer.MAX_VALUE) {
            throw new JSRangeErrorException("Array length " + length + " exceeds the maximum Java array size");
        }
        JSValue[] result = new JSValue[(int) length];
        for (int i = 0; i < result.length; i++) {
            result[i] = get(i);
        }
        return result;
    }

    private Long toArrayLengthForLengthProperty(JSContext context, JSValue value) {
        JSNumber uint32Source = JSTypeConversions.toNumberOrNull(context, value);
        if (uint32Source == null) {
            return null;
        }
        long uint32Length = toUint32(uint32Source.value());

        JSNumber numericValue = JSTypeConversions.toNumber(context, value);
        if (context.hasPendingException()) {
            return null;
        }
        Long exactLength = toArrayLengthFromNumber(numericValue.value());
        if (exactLength == null || exactLength != uint32Length) {
            return context.rejectRangeError("Invalid array length");
        }
        return exactLength;
    }

    /**
     * Convert to a {@link List}; integral numbers become {@link Integer}/{@link Long}, nested objects convert too.
     *
     * @see JavaObjectConverter
     */
    @Override
    public Object toJavaObject() {
        return JavaObjectConverter.convert(this);
    }

    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder("[");
        long maxDisplay = Math.min(length, 100);
        for (long i = 0; i < maxDisplay; i++) {
            if (i > 0) {
                builder.append(", ");
            }
            JSValue element = get(i);
            if (element instanceof JSString string) {
                builder.append('"').append(string.value()).append('"');
            } else if (element instanceof JSUndefined) {
                builder.append("undefined");
            } else {
                builder.append(element);
            }
        }
        if (length > maxDisplay) {
            builder.append(", ... (").append(length - maxDisplay).append(" more)");
        }
        builder.append("]");
        return builder.toString();
    }

    /**
     * CreateDataProperty at the end of a plain array. A species constructor can expose the result to script, so recheck
     * the length and layout on every append. The initial shape has only a writable length in slot zero. Defining an own
     * property ignores inherited setters and needs no prototype checks.
     */
    public boolean tryAppendDataProperty(long index, JSValue value) {
        if (index != length || shape != context.getInitialArrayShape() || (objectFlags & NOT_EXTENSIBLE) != 0
                || storedElements != null || index > denseCapacity() || index >= MAX_DENSE_CAPACITY || value == null) {
            return false;
        }
        int slot = (int) index;
        if (slot == denseCapacity()) {
            growAndAppend(slot, value);
        } else {
            setDenseValue(slot, value);
        }
        length = index + 1;
        propertyValues[0] = JSNumber.of(slot + 1);
        return true;
    }

    /**
     * Append a single element and return the new length, or null when the ordinary property operations must run. A
     * native push supplies its calling context for the interrupt check. An indexed store supplies null because the
     * interpreter already polled. Neither growth nor conversion to reference storage changes the length slot.
     */
    public JSNumber tryAppendDense(JSContext caller, JSValue value) {
        long size = length;
        double[] numbers = doubleArray;
        int capacity = numbers == null ? denseArray.length : numbers.length;
        if (size > capacity || size >= MAX_DENSE_CAPACITY) {
            return null;
        }
        int offset = fastElementLengthOffset();
        if (offset < 0) {
            return null;
        }
        if (caller != null) {
            caller.getVirtualMachine().checkExecutionInterrupt();
        }
        int index = (int) size;
        if (index == capacity) {
            growAndAppend(index, value);
        } else if (numbers == null) {
            denseArray[index] = value;
        } else if (value instanceof JSNumber number) {
            numbers[index] = toStoredDouble(number.value());
        } else {
            // A hole or the first reference in numeric storage.
            setDenseValue(index, value);
        }
        int newLength = index + 1;
        length = newLength;
        JSNumber result = JSNumber.of(newLength);
        propertyValues[offset] = result;
        return result;
    }

    /**
     * CreateDataProperty within the current length, including holes. A species result can change during a callback.
     * Only the initial shape guarantees ordinary elements, and a definition ignores inherited setters.
     */
    public boolean tryDefineDenseDataProperty(long index, JSValue value) {
        if (index < 0 || index >= length || index >= denseCapacity() || shape != context.getInitialArrayShape()
                || (objectFlags & NOT_EXTENSIBLE) != 0 || storedElements != null || value == null) {
            return false;
        }
        setDenseValue((int) index, value);
        return true;
    }

    /**
     * {@code Array.prototype.unshift} on dense storage.
     *
     * @param values
     *            the values inserted at the front
     * @return true when the values were inserted, false when the caller must run the generic algorithm
     */
    public boolean unshiftDense(JSValue[] values) {
        long newLength = length + values.length;
        if (newLength > MAX_DENSE_CAPACITY || !hasFastElements()) {
            return false;
        }
        if (values.length > 0) {
            ensureDenseCapacity((int) newLength);
            moveDense(0, values.length, (int) length);
            for (int i = 0; i < values.length; i++) {
                setDenseValue(i, values[i]);
            }
            length = newLength;
            updateLengthProperty();
        }
        return true;
    }

    /**
     * Update the length property value.
     */
    private JSNumber updateLengthProperty() {
        int offset = lengthOffset();
        JSNumber value = JSNumber.of(length);
        if (offset >= 0) {
            propertyValues[offset] = value;
        }
        return value;
    }

    /**
     * The write-back of {@code Array.prototype.sort} on dense storage: the sorted elements, then the undefined ones,
     * then holes up to the length.
     *
     * @param expectedLength
     *            the length the builtin read on entry; a comparator can change it
     * @param sorted
     *            the sorted elements
     * @param undefinedCount
     *            how many undefined elements follow them
     * @return true when the array was written, false when the caller must run the generic algorithm
     */
    public boolean writeSortedDense(long expectedLength, JSValue[] sorted, int undefinedCount) {
        if (length != expectedLength || !hasFastElements()) {
            return false;
        }
        for (int chunkStart = 0, chunkEnd; chunkStart < sorted.length; chunkStart = chunkEnd) {
            context.getVirtualMachine().checkExecutionInterrupt();
            chunkEnd = pollChunkEnd(chunkStart, sorted.length);
            for (int i = chunkStart; i < chunkEnd; i++) {
                setDenseValue(i, sorted[i]);
            }
        }
        // The undefined suffix is polled as well: it is the whole write-back when every element is undefined.
        int undefinedEnd = sorted.length + undefinedCount;
        for (int chunkStart = sorted.length, chunkEnd; chunkStart < undefinedEnd; chunkStart = chunkEnd) {
            context.getVirtualMachine().checkExecutionInterrupt();
            chunkEnd = pollChunkEnd(chunkStart, undefinedEnd);
            for (int i = chunkStart; i < chunkEnd; i++) {
                setDenseValue(i, JSUndefined.INSTANCE);
            }
        }
        clearDense(undefinedEnd, (int) length);
        return true;
    }

    /** Copy numbers from one storage to a part of another one. A hole leaves what is there. */
    private static void copyNumbers(double[] source, int sourceStart, double[] target, int start, int end) {
        for (int i = start; i < end; i++) {
            double number = source[sourceStart + i - start];
            if (Double.doubleToRawLongBits(number) != HOLE_BITS) {
                target[i] = number;
            }
        }
    }

    /**
     * Array constructor implementation. new Array() - creates an empty array new Array(len) - creates an array with
     * specified length (if len is a number) new Array(element0, element1, ..., elementN) - creates an array with the
     * given elements
     * <p>
     * Based on ES2020 22.1.1.1
     */
    public static JSArray create(JSContext context, JSValue... args) {
        JSArray array = context.createJSArray();

        // Special case: single numeric argument sets array length
        if (args.length == 1 && args[0] instanceof JSNumber number) {
            Long length = toArrayLengthFromNumber(number.value());
            if (length == null) {
                context.throwRangeError("Invalid array length");
                return context.createJSArray();
            }
            array.setLength(length);
            return array;
        }

        // Multiple arguments or non-numeric single argument: create array with elements
        for (JSValue arg : args) {
            array.push(arg);
        }

        return array;
    }

    /**
     * Create an array that only the engine uses, as a place for values. It has no holes, so each of its elements can be
     * replaced directly.
     *
     * @param unboxed
     *            whether to begin with storage for numbers
     */
    public static JSArray createBuffer(JSContext context, int length, boolean unboxed) {
        if (unboxed) {
            return new JSArray(context, new double[length]);
        }
        JSValue[] values = new JSValue[length];
        Arrays.fill(values, JSUndefined.INSTANCE);
        return new JSArray(context, values, true);
    }

    /** The index of the first hole in a part of the storage, or the end of the part. */
    private static int findHole(double[] numbers, int start, int end) {
        for (int i = start; i < end; i++) {
            if (Double.doubleToRawLongBits(numbers[i]) == HOLE_BITS) {
                return i;
            }
        }
        return end;
    }

    /** The value of a number that {@link #getDenseNumber} has found, or null if it has not found any. */
    public static JSNumber fromDenseNumber(double element) {
        return isDenseNumber(element) ? JSNumber.of(element) : null;
    }

    /**
     * What {@link #getDenseElement} returns for an element that an array keeps as a reference. An array that keeps its
     * numbers unboxed has none, so this never creates an object.
     *
     * @return the element, or null if there is none or the receiver is not an array
     */
    public static JSValue getReference(JSValue receiver, int index) {
        if (!(receiver instanceof JSArray array)) {
            return null;
        }
        JSValue[] references = array.denseArray;
        return references != null && index >= 0 && index < references.length && index < array.length
                && !array.shape.hasIndexProperties() ? references[index] : null;
    }

    /**
     * What {@link #getDenseNumber} returns for an element that an array keeps unboxed.
     *
     * @return the number, or a value for which {@link #isDenseNumber} is false
     */
    public static double getUnboxed(JSValue receiver, int index) {
        if (!(receiver instanceof JSArray array)) {
            return HOLE;
        }
        double[] numbers = array.doubleArray;
        return numbers != null && index >= 0 && index < numbers.length && index < array.length
                && !array.shape.hasIndexProperties() ? numbers[index] : HOLE;
    }

    /** Whether {@link #getDenseNumber} has found a number. */
    public static boolean isDenseNumber(double element) {
        return Double.doubleToRawLongBits(element) != HOLE_BITS;
    }

    /**
     * The end of the chunk a dense loop handles from {@code start} before it polls again:
     * {@link #INTERRUPT_POLL_ELEMENTS} on, but never past {@code end}. Computed as a distance, so a chunk that starts
     * within one interval of {@link Integer#MAX_VALUE} does not wrap negative, as
     * {@code start + INTERRUPT_POLL_ELEMENTS} would.
     *
     * @param start
     *            the chunk's first index
     * @param end
     *            the loop's end, exclusive, not below {@code start}
     * @return the chunk's end, exclusive
     */
    static int pollChunkEnd(int start, int end) {
        return start + Math.min(INTERRUPT_POLL_ELEMENTS, end - start);
    }

    /**
     * Reject a length that no ECMAScript array can have.
     * <p>
     * A public engine API must raise an error the engine's own machinery understands, not a raw {@code java.lang}
     * exception that is neither catchable from JavaScript nor typed for embedders.
     *
     * @param length
     *            the candidate length
     * @throws JSRangeErrorException
     *             when {@code length} is not in {@code [0, 2^32 - 1]}
     */
    private static void requireValidLength(long length) {
        if (length < 0 || length > MAX_ARRAY_LENGTH) {
            throw new JSRangeErrorException("Invalid array length: " + length);
        }
    }

    private static Long toArrayLengthFromNumber(double value) {
        if (!(value >= 0 && value <= UINT32_MAX_DOUBLE)) {
            return null;
        }
        long length = (long) value;
        return ((double) length == value) ? length : null;
    }

    /** The number that a value is, or one for which {@link #isDenseNumber} is false. */
    public static double toDenseNumber(JSValue value) {
        return value instanceof JSNumber number ? toStoredDouble(number.value()) : HOLE;
    }

    /**
     * A number as stored unboxed: every NaN canonical, so none can be mistaken for {@link #HOLE}.
     */
    public static double toStoredDouble(double value) {
        return Double.isNaN(value) ? Double.NaN : value;
    }

    private static long toUint32(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value) || value == 0.0) {
            return 0;
        }
        double integer = value > 0 ? Math.floor(value) : Math.ceil(value);
        double modulo = integer % UINT32_MODULO;
        if (modulo < 0) {
            modulo += UINT32_MODULO;
        }
        return (long) modulo;
    }
}
