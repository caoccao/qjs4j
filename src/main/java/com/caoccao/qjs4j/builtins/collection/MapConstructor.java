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

package com.caoccao.qjs4j.builtins.collection;

import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.collection.JSMap;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

/**
 * Implementation of Map constructor static methods. Based on ES2024 Map specification.
 */
public final class MapConstructor {

    /**
     * Map constructor call handler. Creates a new Map object.
     *
     * @param context
     *            The execution context
     * @param thisArg
     *            The this value (unused for constructor)
     * @param args
     *            The arguments array (optional iterable)
     * @return New Map object
     */
    public static JSValue call(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSMap.create(context, args);
    }

    public static JSValue getSpecies(JSContext context, JSValue thisArg, JSValue[] args) {
        return thisArg;
    }

    /**
     * Map.groupBy(items, callbackFn) ES2024 24.1.2.2 Groups array elements by a key returned from the callback
     * function, returning a Map where keys are callback results and values are arrays.
     */
    public static JSValue groupBy(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length < 2 || !JSTypeChecking.isCallable(args[1])) {
            return context.throwTypeError("not a function");
        }
        JSValue callback = args[1];

        JSValue items = JSValue.argumentOrUndefined(args, 0);
        JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIterator(context, items);
        if (iterator == null) {
            return context.hasPendingException()
                    ? JSUndefined.INSTANCE
                    : JSIteratorHelper.throwNotIterable(context, items);
        }

        JSMap groups = context.createJSMap();
        long index = 0;
        while (true) {
            if (index >= NumberPrototype.MAX_SAFE_INTEGER) {
                context.throwTypeError("too many elements");
                JSIteratorHelper.closeIteratorAfterThrow(context, iterator.iterator());
                return JSUndefined.INSTANCE;
            }

            // A step that fails leaves the iterator open.
            JSValue value = iterator.stepValue(context);
            if (value == null) {
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
                break;
            }

            JSValue key;
            try {
                key = JSCall.call(context, callback, JSUndefined.INSTANCE, value, JSNumber.of(index));
            } catch (RuntimeException e) {
                // A script error from a bytecode callback arrives as a Java exception; an engine defect is rethrown.
                context.setPendingException(context.takeRejectionReason(e));
                key = null;
            }
            if (context.hasPendingException()) {
                JSIteratorHelper.closeIteratorAfterThrow(context, iterator.iterator());
                return JSUndefined.INSTANCE;
            }

            JSValue existingGroup = groups.mapGet(key);
            JSArray group = existingGroup instanceof JSArray existingArray ? existingArray : context.createJSArray();
            if (!(existingGroup instanceof JSArray)) {
                groups.mapSet(key, group);
            }
            group.push(value);
            index++;
        }

        return groups;
    }
}
