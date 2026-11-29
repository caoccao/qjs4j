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
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

/**
 * Represents a JavaScript AsyncDisposableStack object. Tracks disposable callbacks and runs them in LIFO order.
 */
public final class JSAsyncDisposableStack extends JSDisposableStackBase {
    public static final String NAME = "AsyncDisposableStack";
    private boolean movedFrom;
    private boolean needsAwait;

    public JSAsyncDisposableStack(JSContext context) {
        super(context);
    }

    private void awaitDisposer(JSContext context, JSValue result, int nextIndex, JSValue error, JSPromise completion) {
        JSPromise awaited = context.createJSPromise();
        awaited.resolve(context, result);
        awaited.observe(context, continuation(context, nextIndex, error, completion, false),
                continuation(context, nextIndex, error, completion, true));
    }

    private JSNativeFunction continuation(JSContext context, int nextIndex, JSValue error, JSPromise completion,
            boolean rejected) {
        JSNativeFunction handler = new JSNativeFunction(context, "", 1, (child, receiver, args) -> {
            JSValue nextError = rejected
                    ? mergeDisposalError(child, JSValue.argumentOrUndefined(args, 0), error)
                    : error;
            disposeNextRecord(child, nextIndex, nextError, true, completion);
            return JSUndefined.INSTANCE;
        });
        context.transferPrototype(handler, JSFunction.NAME);
        return handler;
    }

    public JSValue disposeAsync(JSContext context) {
        return disposeAsync(context, null);
    }

    public JSValue disposeAsync(JSContext context, JSValue completionError) {
        JSPromise promise = context.createJSPromise();

        JSValue initialError = completionError == null ? context.takePendingException() : completionError;

        if (disposed) {
            settleCompletion(promise, initialError);
            return promise;
        }
        disposed = true;
        disposeNextRecord(context, disposeRecords.size() - 1, initialError, false, promise);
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

    private void disposeNextRecord(JSContext context, int index, JSValue accumulatedError, boolean hasAwaited,
            JSPromise completionPromise) {
        while (index >= 0) {
            DisposeRecord record = disposeRecords.get(index--);
            JSValue result = JSUndefined.INSTANCE;
            JSValue error;
            try {
                result = record.invoke(context);
                error = context.takePendingException();
            } catch (JSException | JSVirtualMachineException exception) {
                error = disposalError(context, exception, "Error during async disposal: ");
            }
            if (error != null) {
                accumulatedError = mergeDisposalError(context, error, accumulatedError);
            } else if (record.awaitResult()) {
                awaitDisposer(context, result, index, accumulatedError, completionPromise);
                return;
            }
        }
        finishDisposal(context, accumulatedError, hasAwaited, completionPromise);
    }

    private void finishDisposal(JSContext context, JSValue error, boolean hasAwaited, JSPromise completionPromise) {
        disposeRecords.clear();
        if (needsAwait && !hasAwaited) {
            // Per spec: If needsAwait is true and hasAwaited is false, Perform ! Await(undefined).
            JSPromise awaitPromise = context.createJSPromise();
            awaitPromise.resolve(context, JSUndefined.INSTANCE);
            JSNativeFunction finish = new JSNativeFunction(context, "", 1, (childContext, thisArg, args) -> {
                settleCompletion(completionPromise, error);
                return JSUndefined.INSTANCE;
            });
            context.transferPrototype(finish, JSFunction.NAME);
            awaitPromise.observe(context, finish, finish);
            return;
        }
        settleCompletion(completionPromise, error);
    }

    @Override
    public JSValue move(JSContext context) {
        if (disposed) {
            return disposedError(context, "move");
        }
        JSAsyncDisposableStack newStack = new JSAsyncDisposableStack(context);
        context.transferPrototype(newStack, NAME);
        transferRecords(newStack);
        newStack.needsAwait = needsAwait;
        movedFrom = true;
        return newStack;
    }

    @Override
    public JSValue use(JSContext context, JSValue value) {
        if (disposed) {
            return disposedError(context, "use");
        }
        if (value.isNullOrUndefined()) {
            needsAwait = true;
            return value;
        }
        if (!(value instanceof JSObject objectValue)) {
            return context.throwTypeError("AsyncDisposableStack.use requires an object or null/undefined");
        }

        JSValue disposeMethodValue = objectValue.get(PropertyKey.SYMBOL_ASYNC_DISPOSE);
        boolean awaitResult = disposeMethodValue instanceof JSFunction;
        if (!awaitResult) {
            disposeMethodValue = objectValue.get(PropertyKey.SYMBOL_DISPOSE);
        }
        if (!(disposeMethodValue instanceof JSFunction function)) {
            return context.throwTypeError("Object is not async disposable");
        }
        disposeRecords.add(new DisposeRecord(function, objectValue, JSValue.NO_ARGS, awaitResult));
        return value;
    }

    public static JSObject create(JSContext context, JSValue... args) {
        JSAsyncDisposableStack stack = new JSAsyncDisposableStack(context);
        context.transferPrototype(stack, NAME);
        return stack;
    }

    private static void settleCompletion(JSPromise promise, JSValue error) {
        if (error == null) {
            promise.fulfill(JSUndefined.INSTANCE);
        } else {
            promise.reject(error);
        }
    }
}
