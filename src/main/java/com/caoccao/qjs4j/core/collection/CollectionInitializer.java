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

package com.caoccao.qjs4j.core.collection;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

/**
 * Shared iterable initialization for Map, Set, WeakMap, and WeakSet. Each collection retains its own storage and adder
 * while sharing the constructor protocol.
 */
public final class CollectionInitializer {
    private CollectionInitializer() {
    }

    /**
     * Call the adder with an entry's key and value, or with the item.
     *
     * @return true when added; false with an exception pending
     */
    private static boolean addItem(JSContext context, JSObject collection, JSValue adder, JSValue item,
            boolean entries) {
        try {
            JSValue key = item;
            JSValue value = JSUndefined.INSTANCE;
            if (entries) {
                if (!(item instanceof JSObject entry)) {
                    context.throwTypeError("Iterator value " + JSCall.describeValue(item) + " is not an entry object");
                    return false;
                }
                key = entry.get(JSPropertyKey.ZERO);
                if (context.hasPendingException()) {
                    return false;
                }
                value = entry.get(JSPropertyKey.ONE);
                if (context.hasPendingException()) {
                    return false;
                }
            }
            // Use the adder captured before iteration. A replacement must receive exactly one or two arguments.
            if (!(adder instanceof JSNativeFunction function)
                    || function.tryCallCollection(context, collection, key, value) == null) {
                if (entries) {
                    JSCall.call(context, adder, collection, key, value);
                } else {
                    JSCall.call(context, adder, collection, key);
                }
            }
            return !context.hasPendingException();
        } catch (RuntimeException exception) {
            // A script error that left a bytecode getter or adder as a Java exception; an engine defect is rethrown.
            context.setPendingException(context.takeRejectionReason(exception));
            return false;
        }
    }

    public static JSObject initializeFromIterable(JSContext context, JSObject collection, JSValue[] args,
            boolean entries) {
        if (args.length == 0 || args[0] instanceof JSUndefined || args[0] instanceof JSNull) {
            return collection;
        }
        JSValue adder = collection.get(entries ? JSPropertyKey.SET : JSPropertyKey.fromString("add"));
        if (context.hasPendingException()) {
            return returnAbruptResult(context, collection);
        }
        if (!JSTypeChecking.isCallable(adder)) {
            return context.throwTypeError("set/add is not a function");
        }

        JSIteratorHelper.IteratorRecord iteratorRecord = JSIteratorHelper.getIterator(context, args[0]);
        if (iteratorRecord == null) {
            return returnAbruptResult(context, collection);
        }

        // Failures from advancing the iterator do not close it; every failure after a step does.
        while (iteratorRecord.advance(context)) {
            if (!addItem(context, collection, adder, iteratorRecord.value(), entries)) {
                iteratorRecord.closeAfterThrow(context);
                return returnAbruptResult(context, collection);
            }
        }
        return context.hasPendingException() ? returnAbruptResult(context, collection) : collection;
    }

    public static void initializePrototypeFromNewTarget(JSContext context, JSObject collection, String name) {
        JSValue newTarget = context.getNativeConstructorNewTarget();
        if (!(newTarget instanceof JSObject newTargetObject)) {
            return;
        }
        JSObject resolvedPrototype = context.getPrototypeFromConstructor(newTargetObject, name);
        if (context.hasPendingException()) {
            return;
        }
        if (resolvedPrototype != null) {
            collection.setPrototype(resolvedPrototype);
        }
    }

    public static JSObject returnAbruptResult(JSContext context, JSObject fallbackObject) {
        JSValue pendingException = context.getPendingException();
        if (pendingException instanceof JSObject pendingObject) {
            return pendingObject;
        }
        return fallbackObject;
    }
}
