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
import com.caoccao.qjs4j.core.error.BuiltinErrors;

/**
 * Implementation of Promise.prototype methods. Based on ES2020 Promise specification (simplified).
 */
public final class PromisePrototype {

    /**
     * Promise.prototype.catch(onRejected) ES2020 25.6.5.1 Returns a new Promise, and attaches a callback for rejection
     * only.
     */
    private static JSValue catchMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        // catch is just then(undefined, onRejected)
        if (thisArg.isNullOrUndefined()) {
            return context.throwTypeError("Cannot read properties of " + thisArg + " (reading 'then')");
        }
        JSValue onRejected = JSValue.argumentOrUndefined(args, 0);
        if (thisArg instanceof JSPromise promise && context.hasIntrinsicThen(promise)) {
            return then(context, promise, JSUndefined.INSTANCE, onRejected);
        }
        return invokeThen(context, thisArg, new JSValue[]{JSUndefined.INSTANCE, onRejected});
    }

    private static JSNativeFunction finallyHandler(JSContext context, JSValue constructor, JSValue onFinally,
            boolean rejected) {
        return PromiseConstructor.createBuiltinFunction(context, "", 1, (childContext, thisValue, args) -> {
            JSValue value = JSValue.argumentOrUndefined(args, 0);
            JSValue result = JSCall.call(childContext, onFinally, JSUndefined.INSTANCE);
            if (childContext.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            JSValue promise = PromiseConstructor.resolve(childContext, constructor, new JSValue[]{result});
            if (childContext.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            JSNativeFunction continuation = PromiseConstructor.createBuiltinFunction(childContext, "", 0,
                    (nestedContext, nestedThis, nestedArgs) -> {
                        if (rejected) {
                            nestedContext.setPendingException(value);
                            return JSUndefined.INSTANCE;
                        }
                        return value;
                    });
            return invokeThen(childContext, promise, new JSValue[]{continuation});
        });
    }

    /**
     * Promise.prototype.finally(onFinally) ES2020 25.6.5.2 Returns a new Promise, and attaches a callback that is
     * called when the promise is settled.
     */
    public static JSValue finallyMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue onFinallyValue = JSValue.argumentOrUndefined(args, 0);
        if (!(thisArg instanceof JSObject promise)) {
            return context.throwTypeError("Promise.prototype.finally called on non-object");
        }
        JSValue constructor = JSCall.speciesConstructor(context, promise, context.getIntrinsicGlobal(JSPromise.NAME));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (!JSTypeChecking.isCallable(onFinallyValue)) {
            return invokeThen(context, thisArg, new JSValue[]{onFinallyValue, onFinallyValue});
        }

        JSNativeFunction thenFinally = finallyHandler(context, constructor, onFinallyValue, false);
        JSNativeFunction catchFinally = finallyHandler(context, constructor, onFinallyValue, true);
        return invokeThen(context, thisArg, new JSValue[]{thenFinally, catchFinally});
    }

    private static JSValue invokeThen(JSContext context, JSValue target, JSValue[] thenArgs) {
        JSValue thenMethod = PromiseConstructor.callGet(context, target, JSPropertyKey.THEN);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (!JSTypeChecking.isCallable(thenMethod)) {
            return JSCall.throwNotFunction(context, thenMethod);
        }
        return PromiseConstructor.callCallable(context, thenMethod, target, thenArgs);
    }

    private static JSValue then(JSContext context, JSPromise promise, JSValue onFulfilled, JSValue onRejected) {
        if (context.hasIntrinsicSpecies(promise)) {
            JSPromise chained = JSPromise.createChained(context, toHandler(onFulfilled), toHandler(onRejected));
            chained.link(promise);
            return chained;
        }
        JSValue constructor = JSCall.speciesConstructor(context, promise, context.getIntrinsicPromiseConstructor());
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        PromiseCapability capability = PromiseCapability.create(context, constructor);
        if (capability == null) {
            return JSUndefined.INSTANCE;
        }
        promise.addReaction(capability.reaction(context, toHandler(onFulfilled), toHandler(onRejected)));
        return capability.promise();
    }

    /**
     * Promise.prototype.then(onFulfilled, onRejected) ES2020 25.6.5.4 Returns a new Promise, and attaches callbacks for
     * fulfillment and/or rejection.
     */
    private static JSValue then(JSContext context, JSValue thisArg, JSValue[] args) {
        return thisArg instanceof JSPromise promise
                ? then(context, promise, JSValue.argumentOrUndefined(args, 0), JSValue.argumentOrUndefined(args, 1))
                : BuiltinErrors.incompatibleReceiver(context, "Promise.prototype.then", thisArg);
    }

    /** The function or proxy to call, or null for a value that is not callable. */
    private static JSObject toHandler(JSValue value) {
        return value instanceof JSObject object && JSTypeChecking.isCallable(object) ? object : null;
    }

    /** The methods that create another promise and add a reaction. */
    public enum Chaining implements JSNativeCallback.Linking {
        CATCH,
        THEN;

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return this == THEN ? then(context, thisArg, args) : catchMethod(context, thisArg, args);
        }

        /**
         * @return the new promise, or null if a script or the host can learn of the call in another way than by the
         *         reaction
         */
        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!(receiver instanceof JSPromise promise) || !context.hasIntrinsicSpecies(promise)
                    || promise.isHandledLate()) {
                return null;
            }
            if (this == THEN) {
                return JSPromise.createChained(context, toHandler(first), toHandler(second));
            }
            return context.hasIntrinsicThen(promise) ? JSPromise.createChained(context, null, toHandler(first)) : null;
        }
    }
}
