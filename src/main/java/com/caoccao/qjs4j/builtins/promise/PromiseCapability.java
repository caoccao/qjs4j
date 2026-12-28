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

import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSTypeChecking;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.promise.HandlerReaction;
import com.caoccao.qjs4j.core.promise.PromiseReaction;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;
import com.caoccao.qjs4j.exceptions.JSException;

/**
 * A promise with the functions that resolve and reject it. The intrinsic constructor would only hand the functions back
 * to the engine. Its promise therefore settles without them, and gets them when a script is about to.
 */
final class PromiseCapability {
    /** The promise of the intrinsic constructor of the realm, or null for one of another constructor. */
    private final JSPromise intrinsic;
    private JSValue promise;
    private JSValue reject = JSUndefined.INSTANCE;
    private JSValue resolve = JSUndefined.INSTANCE;
    /** What the functions of an intrinsic promise share. */
    private final JSPromise.ResolveState state;

    private PromiseCapability(JSPromise intrinsic) {
        this.intrinsic = intrinsic;
        promise = intrinsic;
        state = intrinsic == null ? null : new JSPromise.ResolveState();
    }

    private void createFunctions() {
        if (intrinsic != null && resolve.isUndefined()) {
            JSValue[] functions = intrinsic.createResolvingFunctions(intrinsic.getContext(), state);
            resolve = functions[0];
            reject = functions[1];
        }
    }

    JSValue promise() {
        return promise;
    }

    /** The reaction of {@code then} that settles the promise with the result of a handler. */
    PromiseReaction reaction(JSContext context, JSObject onFulfilled, JSObject onRejected) {
        return intrinsic != null
                ? new HandlerReaction(context, onFulfilled, onRejected, intrinsic)
                : new CapabilityReaction(context, onFulfilled, onRejected);
    }

    JSValue reject() {
        createFunctions();
        return reject;
    }

    JSValue reject(JSContext context, JSValue reason) {
        if (intrinsic == null) {
            return settle(context, reject, reason);
        }
        if (!state.alreadyResolved) {
            state.alreadyResolved = true;
            intrinsic.reject(reason);
        }
        return promise;
    }

    JSValue rejectPending(JSContext context) {
        JSValue reason = context.takePendingException();
        return reject(context, reason == null ? JSUndefined.INSTANCE : reason);
    }

    JSValue resolve() {
        createFunctions();
        return resolve;
    }

    JSValue resolve(JSContext context, JSValue value) {
        if (intrinsic == null) {
            return settle(context, resolve, value);
        }
        if (!state.alreadyResolved) {
            state.alreadyResolved = true;
            intrinsic.resolve(context, value);
        }
        return promise;
    }

    private JSValue settle(JSContext context, JSValue function, JSValue value) {
        PromiseConstructor.callCallable(context, function, JSUndefined.INSTANCE, new JSValue[]{value});
        return context.hasPendingException() ? JSUndefined.INSTANCE : promise;
    }

    /**
     * NewPromiseCapability (ES2024 27.2.1.5).
     *
     * @return the capability; null with an exception pending
     */
    static PromiseCapability create(JSContext context, JSValue constructor) {
        if (constructor instanceof JSNativeFunction && constructor == context.getIntrinsicPromiseConstructor()) {
            return new PromiseCapability(context.createJSPromise());
        }
        if (!JSTypeChecking.isConstructor(constructor)) {
            JSCall.throwNotConstructor(context, constructor);
            return null;
        }
        PromiseCapability promiseCapability = new PromiseCapability(null);
        JSNativeFunction executor = PromiseConstructor.createBuiltinFunction(context, "", 2,
                (childContext, thisArg, args) -> {
                    if (!promiseCapability.resolve.isUndefined() || !promiseCapability.reject.isUndefined()) {
                        return childContext.throwTypeError(
                                "Promise executor has already been invoked with non-undefined arguments");
                    }
                    promiseCapability.resolve = JSValue.argumentOrUndefined(args, 0);
                    promiseCapability.reject = JSValue.argumentOrUndefined(args, 1);
                    return JSUndefined.INSTANCE;
                });

        JSValue promise = JSReflectObject.constructSimple(context, constructor, new JSValue[]{executor});
        if (context.hasPendingException()) {
            return null;
        }
        if (!(promise instanceof JSObject)) {
            return context.rejectTypeError("Promise constructor did not return an object");
        }
        if (!JSTypeChecking.isCallable(promiseCapability.resolve)
                || !JSTypeChecking.isCallable(promiseCapability.reject)) {
            return context.rejectTypeError("Promise resolve or reject function is not callable");
        }
        promiseCapability.promise = promise;
        return promiseCapability;
    }

    /** Settles the promise of another constructor with the functions that its executor has received. */
    private final class CapabilityReaction extends HandlerReaction {
        private CapabilityReaction(JSContext context, JSObject onFulfilled, JSObject onRejected) {
            super(context, onFulfilled, onRejected, null);
        }

        /** Call one of the functions. Return its error, or null. */
        private JSValue call(JSValue function, JSValue argument) {
            try {
                JSCall.call(context, function, JSUndefined.INSTANCE, argument);
                return context.hasPendingException() ? context.takePendingException() : null;
            } catch (RuntimeException e) {
                return context.takeRejectionReason(e);
            }
        }

        @Override
        protected void rejectTarget(JSValue reason) {
            JSValue error = call(reject, reason);
            if (error != null) {
                // Nobody else can take the error of a job.
                throw new JSException(error);
            }
        }

        @Override
        protected void resolveTarget(JSValue value) {
            JSValue error = call(resolve, value);
            if (error != null) {
                rejectTarget(error);
            }
        }
    }
}
