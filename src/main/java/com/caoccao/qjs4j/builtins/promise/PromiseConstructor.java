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

import java.util.Arrays;

/**
 * Implementation of Promise constructor and static methods. Based on QuickJS Promise behavior.
 */
public final class PromiseConstructor {

    /**
     * Promise.all(iterable)
     */
    public static JSValue all(JSContext context, JSValue thisArg, JSValue[] args) {
        return PromiseCombinator.ALL.apply(context, thisArg, args);
    }

    /**
     * Promise.allKeyed(dictionary)
     */
    public static JSValue allKeyed(JSContext context, JSValue thisArg, JSValue[] args) {
        return PromiseCombinator.ALL_KEYED.apply(context, thisArg, args);
    }

    /**
     * Promise.allSettled(iterable)
     */
    public static JSValue allSettled(JSContext context, JSValue thisArg, JSValue[] args) {
        return PromiseCombinator.ALL_SETTLED.apply(context, thisArg, args);
    }

    /**
     * Promise.allSettledKeyed(dictionary)
     */
    public static JSValue allSettledKeyed(JSContext context, JSValue thisArg, JSValue[] args) {
        return PromiseCombinator.ALL_SETTLED_KEYED.apply(context, thisArg, args);
    }

    /**
     * Promise.any(iterable)
     */
    public static JSValue any(JSContext context, JSValue thisArg, JSValue[] args) {
        return PromiseCombinator.ANY.apply(context, thisArg, args);
    }

    /**
     * Promise constructor call handler.
     */
    public static JSValue call(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSPromise.create(context, args);
    }

    public static JSValue callCallable(JSContext context, JSValue callable, JSValue thisArg, JSValue[] args) {
        try {
            return JSCall.call(context, callable, thisArg, args);
        } catch (RuntimeException e) {
            captureException(context, e);
            return JSUndefined.INSTANCE;
        }
    }

    static JSValue callGet(JSContext context, JSValue target, JSPropertyKey propertyKey) {
        try {
            if (target instanceof JSObject objectTarget) {
                return objectTarget.get(propertyKey);
            }
            JSObject boxedTarget = JSTypeConversions.toObject(context, target);
            if (boxedTarget == null || context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            return boxedTarget.get(propertyKey);
        } catch (RuntimeException e) {
            captureException(context, e);
            return JSUndefined.INSTANCE;
        }
    }

    /**
     * Leave what JavaScript code threw as the pending exception; an engine defect propagates instead.
     */
    static void captureException(JSContext context, RuntimeException exception) {
        context.setPendingException(context.takeRejectionReason(exception));
    }

    static JSNativeFunction createBuiltinFunction(JSContext context, String functionName, int length,
            JSNativeCallback callback) {
        JSNativeFunction function = new JSNativeFunction(context, functionName, length, callback);
        function.setPrototype(context.getFunctionPrototype());
        return function;
    }

    /**
     * get Promise[@@species]
     */
    public static JSValue getSpecies(JSContext context, JSValue thisArg, JSValue[] args) {
        return thisArg;
    }

    /**
     * Promise.race(iterable)
     */
    public static JSValue race(JSContext context, JSValue thisArg, JSValue[] args) {
        return PromiseCombinator.RACE.apply(context, thisArg, args);
    }

    /**
     * Promise.reject(reason)
     */
    public static JSValue reject(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject)) {
            return context.throwTypeError("PromiseReject called on non-object");
        }
        JSValue reason = JSValue.argumentOrUndefined(args, 0);
        PromiseCapability promiseCapability = PromiseCapability.create(context, thisArg);
        if (promiseCapability == null) {
            return JSUndefined.INSTANCE;
        }
        return promiseCapability.reject(context, reason);
    }

    /**
     * Promise.resolve(value)
     */
    public static JSValue resolve(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject)) {
            return context.throwTypeError("PromiseResolve called on non-object");
        }
        JSValue value = JSValue.argumentOrUndefined(args, 0);

        if (value instanceof JSPromise jsPromise) {
            JSValue constructor = context.hasIntrinsicConstructor(jsPromise)
                    ? context.getIntrinsicPromiseConstructor()
                    : jsPromise.get(JSPropertyKey.CONSTRUCTOR);
            if (constructor == thisArg) {
                return jsPromise;
            }
        }

        PromiseCapability promiseCapability = PromiseCapability.create(context, thisArg);
        if (promiseCapability == null) {
            return JSUndefined.INSTANCE;
        }
        return promiseCapability.resolve(context, value);
    }

    /**
     * Promise.try(callback, ...args)
     */
    public static JSValue tryMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject)) {
            return context.throwTypeError("Promise.try called on non-object");
        }

        PromiseCapability promiseCapability = PromiseCapability.create(context, thisArg);
        if (promiseCapability == null) {
            return JSUndefined.INSTANCE;
        }

        // A callback that is not callable fails when it is called, which rejects the promise.
        JSValue callback = JSValue.argumentOrUndefined(args, 0);
        JSValue[] callbackArgs = args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : JSValue.NO_ARGS;
        JSValue callbackResult = callbackArgs.length == 0 || JSTypeChecking.isCallable(callback)
                ? callCallable(context, callback, JSUndefined.INSTANCE, callbackArgs)
                : context.throwTypeError(JSCall.describeNotApplicable(callback));
        if (context.hasPendingException()) {
            return promiseCapability.rejectPending(context);
        }

        return promiseCapability.resolve(context, callbackResult);
    }

    /**
     * Promise.withResolvers()
     */
    public static JSValue withResolvers(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject)) {
            return context.throwTypeError("Promise.withResolvers called on non-object");
        }

        PromiseCapability promiseCapability = PromiseCapability.create(context, thisArg);
        if (promiseCapability == null) {
            return JSUndefined.INSTANCE;
        }

        JSObject result = context.createJSObject();
        result.createDataProperty(JSPropertyKey.PROMISE, promiseCapability.promise());
        result.createDataProperty(JSPropertyKey.RESOLVE, promiseCapability.resolve());
        result.createDataProperty(JSPropertyKey.REJECT, promiseCapability.reject());
        return result;
    }

}
