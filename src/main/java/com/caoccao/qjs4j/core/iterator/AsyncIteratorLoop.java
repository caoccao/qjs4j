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

package com.caoccao.qjs4j.core.iterator;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSNativeCallback;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.core.property.PropertyKey;

/** The promise reactions driving one asynchronous iteration, reused across its elements. */
final class AsyncIteratorLoop {
    private final JSAsyncIterator.AsyncIterationCallback callback;
    private final JSPromise completion;
    private final JSContext context;
    private final JSAsyncIterator iterator;
    private final JSNativeFunction nextFulfilled;
    private final JSNativeFunction nextRejected;
    private JSNativeFunction processed;
    private JSNativeFunction processError;

    AsyncIteratorLoop(JSContext context, JSAsyncIterator iterator, JSAsyncIterator.AsyncIterationCallback callback) {
        this.context = context;
        this.iterator = iterator;
        this.callback = callback;
        completion = context.createJSPromise();
        nextFulfilled = new JSNativeFunction(context, "onNextFulfilled", 1, this::accept);
        nextRejected = new JSNativeFunction(context, "onNextRejected", 1, this::reject);
    }

    private JSValue accept(JSContext child, JSValue receiver, JSValue[] args) {
        JSValue result = JSValue.argumentOrUndefined(args, 0);
        if (!(result instanceof JSObject object)) {
            JSValue error = context.throwTypeError(
                    "Iterator result " + JSAsyncIterator.describeIteratorResult(result) + " is not an object");
            context.clearPendingException();
            completion.reject(error);
        } else if (JSTypeChecking.isTruthy(object.get("done"))) {
            completion.fulfill(JSUndefined.INSTANCE);
        } else {
            JSPromise processing = callback.iterate(object.get(PropertyKey.VALUE));
            if (processed == null) {
                processed = new JSNativeFunction(context, "onProcessed", 1, (ctx, self, values) -> {
                    advance();
                    return JSUndefined.INSTANCE;
                });
                processError = completion.rejectHandler(context, "onProcessError");
            }
            processing.observe(child, processed, processError);
        }
        return JSUndefined.INSTANCE;
    }

    private void advance() {
        iterator.next().observe(context, nextFulfilled, nextRejected);
    }

    private JSValue reject(JSContext child, JSValue receiver, JSValue[] args) {
        JSValue reason = JSValue.argumentOrUndefined(args, 0);
        JSPromise closing = iterator.close();
        if (closing == null) {
            completion.reject(reason);
        } else {
            // Either close outcome preserves the original next() rejection.
            JSNativeCallback rejectOriginal = (ctx, self, ignored) -> {
                completion.reject(reason);
                return JSUndefined.INSTANCE;
            };
            closing.observe(child, new JSNativeFunction(context, "onCloseResolve", 1, rejectOriginal),
                    new JSNativeFunction(context, "onCloseReject", 1, rejectOriginal));
        }
        return JSUndefined.INSTANCE;
    }

    JSPromise start() {
        advance();
        return completion;
    }
}
