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
import com.caoccao.qjs4j.core.function.JSFunction;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;

/** The result promise and its constructor-supplied resolving functions. */
final class PromiseCapability {
    private JSValue promise = JSUndefined.INSTANCE;
    private JSValue reject = JSUndefined.INSTANCE;
    private JSValue resolve = JSUndefined.INSTANCE;
    private PromiseCapability() {
    }

    JSValue promise() {
        return promise;
    }

    JSPromise.ReactionRecord reaction(JSContext context, JSValue handler) {
        JSFunction callback = handler instanceof JSFunction function ? function : null;
        if (promise instanceof JSPromise chained) {
            return new JSPromise.ReactionRecord(callback, chained, context);
        }
        return new JSPromise.ReactionRecord(callback, context, resolve, reject);
    }

    JSValue reject() {
        return reject;
    }

    JSValue reject(JSContext context, JSValue reason) {
        return settle(context, reject, reason);
    }

    JSValue rejectPending(JSContext context) {
        JSValue reason = context.takePendingException();
        return reject(context, reason == null ? JSUndefined.INSTANCE : reason);
    }

    JSValue resolve() {
        return resolve;
    }

    JSValue resolve(JSContext context, JSValue value) {
        return settle(context, resolve, value);
    }

    private JSValue settle(JSContext context, JSValue function, JSValue value) {
        PromiseConstructor.callCallable(context, function, JSUndefined.INSTANCE, new JSValue[]{value});
        return context.hasPendingException() ? JSUndefined.INSTANCE : promise;
    }

    static PromiseCapability create(JSContext context, JSValue constructor) {
        PromiseCapability promiseCapability = new PromiseCapability();
        JSNativeFunction executor = PromiseConstructor.createBuiltinFunction(context, "", 2,
                (childContext, thisArg, args) -> {
                    if (!promiseCapability.resolve.isUndefined() || !promiseCapability.reject.isUndefined()) {
                        return childContext.throwTypeError("Promise capability executor called multiple times");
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
            return context.rejectTypeError("Promise constructor returned non-callable resolve or reject");
        }
        promiseCapability.promise = promise;
        return promiseCapability;
    }
}
