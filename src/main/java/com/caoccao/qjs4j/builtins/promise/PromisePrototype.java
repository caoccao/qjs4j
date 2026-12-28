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

import com.caoccao.qjs4j.core.error.BuiltinErrors;

import com.caoccao.qjs4j.core.*;

/**
 * Implementation of Promise.prototype methods. Based on ES2020 Promise specification (simplified).
 */
public final class PromisePrototype {

    /**
     * Promise.prototype.catch(onRejected) ES2020 25.6.5.1 Returns a new Promise, and attaches a callback for rejection
     * only.
     */
    public static JSValue catchMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        // catch is just then(undefined, onRejected)
        if (thisArg.isNullOrUndefined()) {
            return context.throwTypeError("Cannot read properties of " + thisArg + " (reading 'then')");
        }
        JSValue[] thenArgs = new JSValue[]{JSUndefined.INSTANCE, JSValue.argumentOrUndefined(args, 0)};
        return invokeThen(context, thisArg, thenArgs);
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

    /**
     * Promise.prototype.then(onFulfilled, onRejected) ES2020 25.6.5.4 Returns a new Promise, and attaches callbacks for
     * fulfillment and/or rejection.
     */
    public static JSValue then(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSPromise promise)) {
            return BuiltinErrors.incompatibleReceiver(context, "Promise.prototype.then", thisArg);
        }

        JSValue constructor = JSCall.speciesConstructor(context, promise, context.getIntrinsicGlobal(JSPromise.NAME));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        PromiseCapability promiseCapability = PromiseCapability.create(context, constructor);
        if (promiseCapability == null) {
            return JSUndefined.INSTANCE;
        }

        promise.addReactions(promiseCapability.reaction(context, JSValue.argumentOrUndefined(args, 0)),
                promiseCapability.reaction(context, JSValue.argumentOrUndefined(args, 1)));

        return promiseCapability.promise();
    }
}
