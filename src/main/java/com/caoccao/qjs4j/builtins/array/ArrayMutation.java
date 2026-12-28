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

/** In-place Array operations that use Set and DeletePropertyOrThrow on the receiver. */
final class ArrayMutation {
    private ArrayMutation() {
    }

    private static boolean copyOrDeleteElement(JSContext context, JSObject object, JSPropertyKey from,
            JSPropertyKey to) {
        boolean present = object.has(from);
        JSValue value = readPresent(context, object, from, present);
        return !context.hasPendingException() && writeOrDelete(context, object, to, present, value);
    }

    /**
     * Array.prototype.copyWithin(target, start[, end]) ES2015 23.1.3.3 Copies a sequence of array elements within the
     * array.
     */
    static JSValue copyWithin(JSContext context, JSValue thisArg, JSValue[] args) {
        // Step 1: Let O be ? ToObject(this value).
        JSObject object = JSTypeConversions.toObject(context, thisArg);
        if (object == null) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }

        // Step 2: Let len be ? LengthOfArrayLike(O).
        long length = ArrayPrototype.lengthOfArrayLike(context, object);
        if (length < 0) {
            return context.getPendingException();
        }

        ArrayIndexRange.Copy copy = ArrayIndexRange.Copy.read(context, args, length);
        if (copy == null) {
            return context.getPendingException();
        }
        if (object instanceof JSArray array
                && array.copyWithinDense(length, copy.target(), copy.start(), copy.count())) {
            return object;
        }
        return moveElements(context, object, copy.start(), copy.target(), copy.count(), copy.overlapsForward())
                ? object
                : context.getPendingException();
    }

    /**
     * Array.prototype.fill(value[, start[, end]]) ES2015 23.1.3.6 Fills all the elements of an array from a start index
     * to an end index with a static value.
     */
    static JSValue fill(JSContext context, JSValue thisArg, JSValue[] args) {
        // Step 1: Let O be ? ToObject(this value).
        JSObject object = ArrayPrototype.toObjectChecked(context, thisArg);
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }

        JSValue value = JSValue.argumentOrUndefined(args, 0);

        ArrayIndexRange range = ArrayIndexRange.read(context, args, 1, length);
        if (range == null) {
            return context.getPendingException();
        }
        if (object instanceof JSArray array && array.fillDense(length, value, range.start(), range.end())) {
            return object;
        }

        // Step 8: Repeat, while k < final
        for (long i = range.start(); i < range.end(); i++) {
            context.checkExecutionInterrupt();
            JSPropertyKey key = JSPropertyKey.fromIndexString(i);
            if (!PropertyOperations.setOrThrow(context, object, key, value)) {
                return context.getPendingException();
            }
        }

        // Step 9: Return O.
        return object;
    }

    private static boolean moveElements(JSContext context, JSObject object, long from, long to, long count,
            boolean backwards) {
        long step = backwards ? -1 : 1;
        long end = backwards ? -1 : count;
        for (long i = backwards ? count - 1 : 0; i != end; i += step) {
            context.checkExecutionInterrupt();
            if (!copyOrDeleteElement(context, object, JSPropertyKey.fromIndexString(from + i),
                    JSPropertyKey.fromIndexString(to + i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Array.prototype.pop() ES2024 23.1.3.22.
     */
    static JSValue pop(JSContext context, JSValue thisArg) {
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, "pop");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }
        if (object instanceof JSArray array) {
            JSValue removed = array.popDense();
            if (removed != null) {
                return removed;
            }
        }
        if (length == 0) {
            return setEmptyLength(context, object);
        }
        JSValue removed = object.get(JSPropertyKey.fromIndexString(length - 1));
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        return removeLastIndex(context, object, length, removed);
    }

    /**
     * Array.prototype.push(...items) ES2024 23.1.3.23.
     */
    static JSValue push(JSContext context, JSValue thisArg, JSValue[] args) {
        if (thisArg instanceof JSArray array && !context.hasPendingException()) {
            JSNumber result = array.pushDenseAndGetLength(args);
            if (result != null) {
                return result;
            }
        }
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, "push");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }
        // Step 4: a length past 2^53 - 1 is a TypeError, in V8's wording. The message is built only then.
        long newLength = length + args.length;
        if (newLength > NumberPrototype.MAX_SAFE_INTEGER) {
            return context.throwTypeError("Pushing " + args.length + " elements on an array-like of length " + length
                    + " is disallowed, as the total surpasses 2**53-1");
        }
        return writeInsertedValues(context, object, length, args, newLength);
    }

    private static JSValue readPresent(JSContext context, JSObject object, JSPropertyKey key, boolean present) {
        return present && !context.hasPendingException() ? object.get(key) : JSUndefined.INSTANCE;
    }

    /** Delete index {@code length - 1} and store the shorter length, then answer {@code removed}. */
    private static JSValue removeLastIndex(JSContext context, JSObject object, long length, JSValue removed) {
        if (!PropertyOperations.deleteOrThrow(context, object, JSPropertyKey.fromIndexString(length - 1))
                || !PropertyOperations.setOrThrow(context, object, JSPropertyKey.LENGTH, JSNumber.of(length - 1))) {
            return context.getPendingException();
        }
        return removed;
    }

    /**
     * Array.prototype.reverse() Reverses the elements of an array in place.
     */
    static JSValue reverse(JSContext context, JSValue thisArg, JSValue[] args) {
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, "reverse");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }
        if (object instanceof JSArray array && array.reverseDense()) {
            return object;
        }

        for (long lower = 0, upper = length - 1; lower < upper; lower++, upper--) {
            context.checkExecutionInterrupt();
            JSPropertyKey lowerKey = JSPropertyKey.fromIndexString(lower);
            JSPropertyKey upperKey = JSPropertyKey.fromIndexString(upper);

            // Per ES2024: HasProperty then Get for lower, then HasProperty then Get for upper
            boolean lowerPresent = object.has(lowerKey);
            JSValue lowerValue = readPresent(context, object, lowerKey, lowerPresent);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            boolean upperPresent = object.has(upperKey);
            JSValue upperValue = readPresent(context, object, upperKey, upperPresent);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if ((lowerPresent || upperPresent) && (!writeOrDelete(context, object, lowerKey, upperPresent, upperValue)
                    || !writeOrDelete(context, object, upperKey, lowerPresent, lowerValue))) {
                return context.getPendingException();
            }
        }

        return object;
    }

    /** Store length 0 on an empty receiver and answer {@code undefined}; pop and shift on an empty array-like. */
    private static JSValue setEmptyLength(JSContext context, JSObject object) {
        if (!PropertyOperations.setOrThrow(context, object, JSPropertyKey.LENGTH, JSNumber.of(0))) {
            return context.getPendingException();
        }
        return JSUndefined.INSTANCE;
    }

    /**
     * Array.prototype.shift() ES2024 23.1.3.27.
     */
    static JSValue shift(JSContext context, JSValue thisArg) {
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, "shift");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }
        if (object instanceof JSArray array) {
            JSValue removed = array.shiftDense();
            if (removed != null) {
                return removed;
            }
        }
        if (length == 0) {
            return setEmptyLength(context, object);
        }
        JSValue removed = object.get(JSPropertyKey.ZERO);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (!moveElements(context, object, 1, 0, length - 1, false)) {
            return context.getPendingException();
        }
        return removeLastIndex(context, object, length, removed);
    }

    static JSValue spliceInPlace(JSContext context, JSObject object, JSValue[] args, long length, long start,
            long deleteCount, long insertCount, long newLength) {
        JSObject deletedObject = ArrayCopy.copySpeciesRange(context, object, start, deleteCount);
        if (deletedObject == null) {
            return context.hasPendingException() ? context.getPendingException() : JSUndefined.INSTANCE;
        }

        // Step 12: If len + insertCount - actualDeleteCount > 2^53 - 1, throw TypeError
        if (newLength > NumberPrototype.MAX_SAFE_INTEGER) {
            return context.throwTypeError("Invalid array length");
        }
        // Creating the result array can run script (a species constructor), so the guard is checked only now.
        if (object instanceof JSArray array && array.spliceDense(length, start, deleteCount, args)) {
            return deletedObject;
        }

        if (insertCount != deleteCount && !moveElements(context, object, start + deleteCount, start + insertCount,
                length - start - deleteCount, insertCount > deleteCount)) {
            return context.getPendingException();
        }
        for (long i = length - 1; i >= newLength; i--) {
            context.checkExecutionInterrupt();
            if (!PropertyOperations.deleteOrThrow(context, object, JSPropertyKey.fromIndexString(i))) {
                return context.getPendingException();
            }
        }

        if (!writeArguments(context, object, start, args, 2)
                || !PropertyOperations.setOrThrow(context, object, JSPropertyKey.LENGTH, JSNumber.of(newLength))) {
            return context.getPendingException();
        }
        return deletedObject;
    }

    /**
     * Array.prototype.unshift(...items) ES2024 23.1.3.37.
     */
    static JSValue unshift(JSContext context, JSValue thisArg, JSValue[] args) {
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, "unshift");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }
        if (object instanceof JSArray array && array.unshiftDense(args)) {
            return JSNumber.of(array.getLength());
        }
        // Step 4: a length past 2^53 - 1 is a TypeError, in V8's wording.
        long newLength = length + args.length;
        if (newLength > NumberPrototype.MAX_SAFE_INTEGER) {
            return context.throwTypeError("Invalid array length");
        }
        if (args.length > 0 && !moveElements(context, object, 0, args.length, length, true)) {
            return context.getPendingException();
        }
        return writeInsertedValues(context, object, 0, args, newLength);
    }

    private static boolean writeArguments(JSContext context, JSObject object, long target, JSValue[] args, int first) {
        for (int i = first; i < args.length; i++) {
            context.checkExecutionInterrupt();
            if (!PropertyOperations.setOrThrow(context, object, JSPropertyKey.fromIndexString(target++), args[i])) {
                return false;
            }
        }
        return true;
    }

    /** Write the inserted values from {@code target} on, then the new length; push and unshift's final steps. */
    private static JSValue writeInsertedValues(JSContext context, JSObject object, long target, JSValue[] args,
            long newLength) {
        JSNumber resultLength = JSNumber.of(newLength);
        if (!writeArguments(context, object, target, args, 0)
                || !PropertyOperations.setOrThrow(context, object, JSPropertyKey.LENGTH, resultLength)) {
            return context.getPendingException();
        }
        return resultLength;
    }

    private static boolean writeOrDelete(JSContext context, JSObject object, JSPropertyKey key, boolean present,
            JSValue value) {
        return present
                ? PropertyOperations.setOrThrow(context, object, key, value)
                : PropertyOperations.deleteOrThrow(context, object, key);
    }
}
