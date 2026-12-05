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

package com.caoccao.qjs4j.core.disposable;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSFunction;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.promise.JSPromise;

/**
 * Represents a JavaScript AsyncDisposableStack object. Tracks disposable callbacks and runs them in LIFO order.
 */
public final class JSAsyncDisposableStack extends JSDisposableStackBase {
    public static final String NAME = "AsyncDisposableStack";
    private boolean movedFrom;

    public JSAsyncDisposableStack(JSContext context) {
        super(context);
    }

    private JSNativeFunction continuation(JSContext context, JSPromise completion, boolean rejected) {
        JSNativeFunction handler = new JSNativeFunction(context, "", 1, (child, receiver, args) -> {
            if (rejected) {
                capability.addError(child, JSValue.argumentOrUndefined(args, 0));
            }
            continueDisposal(child, completion);
            return JSUndefined.INSTANCE;
        });
        context.transferPrototype(handler, JSFunction.NAME);
        return handler;
    }

    /**
     * Run the disposal to its next await, and await that value as {@code await} does: the reaction that runs when it
     * settles takes the next step, so every await is one of the algorithm's and takes one job.
     */
    private void continueDisposal(JSContext context, JSPromise completion) {
        while (true) {
            JSValue awaited = capability.nextAwait(context);
            if (awaited == null) {
                JSValue error = capability.finishAsync();
                if (error == null) {
                    completion.fulfill(JSUndefined.INSTANCE);
                } else {
                    completion.reject(error);
                }
                return;
            }
            JSPromise promise = JSPromise.promiseResolve(context, awaited);
            if (promise != null) {
                promise.observe(context, continuation(context, completion, false),
                        continuation(context, completion, true));
                return;
            }
            // Reading the awaited promise's constructor threw: the await completes with that error.
            capability.addError(context, context.takePendingException());
        }
    }

    /**
     * AsyncDisposableStack.prototype.disposeAsync: dispose the resources, newest first, awaiting the results of the
     * async ones, unless the stack is already disposed.
     *
     * @param context
     *            the execution context
     * @return a promise of the disposal's completion
     */
    public JSValue disposeAsync(JSContext context) {
        JSPromise promise = context.createJSPromise();
        if (disposed) {
            promise.fulfill(JSUndefined.INSTANCE);
            return promise;
        }
        disposed = true;
        capability.beginAsync(null);
        continueDisposal(context, promise);
        return promise;
    }

    @Override
    JSValue disposedError(JSContext context, String operation) {
        if (movedFrom) {
            return context.throwTypeError("Cannot call AsyncDisposableStack.prototype." + operation
                    + " on an already-disposed AsyncDisposableStack");
        }
        return context.throwReferenceError("move".equals(operation)
                ? "Cannot move elements from a disposed stack!"
                : "Cannot add values to a disposed stack!");
    }

    @Override
    public JSValue move(JSContext context) {
        if (disposed) {
            return disposedError(context, "move");
        }
        JSAsyncDisposableStack newStack = new JSAsyncDisposableStack(context);
        context.transferPrototype(newStack, NAME);
        moveResourcesTo(newStack);
        movedFrom = true;
        return newStack;
    }

    public static JSObject create(JSContext context, JSValue... args) {
        JSAsyncDisposableStack stack = new JSAsyncDisposableStack(context);
        context.transferPrototype(stack, NAME);
        return stack;
    }
}
