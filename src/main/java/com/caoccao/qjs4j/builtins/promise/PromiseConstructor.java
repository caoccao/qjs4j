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

package com.caoccao.qjs4j.builtins.promise;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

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
        } catch (Exception e) {
            captureException(context, e);
            return JSUndefined.INSTANCE;
        }
    }

    static JSValue callGet(JSContext context, JSValue target, PropertyKey propertyKey) {
        try {
            if (target instanceof JSObject objectTarget) {
                return objectTarget.get(propertyKey);
            }
            JSObject boxedTarget = JSTypeConversions.toObject(context, target);
            if (boxedTarget == null || context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            return boxedTarget.get(propertyKey);
        } catch (Exception e) {
            captureException(context, e);
            return JSUndefined.INSTANCE;
        }
    }

    static void captureException(JSContext context, Exception exception) {
        if (context.hasPendingException()) {
            return;
        }
        if (exception instanceof JSException jsException) {
            context.setPendingException(jsException.getErrorValue());
        } else if (exception instanceof JSVirtualMachineException vmException && vmException.getThrownValue() != null) {
            context.setPendingException(vmException.getThrownValue());
        } else {
            context.throwError(exception.getMessage() != null ? exception.getMessage() : "Unhandled exception");
        }
    }

    static JSNativeFunction createBuiltinFunction(JSContext context, String functionName, int length,
            JSNativeCallback callback) {
        JSNativeFunction function = new JSNativeFunction(context, functionName, length, callback);
        context.transferPrototype(function, JSFunction.NAME);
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
        if (!JSTypeChecking.isConstructor(thisArg)) {
            return context.throwTypeError("Promise.reject called on non-constructor");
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
        if (!JSTypeChecking.isConstructor(thisArg)) {
            return context.throwTypeError("Promise.resolve called on non-constructor");
        }
        JSValue value = JSValue.argumentOrUndefined(args, 0);

        if (value instanceof JSPromise jsPromise) {
            JSValue constructor = jsPromise.get(PropertyKey.CONSTRUCTOR);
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
        if (!JSTypeChecking.isConstructor(thisArg)) {
            return context.throwTypeError("Promise.try called on non-constructor");
        }
        if (args.length == 0 || !JSTypeChecking.isCallable(args[0])) {
            return context.throwTypeError("Promise.try requires a function");
        }

        PromiseCapability promiseCapability = PromiseCapability.create(context, thisArg);
        if (promiseCapability == null) {
            return JSUndefined.INSTANCE;
        }

        JSValue callback = args[0];
        JSValue[] callbackArgs = args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : JSValue.NO_ARGS;
        JSValue callbackResult = callCallable(context, callback, JSUndefined.INSTANCE, callbackArgs);
        if (context.hasPendingException()) {
            return promiseCapability.rejectPending(context);
        }

        return promiseCapability.resolve(context, callbackResult);
    }

    /**
     * Promise.withResolvers()
     */
    public static JSValue withResolvers(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!JSTypeChecking.isConstructor(thisArg)) {
            return context.throwTypeError("Promise.withResolvers called on non-constructor");
        }

        PromiseCapability promiseCapability = PromiseCapability.create(context, thisArg);
        if (promiseCapability == null) {
            return JSUndefined.INSTANCE;
        }

        JSObject result = context.createJSObject();
        result.set(PropertyKey.PROMISE, promiseCapability.promise());
        result.set(PropertyKey.RESOLVE, promiseCapability.resolve());
        result.set(PropertyKey.REJECT, promiseCapability.reject());
        return result;
    }

}
