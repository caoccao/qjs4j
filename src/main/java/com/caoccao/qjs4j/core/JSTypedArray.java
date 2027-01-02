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
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.exceptions.JSTypeErrorException;
import com.caoccao.qjs4j.utils.DtoaConverter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Base class for JavaScript TypedArray objects. Based on ES2020 TypedArray specification.
 * <p>
 * TypedArrays provide an array-like view of an underlying ArrayBuffer.
 */
public sealed abstract class JSTypedArray extends JSObject
        permits JSUint8Array, JSUint8ClampedArray, JSUint16Array, JSUint32Array, JSInt8Array, JSInt16Array,
        JSInt32Array, JSFloat16Array, JSFloat32Array, JSFloat64Array, JSBigInt64Array, JSBigUint64Array {
    private static final long CANONICAL_NUMERIC_INDEX_INVALID = -1;
    private static final long CANONICAL_NUMERIC_INDEX_NOT_CANONICAL = Long.MIN_VALUE;
    public static final String NAME = "TypedArray";
    protected final IJSArrayBuffer buffer;
    protected final long byteLength;
    protected final long byteOffset;
    private JSByteBuffer cachedBackingBuffer;
    private long cachedByteLength = -1;
    private JSByteBuffer cachedJSByteBuffer;
    private final JSTypedArrayKind kind;
    protected final long length;
    protected final boolean trackRab;

    /**
     * Create a TypedArray view on an existing ArrayBuffer or SharedArrayBuffer.
     */
    protected JSTypedArray(JSContext context, IJSArrayBuffer buffer, long byteOffset, long length,
            JSTypedArrayKind kind) {
        super(context);
        int bytesPerElement = kind.bytesPerElement;
        if (buffer == null) {
            throw new JSTypeErrorException("Cannot create TypedArray on null buffer");
        }
        if (buffer.isDetached()) {
            throw new JSTypeErrorException(BuiltinErrors.describeDetached("Construct"));
        }

        this.kind = kind;

        // Validate and normalize byteOffset
        if (byteOffset < 0 || byteOffset % bytesPerElement != 0) {
            throw new JSRangeErrorException(
                    "start offset of " + kind.name + " should be a multiple of " + bytesPerElement);
        }
        if (byteOffset > buffer.getByteLength()) {
            throw new JSRangeErrorException(describeInvalidOffset(String.valueOf(byteOffset)));
        }
        this.byteOffset = byteOffset;

        // Calculate length if not specified
        if (length < 0) {
            // Track resizable array buffer length when no explicit length given
            boolean resizable = buffer.supportsLengthTracking();
            this.trackRab = resizable;
            long remainingBytes = buffer.getByteLength() - byteOffset;
            if (!resizable && remainingBytes % bytesPerElement != 0) {
                throw new JSRangeErrorException(
                        "byte length of " + kind.name + " should be a multiple of " + bytesPerElement);
            }
            this.length = remainingBytes / bytesPerElement;
            this.byteLength = remainingBytes;
        } else {
            this.trackRab = false;
            this.length = length;
            if (length > JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH / bytesPerElement) {
                throw new JSRangeErrorException(describeInvalidLength(String.valueOf(length)));
            }
            this.byteLength = length * bytesPerElement;
            if (this.byteLength > buffer.getByteLength() - byteOffset) {
                throw new JSRangeErrorException(describeInvalidLength(String.valueOf(length)));
            }
        }

        this.buffer = buffer;
    }

    /**
     * Create a TypedArray with a new buffer of the given length.
     */
    protected JSTypedArray(JSContext context, long length, JSTypedArrayKind kind) {
        super(context);
        int bytesPerElement = kind.bytesPerElement;
        if (length < 0 || length > JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH / bytesPerElement) {
            throw new JSRangeErrorException(describeInvalidLength(String.valueOf(length)));
        }
        this.kind = kind;
        this.length = length;
        this.byteLength = length * bytesPerElement;
        this.byteOffset = 0;
        this.buffer = new JSArrayBuffer(context, this.byteLength);
        this.trackRab = false;
    }

    /**
     * Whether an assignment of a number to an index does no more than change the element. Another agent can change the
     * elements of a shared buffer at any time.
     */
    public final boolean acceptsNumber(int index) {
        return index >= 0 && index < getLength() && !hasBigIntElements() && !buffer.isShared();
    }

    private JSByteBuffer bufferView(JSByteBuffer backingBuffer, long currentByteLength) {
        if (cachedBackingBuffer == backingBuffer && cachedByteLength == currentByteLength) {
            return cachedJSByteBuffer;
        }
        JSByteBuffer buffer = backingBuffer.duplicate();
        buffer.position(byteOffset);
        buffer.limit(byteOffset + currentByteLength);
        JSByteBuffer slice = buffer.slice();
        slice.order(backingBuffer.order());
        cachedBackingBuffer = backingBuffer;
        cachedByteLength = currentByteLength;
        cachedJSByteBuffer = slice;
        return cachedJSByteBuffer;
    }

    /** Whether resizing the buffer can change the view's length: it follows the buffer or can fall out of it. */
    final boolean canChangeLength() {
        return trackRab || buffer.supportsLengthTracking() && !buffer.isShared();
    }

    /**
     * Check if an index is valid.
     */
    protected void checkIndex(long index) {
        if (buffer.isDetached()) {
            throw new JSTypeErrorException("TypedArray buffer is detached");
        }
        if (index < 0 || index >= getLength()) {
            throw new JSRangeErrorException("TypedArray index out of range: " + index);
        }
    }

    /** Snapshot raw data for overlapping set operations without invoking guest constructors. */
    public final JSTypedArray copyStorage() {
        JSArrayBuffer copy = context.createJSArrayBuffer(getByteLength());
        buffer.getBuffer().copyTo(copy.getBuffer(), byteOffset, 0, getByteLength());
        return createView(copy, 0, getLength());
    }

    protected final JSTypedArray createView(IJSArrayBuffer buffer, long byteOffset, long length) {
        return kind.createRawView(context, buffer, byteOffset, length);
    }

    /**
     * Integer-Indexed exotic object [[DefineOwnProperty]]. Following QuickJS JS_DefineProperty for typed arrays (lines
     * 10176-10221). For canonical numeric index strings: validates the index and descriptor, sets the value if
     * provided, and returns true/false per the spec. For non-numeric keys: delegates to ordinary defineProperty.
     */
    @Override
    public boolean defineProperty(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        long canonicalNumericIndex = resolveCanonicalNumericIndex(key);
        if (canonicalNumericIndex == CANONICAL_NUMERIC_INDEX_NOT_CANONICAL) {
            return super.defineProperty(key, descriptor);
        }
        if (canonicalNumericIndex < 0) {
            return false;
        }
        long index = canonicalNumericIndex;
        // Check bounds and detachment
        if (buffer.isDetached() || index >= getLength()) {
            return false;
        }
        if (!descriptor.acceptsDataAttributes(JSPropertyDescriptor.DataState.All)) {
            return false;
        }
        // IntegerIndexedElementSet: convert value then write if buffer still valid
        if (descriptor.hasValue()) {
            integerIndexedElementSet(index, descriptor.getValue());
        }
        return true;
    }

    /**
     * Integer-Indexed exotic object [[Delete]]. Returns false for valid in-bounds indices (elements are
     * non-configurable). Following QuickJS delete_property() for typed arrays.
     */
    @Override
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        long canonicalNumericIndex = resolveCanonicalNumericIndex(key);
        if (canonicalNumericIndex == CANONICAL_NUMERIC_INDEX_NOT_CANONICAL) {
            return super.delete(key, throwOnFailure);
        }
        if (canonicalNumericIndex < 0) {
            return true;
        }
        long index = canonicalNumericIndex;
        if (index >= 0) {
            // In-bounds element: not deletable
            if (index < getLength() && !buffer.isDetached()) {
                if (throwOnFailure) {
                    context.getRunningContext().throwTypeError(
                            "Cannot delete property '" + index + "' of " + getObjectDescriptionForError(true));
                }
                return false;
            }
            // Out-of-bounds or detached: canonical numeric index returns true
            return true;
        }
        return true;
    }

    private List<JSPropertyKey> elementKeys() {
        List<JSPropertyKey> result = new ArrayList<>();
        if (!buffer.isDetached() && !isOutOfBounds()) {
            long length = getLength();
            for (long i = 0; i < length; i++) {
                result.add(JSPropertyKey.fromIndexString(i));
            }
        }
        return result;
    }

    @Override
    public JSPropertyKey[] enumerableKeys() {
        List<JSPropertyKey> result = elementKeys();
        Collections.addAll(result, super.enumerableKeys());
        return result.toArray(new JSPropertyKey[0]);
    }

    protected String formatElement(double value) {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "Infinity" : "-Infinity";
        }
        if (value == 0) {
            return "0";
        }
        long asLong = (long) value;
        if (value == asLong) {
            return Long.toString(asLong);
        }
        return Double.toString(value);
    }

    /** The bits of an element that the array has. As a number, it can lose some of those of a NaN. */
    public final long getBits(int index) {
        int size = kind.bytesPerElement;
        return indexedView(getLength()).getBits((long) index * size, size, false);
    }

    /**
     * Get the underlying ArrayBuffer or SharedArrayBuffer.
     */
    public IJSArrayBuffer getBuffer() {
        return buffer;
    }

    /**
     * Get the buffer for an absolute element access after checkIndex. Its limit can exceed this view's byte length.
     */
    protected JSByteBuffer getByteBuffer() {
        if (buffer.isDetached()) {
            throw new JSTypeErrorException("TypedArray buffer is detached");
        }
        return indexedView(trackRab ? getLength() : length);
    }

    /**
     * Get the byte length of this view. For length-tracking typed arrays on resizable buffers, returns the current
     * effective byte length.
     */
    public long getByteLength() {
        return trackRab ? getLength() * kind.bytesPerElement : byteLength;
    }

    /**
     * Get the byte offset within the buffer.
     */
    public long getByteOffset() {
        return byteOffset;
    }

    /**
     * Get the number of bytes per element.
     */
    public int getBytesPerElement() {
        return kind.bytesPerElement;
    }

    /**
     * Get an element as a number.
     */
    public final double getElement(long index) {
        checkIndex(index);
        return readElement(getByteBuffer(), index);
    }

    /** Integer-indexed Get, including the undefined result for an invalid or detached index. */
    public final JSValue getElementOrUndefined(long index) {
        long currentLength = getLength();
        if (index < 0 || index >= currentLength) {
            return JSUndefined.INSTANCE;
        }
        return readJSElement(indexedView(currentLength), index);
    }

    /**
     * Get an element as the appropriate JSValue type. Regular typed arrays return JSNumber, BigInt typed arrays
     * override to return JSBigInt.
     */
    public final JSValue getJSElement(long index) {
        checkIndex(index);
        return readJSElement(getByteBuffer(), index);
    }

    public final JSTypedArrayKind getKind() {
        return kind;
    }

    /**
     * Get the number of elements. For length-tracking typed arrays on resizable buffers, returns the current effective
     * length.
     */
    public long getLength() {
        // Detached buffers report zero bytes. A fixed-length view outside a resized buffer has no elements.
        long available = buffer.getByteLength() - byteOffset;
        if (trackRab) {
            return Math.max(0L, available) / kind.bytesPerElement;
        }
        return byteLength <= available ? length : 0;
    }

    /**
     * Integer-Indexed exotic object [[GetOwnProperty]]. Following QuickJS JS_GetOwnPropertyInternal for fast arrays
     * (lines 8452-8467). For valid integer indices: returns {value, writable: true, enumerable: true, configurable:
     * true}. For canonical numeric indices that are not valid integer indices: returns null. For non-numeric keys:
     * delegates to ordinary getOwnPropertyDescriptor.
     */
    @Override
    protected JSPropertyDescriptor getOwnPropertyDescriptorRaw(JSPropertyKey key) {
        long canonicalNumericIndex = resolveCanonicalNumericIndex(key);
        if (canonicalNumericIndex == CANONICAL_NUMERIC_INDEX_NOT_CANONICAL) {
            return super.getOwnPropertyDescriptorRaw(key);
        }
        if (canonicalNumericIndex < 0) {
            return null;
        }
        long index = canonicalNumericIndex;
        if (buffer.isDetached() || index >= getLength()) {
            return null;
        }
        return JSPropertyDescriptor.dataDescriptor(getJSElement(index), JSPropertyDescriptor.DataState.All);
    }

    /**
     * Integer-Indexed exotic object [[OwnPropertyKeys]]. Following QuickJS JS_GetOwnPropertyNamesInternal for fast
     * arrays (lines 8334-8354). Returns integer indices first (in ascending order), then string keys, then symbol keys.
     */
    @Override
    public List<JSPropertyKey> getOwnPropertyKeys() {
        List<JSPropertyKey> result = elementKeys();
        // Add non-index own properties from the shape (string keys, then symbols)
        result.addAll(super.getOwnPropertyKeys());
        return result;
    }

    /**
     * Get the TypedArrayName (e.g., "Int8Array", "Float64Array"). Per ES spec, this is returned by the @@toStringTag
     * getter.
     */
    public final String getTypedArrayName() {
        return kind.name;
    }

    /**
     * Integer-Indexed exotic object [[Get]]. For canonical numeric index strings, return the element or undefined
     * without walking the prototype chain.
     */
    @Override
    protected JSValue getWithReceiver(JSPropertyKey key, JSValue receiver, int depth) {
        long canonicalNumericIndex = resolveCanonicalNumericIndex(key);
        if (canonicalNumericIndex == CANONICAL_NUMERIC_INDEX_NOT_CANONICAL) {
            return super.getWithReceiver(key, receiver, depth);
        }
        return getElementOrUndefined(canonicalNumericIndex);
    }

    @Override
    protected boolean has(JSPropertyKey key, int depth) {
        return hasOrdinaryProperty(key) ? super.has(key, depth) : hasOwnProperty(key);
    }

    /** Whether indexed access uses BigInt values and requires ToBigInt on every store. */
    public final boolean hasBigIntElements() {
        return kind == JSTypedArrayKind.BIGINT64 || kind == JSTypedArrayKind.BIGUINT64;
    }

    /** Whether the {@code length} property gives the number of elements, and no script runs to find out. */
    public final boolean hasIntrinsicLength() {
        return context.hasIntrinsicLength(this);
    }

    /** Whether a property has a name that is not the one of a number, which could only be an element. */
    final boolean hasOrdinaryProperty(JSPropertyKey key) {
        return resolveCanonicalNumericIndex(key) == CANONICAL_NUMERIC_INDEX_NOT_CANONICAL;
    }

    /** An element is in the buffer. */
    @Override
    public boolean hasOwnProperty(JSPropertyKey key) {
        long index = resolveCanonicalNumericIndex(key);
        return index == CANONICAL_NUMERIC_INDEX_NOT_CANONICAL
                ? super.hasOwnProperty(key)
                : index >= 0 && !buffer.isDetached() && index < getLength();
    }

    /** A validated absolute access needs a sliced view only to translate a nonzero byte offset. */
    private JSByteBuffer indexedView(long currentLength) {
        JSByteBuffer backing = buffer.getBuffer();
        return byteOffset == 0 ? backing : bufferView(backing, currentLength * kind.bytesPerElement);
    }

    /** Conversion can throw, resize or detach. Check the index against the same length used for the view. */
    private JSByteBuffer indexedWriteView(long index) {
        if (context.hasPendingException() || index < 0) {
            return null;
        }
        long currentLength = getLength();
        return index < currentLength ? indexedView(currentLength) : null;
    }

    /**
     * IntegerIndexedElementSet per ES spec. Converts value to the appropriate type (ToNumber or ToBigInt), then writes
     * to the buffer only if it is still valid (not detached and index in bounds). This handles the case where
     * ToNumber/ToBigInt detaches the buffer as a side effect. BigInt typed arrays override to use ToBigInt instead of
     * ToNumber.
     */
    protected void integerIndexedElementSet(long index, JSValue value) {
        double numberValue = JSTypeConversions.toDouble(context, value);
        JSByteBuffer buffer = indexedWriteView(index);
        if (buffer != null) {
            writeElement(buffer, index, numberValue);
        }
    }

    /**
     * A canonical numeric index on an integer-indexed exotic object resolves to the element or to undefined without
     * consulting the prototype chain, so a typed array asked for such a key decides the lookup itself. Every other key
     * is an ordinary lookup that the iterative prototype walk can carry on through.
     *
     * @param key
     *            the property being looked up
     * @return true for a canonical numeric index string
     */
    @Override
    protected boolean interceptsPropertyLookup(JSPropertyKey key) {
        return resolveCanonicalNumericIndex(key) != CANONICAL_NUMERIC_INDEX_NOT_CANONICAL;
    }

    public final boolean isAtomicsReadableAndWriteable() {
        return kind.atomic;
    }

    /**
     * Whether {@code Atomics} may write to this element type.
     *
     * @return true when this typed array is a valid Atomics write target
     */
    public final boolean isAtomicsWriteable() {
        return kind.waitable;
    }

    /**
     * Returns true if this TypedArray is length-tracking (auto-length) on a resizable ArrayBuffer.
     */
    public boolean isLengthTracking() {
        return trackRab;
    }

    /**
     * Check if this TypedArray is out of bounds due to buffer resize or detach. Following QuickJS typed_array_is_oob
     * semantics.
     */
    public boolean isOutOfBounds() {
        return buffer.isViewOutOfBounds(byteOffset, byteLength, trackRab);
    }

    @Override
    public boolean preventExtensionsWithResult() {
        if (buffer instanceof JSArrayBuffer arrayBuffer && arrayBuffer.isResizable()) {
            return false;
        }
        if (buffer instanceof JSSharedArrayBuffer sharedArrayBuffer && sharedArrayBuffer.isGrowable() && trackRab) {
            return false;
        }
        return super.preventExtensionsWithResult();
    }

    /** Give an element that the array has the {@linkplain #getBits bits} that it had before. */
    public final void putBits(int index, long bits) {
        int size = kind.bytesPerElement;
        indexedView(getLength()).putBits((long) index * size, size, false, bits);
    }

    /** Read an element after the caller has validated its index against the current buffer. */
    abstract double readElement(JSByteBuffer buffer, long index);

    JSValue readJSElement(JSByteBuffer buffer, long index) {
        return JSNumber.of(readElement(buffer, index));
    }

    /**
     * Search the elements for a value, comparing their bytes rather than a value made from each.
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
    public final long search(JSContext caller, ElementSearch search, JSValue wanted, long start, long end) {
        long currentLength = getLength();
        if (wanted instanceof JSUndefined) {
            // No element is undefined, but reading an index the view has lost since the search began is.
            long missing = Math.max(start, currentLength);
            return search == ElementSearch.INCLUDES && missing < end ? missing : ElementSearch.NOT_FOUND;
        }
        end = Math.min(end, currentLength);
        if (start >= end) {
            return ElementSearch.NOT_FOUND;
        }
        long bits;
        long mask = kind.bytesPerElement == Long.BYTES ? -1L : (1L << (kind.bytesPerElement * Byte.SIZE)) - 1;
        if (wanted instanceof JSNumber number) {
            double value = number.value();
            if (Double.isNaN(value) && search == ElementSearch.INCLUDES && kind.isFloatingPoint()) {
                // Many bit patterns are NaN.
                return ElementSearch.UNSUPPORTED;
            }
            if (!kind.represents(value)) {
                return ElementSearch.NOT_FOUND;
            }
            bits = value == 0 ? 0 : kind.toBits(value);
            if (bits == 0 && kind.isFloatingPoint()) {
                // The sign does not tell the two zeros apart.
                mask >>>= 1;
            }
        } else if (wanted instanceof JSBigInt bigInt && kind.represents(bigInt.value())) {
            bits = bigInt.value().longValue();
        } else {
            return ElementSearch.NOT_FOUND;
        }
        // Another agent can write to a shared buffer, and must not be seen to have written half an element.
        return buffer instanceof JSArrayBuffer
                ? searchBytes(caller, search, indexedView(currentLength), start, end, bits, mask)
                : ElementSearch.UNSUPPORTED;
    }

    private long searchBytes(JSContext caller, ElementSearch search, JSByteBuffer buffer, long start, long end,
            long bits, long mask) {
        boolean reverse = search == ElementSearch.LAST_INDEX_OF;
        int size = kind.bytesPerElement;
        long from = start * size;
        long to = end * size;
        while (from < to) {
            // The bytes of one page are in one array. The next page can be in another.
            long first = reverse ? to - size : from;
            int pageOffset = buffer.arrayOffsetAt(first) % JSByteBuffer.PAGE_SIZE;
            int pageBytes = reverse ? pageOffset + size : JSByteBuffer.PAGE_SIZE - pageOffset;
            int count = (int) Math.min(to - from, pageBytes);
            long runStart = reverse ? to - count : from;
            byte[] bytes = buffer.readableArrayAt(first);
            long found = ElementSearch.NOT_FOUND;
            if (bytes != null) {
                int offset = buffer.arrayOffsetAt(runStart);
                int position = search.find(bytes, offset, offset + count, size, bits, mask);
                if (position >= 0) {
                    found = runStart + position - offset;
                }
            } else if (bits == 0) {
                found = first;
            }
            long visited = found < 0 ? count : reverse ? to - found : found - from + size;
            caller.getVirtualMachine().chargeExecutionInterrupt((int) visited / size);
            if (found >= 0) {
                return found / size;
            }
            if (reverse) {
                to = runStart;
            } else {
                from += count;
            }
        }
        return ElementSearch.NOT_FOUND;
    }

    /** A numeric index is already canonical. Even an invalid index must convert the assigned value. */
    @Override
    public final void set(int index, JSValue value) {
        integerIndexedElementSet(index, value);
    }

    @Override
    public void set(JSPropertyKey key, JSValue value) {
        long canonicalNumericIndex = resolveCanonicalNumericIndex(key);
        if (canonicalNumericIndex == CANONICAL_NUMERIC_INDEX_NOT_CANONICAL) {
            super.set(key, value);
            return;
        }
        // TypedArray [[Set]] with SameValue(O, Receiver) = true
        // Always call integerIndexedElementSet which performs value conversion
        // (ToNumber/ToBigInt) BEFORE checking detached/bounds per spec.
        if (canonicalNumericIndex < 0) {
            // Invalid numeric index strings must still run conversion side effects.
            integerIndexedElementSet(CANONICAL_NUMERIC_INDEX_INVALID, value);
            return;
        }
        integerIndexedElementSet(canonicalNumericIndex, value);
    }

    /**
     * TypedArray.prototype.set(array, offset) Copy values from array into this TypedArray.
     */
    public void setArray(JSValue source, long offset) {
        long currentLength = getLength();
        if (offset < 0 || offset > currentLength) {
            throw new JSRangeErrorException("TypedArray offset out of range");
        }

        if (!(source instanceof JSObject object)) {
            return;
        }
        long count;
        if (object instanceof JSTypedArray array) {
            count = array.getLength();
        } else if (object instanceof JSArray array) {
            count = toArrayLikeLength(context, JSNumber.of(array.getLength()));
        } else {
            JSValue lengthValue = object.get(JSPropertyKey.LENGTH);
            if (context.hasPendingException()) {
                return;
            }
            count = toArrayLikeLength(context, lengthValue);
            if (context.hasPendingException()) {
                return;
            }
        }
        if (count > currentLength - offset) {
            throw new JSRangeErrorException("Source array too large");
        }
        setElements(object, offset, count);
    }

    final void setBigIntElement(long index, JSValue value) {
        long longValue = JSTypeConversions.toBigInt64(context, value);
        checkIndex(index);
        JSByteBuffer buffer = getByteBuffer();
        // Write raw signed 64-bit value directly to avoid precision loss via double.
        buffer.putLong(index * Long.BYTES, longValue);
    }

    /**
     * Set an element from a number.
     */
    public final void setElement(long index, double value) {
        checkIndex(index);
        writeElement(getByteBuffer(), index, value);
    }

    /**
     * Store the elements of an array-like, whose length has been read, into this TypedArray.
     *
     * @param object
     *            the array-like
     * @param offset
     *            the index of the first element here
     * @param count
     *            the number of elements
     */
    public final void setElements(JSObject object, long offset, long count) {
        for (long i = 0; i < count; i++) {
            JSValue value;
            if (object instanceof JSTypedArray array) {
                value = array.getJSElement(i);
            } else if (object instanceof JSArray array) {
                value = array.get(i);
            } else {
                value = object.get(JSPropertyKey.fromIndex(i));
            }
            if (context.hasPendingException()) {
                return;
            }
            setJSElement(offset + i, value);
            if (context.hasPendingException()) {
                return;
            }
        }
    }

    final void setIndexedBigInt(long index, JSValue value) {
        long longValue;
        try {
            longValue = JSTypeConversions.toBigInt64(context, value);
        } catch (JSTypeErrorException e) {
            context.throwTypeError(e.getMessage());
            return;
        } catch (JSSyntaxErrorException e) {
            context.throwSyntaxError(e.getMessage(), e.getSourceLocation());
            return;
        }
        JSByteBuffer buffer = indexedWriteView(index);
        if (buffer != null) {
            buffer.putLong(index * Long.BYTES, longValue);
        }
    }

    /**
     * Set an element from a JSValue, performing the appropriate type conversion. Regular typed arrays convert to
     * Number, BigInt typed arrays override to convert to BigInt.
     */
    protected void setJSElement(long index, JSValue value) {
        setElement(index, JSTypeConversions.toDouble(context, value));
    }

    /**
     * Override 3-arg setWithResult to route through the JSValue receiver version, ensuring TypedArray's canonical
     * numeric index handling is used when called by generic Array.prototype methods (e.g., copyWithin, fill).
     */
    @Override
    public boolean setWithResult(JSPropertyKey key, JSValue value) {
        return setWithResult(key, value, (JSValue) this);
    }

    /**
     * TypedArray [[Set]](P, V, Receiver) - ES spec 10.4.5.5 Handles the case where Receiver may be any ECMAScript value
     * (not just an object). Following QuickJS JS_SetPropertyInternal typed_array_oob handling.
     */
    @Override
    public boolean setWithResult(JSPropertyKey key, JSValue value, JSValue receiver) {
        long canonicalNumericIndex = resolveCanonicalNumericIndex(key);
        if (canonicalNumericIndex == CANONICAL_NUMERIC_INDEX_NOT_CANONICAL) {
            return super.setWithResult(key, value, receiver);
        }
        // Step b.i: If SameValue(O, Receiver) is true
        if (receiver == this) {
            // Perform TypedArraySetElement(O, numericIndex, V)
            set(key, value);
            return !context.hasPendingException();
        }
        // Step b.ii: If IsValidIntegerIndex(O, numericIndex) is false, return true
        if (canonicalNumericIndex < 0 || buffer.isDetached() || canonicalNumericIndex >= getLength()) {
            return true;
        }
        // Valid integer index with different receiver.
        // Per ES2024 10.4.5.5 step 3: Return ? OrdinarySet(O, P, V, Receiver).
        // The TypedArray element acts as an own writable data property, so OrdinarySet
        // skips prototype chain walk and goes directly to setting on the receiver.
        if (receiver instanceof JSObject receiverObject) {
            JSPropertyDescriptor existingDescriptor = receiverObject.getOwnPropertyDescriptor(key);
            if (context.hasPendingException()) {
                return false;
            }
            if (existingDescriptor != null) {
                if (existingDescriptor.isAccessorDescriptor()) {
                    return false;
                }
                if (!existingDescriptor.isWritable()) {
                    return false;
                }
                JSPropertyDescriptor valueDescriptor = new JSPropertyDescriptor();
                valueDescriptor.setValue(value);
                return receiverObject.defineProperty(key, valueDescriptor);
            }
            if (!receiverObject.isExtensible()) {
                return false;
            }
            return receiverObject.createDataProperty(key, value);
        }
        return false;
    }

    /**
     * TypedArray.prototype.subarray(begin, end) Returns a new TypedArray view on the same buffer.
     */
    public JSTypedArray subarray(long begin, long end) {
        // Normalize indices
        long currentLength = getLength();
        begin = JSArrayBuffer.sliceIndex(begin, currentLength);
        end = JSArrayBuffer.sliceIndex(end, currentLength);

        long newLength = Math.max(end - begin, 0);
        long newByteOffset = byteOffset + begin * kind.bytesPerElement;

        return createView(buffer, newByteOffset, newLength);
    }

    @Override
    public String toString() {
        long currentLength = getLength();
        if (currentLength == 0) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (long i = 0; i < currentLength; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(formatElement(getElement(i)));
        }
        return builder.toString();
    }

    /** Store the low bits of a number in an integer element, or the nearest value in a floating-point element. */
    abstract void writeElement(JSByteBuffer buffer, long index, double value);

    /** The buffer of a view, or null for any other value. */
    private static Object bufferOf(JSValue value) {
        return value instanceof JSTypedArray array
                ? array.buffer
                : value instanceof JSDataView view ? view.getBuffer() : null;
    }

    public static String describeInvalidLength(String length) {
        return "Invalid typed array length: " + length;
    }

    public static String describeInvalidOffset(String offset) {
        return "Start offset " + offset + " is outside the bounds of the buffer";
    }

    /**
     * The number at an index, for a caller that expects a typed array of one class, whose elements are numbers. Its
     * methods and its kind are constants for a compiler then.
     *
     * @return the number, or a value for which {@link JSArray#isDenseNumber} is false for any other receiver or index
     */
    public static double getNumber(JSValue receiver, Class<?> type, int index) {
        if (receiver.getClass() == type) {
            JSTypedArray array = (JSTypedArray) receiver;
            long length = array.getLength();
            if (index >= 0 && index < length) {
                return array.readElement(array.indexedView(length), index);
            }
        }
        return JSArray.HOLE;
    }

    private static boolean isValidDoubleString(String string) {
        if ("NaN".equals(string) || "Infinity".equals(string) || "-Infinity".equals(string)) {
            return true;
        }

        int index = 0;
        int length = string.length();
        if (string.charAt(index) == '-') {
            index++;
            if (index >= length) {
                return false;
            }
        }

        return JSTypeConversions.hasDecimalDigits(string, index);
    }

    /**
     * Format a number the same way as JavaScript's ToString(Number). Used by isCanonicalNumericIndex to check
     * round-trip identity.
     */
    private static String numberToString(double value) {
        return DtoaConverter.convert(value);
    }

    /** Whether two values are different views that can have elements in common. */
    public static boolean overlaps(JSValue first, JSValue second) {
        Object buffer = first == second ? null : bufferOf(first);
        return buffer != null && buffer == bufferOf(second);
    }

    /**
     * Resolve a key for integer-indexed exotic semantics.
     *
     * @return non-negative integer index when canonical and valid; {@link #CANONICAL_NUMERIC_INDEX_INVALID} when
     *         canonical numeric but invalid integer index; {@link #CANONICAL_NUMERIC_INDEX_NOT_CANONICAL} otherwise.
     */
    private static long resolveCanonicalNumericIndex(JSPropertyKey key) {
        long typedArrayIndex = toTypedArrayIndex(key);
        if (typedArrayIndex >= 0) {
            return typedArrayIndex;
        }
        if (key.isSymbol()) {
            return CANONICAL_NUMERIC_INDEX_NOT_CANONICAL;
        }
        String keyString = key.toPropertyString();
        if (keyString.isEmpty()) {
            return CANONICAL_NUMERIC_INDEX_NOT_CANONICAL;
        }
        if ("-0".equals(keyString)) {
            return CANONICAL_NUMERIC_INDEX_INVALID;
        }
        char firstCharacter = keyString.charAt(0);
        if (!((firstCharacter >= '0' && firstCharacter <= '9') || firstCharacter == '-' || firstCharacter == 'I'
                || firstCharacter == 'N')) {
            return CANONICAL_NUMERIC_INDEX_NOT_CANONICAL;
        }
        if (!isValidDoubleString(keyString)) {
            return CANONICAL_NUMERIC_INDEX_NOT_CANONICAL;
        }
        double numericIndex = Double.parseDouble(keyString);
        if (!numberToString(numericIndex).equals(keyString)) {
            return CANONICAL_NUMERIC_INDEX_NOT_CANONICAL;
        }
        if (!Double.isFinite(numericIndex) || numericIndex != Math.floor(numericIndex) || numericIndex < 0) {
            return CANONICAL_NUMERIC_INDEX_INVALID;
        }
        long integerIndex = (long) numericIndex;
        if (integerIndex != numericIndex) {
            return CANONICAL_NUMERIC_INDEX_INVALID;
        }
        return integerIndex;
    }

    /**
     * Whether two values are the same object, or views that can have elements in common. A store into the second one
     * can then change what a read from the first one gives. The same goes for the first element of an object from which
     * the other one inherits.
     */
    public static boolean sharesElements(JSValue first, JSValue second) {
        return first == second || overlaps(first, second)
                || second instanceof JSObject prototype && !prototype.mayHaveIndexedProperties()
                        && first instanceof JSObject object && object.inheritsElementsFrom(prototype);
    }

    protected static long toArrayLikeLength(JSContext context, JSValue value) {
        long length = JSTypeConversions.toLength(context, JSTypeConversions.toNumber(context, value));
        if (length > JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH) {
            throw new JSRangeErrorException(describeInvalidLength(String.valueOf(length)));
        }
        return length;
    }

    /**
     * Try to interpret a JSPropertyKey as a typed array integer index. Returns the index if it's a valid canonical
     * numeric index string, or -1 otherwise.
     */
    private static long toTypedArrayIndex(JSPropertyKey key) {
        int fastIndex = key.toIndex();
        if (fastIndex >= 0) {
            return fastIndex;
        }
        if (!key.isString()) {
            return -1;
        }
        String keyString = key.asString();
        if (keyString == null || keyString.isEmpty()) {
            return -1;
        }
        // Fast path: single digit
        char firstCharacter = keyString.charAt(0);
        if (keyString.length() == 1 && firstCharacter >= '0' && firstCharacter <= '9') {
            return firstCharacter - '0';
        }
        // Must start with a digit (not '-' or '+')
        if (firstCharacter < '0' || firstCharacter > '9') {
            return -1;
        }
        // No leading zeros (except "0" itself, handled above)
        if (firstCharacter == '0') {
            return -1;
        }
        long parsedValue = firstCharacter - '0';
        for (int characterIndex = 1; characterIndex < keyString.length(); characterIndex++) {
            char character = keyString.charAt(characterIndex);
            if (character < '0' || character > '9') {
                return -1;
            }
            int digit = character - '0';
            if (parsedValue > (JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH - digit) / 10L) {
                return -1;
            }
            parsedValue = parsedValue * 10 + digit;
        }
        return parsedValue;
    }

    /**
     * Store a number for a caller that expects a typed array of one class, if that does no more than change the
     * element.
     *
     * @return false when nothing has been stored
     */
    public static boolean tryPutNumber(JSValue receiver, Class<?> type, int index, double value) {
        if (receiver.getClass() != type) {
            return false;
        }
        JSTypedArray array = (JSTypedArray) receiver;
        long length = array.getLength();
        if (index < 0 || index >= length || array.buffer.isShared()) {
            return false;
        }
        array.writeElement(array.indexedView(length), index, value);
        return true;
    }
}
