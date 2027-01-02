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

import com.caoccao.qjs4j.builtins.iterator.ElementCallback;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.property.PropertyOperations;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;

/** Constructing and populating arrays from iterables and array-like objects. */
final class ArrayFrom {
    private ArrayFrom() {
    }

    static JSObject construct(JSContext context, JSValue constructor, JSValue[] arguments, long defaultLength,
            String method) {
        if (!JSTypeChecking.isConstructor(constructor)) {
            return context.createJSArray(defaultLength);
        }
        JSValue target = JSReflectObject.constructSimple(context, constructor, arguments);
        if (context.hasPendingException()) {
            return null;
        }
        if (target instanceof JSObject object) {
            return object;
        }
        return context.rejectTypeError(method + " constructor must return an object");
    }

    static boolean copyMapped(JSContext context, JSObject source, JSObject target, long length, JSValue mapper,
            JSValue thisArg, boolean typedTarget) {
        for (long i = 0; i < length; i++) {
            context.checkExecutionInterrupt();
            JSPropertyKey key = JSPropertyKey.fromIndexString(i);
            JSValue value = source.readElement(i);
            if (context.hasPendingException()) {
                return false;
            }
            value = map(context, mapper, thisArg, value, i);
            if (context.hasPendingException()) {
                return false;
            }
            if (typedTarget) {
                target.set(key, value);
                if (context.hasPendingException()) {
                    return false;
                }
            } else if (!define(context, target, i, value)) {
                return false;
            }
        }
        return true;
    }

    static boolean define(JSContext context, JSObject target, long index, JSValue value) {
        JSPropertyKey key = JSPropertyKey.fromIndexString(index);
        if (!target.createDataProperty(key, value) && !context.hasPendingException()) {
            target.throwDefinePropertyFailure(context, key);
        }
        return !context.hasPendingException();
    }

    private static JSValue finish(JSContext context, JSObject target, long length) {
        return PropertyOperations.setOrThrow(context, target, JSPropertyKey.LENGTH, JSNumber.of(length))
                ? target
                : context.getPendingException();
    }

    static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue items = JSValue.argumentOrUndefined(args, 0);
        JSValue mapFunction = null;
        if (args.length > 1 && !(args[1] instanceof JSUndefined)) {
            // A callable proxy is a mapper as much as a function is.
            if (!JSTypeChecking.isCallable(args[1])) {
                return context.throwTypeError(JSCall.describeNonCallable(args[1]) + " is not a function");
            }
            mapFunction = args[1];
        }
        if (mapFunction == null && items instanceof JSArguments arguments && context.isArrayConstructor(thisArg)) {
            JSValue[] values = arguments.listValues(context);
            if (values != null) {
                return context.createJSArray(values, true);
            }
        }
        JSValue mapThisArg = JSValue.argumentOrUndefined(args, 2);
        if (items.isNullOrUndefined()) {
            return JSIteratorHelper.throwNotIterable(context, items);
        }
        JSObject itemsObject = ArrayPrototype.toObjectChecked(context, items);
        if (itemsObject == null || context.hasPendingException()) {
            return context.getPendingException();
        }
        JSValue iteratorFunction = iteratorMethod(context, itemsObject, JSPropertyKey.SYMBOL_ITERATOR, items,
                "%Array%.from requires that the property of the first argument, items[Symbol.iterator], when exists, "
                        + "be a function");
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (iteratorFunction != null) {
            JSObject targetArray = construct(context, thisArg, JSValue.NO_ARGS, 0, "Array.from");
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIteratorFromMethod(context, items,
                    iteratorFunction);
            if (iterator == null) {
                return context.getPendingException();
            }
            long k = mapFunction == null && targetArray instanceof JSArray list && list.getLength() == 0
                    ? iterator.appendTo(list)
                    : 0;
            // A constructor of a script can have kept the array for the callback to see.
            ElementCallback callback = mapFunction != null
                    && (thisArg == context.getIntrinsicGlobal(JSArray.NAME) || !JSTypeChecking.isConstructor(thisArg))
                            ? new ElementCallback(context, mapFunction, mapThisArg)
                            : null;
            while (true) {
                context.checkExecutionInterrupt();
                int ahead = callback == null ? 0 : callback.callAhead(iterator, k);
                if (ahead > 0) {
                    if (!ArraySpecies.define(context, targetArray, k, callback.getResults(), ahead)) {
                        return context.getPendingException();
                    }
                    k += ahead;
                    continue;
                }
                if (!iterator.advance(context)) {
                    if (context.hasPendingException()) {
                        return context.getPendingException();
                    }
                    break;
                }
                try {
                    JSValue mappedValue = map(context, mapFunction, mapThisArg, iterator.value(), k);
                    if (!context.hasPendingException()) {
                        define(context, targetArray, k, mappedValue);
                    }
                } catch (RuntimeException e) {
                    context.setPendingException(context.takeRejectionReason(e));
                }
                if (context.hasPendingException()) {
                    iterator.closeAfterThrow(context);
                    return context.getPendingException();
                }
                k++;
            }
            return finish(context, targetArray, k);
        }

        long length = ArrayPrototype.lengthOfArrayLike(context, itemsObject);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        JSObject target = construct(context, thisArg, new JSValue[]{JSNumber.of(length)}, 0, "Array.from");
        if (target == null || !copyMapped(context, itemsObject, target, length, mapFunction, mapThisArg, false)) {
            return context.getPendingException();
        }
        return finish(context, target, length);
    }

    /** GetMethod(object, key): the callable, a callable proxy included, or null when absent or after an error. */
    static JSValue iteratorMethod(JSContext context, JSObject object, JSPropertyKey key, JSValue receiver,
            String error) {
        JSValue method = object.get(key, receiver);
        if (context.hasPendingException() || method == null || method.isNullOrUndefined()) {
            return null;
        }
        if (JSTypeChecking.isCallable(method)) {
            return method;
        }
        return context.rejectTypeError(error);
    }

    static JSValue map(JSContext context, JSValue mapper, JSValue thisArg, JSValue value, long index) {
        return mapper == null ? value : JSCall.call(context, mapper, thisArg, value, JSNumber.of(index));
    }

    static JSValue of(JSContext context, JSValue thisArg, JSValue[] args) {
        JSObject target = construct(context, thisArg, new JSValue[]{JSNumber.of(args.length)}, 0, "Array.of");
        if (target == null) {
            return context.getPendingException();
        }
        for (int i = 0; i < args.length; i++) {
            context.checkExecutionInterrupt();
            if (!define(context, target, i, args[i])) {
                return context.getPendingException();
            }
        }
        return finish(context, target, args.length);
    }
}
