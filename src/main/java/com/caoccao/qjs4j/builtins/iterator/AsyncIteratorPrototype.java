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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSCall;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.exceptions.JSException;

/**
 * %AsyncIteratorPrototype% built-in methods.
 */
public final class AsyncIteratorPrototype {
    private AsyncIteratorPrototype() {
    }

    /**
     * %AsyncIteratorPrototype%[@@asyncDispose](). Calls `this.return?.(undefined)` and resolves to `undefined`.
     */
    public static JSValue asyncDispose(JSContext context, JSValue thisArg, JSValue[] args) {
        JSPromise resultPromise = context.createJSPromise();

        JSObject iteratorObject;
        if (thisArg instanceof JSObject objectValue) {
            iteratorObject = objectValue;
        } else {
            iteratorObject = JSTypeConversions.toObject(context, thisArg);
            if (context.hasPendingException() || iteratorObject == null) {
                JSValue exception = context.hasPendingException()
                        ? context.getPendingException()
                        : context.throwTypeError("Cannot convert undefined or null to object");
                context.clearAllPendingExceptions();
                resultPromise.reject(exception);
                return resultPromise;
            }
        }

        JSValue returnMethodValue = iteratorObject.get(PropertyKey.RETURN);
        if (resultPromise.rejectPendingException(context)) {
            return resultPromise;
        }
        if (returnMethodValue.isNullOrUndefined()) {
            resultPromise.fulfill(JSUndefined.INSTANCE);
            return resultPromise;
        }
        if (!JSTypeChecking.isCallable(returnMethodValue)) {
            JSValue exception = context.throwTypeError(
                    IteratorPrototype.notCallableProperty(returnMethodValue, PropertyKey.RETURN, iteratorObject));
            context.clearAllPendingExceptions();
            resultPromise.reject(exception);
            return resultPromise;
        }

        JSValue returnResult;
        try {
            returnResult = JSCall.call(context, returnMethodValue, iteratorObject, JSUndefined.INSTANCE);
        } catch (JSException e) {
            resultPromise.reject(e.getErrorValue());
            return resultPromise;
        } catch (RuntimeException e) {
            resultPromise.reject(context.takeRejectionReason(e));
            return resultPromise;
        }
        if (resultPromise.rejectPendingException(context)) {
            return resultPromise;
        }

        JSPromise wrapperPromise = createPromiseResolve(context, returnResult);
        wrapperPromise.observe(context,
                new JSNativeFunction(context, "", 1, (childContext, callbackThisArg, callbackArgs) -> {
                    resultPromise.fulfill(JSUndefined.INSTANCE);
                    return JSUndefined.INSTANCE;
                }), resultPromise.rejectHandler(context, ""));
        return resultPromise;
    }

    private static JSPromise createPromiseResolve(JSContext context, JSValue value) {
        JSPromise wrapperPromise = JSPromise.promiseResolve(context, value);
        if (wrapperPromise == null) {
            wrapperPromise = context.createJSPromise();
            wrapperPromise.rejectPendingException(context);
        }
        return wrapperPromise;
    }
}
