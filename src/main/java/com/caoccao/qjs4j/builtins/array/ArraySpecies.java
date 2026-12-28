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
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.PropertyOperations;
import com.caoccao.qjs4j.vm.numeric.NumericCallback;

/** Array-producing operations that honor the receiver’s Symbol.species constructor. */
final class ArraySpecies {
    private ArraySpecies() {
    }

    private static boolean appendConcat(JSContext context, JSObject target, long index, JSValue value) {
        return target instanceof JSArray array && index <= Integer.MAX_VALUE
                && array.setDenseElement((int) index, value) || define(context, target, index, value);
    }

    static JSValue concat(JSContext context, JSValue thisArg, JSValue[] args) {
        // ES2024 23.1.3.1 Array.prototype.concat
        // Step 1: Let O be ? ToObject(this value)
        JSObject object;
        if (thisArg instanceof JSObject jsObject) {
            object = jsObject;
        } else {
            object = JSTypeConversions.toObject(context, thisArg);
            if (object == null || context.hasPendingException()) {
                return context.hasPendingException()
                        ? context.getPendingException()
                        : context.throwTypeError("Array.prototype.concat called on null or undefined");
            }
        }

        // Step 2: Let A be ? ArraySpeciesCreate(O, 0)
        JSObject resultObject = createSpeciesObject(context, object, 0);
        if (resultObject == null) {
            return context.hasPendingException() ? context.getPendingException() : JSUndefined.INSTANCE;
        }
        // Fast path flag: if result is a plain JSArray, use internal array ops
        JSArray resultArray = resultObject instanceof JSArray array ? array : null;
        long resultIndex = 0;

        // Steps 3-4: Process O (this) and each argument
        for (int i = -1; i < args.length; i++) {
            context.checkExecutionInterrupt();
            JSValue element = (i < 0) ? object : args[i];

            // Step 4a: Let spreadable be ? IsConcatSpreadable(E)
            boolean spreadable = isConcatSpreadable(context, element);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }

            if (spreadable) {
                // Step 4b: Spreadable case - iterate through elements
                JSObject elementObject = (JSObject) element;
                long elementLength = ArrayPrototype.lengthOfArrayLike(context, elementObject);
                if (elementLength < 0) {
                    return context.getPendingException();
                }

                if (resultIndex + elementLength > NumberPrototype.MAX_SAFE_INTEGER) { // MAX_SAFE_INTEGER
                    return context.throwTypeError("Array too long");
                }

                for (long k = 0; k < elementLength; k++, resultIndex++) {

                    context.checkExecutionInterrupt();
                    JSValue value = ArrayLikeElements.getPresent(context, elementObject, k);
                    if (context.hasPendingException()
                            || value != null && !appendConcat(context, resultObject, resultIndex, value)) {
                        return context.getPendingException();
                    }
                }
            } else {
                // Step 4c: Non-spreadable - add as single element
                if (resultIndex >= NumberPrototype.MAX_SAFE_INTEGER) {
                    return context.throwTypeError("Array too long");
                }
                if (!appendConcat(context, resultObject, resultIndex, element)) {
                    return context.getPendingException();
                }
                resultIndex++;
            }
        }

