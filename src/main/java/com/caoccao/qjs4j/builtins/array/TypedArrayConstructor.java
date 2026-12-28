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
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

public final class TypedArrayConstructor {

    private TypedArrayConstructor() {
    }

    public static JSValue call(JSContext context, JSValue thisArg, JSValue[] args) {
        return context.throwTypeError("cannot be called");
    }

    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!JSTypeChecking.isConstructor(thisArg)) {
            return JSCall.throwNotConstructor(context, thisArg);
        }

        JSValue items = JSValue.argumentOrUndefined(args, 0);
        JSValue mapFunctionValue = JSValue.argumentOrUndefined(args, 1);
        JSValue thisArgValue = JSValue.argumentOrUndefined(args, 2);

        // A callable proxy is a mapper too; anything else is named as V8 names a value it cannot call.
        JSValue mapFunction = null;
        if (!(mapFunctionValue instanceof JSUndefined)) {
            if (!JSTypeChecking.isCallable(mapFunctionValue)) {
                return JSCall.throwNotFunction(context, mapFunctionValue);
            }
            mapFunction = mapFunctionValue;
        }

        JSObject source;
        long itemsLength;
        JSObject itemsObject = JSTypeConversions.toObject(context, items);
        if (itemsObject == null) {
            return JSIteratorHelper.throwNotIterable(context, items);
        }

        JSValue iteratorFunction = ArrayFrom.iteratorMethod(context, itemsObject, JSPropertyKey.SYMBOL_ITERATOR, items,
                "%TypedArray%.from requires that the property of the first argument, "
                        + "items[Symbol.iterator], when exists, be a function");
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (iteratorFunction != null) {
            JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIteratorFromMethod(context, items,
                    iteratorFunction);
            JSArray iterableValues = iterator == null ? null : iterator.toList(context);
            if (iterableValues == null) {
                return context.getPendingException();
            }
            source = iterableValues;
            itemsLength = iterableValues.getLength();
        } else {
            source = itemsObject;
            itemsLength = ArrayPrototype.lengthOfArrayLike(context, source);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }

        JSTypedArray target = typedArrayCreate(context, thisArg, itemsLength, "from");
        if (target == null) {
            return context.getPendingException();
        }

        return ArrayFrom.copyMapped(context, source, target, itemsLength, mapFunction, thisArgValue, true)
                ? target
                : context.getPendingException();
    }

    public static JSValue getSpecies(JSContext context, JSValue thisArg, JSValue[] args) {
        return thisArg;
    }

    public static JSValue of(JSContext context, JSValue thisArg, JSValue[] args) {
        // Per ES2024 spec: C must be a constructor, but not necessarily a TypedArray constructor
        if (!JSTypeChecking.isConstructor(thisArg)) {
            return JSCall.throwNotConstructor(context, thisArg);
        }

        int length = args.length;
        // TypedArrayCreate(C, [len]) - construct using the constructor
        JSTypedArray newObject = typedArrayCreate(context, thisArg, length, "of");
        if (newObject == null) {
            return context.getPendingException();
        }

        // Set each item
        for (int k = 0; k < length; k++) {
            newObject.set(JSPropertyKey.fromIndex(k), args[k]);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }
        return newObject;
    }

    private static JSTypedArray typedArrayCreate(JSContext context, JSValue constructor, long length,
            String methodName) {
        return TypedArrayPrototype.constructTypedArray(context, constructor, new JSValue[]{JSNumber.of(length)}, length,
                methodName);
    }
}
