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

package com.caoccao.qjs4j.builtins.promise;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

import static com.caoccao.qjs4j.builtins.promise.PromiseConstructor.*;

/** Shared iterator and dictionary algorithms for the Promise combinators. */
enum PromiseCombinator {
    ALL("Promise.all"),
    ALL_KEYED("Promise.allKeyed"),
    ALL_SETTLED("Promise.allSettled"),
    ALL_SETTLED_KEYED("Promise.allSettledKeyed"),
    ANY("Promise.any"),
    RACE("Promise.race");

    private final String methodName;

    PromiseCombinator(String methodName) {
        this.methodName = methodName;
    }

    JSValue apply(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject)) {
            return context.throwTypeError(methodName + " called on non-object");
        }

        PromiseCapability promiseCapability = PromiseCapability.create(context, thisArg);
        if (promiseCapability == null) {
            return JSUndefined.INSTANCE;
        }

        JSValue promiseResolve = callGet(context, thisArg, JSPropertyKey.RESOLVE);
        if (!context.hasPendingException() && !JSTypeChecking.isCallable(promiseResolve)) {
            context.throwTypeError("resolve is not a function");
        }
        if (context.hasPendingException()) {
            return promiseCapability.rejectPending(context);
        }

        JSValue input = JSValue.argumentOrUndefined(args, 0);
        if (this == ALL_KEYED || this == ALL_SETTLED_KEYED) {
            return combineKeyed(context, thisArg, input, promiseCapability, promiseResolve);
        }
        return combineIterable(context, thisArg, input, promiseCapability, promiseResolve);
    }

    private JSValue combineIterable(JSContext context, JSValue thisArg, JSValue iterable,
            PromiseCapability promiseCapability, JSValue promiseResolve) {
        JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIterator(context, iterable);
        if (iterator == null) {
            return promiseCapability.rejectPending(context);
        }
        // Race passes the capability functions through and never collects element values.
        CombinatorResults results = this == RACE ? null : new CombinatorResults(context, this, promiseCapability);
        int index = 0;
        while (true) {
            if (!iterator.advance(context)) {
                if (context.hasPendingException()) {
                    return promiseCapability.rejectPending(context);
                }
                if (results != null && --results.remaining == 0) {
                    return results.finish(context, false);
                }
                return promiseCapability.promise();
            }

            if (results != null) {
                // The engine's own array, not yet visible to script: the write cannot fail.
                results.values.set(index, JSUndefined.INSTANCE);
            }

            JSValue nextPromise = callCallable(context, promiseResolve, thisArg, new JSValue[]{iterator.value()});
            if (context.hasPendingException()) {
                return closeIteratorAndRejectAbruptPromise(context, iterator, promiseCapability);
            }

            JSValue thenMethod = readThen(context, nextPromise);
            if (thenMethod == null) {
                return closeIteratorAndRejectAbruptPromise(context, iterator, promiseCapability);
            }

            JSValue[] handlers = results == null
                    ? new JSValue[]{promiseCapability.resolve(), promiseCapability.reject()}
                    : results.handlers(context, index++);
            callCallable(context, thenMethod, nextPromise, handlers);
            if (context.hasPendingException()) {
                return closeIteratorAndRejectAbruptPromise(context, iterator, promiseCapability);
            }
        }
    }

    private JSValue combineKeyed(JSContext context, JSValue thisArg, JSValue dictionary,
            PromiseCapability promiseCapability, JSValue promiseResolve) {
        if (dictionary.isNullOrUndefined()) {
            context.throwTypeError("Cannot convert undefined or null to object");
            return promiseCapability.rejectPending(context);
        }

        if (!(dictionary instanceof JSObject dictionaryObject)) {
            context.throwTypeError(methodName + " requires an object argument");
            return promiseCapability.rejectPending(context);
        }

        JSObject resultObject = context.createJSObject();
        JSPropertyKey[] propertyKeys = dictionaryObject.enumerableKeys();
        if (context.hasPendingException()) {
            return promiseCapability.rejectPending(context);
        }

        int[] remainingCount = {propertyKeys.length};

        if (propertyKeys.length == 0) {
            callCallable(context, promiseCapability.resolve(), JSUndefined.INSTANCE, new JSValue[]{resultObject});
            return promiseCapability.promise();
        }

        for (JSPropertyKey key : propertyKeys) {
            JSPropertyKey resultKey = JSPropertyKey.fromString(key.toString());
            JSValue value = dictionaryObject.get(resultKey);
            if (context.hasPendingException()) {
                return promiseCapability.rejectPending(context);
            }
            JSValue nextPromise = callCallable(context, promiseResolve, thisArg, new JSValue[]{value});
            if (context.hasPendingException()) {
                return promiseCapability.rejectPending(context);
            }

            JSNativeFunction onFulfilled = keyedElementHandler(context, promiseCapability, resultObject, resultKey,
                    remainingCount, true);
            JSNativeFunction onRejected = keyedElementHandler(context, promiseCapability, resultObject, resultKey,
                    remainingCount, false);

            JSValue thenFn = callGet(context, nextPromise, JSPropertyKey.THEN);
            if (context.hasPendingException()) {
                return promiseCapability.rejectPending(context);
            }
            callCallable(context, thenFn, nextPromise, new JSValue[]{onFulfilled, onRejected});
            if (context.hasPendingException()) {
                return promiseCapability.rejectPending(context);
            }
        }

        return promiseCapability.promise();
    }

    private JSNativeFunction keyedElementHandler(JSContext context, PromiseCapability capability, JSObject result,
            JSPropertyKey key, int[] remaining, boolean fulfilled) {
        return createBuiltinFunction(context, "", 1, (childContext, thisArg, args) -> {
            JSValue value = JSValue.argumentOrUndefined(args, 0);
            if (!fulfilled && this == ALL_KEYED) {
                callCallable(childContext, capability.reject(), JSUndefined.INSTANCE, new JSValue[]{value});
            } else {
                result.set(key, this == ALL_SETTLED_KEYED ? settledResult(childContext, value, fulfilled) : value);
                if (--remaining[0] == 0) {
                    callCallable(childContext, capability.resolve(), JSUndefined.INSTANCE, new JSValue[]{result});
                }
            }
            return JSUndefined.INSTANCE;
        });
    }

    private static JSValue closeIteratorAndRejectAbruptPromise(JSContext context,
            JSIteratorHelper.IteratorRecord iterator, PromiseCapability promiseCapability) {
        // IfAbruptRejectPromise after IteratorClose with the throw completion, which a failing return() cannot replace.
        iterator.closeAfterThrow(context);
        return promiseCapability.rejectPending(context);
    }

    /**
     * Read the {@code then} of what the constructor's resolve has returned. The result is null with an exception
     * pending.
     */
    private static JSValue readThen(JSContext context, JSValue promise) {
        JSValue thenMethod = callGet(context, promise, JSPropertyKey.THEN);
        if (context.hasPendingException()) {
            return null;
        }
        if (!JSTypeChecking.isCallable(thenMethod)) {
            JSCall.throwNotFunction(context, thenMethod);
            return null;
        }
        return thenMethod;
    }

    private static JSObject settledResult(JSContext context, JSValue value, boolean fulfilled) {
        JSObject result = context.createJSObject();
        result.set(JSPropertyKey.STATUS, new JSString(fulfilled ? "fulfilled" : "rejected"));
        result.set(fulfilled ? JSPropertyKey.VALUE : JSPropertyKey.REASON, value);
        return result;
    }

    /** Result slots and outstanding reactions shared by all, allSettled and any. */
    private static final class CombinatorResults {
        private final PromiseCapability capability;
        private final PromiseCombinator mode;
        // One extra element keeps synchronous thenables from settling before iteration finishes.
        private int remaining = 1;
        private boolean settled;
        private final JSArray values;

        CombinatorResults(JSContext context, PromiseCombinator mode, PromiseCapability capability) {
            this.capability = capability;
            this.mode = mode;
            values = context.createJSArray();
        }

        private JSNativeFunction elementHandler(JSContext context, int index, boolean[] called, boolean fulfilled) {
            return createBuiltinFunction(context, "", 1, (childContext, thisValue, args) -> {
                if (!called[0]) {
                    called[0] = true;
                    JSValue value = JSValue.argumentOrUndefined(args, 0);
                    values.set(index, mode == ALL_SETTLED ? settledResult(childContext, value, fulfilled) : value);
                    if (!childContext.hasPendingException() && --remaining == 0) {
                        finish(childContext, mode == ANY);
                    }
                }
                return JSUndefined.INSTANCE;
            });
        }

        JSValue finish(JSContext context, boolean fromAnyRejectHandler) {
            if (settled) {
                return capability.promise();
            }
            settled = true;
            if (mode == ANY) {
                callCallable(context, capability.reject(), JSUndefined.INSTANCE,
                        new JSValue[]{JSAggregateError.createForRejections(context, values)});
            } else {
                callCallable(context, capability.resolve(), JSUndefined.INSTANCE, new JSValue[]{values});
            }
            if (context.hasPendingException()) {
                if (fromAnyRejectHandler) {
                    settled = false;
                }
                return capability.rejectPending(context);
            }
            return capability.promise();
        }

        JSValue[] handlers(JSContext context, int index) {
            boolean[] called = {false};
            JSValue resolve = mode == ANY ? capability.resolve() : elementHandler(context, index, called, true);
            JSValue reject = mode == ALL ? capability.reject() : elementHandler(context, index, called, false);
            remaining++;
            return new JSValue[]{resolve, reject};
        }
    }
}
