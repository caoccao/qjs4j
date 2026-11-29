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
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.vm.YieldResult;

import com.caoccao.qjs4j.core.iterator.JSAsyncGenerator.AsyncGeneratorRequestKind;

/** Drives one bytecode async generator, including suspended awaits and yield* delegation. */
public final class AsyncGeneratorExecution implements JSAsyncGenerator.AsyncGeneratorFunction {
    private final JSContext context;
    private JSObject delegate;
    /** Whether {@link #delegate} is an async iterator rather than a sync iterator yield* adapts. */
    private boolean delegateAsync;
    private final JSGenerator driver;
    private final JSAsyncGenerator generator;
    private JSFunction nextMethod;
    private final JSGeneratorState state;

    private AsyncGeneratorExecution(JSContext context, JSGeneratorState state, JSGenerator driver) {
        this.context = context;
        this.state = state;
        this.driver = driver;
        generator = new JSAsyncGenerator(this, context);
    }

    private JSPromise.ReactionRecord awaitReaction(String name, JSGeneratorState.ResumeKind resumeKind,
            AsyncGeneratorRequestKind requestKind, JSPromise requestPromise) {
        JSNativeFunction callback = new JSNativeFunction(context, name, 1, (childContext, thisArg, args) -> {
            state.setPendingResumeRecord(resumeKind, JSValue.argumentOrUndefined(args, 0));
            JSPromise resumed = executeNext(JSUndefined.INSTANCE, requestKind);
            // Settle synchronously when possible to preserve the async generator's microtask order.
            resumed.markHandled();
            if (resumed.getState() == JSPromise.PromiseState.FULFILLED) {
                generator.completeCurrentRequest(resumed.getResult());
            } else if (resumed.getState() == JSPromise.PromiseState.REJECTED) {
                requestPromise.reject(resumed.getResult());
            } else {
                resumed.observe(context, new JSNativeFunction(context, "onResumeResolve", 1, (c, receiver, values) -> {
                    generator.completeCurrentRequest(JSValue.argumentOrUndefined(values, 0));
                    return JSUndefined.INSTANCE;
                }), requestPromise.rejectHandler(context, "onResumeReject"));
            }
            return JSUndefined.INSTANCE;
        });
        return new JSPromise.ReactionRecord(callback, null, context);
    }

    @Override
    public JSPromise executeNext(JSValue value, AsyncGeneratorRequestKind kind) {
        JSPromise request = context.createJSPromise();
        request.markHandled();
        if (state.isCompleted()) {
            request.fulfill(JSIteratorHelper.createResult(context, JSUndefined.INSTANCE, true));
            return request;
        }
        try {
            if (delegate != null) {
                return switch (kind) {
                    case NEXT -> handleDelegatedIteratorResult(
                            AsyncGeneratorDelegate.next(context, delegate, value, nextMethod, delegateAsync), delegate,
                            false);
                    case THROW -> handleDelegatedIteratorResult(
                            AsyncGeneratorDelegate.throwMethod(context, delegate, value, delegateAsync), delegate,
                            false);
                    case RETURN -> returnToDelegate(value, delegate, request);
                };
            }
            AsyncGeneratorRequestKind resumeKind = kind;
            if (kind == AsyncGeneratorRequestKind.RETURN && driver.getState() == JSGenerator.State.SUSPENDED_YIELD
                    && value instanceof JSPromise input) {
                // PromiseResolve observes the constructor before a return completion at a yield.
                input.get(PropertyKey.CONSTRUCTOR);
                if (context.hasPendingException()) {
                    value = context.takeExecutionException();
                    resumeKind = AsyncGeneratorRequestKind.THROW;
                }
            }
            JSObject result = switch (resumeKind) {
                case NEXT -> driver.next(value);
                case RETURN -> driver.returnMethod(value);
                case THROW -> driver.throwMethod(value);
            };
            if (state.isAwaitSuspended()) {
                JSPromise awaited = context.getVirtualMachine().consumeAwaitSuspensionPromise();
                if (awaited == null) {
                    request.reject(new JSString("Async generator await suspension promise is missing"));
                } else {
                    awaited.addReactions(
                            awaitReaction("onAsyncGenAwaitResolve", JSGeneratorState.ResumeKind.NEXT, kind, request),
                            awaitReaction("onAsyncGenAwaitReject", JSGeneratorState.ResumeKind.THROW, kind, request));
                }
            } else if (!request.rejectPendingException(context)) {
                boolean done = state.isCompleted();
                YieldResult lastYield = done ? null : state.getLastYieldResult();
                if (lastYield != null && lastYield.isYieldStar()) {
                    startDelegation(request, result, lastYield);
                } else {
                    delegate = null;
                    nextMethod = null;
                    fulfillAsyncYield(context, request, result.get(PropertyKey.VALUE), done);
                }
            }
        } catch (RuntimeException exception) {
            request.reject(context.takeRejectionReason(exception));
        }
        return request;
    }

