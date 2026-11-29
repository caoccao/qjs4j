/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.builtins.number.NumberPrototype;

/** In-place Array operations that use Set and DeletePropertyOrThrow on the receiver. */
final class ArrayMutation {
    private ArrayMutation() {
    }

    private static boolean copyOrDeleteElement(JSContext context, JSObject object, PropertyKey from, PropertyKey to) {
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
        JSObject obj = JSTypeConversions.toObject(context, thisArg);
        if (obj == null) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }

        // Step 2: Let len be ? LengthOfArrayLike(O).
        long length = ArrayPrototype.lengthOfArrayLike(context, obj);
        if (length < 0) {
            return context.getPendingException();
        }

        ArrayIndexRange.Copy copy = ArrayIndexRange.Copy.read(context, args, length);
        if (copy == null) {
            return context.getPendingException();
        }
        return moveElements(context, obj, copy.start(), copy.target(), copy.count(), copy.overlapsForward())
                ? obj
                : context.getPendingException();
    }

    /**
     * ES2024 DeletePropertyOrThrow(O, P) — throws TypeError if delete returns false.
     */
    static boolean deleteOrThrow(JSContext context, JSObject obj, PropertyKey key) {
        if (!obj.delete(key)) {
            if (!context.hasPendingException()) {
                context.throwTypeError("Cannot delete property '" + key.toPropertyString() + "'");
            }
            return false;
        }
        return !context.hasPendingException();
    }

    /**
     * Array.prototype.fill(value[, start[, end]]) ES2015 23.1.3.6 Fills all the elements of an array from a start index
     * to an end index with a static value.
     */
    static JSValue fill(JSContext context, JSValue thisArg, JSValue[] args) {
        // Step 1: Let O be ? ToObject(this value).
        JSObject obj = ArrayPrototype.toObjectChecked(context, thisArg);
        long length = ArrayPrototype.checkedLength(context, obj);
        if (length < 0) {
            return context.getPendingException();
        }

        JSValue value = JSValue.argumentOrUndefined(args, 0);

        ArrayIndexRange range = ArrayIndexRange.read(context, args, 1, length);
        if (range == null) {
            return context.getPendingException();
        }

        // Step 8: Repeat, while k < final
        for (long i = range.start(); i < range.end(); i++) {
            context.checkExecutionInterrupt();
            PropertyKey key = PropertyKey.fromIndexString(i);
            if (!setOrThrow(context, obj, key, value)) {
                return context.getPendingException();
            }
        }

        // Step 9: Return O.
        return obj;
    }

    static JSValue insertAtEnd(JSContext context, JSValue thisArg, JSValue[] args, boolean front) {
        JSObject obj = ArrayPrototype.requireArrayLike(context, thisArg, front ? "unshift" : "push");
        long length = ArrayPrototype.checkedLength(context, obj);
        if (length < 0) {
            return context.getPendingException();
        }

        // Per ES2024 step 4: If len + argCount > 2^53 - 1, throw a TypeError
        long newLen = length + args.length;
        if (newLen > NumberPrototype.MAX_SAFE_INTEGER) {
            return context.throwTypeError("Array too long");
        }

        if (front && args.length > 0 && !moveElements(context, obj, 0, args.length, length, true)) {
            return context.getPendingException();
        }
        JSNumber resultLength = JSNumber.of(newLen);
        if (!writeArguments(context, obj, front ? 0 : length, args, 0)
                || !setOrThrow(context, obj, PropertyKey.LENGTH, resultLength)) {
            return context.getPendingException();
        }
        return resultLength;
    }

    private static boolean moveElements(JSContext context, JSObject object, long from, long to, long count,
            boolean backwards) {
        long step = backwards ? -1 : 1;
        long end = backwards ? -1 : count;
        for (long i = backwards ? count - 1 : 0; i != end; i += step) {
            context.checkExecutionInterrupt();
            if (!copyOrDeleteElement(context, object, PropertyKey.fromIndexString(from + i),
                    PropertyKey.fromIndexString(to + i))) {
                return false;
            }
        }
        return true;
    }

    private static String objectTag(JSObject obj) {
        if (obj instanceof JSArray) {
            return "[object Array]";
        }
        if (obj instanceof JSStringObject) {
            return "[object String]";
        }
        return "[object Object]";
    }

    private static JSValue readPresent(JSContext context, JSObject object, PropertyKey key, boolean present) {
        return present && !context.hasPendingException() ? object.get(key) : JSUndefined.INSTANCE;
    }

    static JSValue removeEndElement(JSContext context, JSValue thisArg, boolean first) {
        JSObject obj = ArrayPrototype.requireArrayLike(context, thisArg, first ? "shift" : "pop");
        long length = ArrayPrototype.checkedLength(context, obj);
        if (length < 0) {
            return context.getPendingException();
        }

        if (length == 0) {
            if (!setOrThrow(context, obj, PropertyKey.LENGTH, JSNumber.of(0))) {
                return context.getPendingException();
            }
            return JSUndefined.INSTANCE;
        }
        JSValue removed = obj.get(first ? PropertyKey.ZERO : PropertyKey.fromIndexString(length - 1));
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (first && !moveElements(context, obj, 1, 0, length - 1, false)) {
            return context.getPendingException();
        }
        if (!deleteOrThrow(context, obj, PropertyKey.fromIndexString(length - 1))
                || !setOrThrow(context, obj, PropertyKey.LENGTH, JSNumber.of(length - 1))) {
            return context.getPendingException();
        }
        return removed;
    }

    /**
     * Array.prototype.reverse() Reverses the elements of an array in place.
     */
    static JSValue reverse(JSContext context, JSValue thisArg, JSValue[] args) {
        JSObject obj = ArrayPrototype.requireArrayLike(context, thisArg, "reverse");
        long length = ArrayPrototype.checkedLength(context, obj);
        if (length < 0) {
            return context.getPendingException();
        }

        for (long lower = 0, upper = length - 1; lower < upper; lower++, upper--) {

            context.checkExecutionInterrupt();
            PropertyKey lowerKey = PropertyKey.fromIndexString(lower);
            PropertyKey upperKey = PropertyKey.fromIndexString(upper);

            // Per ES2024: HasProperty then Get for lower, then HasProperty then Get for upper
            boolean lowerPresent = obj.has(lowerKey);
            JSValue lowerValue = readPresent(context, obj, lowerKey, lowerPresent);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            boolean upperPresent = obj.has(upperKey);
            JSValue upperValue = readPresent(context, obj, upperKey, upperPresent);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if ((lowerPresent || upperPresent) && (!writeOrDelete(context, obj, lowerKey, upperPresent, upperValue)
                    || !writeOrDelete(context, obj, upperKey, lowerPresent, lowerValue))) {
                return context.getPendingException();
            }
        }

        return obj;
    }

    /**
     * ES2024 Set(O, P, V, true) — always throws TypeError on failure regardless of strict mode. Generates V8-matching
     * error messages based on the failure reason.
     */
    static boolean setOrThrow(JSContext context, JSObject obj, PropertyKey key, JSValue value) {
        if (!obj.setWithResult(key, value)) {
            if (!context.hasPendingException()) {
                PropertyDescriptor desc = obj.getOwnPropertyDescriptor(key);
                if (desc != null && desc.isDataDescriptor() && !desc.isWritable()) {
                    context.throwTypeError("Cannot assign to read only property '" + key.toPropertyString()
                            + "' of object '" + objectTag(obj) + "'");
                } else if (!obj.isExtensible()) {
                    context.throwTypeError(
                            "Cannot add property " + key.toPropertyString() + ", object is not extensible");
                } else {
                    context.throwTypeError("Cannot set property '" + key.toPropertyString() + "'");
                }
            }
            return false;
        }
        return !context.hasPendingException();
    }

    static JSValue spliceInPlace(JSContext context, JSObject obj, JSValue[] args, long length, long start,
            long deleteCount, long insertCount, long newLen) {
        JSObject deletedObj = ArrayCopy.copySpeciesRange(context, obj, start, deleteCount);
        if (deletedObj == null) {
            return context.hasPendingException() ? context.getPendingException() : JSUndefined.INSTANCE;
        }

        // Step 12: If len + insertCount - actualDeleteCount > 2^53 - 1, throw TypeError
        if (newLen > NumberPrototype.MAX_SAFE_INTEGER) {
            return context.throwTypeError("Array too long");
        }

        if (insertCount != deleteCount && !moveElements(context, obj, start + deleteCount, start + insertCount,
                length - start - deleteCount, insertCount > deleteCount)) {
            return context.getPendingException();
        }
        for (long i = newLen; i < length; i++) {
            context.checkExecutionInterrupt();
            if (!deleteOrThrow(context, obj, PropertyKey.fromIndexString(i))) {
                return context.getPendingException();
            }
        }

        if (!writeArguments(context, obj, start, args, 2)
                || !setOrThrow(context, obj, PropertyKey.LENGTH, JSNumber.of(newLen))) {
            return context.getPendingException();
        }
        return deletedObj;
    }

    private static boolean writeArguments(JSContext context, JSObject object, long target, JSValue[] args, int first) {
        for (int i = first; i < args.length; i++) {
            context.checkExecutionInterrupt();
            if (!setOrThrow(context, object, PropertyKey.fromIndexString(target++), args[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean writeOrDelete(JSContext context, JSObject object, PropertyKey key, boolean present,
            JSValue value) {
        return present ? setOrThrow(context, object, key, value) : deleteOrThrow(context, object, key);
    }
}
