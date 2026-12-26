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
     * Add the values that can be read ahead. The intrinsic adder runs no script that could change what is iterated,
     * except for a BigInt, whose value a host can supply. The steps that follow add the rest.
     *
     * @param source
     *            the iterator, or null when its values cannot be read ahead
     */
    private static void addAhead(JSContext context, JSObject collection, JSNativeFunction adder,
            JSNativeCallback.Store store, JSIterator source) {
        int count = source == null ? 0 : JSIteratorHelper.IteratorRecord.BATCH_SIZE;
        while (count == JSIteratorHelper.IteratorRecord.BATCH_SIZE && adder.canCallDirect(context)) {
            context.getVirtualMachine().checkExecutionInterrupt();
            JSIterator.Ahead ahead = source.peek(count);
            count = ahead.count();
            for (int i = 0; i < count; i++) {
                JSValue value = ahead.values()[i];
                if (value instanceof JSBigInt) {
                    count = i;
                    break;
                }
                store.put(null, collection, value, JSUndefined.INSTANCE);
            }
            source.skip(count);
        }
    }

    /**
     * Call the adder with an entry's key and value, or with the item.
     *
     * @return true when added; false with an exception pending
     */
    private static boolean addItem(JSContext context, JSObject collection, JSValue adder, JSNativeCallback.Store store,
            JSValue item, boolean entries) {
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
            // Iterator steps and property gets can run host code. Recheck call eligibility before each write.
            if (store != null && !(key instanceof JSBigInt) && ((JSNativeFunction) adder).canCallDirect(context)) {
                context.getVirtualMachine().checkExecutionInterrupt();
                store.put(null, collection, key, value);
            } else if (entries) {
                JSCall.call(context, adder, collection, key, value);
            } else {
                JSCall.call(context, adder, collection, key);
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

        // Both receiver and adder are fixed for the lifetime of the iterator. A keyed write is total once
        // its operands pass the guards. Other callbacks still receive their entire argument list.
        JSNativeCallback.Store store = adder instanceof JSNativeFunction function
                && function.getDirectCallback(context) instanceof JSNativeCallback.Write write && write.keyed()
                && write.type().isInstance(collection) && write.arity() == (entries ? 2 : 1) ? write.store() : null;
        if (store != null && !entries) {
            addAhead(context, collection, (JSNativeFunction) adder, store, iteratorRecord.getPeekable());
        }
        // Failures from advancing the iterator do not close it; every failure after a step does.
        while (iteratorRecord.advance(context)) {
            if (!addItem(context, collection, adder, store, iteratorRecord.value(), entries)) {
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
