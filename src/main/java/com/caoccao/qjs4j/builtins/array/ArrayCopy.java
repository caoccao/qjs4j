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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.core.property.PropertyOperations;
import com.caoccao.qjs4j.core.*;

/** Copying indexed properties into a new array or species object. */
final class ArrayCopy {
    /** The most elements to copy from an array-like object without a look at the execution deadline. */
    private static final int MAX_BULK_COUNT = 1 << 12;
    /** The most elements a copy can have: it stores every one, holes included, in a Java array. */
    private static final long MAX_COPY_LENGTH = Integer.MAX_VALUE - 8;

    private ArrayCopy() {
    }

    static JSObject copySpeciesRange(JSContext context, JSObject object, long start, long count) {
        // No object but an array can ask for a result of another kind.
        JSValue[] elements = count <= MAX_BULK_COUNT ? object.copyElements(start, count) : null;
        if (elements != null) {
            return context.createJSArray(elements, true);
        }
        JSObject result = ArraySpecies.createSpeciesObject(context, object, count);
        if (result == null) {
            return null;
        }
        if (result instanceof JSArray resultArray && object instanceof JSArray sourceArray
                && resultArray.defineDenseElementsFrom(sourceArray, start, count)) {
            // Cannot fail: the fast path requires a writable length and no non-configurable element.
            resultArray.setLength(count);
            return result;
        }
        for (long i = 0; i < count; i++) {
            context.checkExecutionInterrupt();
            JSValue element = ArrayLikeElements.getPresent(context, object, start + i);
            if (context.hasPendingException()) {
                return null;
            }
            if (element != null && !ArraySpecies.define(context, result, i, element)) {
                return null;
            }
        }
        return PropertyOperations.setOrThrow(context, result, JSPropertyKey.LENGTH, JSNumber.of(count)) ? result : null;
    }

    private static JSValue copySpliced(JSContext context, JSObject object, JSValue[] args, long length, long start,
            long deleteCount, long newLength) {

        // Step 12: If newLength > 2^53 - 1, throw a TypeError exception.
        if (newLength > NumberPrototype.MAX_SAFE_INTEGER) {
            return context.throwTypeError("Invalid array length");
        }

        // An array longer than any array that can be created is a RangeError, as in ArrayCreate step 1.
        if (newLength > MAX_COPY_LENGTH) {
            return context.throwRangeError("Invalid array length");
        }

        CopyResult result = new CopyResult(context, newLength);
        if (!result.copy(context, object, 0, start, 1)) {
            return context.getPendingException();
        }
        for (int i = 2; i < args.length; i++) {
            context.checkExecutionInterrupt();
            result.append(args[i]);
        }
        long suffix = start + deleteCount;
        return result.copy(context, object, suffix, length - suffix, 1)
                ? result.finish(context)
                : context.getPendingException();
    }

    /**
     * Array.prototype.slice([begin[, end]]) Returns a shallow copy of a portion of an array.
     */
    static JSValue slice(JSContext context, JSValue thisArg, JSValue[] args) {
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, "slice");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }

        ArrayIndexRange range = ArrayIndexRange.read(context, args, 0, length);
        if (range == null) {
            return context.getPendingException();
        }

        JSObject result = copySpeciesRange(context, object, range.start(), range.count());
        return result != null
                ? result
                : context.hasPendingException() ? context.getPendingException() : JSUndefined.INSTANCE;
    }

    private static long spliceDeleteCount(JSContext context, JSValue[] args, long remaining) {
        if (args.length < 2) {
            return args.length == 0 ? 0 : remaining;
        }
        long count = ArrayIndexRange.toIntegerIndex(context, args[1]);
        return Math.max(0, Math.min(count, remaining));
    }

    static JSValue spliceElements(JSContext context, JSValue thisArg, JSValue[] args, boolean copy) {
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, copy ? "toSpliced" : "splice");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }

        long start = ArrayIndexRange.relativeIndex(context, args, 0, length, 0);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        long deleteCount = spliceDeleteCount(context, args, length - start);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        long insertCount = Math.max(0, args.length - 2);
        long newLength = length - deleteCount + insertCount;
        return copy
                ? copySpliced(context, object, args, length, start, deleteCount, newLength)
                : ArrayMutation.spliceInPlace(context, object, args, length, start, deleteCount, insertCount,
                        newLength);
    }

    /**
     * Array.prototype.toReversed() ES2023 23.1.3.31 Returns a new array with elements in reversed order (immutable
     * version of reverse).
     */
    static JSValue toReversed(JSContext context, JSValue thisArg, JSValue[] args) {
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, "toReversed");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }

        // An array longer than any array that can be created is a RangeError, as in ArrayCreate step 1.
        if (length > MAX_COPY_LENGTH) {
            return context.throwRangeError("Invalid array length");
        }

        CopyResult result = new CopyResult(context, length);
        return result.copy(context, object, length - 1, length, -1)
                ? result.finish(context)
                : context.getPendingException();
    }

    /**
     * Array.prototype.with(index, value) ES2023 23.1.3.34 Returns a new array with the element at the given index
     * replaced (immutable version of arr[index] = value).
     */
    static JSValue with(JSContext context, JSValue thisArg, JSValue[] args) {
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, "with");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }

        // An array longer than any array that can be created is a RangeError, as in ArrayCreate step 1.
        if (length > MAX_COPY_LENGTH) {
            return context.throwRangeError("Invalid array length");
        }

        long index = ArrayIndexRange.elementIndex(context, args, length);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        if (index < 0 || index >= length) {
            return context
                    .throwRangeError("Invalid index : " + JSCall.describeValue(JSValue.argumentOrUndefined(args, 0)));
        }

        CopyResult result = new CopyResult(context, length);
        if (!result.copy(context, object, 0, index, 1)) {
            return context.getPendingException();
        }
        context.checkExecutionInterrupt();
        result.append(JSValue.argumentOrUndefined(args, 1));
        return result.copy(context, object, index + 1, length - index - 1, 1)
                ? result.finish(context)
                : context.getPendingException();
    }

    private static final class CopyResult {
        private final JSValue[] dense;
        private int next;
        private final JSArray sparse;

        CopyResult(JSContext context, long length) {
            dense = length <= JSArray.MAX_DENSE_SIZE ? new JSValue[(int) length] : null;
            sparse = dense == null ? context.createJSArray(0, (int) length) : null;
        }

        void append(JSValue value) {
            if (dense != null) {
                dense[next++] = value;
            } else {
                sparse.push(value);
            }
        }

        boolean copy(JSContext context, JSObject source, long start, long count, int step) {
            for (long i = 0; i < count; i++) {
                context.checkExecutionInterrupt();
                JSValue value = ArrayPrototype.getElement(context, source, start);
                if (context.hasPendingException()) {
                    return false;
                }
                append(value);
                start += step;
            }
            return true;
        }

        JSArray finish(JSContext context) {
            return dense == null ? sparse : context.createJSArray(dense, true);
        }
    }
}