        // Step 5: Set length
        if (resultArray != null && resultArray.isLengthWritable()) {
            resultArray.setLength(resultIndex);
        } else if (!PropertyOperations.setOrThrow(context, resultObject, JSPropertyKey.LENGTH,
                JSNumber.of(resultIndex))) {
            return context.getPendingException();
        }
        return resultObject;
    }

    static JSObject createSpeciesObject(JSContext context, JSObject source, long length) {
        JSValue result = context.createJSArraySpecies(source, length);
        if (result == null || context.hasPendingException()) {
            return null;
        }
        if (result instanceof JSObject object) {
            return object;
        }
        return context.rejectTypeError("ArraySpeciesCreate did not return an object");
    }

    static boolean define(JSContext context, JSObject target, long index, JSValue value) {
        JSPropertyKey key = JSPropertyKey.fromIndexString(index);
        if (target.createDataProperty(key, value)) {
            return true;
        }
        if (!context.hasPendingException()) {
            target.throwDefinePropertyFailure(context, key);
        }
        return false;
    }

    private static JSValue filterNumeric(JSContext context, ArrayLikeElements elements, JSValue callback,
            JSValue callbackThis, JSObject result, NumericCallback numeric) {
        int samples = NumericCallback.warmupCount(callback);
        long to = 0;
        for (long i = 0; i < elements.length; i++) {
            context.checkExecutionInterrupt();
            JSValue element = elements.getPresent(i);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (element == null) {
                continue;
            }
            JSValue selected = samples == 0 ? numeric.tryCall(element, i) : null;
            if (selected == null) {
                selected = ArrayLikeElements.callElement(context, callback, callbackThis, element, i, elements.object);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
                if (samples > 0 && element instanceof JSNumber && --samples == 0) {
                    NumericCallback.recordWarmup(callback);
                }
            }
            if (JSTypeChecking.isTruthy(selected)) {
                boolean appended = result instanceof JSArray array && array.tryAppendDataProperty(to, element);
                if (!appended && !define(context, result, to, element)) {
                    return context.getPendingException();
                }
                to++;
            }
        }
        return result;
    }

    static JSValue flatten(JSContext context, JSValue thisArg, JSValue[] args, boolean map) {
        JSObject object = ArrayPrototype.requireArrayLike(context, thisArg, map ? "flatMap" : "flat");
        long length = ArrayPrototype.checkedLength(context, object);
        if (length < 0) {
            return context.getPendingException();
        }

        int depth = 1;
        JSValue mapper = null;
        JSValue callbackThis = JSUndefined.INSTANCE;
        if (map) {
            if (args.length == 0 || !JSTypeChecking.isCallable(args[0])) {
                return JSCall.throwNotFunction(context, JSValue.argumentOrUndefined(args, 0));
            }
            mapper = args[0];
            callbackThis = JSValue.argumentOrUndefined(args, 1);
        } else if (args.length > 0 && !(args[0] instanceof JSUndefined)) {
            double doubleValue = JSTypeConversions.toInteger(context, args[0]);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            depth = doubleValue >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) Math.max(doubleValue, 0);
        }

        // Step 4: Let A be ? ArraySpeciesCreate(O, 0).
        JSObject resultObject = createSpeciesObject(context, object, 0);
        if (resultObject == null) {
            return context.hasPendingException() ? context.getPendingException() : JSUndefined.INSTANCE;
        }

        // Step 5: Perform ? FlattenIntoArray(A, O, sourceLen, 0, depthNum).
        internalFlattenIntoObject(context, object, length, depth, resultObject, 0, mapper, callbackThis);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        return resultObject;
    }

    private static long internalFlattenIntoObject(JSContext context, JSObject source, long sourceLength, int depth,
            JSObject target, long targetIndex, JSValue mapper, JSValue mapperThis) {
        for (long i = 0; i < sourceLength; i++) {
            context.checkExecutionInterrupt();
            JSValue element = ArrayLikeElements.getPresent(context, source, i);
            if (context.hasPendingException()) {
                return targetIndex;
            }
            if (element == null) {
                continue;
            }
            if (mapper != null) {
                element = ArrayLikeElements.callElement(context, mapper, mapperThis, element, i, source);
                if (context.hasPendingException()) {
                    return targetIndex;
                }
            }
            if (depth > 0 && element instanceof JSObject elementObject) {
                int arrayStatus = JSTypeChecking.isArray(context, elementObject);
                if (arrayStatus < 0) {
                    return targetIndex;
                }
                if (arrayStatus > 0) {
                    long elementLength = ArrayPrototype.lengthOfArrayLike(context, elementObject);
                    if (context.hasPendingException()) {
                        return targetIndex;
                    }
                    targetIndex = internalFlattenIntoObject(context, elementObject, elementLength, depth - 1, target,
                            targetIndex, null, JSUndefined.INSTANCE);
                    if (context.hasPendingException()) {
                        return targetIndex;
                    }
                    continue;
                }
            }
            if (!define(context, target, targetIndex, element)) {
                return targetIndex;
            }
            targetIndex++;
        }
        return targetIndex;
    }

    /**
     * IsConcatSpreadable per ES2024 23.1.3.1 step 4a. Following QuickJS JS_isConcatSpreadable.
     */
    private static boolean isConcatSpreadable(JSContext context, JSValue value) {
        if (!(value instanceof JSObject object)) {
            return false;
        }
        JSValue spreadable = object.get(JSPropertyKey.SYMBOL_IS_CONCAT_SPREADABLE);
        if (context.hasPendingException()) {
            return false;
        }
        if (!(spreadable instanceof JSUndefined)) {
            return JSTypeConversions.toBoolean(spreadable) == JSBoolean.TRUE;
        }
        int arrayStatus = JSTypeChecking.isArray(context, object);
        // arrayStatus < 0 means exception (revoked proxy) — caller checks hasPendingException
        return arrayStatus > 0;
    }

    private static JSValue mapNumeric(JSContext context, ArrayLikeElements elements, JSValue callback,
            JSValue callbackThis, JSObject result, NumericCallback numeric) {
        for (long i = 0; i < elements.length; i++) {
            context.checkExecutionInterrupt();
            JSValue element = elements.getPresent(i);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (element == null) {
                continue;
            }
            JSValue mapped = numeric.tryCall(element, i);
            if (mapped == null) {
                mapped = ArrayLikeElements.callElement(context, callback, callbackThis, element, i, elements.object);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
            }
            boolean stored = result instanceof JSArray array && array.tryDefineDenseDataProperty(i, mapped);
            if (!stored && !define(context, result, i, mapped)) {
                return context.getPendingException();
            }
        }
        return result;
    }

    static JSValue mapOrFilter(JSContext context, JSValue thisArg, JSValue[] args, boolean filter) {
        ArrayLikeElements elements = ArrayLikeElements.arrayCallback(context, thisArg, args, filter ? "filter" : "map");
        if (elements == null) {
            return context.getPendingException();
        }
        JSObject object = elements.object;
        long length = elements.length;
        JSValue callback = args[0];

        JSValue callbackThis = JSValue.argumentOrUndefined(args, 1);

        // Step 5: Let A be ? ArraySpeciesCreate(O, len).
        JSObject resultObject = createSpeciesObject(context, object, filter ? 0 : length);
        if (resultObject == null) {
            return context.hasPendingException() ? context.getPendingException() : JSUndefined.INSTANCE;
        }

        if (length > NumericCallback.WARMUP_COUNT) {
            if (filter) {
                NumericCallback numeric = NumericCallback.prepare(context, callback, callbackThis);
                if (numeric != null) {
                    return filterNumeric(context, elements, callback, callbackThis, resultObject, numeric);
                }
            } else {
                NumericCallback numeric = NumericCallback.prepareMap(context, callback, callbackThis);
                if (numeric != null) {
                    return mapNumeric(context, elements, callback, callbackThis, resultObject, numeric);
                }
            }
        }
        long resultIndex = 0;
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            JSValue element = elements.getPresent(i);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (element == null) {
                continue;
            }
            JSValue mapped = ArrayLikeElements.callElement(context, callback, callbackThis, element, i, object);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (filter) {
                if (JSTypeChecking.isTruthy(mapped) && !define(context, resultObject, resultIndex++, element)) {
                    return context.getPendingException();
                }
            } else if (!define(context, resultObject, i, mapped)) {
                return context.getPendingException();
            }
        }
        return resultObject;
    }
}
