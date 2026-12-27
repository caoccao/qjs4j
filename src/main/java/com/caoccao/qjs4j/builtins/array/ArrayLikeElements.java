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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.numeric.NumericAccumulator;
import com.caoccao.qjs4j.vm.numeric.NumericCallback;

/** Indexed reads shared by Array and TypedArray methods, using the length captured on entry. */
final class ArrayLikeElements {
    private final JSContext context;
    final long length;
    final JSObject object;
    private final JSTypedArray typedArray;

    private ArrayLikeElements(JSContext context, JSObject object, long length, JSTypedArray typedArray) {
        this.context = context;
        this.object = object;
        this.length = length;
        this.typedArray = typedArray;
    }

    JSValue at(JSValue[] args) {
        long index = ArrayIndexRange.elementIndex(context, args, length);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        return index < 0 || index >= length ? JSUndefined.INSTANCE : getProperty(index);
    }

    JSValue forEach(JSValue[] args) {
        JSValue callback = args[0];
        JSValue callbackThis = JSValue.argumentOrUndefined(args, 1);
        int warmup = NumericCallback.warmupCount(callback);
        NumericAccumulator accumulator = null;
        long calls = 0;
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            JSValue element = getPresent(i);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (element == null) {
                continue;
            }
            if (calls++ == warmup) {
                accumulator = NumericAccumulator.prepare(context, callback, callbackThis);
                if (accumulator != null && warmup > 0) {
                    NumericCallback.recordWarmup(callback);
                }
            }
            if (accumulator != null && accumulator.tryUpdate(element, i)) {
                continue;
            }
            callElement(context, callback, callbackThis, element, i, object);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }
        return JSUndefined.INSTANCE;
    }

    JSValue get(long index) {
        return typedArray == null
                ? ArrayPrototype.getElement(context, object, index)
                : typedArray.getElementOrUndefined(index);
    }

    /** HasProperty followed by Get for ordinary receivers. Java null denotes a hole. */
    JSValue getPresent(long index) {
        if (typedArray != null) {
            return typedArray.getElementOrUndefined(index);
        }
        return getPresent(context, object, index);
    }

    JSValue getProperty(long index) {
        return typedArray == null
                ? object.get(JSPropertyKey.fromIndexString(index))
                : typedArray.getElementOrUndefined(index);
    }

    JSValue reduce(JSValue[] args, boolean reverse) {
        JSValue callback = args[0];
        JSValue accumulator = args.length >= 2 ? args[1] : null;
        int warmup = NumericCallback.warmupCount(callback);
        long calls = 0;
        NumericCallback numeric = null;
        long step = reverse ? -1 : 1;
        long end = reverse ? -1 : length;
        for (long i = reverse ? length - 1 : 0; i != end; i += step) {
            context.checkExecutionInterrupt();
            JSValue element = getPresent(i);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (element == null) {
                continue;
            }
            if (accumulator == null) {
                accumulator = element;
            } else {
                if (calls++ == warmup) {
                    numeric = NumericCallback.prepare(context, callback, JSUndefined.INSTANCE);
                    if (numeric != null && warmup > 0) {
                        NumericCallback.recordWarmup(callback);
                    }
                }
                if (numeric != null) {
                    JSValue result = numeric.tryReduce(accumulator, element);
                    if (result != null) {
                        accumulator = result;
                        continue;
                    }
                }
                accumulator = JSCall.call(context, callback, JSUndefined.INSTANCE, accumulator, element, JSNumber.of(i),
                        object);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
            }
        }
        return accumulator == null
                ? context.throwTypeError("Reduce of empty array with no initial value")
                : accumulator;
    }

    JSValue search(JSValue[] args, ElementSearch search) {
        boolean includes = search == ElementSearch.INCLUDES;
        boolean reverse = search == ElementSearch.LAST_INDEX_OF;
        JSValue missing = includes ? JSBoolean.FALSE : JSNumber.of(-1);
        if (length == 0) {
            return missing;
        }
        JSValue needle = JSValue.argumentOrUndefined(args, 0);
        double offset = args.length < 2
                ? reverse ? length - 1 : 0
                : JSTypeConversions.toInteger(context,
                        reverse
                                ? args[1]
                                : JSTypeConversions.toPrimitiveNatively(context, args[1],
                                        JSTypeConversions.PreferredType.NUMBER));
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (!includes && typedArray != null && typedArray.isOutOfBounds()) {
            return missing;
        }
        long start = ArrayIndexRange.searchStart(offset, length, reverse);
        long found = searchStorage(search, needle, reverse ? 0 : start, reverse ? start + 1 : length);
        if (found != ElementSearch.UNSUPPORTED) {
            return found < 0 ? missing : includes ? JSBoolean.TRUE : JSNumber.of(found);
        }
        long step = reverse ? -1 : 1;
        long end = reverse ? -1 : length;
        for (long i = start; i != end; i += step) {
            context.checkExecutionInterrupt();
            JSValue element = includes ? get(i) : getPresent(i);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (element != null && (includes
                    ? JSTypeConversions.sameValueZero(element, needle)
                    : JSTypeConversions.strictEquals(element, needle))) {
                return includes ? JSBoolean.TRUE : JSNumber.of(i);
            }
        }
        return missing;
    }

    /** Search [start, end) without reading an element at a time, when no read can run script. */
    private long searchStorage(ElementSearch search, JSValue needle, long start, long end) {
        if (typedArray != null) {
            return typedArray.search(context, search, needle, start, end);
        }
        return object instanceof JSArray array
                ? array.searchDense(context, search, needle, start, end)
                : ElementSearch.UNSUPPORTED;
    }

    static ArrayLikeElements arrayCallback(JSContext context, JSValue receiver, JSValue[] args, String method) {
        JSObject object = ArrayPrototype.requireArrayLike(context, receiver, method);
        long length = callbackLength(context, object, args);
        return length < 0 ? null : new ArrayLikeElements(context, object, length, null);
    }

    static long callbackLength(JSContext context, JSObject object, JSValue[] args) {
        long length = ArrayPrototype.checkedLength(context, object);
        if (length >= 0 && (args.length == 0 || !JSTypeChecking.isCallable(args[0]))) {
            JSCall.throwNotFunction(context, JSValue.argumentOrUndefined(args, 0));
            return -1;
        }
        return length;
    }

    static JSValue callElement(JSContext context, JSValue callback, JSValue thisArg, JSValue element, long index,
            JSObject receiver) {
        return JSCall.call(context, callback, thisArg, element, JSNumber.of(index), receiver);
    }

    static ArrayLikeElements capture(JSContext context, JSObject object) {
        long length = ArrayPrototype.checkedLength(context, object);
        return length < 0 ? null : new ArrayLikeElements(context, object, length, null);
    }

    static JSValue getPresent(JSContext context, JSObject object, long index) {
        if (object instanceof JSArray array) {
            JSValue element = array.storedElement(index);
            if (element != null) {
                return element;
            }
        }
        JSPropertyKey key = JSPropertyKey.fromIndexString(index);
        return object.has(key) && !context.hasPendingException() ? object.get(key) : null;
    }

    static ArrayLikeElements ordinary(JSContext context, JSValue receiver, String method) {
        return capture(context, ArrayPrototype.requireArrayLike(context, receiver, method));
    }

    static ArrayLikeElements typed(JSContext context, JSValue receiver, String method) {
        JSTypedArray array = TypedArrayPrototype.validateTypedArray(context, receiver, method);
        return array == null ? null : new ArrayLikeElements(context, array, array.getLength(), array);
    }

    static ArrayLikeElements typedCallback(JSContext context, JSValue receiver, JSValue[] args, String method) {
        JSTypedArray array = TypedArrayPrototype.toTypedArrayForCallback(context, receiver, args, method);
        return array == null ? null : new ArrayLikeElements(context, array, array.getLength(), array);
    }
}
