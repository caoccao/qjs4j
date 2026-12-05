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
import com.caoccao.qjs4j.core.buffer.JSTypedArray;
import com.caoccao.qjs4j.core.function.JSCall;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;

public final class TypedArrayConstructor {

    private TypedArrayConstructor() {
    }

    public static JSValue call(JSContext context, JSValue thisArg, JSValue[] args) {
        return context.throwTypeError("cannot be called");
    }

    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!JSTypeChecking.isConstructor(thisArg)) {
            return context.throwTypeError("TypedArray.from called on non-TypedArray constructor");
        }

        JSValue items = JSValue.argumentOrUndefined(args, 0);
        JSValue mapFnValue = JSValue.argumentOrUndefined(args, 1);
        JSValue thisArgValue = JSValue.argumentOrUndefined(args, 2);

        // A callable proxy is a mapper too; anything else is named as V8 names a value it cannot call.
        JSValue mapFn = null;
        if (!(mapFnValue instanceof JSUndefined)) {
            if (!JSTypeChecking.isCallable(mapFnValue)) {
                return context.throwTypeError(JSCall.describeNonCallable(mapFnValue) + " is not a function");
            }
            mapFn = mapFnValue;
        }

        JSObject source;
        long itemsLength;
        JSObject itemsObject = JSTypeConversions.toObject(context, items);
        if (itemsObject == null) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }

        JSValue iteratorFunction = ArrayFrom.iteratorMethod(context, itemsObject, PropertyKey.SYMBOL_ITERATOR, items,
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

        JSTypedArray target = typedArrayCreate(context, thisArg, itemsLength, "TypedArray.from");
        if (target == null) {
            return context.getPendingException();
        }

        return ArrayFrom.copyMapped(context, source, target, itemsLength, mapFn, thisArgValue, true)
                ? target
                : context.getPendingException();
    }

    public static JSValue getSpecies(JSContext context, JSValue thisArg, JSValue[] args) {
        return thisArg;
    }

    public static JSValue of(JSContext context, JSValue thisArg, JSValue[] args) {
        // Per ES2024 spec: C must be a constructor, but not necessarily a TypedArray constructor
        if (!JSTypeChecking.isConstructor(thisArg)) {
            return context.throwTypeError("TypedArray.of called on non-constructor");
        }

        int len = args.length;
        // TypedArrayCreate(C, [len]) - construct using the constructor
        JSTypedArray newObj = typedArrayCreate(context, thisArg, len, "TypedArray.of");
        if (newObj == null) {
            return context.getPendingException();
        }

        // Set each item
        for (int k = 0; k < len; k++) {
            newObj.set(PropertyKey.fromIndex(k), args[k]);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }
        return newObj;
    }

    private static JSTypedArray typedArrayCreate(JSContext context, JSValue constructor, long length,
            String methodName) {
        if (length > Integer.MAX_VALUE) {
            return context.rejectRangeError("invalid array length");
        }
        JSValue target = JSReflectObject.constructSimple(context, constructor, new JSValue[]{JSNumber.of(length)});
        if (context.hasPendingException()) {
            return null;
        }
        if (!(target instanceof JSTypedArray typedArray)) {
            return context.rejectTypeError(methodName + " constructor must return a TypedArray");
        }
        if (typedArray.getLength() < length) {
            return context.rejectTypeError("TypedArray length is too small");
        }
        return typedArray;
    }
}