    /**
     * Handle the result of a delegated iterator operation (next/throw/return). When done=false: resolve outerPromise
     * with the result, keep the delegate. When done=true: set yieldStarCompletionValue, resume the generator, chain
     * result.
     */
    private JSPromise handleDelegatedIteratorResult(JSPromise delegatedPromise, JSObject delegateIterator,
            boolean isReturnCompletion) {
        JSPromise outerPromise = context.createJSPromise();
        delegatedPromise.observe(context, new JSNativeFunction(context, "onDelegatedResolve", 1,
                (childContext, callbackThisArg, callbackArgs) -> {
                    JSValue resultValue = JSValue.argumentOrUndefined(callbackArgs, 0);
                    if (!(resultValue instanceof JSObject resultObject)) {
                        delegate = null;
                        state.setCompleted(true);
                        outerPromise.reject(childContext.throwTypeError("Iterator result is not an object"));
                        childContext.clearAllPendingExceptions();
                        return JSUndefined.INSTANCE;
                    }
                    JSValue doneValue = resultObject.get(PropertyKey.DONE);
                    if (childContext.hasPendingException()) {
                        delegate = null;
                        state.setCompleted(true);
                        outerPromise.reject(childContext.takeExecutionException());
                        return JSUndefined.INSTANCE;
                    }
                    boolean done = JSTypeConversions.toBoolean(doneValue).isBooleanTrue();
                    if (done) {
                        // Delegation completed — resume the generator past yield*
                        delegate = null;
                        JSValue value = resultObject.get(PropertyKey.VALUE);
                        if (childContext.hasPendingException()) {
                            state.setCompleted(true);
                            outerPromise.reject(childContext.takeExecutionException());
                            return JSUndefined.INSTANCE;
                        }
                        // Set pending resume record so the generator resumes
                        // from saved execution state (after yield*) with the completion value.
                        // RETURN: generator force-returns with value (enters finally blocks only)
                        // NEXT: completion value becomes the yield* expression result
                        state.setPendingResumeRecord(isReturnCompletion
                                ? JSGeneratorState.ResumeKind.RETURN
                                : JSGeneratorState.ResumeKind.NEXT, value);
                        resumeDelegation(childContext, outerPromise);
                    } else {
                        // Not done — yield the value to the caller
                        delegate = delegateIterator;
                        outerPromise.fulfill(resultValue);
                    }
                    return JSUndefined.INSTANCE;
                }),
                new JSNativeFunction(context, "onDelegatedReject", 1, (childContext, callbackThisArg, callbackArgs) -> {
                    delegate = null;
                    JSValue error = JSValue.argumentOrUndefined(callbackArgs, 0);
                    // Per ES2024: errors from Await(innerResult) and IteratorValue
                    // should propagate inside the generator (? notation in spec).
                    // Route the error back through the generator via THROW resume
                    // so the generator's try/catch can intercept it.
                    state.setPendingResumeRecord(JSGeneratorState.ResumeKind.THROW, error);
                    resumeDelegation(childContext, outerPromise);
                    return JSUndefined.INSTANCE;
                }));
        return outerPromise;
    }

    private void resumeDelegation(JSContext reactionContext, JSPromise outer) {
        JSPromise resumed = executeNext(JSUndefined.INSTANCE, AsyncGeneratorRequestKind.NEXT);
        resumed.observe(reactionContext, outer.fulfillHandler(context, "onResumeResolve"),
                outer.rejectHandler(context, "onResumeReject"));
    }

