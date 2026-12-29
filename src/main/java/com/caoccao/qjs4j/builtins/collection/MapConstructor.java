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

package com.caoccao.qjs4j.builtins.collection;

import com.caoccao.qjs4j.builtins.iterator.ElementCallback;
import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

/**
 * Implementation of Map constructor static methods. Based on ES2024 Map specification.
 */
public final class MapConstructor {

    private static void addToGroup(JSContext context, JSMap groups, JSValue key, JSValue value) {
        JSValue existingGroup = groups.mapGet(key);
        JSArray group = existingGroup instanceof JSArray existingArray ? existingArray : context.createJSArray();
        if (!(existingGroup instanceof JSArray)) {
            groups.mapSet(key, group);
        }
        group.push(value);
    }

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
        JSValue items = JSValue.argumentOrUndefined(args, 0);
        if (JSTypeChecking.isNullish(items)) {
            return context.throwTypeError("Map.groupBy called on null or undefined");
        }
        JSValue callbackFunction = JSValue.argumentOrUndefined(args, 1);
        if (!JSTypeChecking.isCallable(callbackFunction)) {
            return context.throwTypeError(JSCall.describeValue(callbackFunction) + " is not a function");
        }
        ElementCallback callback = new ElementCallback(context, callbackFunction);

        JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIterator(context, items);
        if (iterator == null) {
            return context.getPendingException();
        }

        JSMap groups = context.createJSMap();
        long index = 0;
        while (true) {
            if (index >= NumberPrototype.MAX_SAFE_INTEGER) {
                context.throwTypeError("too many elements");
                iterator.closeAfterThrow(context);
                return JSUndefined.INSTANCE;
            }

            int ahead = callback.callAhead(iterator, index);
            if (ahead > 0) {
                for (int i = 0; i < ahead; i++) {
                    addToGroup(context, groups, callback.getResult(i), callback.getElement(i));
                }
                index += ahead;
                continue;
            }

            // A step that fails leaves the iterator open.
            if (!iterator.advance(context)) {
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
                break;
            }
            JSValue value = iterator.value();

            JSValue key;
            try {
                key = callback.call(value, index);
            } catch (RuntimeException e) {
                // A script error from a bytecode callback arrives as a Java exception; an engine defect is rethrown.
                context.setPendingException(context.takeRejectionReason(e));
                key = null;
            }
            if (context.hasPendingException()) {
                iterator.closeAfterThrow(context);
                return JSUndefined.INSTANCE;
            }

            addToGroup(context, groups, key, value);
            index++;
        }

        return groups;
    }
}