    private JSPromise returnToDelegate(JSValue value, JSObject iterator, JSPromise request) {
        JSPromise awaited = context.createJSPromise();
        awaited.resolve(context, value);
        if (!request.rejectPendingException(context)) {
            awaited.observe(context,
                    new JSNativeFunction(context, "onUnwrapReturnResolve", 1, (ctx, receiver, args) -> {
                        JSPromise result = AsyncGeneratorDelegate.returnMethod(context, iterator,
                                JSValue.argumentOrUndefined(args, 0), delegateAsync);
                        handleDelegatedIteratorResult(result, iterator, true).forwardTo(context, request,
                                "onDelegateReturnResolve", "onDelegateReturnReject");
                        return JSUndefined.INSTANCE;
                    }), request.rejectHandler(context, "onUnwrapReturnReject"));
        }
        return request;
    }

    private void startDelegation(JSPromise request, JSObject result, YieldResult lastYield) {
        delegate = lastYield.delegateIterator();
        delegateAsync = lastYield.nativeAsyncIterator();
        nextMethod = lastYield.cachedNextMethod() instanceof JSFunction cached ? cached : null;
        JSPromise yielded = context.createJSPromise();
        AsyncGeneratorDelegate.fulfillResult(context, yielded, result, delegate, lastYield.nativeAsyncIterator());
        // An immediately available value must reach the caller without an extra reaction tick.
        if (yielded.getState() == JSPromise.PromiseState.FULFILLED && yielded.getResult() instanceof JSObject object
                && !object.get(PropertyKey.DONE).isBooleanTrue()) {
            request.fulfill(object);
            return;
        }
        handleDelegatedIteratorResult(yielded, lastYield.delegateIterator(), false).forwardTo(context, request,
                "onYieldStarResolve", "onYieldStarReject");
    }

    public static JSAsyncGenerator create(JSContext context, JSGeneratorState state, JSGenerator driver) {
        return new AsyncGeneratorExecution(context, state, driver).generator;
    }

    /**
     * Per ES spec AsyncGeneratorYield/AsyncGeneratorResolve: Await the yielded/returned value before placing it in the
     * iterator result. If the value is a promise or thenable, resolve it first; otherwise use it directly.
     */
    private static void fulfillAsyncYield(JSContext context, JSPromise promise, JSValue value, boolean done) {
        // Per ES2024 spec: yield in async generators first awaits the yielded value
        // (YieldExpression step 4: "set value to ? Await(value)"), then yields the
        // awaited result which synchronously resolves the .next() promise via
        // AsyncGeneratorCompleteStep. To achieve correct microtask interleaving,
        // already-settled promises and primitives are resolved synchronously here
        // so that executeRequestWithGeneratorFunction can provide the single "await"
        // tick via its microtask scheduling.
        if (value instanceof JSPromise promiseValue) {
            // Per ES spec PromiseResolve: access .constructor for observable side effects
            promiseValue.get(PropertyKey.CONSTRUCTOR);
            if (context.hasPendingException()) {
                JSValue error = context.takePendingException();
                promise.reject(error);
                return;
            }
            if (promiseValue.getState() == JSPromise.PromiseState.FULFILLED) {
                // Already-fulfilled promise: unwrap and fulfill synchronously
                JSValue resolvedValue = promiseValue.getResult();
                JSObject result = JSIteratorHelper.createResult(context, resolvedValue, done);
                promise.fulfill(result);
                return;
            }
            if (promiseValue.getState() == JSPromise.PromiseState.REJECTED) {
                // Awaited directly rather than through a reaction, so record that it is handled.
                promiseValue.markHandled();
                promise.reject(promiseValue.getResult());
                return;
            }
            // Pending promise: add reaction to fulfill when resolved (1 tick)
            promiseValue.observe(context, JSAsyncIterator.resultHandler(context, "onResolve", promise, done),
                    promise.rejectHandler(context, "onReject"));
            return;
        }
        // Check for thenable objects
        if (value instanceof JSObject obj) {
            JSValue thenMethod = obj.get(PropertyKey.THEN);
            if (context.hasPendingException()) {
                JSValue error = context.takePendingException();
                promise.reject(error);
                return;
            }
            if (thenMethod instanceof JSFunction) {
                // Thenable: use existing async-from-sync resolution path
                JSPromise resolvedResultPromise = JSAsyncIterator.createAsyncFromSyncResultPromise(context, value,
                        done);
                resolvedResultPromise.forwardTo(context, promise, "onResolve", "onReject");
                return;
            }
        }
        // Primitive or non-thenable object: fulfill synchronously
        JSObject result = JSIteratorHelper.createResult(context, value, done);
        promise.fulfill(result);
    }

}
