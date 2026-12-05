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
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.core.property.PropertyKey;

import java.util.ArrayDeque;
import java.util.Queue;

/**
 * Represents an async generator object in JavaScript: the request queue and states of ES2024 27.6
 * (AsyncGeneratorEnqueue, AsyncGeneratorResume, AsyncGeneratorCompleteStep, AsyncGeneratorDrainQueue,
 * AsyncGeneratorAwaitReturn).
 * <p>
 * A request resumes the body through {@link AsyncGeneratorFunction#executeNext}. The body either finishes that step at
 * once (a yield, a return or a throw) or suspends at an await, and then finishes it later through
 * {@link #completeCurrentRequest(JSValue)} or {@link #rejectCurrentRequest(JSValue)}. Each completion settles its
 * request's promise in the job that produced it, and the requests queued behind it continue in the same job.
 */
public final class JSAsyncGenerator extends JSObject {
    public static final String NAME = "AsyncGenerator";
    /** Whether {@link #advance()} is running further up the stack, so a nested call leaves the queue to it. */
    private boolean advancing;
    private final JSContext context;
    /** The request being run, or awaited for a return; null while the generator is suspended. */
    private AsyncGeneratorRequest current;
    private final AsyncGeneratorFunction generatorFunction;
    /** The requests waiting behind {@link #current}. */
    private final Queue<AsyncGeneratorRequest> requestQueue;
    private AsyncGeneratorState state;

    /**
     * Create a new async generator.
     *
     * @param generatorFunction
     *            The generator implementation
     * @param context
     *            The execution context
     */
    public JSAsyncGenerator(AsyncGeneratorFunction generatorFunction, JSContext context) {
        super(context);
        this.state = AsyncGeneratorState.SUSPENDED_START;
        this.context = context;
        this.generatorFunction = generatorFunction;
        this.requestQueue = new ArrayDeque<>();

        setPrototype(context.getAsyncGeneratorPrototype());
    }

    /**
     * Continue with the queued requests while nothing is running: a suspended generator resumes for the next one, and a
     * completed one answers them (AsyncGeneratorDrainQueue), awaiting a return's value.
     */
    private void advance() {
        if (advancing) {
            return;
        }
        advancing = true;
        try {
            while (current == null && !requestQueue.isEmpty()) {
                AsyncGeneratorRequest request = requestQueue.poll();
                if (state == AsyncGeneratorState.SUSPENDED_YIELD) {
                    resume(request);
                } else if (request.kind() == AsyncGeneratorRequestKind.RETURN) {
                    awaitReturn(request);
                } else if (request.kind() == AsyncGeneratorRequestKind.THROW) {
                    request.promise().reject(request.value());
                } else {
                    request.promise().resolve(context,
                            JSIteratorHelper.createResult(context, JSUndefined.INSTANCE, true));
                }
            }
            if (current == null && state == AsyncGeneratorState.DRAINING_QUEUE) {
                state = AsyncGeneratorState.COMPLETED;
            }
        } finally {
            advancing = false;
        }
    }

    /**
     * AsyncGeneratorAwaitReturn: a return request on a generator that has not started or has completed resolves with
     * its awaited value, or rejects with the rejection.
     */
    private void awaitReturn(AsyncGeneratorRequest request) {
        state = AsyncGeneratorState.AWAITING_RETURN;
        current = request;
        JSPromise awaited = JSPromise.promiseResolve(context, request.value());
        if (awaited == null) {
            finishReturn(request, context.takeExecutionException(), false);
            return;
        }
        awaited.observe(context, new JSNativeFunction(context, "onReturnFulfilled", 1, (ctx, receiver, args) -> {
            finishReturn(request, JSValue.argumentOrUndefined(args, 0), true);
            return JSUndefined.INSTANCE;
        }), new JSNativeFunction(context, "onReturnRejected", 1, (ctx, receiver, args) -> {
            finishReturn(request, JSValue.argumentOrUndefined(args, 0), false);
            return JSUndefined.INSTANCE;
        }));
    }

    /**
     * The body finished the current request with a yield or a return: AsyncGeneratorCompleteStep, then the queued
     * requests continue in the same job.
     *
     * @param result
     *            the iterator result the request resolves with
     */
    public void completeCurrentRequest(JSValue result) {
        AsyncGeneratorRequest request = current;
        if (request == null) {
            return;
        }
        current = null;
        // AsyncGeneratorCompleteStep resolves the request's promise, which reads the result's `then`, inherited ones
        // included; a getter can run script. A request it makes is queued behind this one: the generator is still
        // executing at a yield, and draining its queue after a return.
        boolean done = isDone(result);
        state = done ? AsyncGeneratorState.DRAINING_QUEUE : AsyncGeneratorState.EXECUTING;
        request.promise().resolve(context, result);
        if (!done) {
            state = AsyncGeneratorState.SUSPENDED_YIELD;
        }
        advance();
    }

    private void finishReturn(AsyncGeneratorRequest request, JSValue value, boolean fulfilled) {
        state = AsyncGeneratorState.DRAINING_QUEUE;
        current = null;
        if (fulfilled) {
            request.promise().resolve(context, JSIteratorHelper.createResult(context, value, true));
        } else {
            request.promise().reject(value);
        }
        advance();
    }

    /**
     * Get the current state of the async generator.
     */
    public AsyncGeneratorState getState() {
        return state;
    }

    /**
     * Get the next value from the async generator. ES2018 AsyncGenerator.prototype.next()
     *
     * @param value
     *            Value to send into the generator
     * @return A promise that resolves to {value, done}
     */
    public JSPromise next(JSValue value) {
        JSPromise promise = context.createJSPromise();
        if (state == AsyncGeneratorState.COMPLETED) {
            promise.resolve(context, JSIteratorHelper.createResult(context, JSUndefined.INSTANCE, true));
            return promise;
        }
        submit(new AsyncGeneratorRequest(AsyncGeneratorRequestKind.NEXT, value, promise));
        return promise;
    }

    /**
     * The body threw while running the current request: the generator completes, and the request rejects.
     *
     * @param reason
     *            the thrown value
     */
    public void rejectCurrentRequest(JSValue reason) {
        AsyncGeneratorRequest request = current;
        if (request == null) {
            return;
        }
        current = null;
        state = AsyncGeneratorState.DRAINING_QUEUE;
        request.promise().reject(reason);
        advance();
    }

    /** AsyncGeneratorResume: run the body for one request; it finishes now, or later from an await reaction. */
    private void resume(AsyncGeneratorRequest request) {
        state = AsyncGeneratorState.EXECUTING;
        current = request;
        JSPromise step;
        try {
            step = generatorFunction.executeNext(request.value(), request.kind());
        } catch (RuntimeException e) {
            rejectCurrentRequest(context.takeRejectionReason(e));
            return;
        }
        JSPromise.PromiseState stepState = step.getState();
        if (stepState == JSPromise.PromiseState.FULFILLED) {
            completeCurrentRequest(step.getResult());
        } else if (stepState == JSPromise.PromiseState.REJECTED) {
            // Consumed directly rather than through a reaction, so record that it is handled.
            step.markHandled();
            rejectCurrentRequest(step.getResult());
        } else if (!generatorFunction.finishesPendingSteps()) {
            step.observe(context, new JSNativeFunction(context, "onStepFulfilled", 1, (ctx, receiver, args) -> {
                completeCurrentRequest(JSValue.argumentOrUndefined(args, 0));
                return JSUndefined.INSTANCE;
            }), new JSNativeFunction(context, "onStepRejected", 1, (ctx, receiver, args) -> {
                rejectCurrentRequest(JSValue.argumentOrUndefined(args, 0));
                return JSUndefined.INSTANCE;
            }));
        }
    }

    /**
     * Return a value from the async generator and close it. ES2018 AsyncGenerator.prototype.return()
     *
     * @param value
     *            The return value
     * @return A promise that resolves to {value, done: true}
     */
    public JSPromise return_(JSValue value) {
        JSPromise promise = context.createJSPromise();
        AsyncGeneratorRequest request = new AsyncGeneratorRequest(AsyncGeneratorRequestKind.RETURN, value, promise);
        if (state == AsyncGeneratorState.SUSPENDED_START || state == AsyncGeneratorState.COMPLETED) {
            if (state == AsyncGeneratorState.SUSPENDED_START) {
                generatorFunction.close();
            }
            awaitReturn(request);
        } else {
            submit(request);
        }
        return promise;
    }

    /** Resume a suspended generator for the request, or queue it behind the one running. */
    private void submit(AsyncGeneratorRequest request) {
        if (state == AsyncGeneratorState.SUSPENDED_START || state == AsyncGeneratorState.SUSPENDED_YIELD) {
            resume(request);
        } else {
            requestQueue.offer(request);
        }
    }

    /**
     * Throw an exception into the async generator. ES2018 AsyncGenerator.prototype.throw()
     *
     * @param exception
     *            The exception to throw
     * @return A promise that resolves to the next value or rejects
     */
    public JSPromise throw_(JSValue exception) {
        JSPromise promise = context.createJSPromise();
        if (state == AsyncGeneratorState.SUSPENDED_START) {
            generatorFunction.close();
            state = AsyncGeneratorState.COMPLETED;
        }
        if (state == AsyncGeneratorState.COMPLETED) {
            promise.reject(exception);
            return promise;
        }
        submit(new AsyncGeneratorRequest(AsyncGeneratorRequestKind.THROW, exception, promise));
        return promise;
    }

    @Override
    public String toString() {
        return "[object AsyncGenerator]";
    }

    /**
     * Create a simple async generator from a function that yields promises.
     *
     * @param yielder
     *            Function that returns promise values in sequence
     * @param context
     *            The execution context
     * @return An async generator
     */
    public static JSAsyncGenerator create(AsyncYieldFunction yielder, JSContext context) {
        return new JSAsyncGenerator((inputValue, requestKind) -> {
            if (requestKind == AsyncGeneratorRequestKind.THROW) {
                // If throwing, reject the promise
                JSPromise promise = context.createJSPromise();
                promise.reject(inputValue);
                return promise;
            }
            if (requestKind == AsyncGeneratorRequestKind.RETURN) {
                // A return at a yield awaits its value first (AsyncGeneratorUnwrapYieldResumption), as a bytecode
                // generator's does: the request finishes with what the value settles to, or rejects with its reason.
                JSPromise step = context.createJSPromise();
                JSPromise awaited = JSPromise.promiseResolve(context, inputValue);
                if (awaited == null) {
                    step.reject(context.takeExecutionException());
                } else {
                    awaited.observe(context,
                            new JSNativeFunction(context, "onReturnFulfilled", 1, (ctx, receiver, args) -> {
                                step.fulfill(JSIteratorHelper.createResult(context,
                                        JSValue.argumentOrUndefined(args, 0), true));
                                return JSUndefined.INSTANCE;
                            }), step.rejectHandler(context, "onReturnRejected"));
                }
                return step;
            }
            return yielder.yieldNext(inputValue);
        }, context);
    }

    /** Whether a step's iterator result finished the generator: a return, or a Java generator's last value. */
    private static boolean isDone(JSValue result) {
        return result instanceof JSObject resultObject && JSTypeChecking.isTruthy(resultObject.get(PropertyKey.DONE));
    }

    /**
     * Functional interface for async generator implementation.
     */
    @FunctionalInterface
    public interface AsyncGeneratorFunction {
        /**
         * Close a generator that has not started, for a return or throw request that completes it without running its
         * body.
         */
        default void close() {
        }

        /**
         * Execute the next step of the generator.
         *
         * @param inputValue
         *            Value passed to next()/return()/throw()
         * @param requestKind
         *            The async generator request kind
         * @return A promise that resolves to {value, done}
         */
        JSPromise executeNext(JSValue inputValue, AsyncGeneratorRequestKind requestKind);

        /**
         * Whether a step that {@link #executeNext} returns pending is finished by the function itself, through
         * {@link JSAsyncGenerator#completeCurrentRequest(JSValue)} or {@link JSAsyncGenerator#rejectCurrentRequest},
         * rather than by settling the returned promise. A bytecode generator's step stays pending while it awaits, and
         * its await reactions finish the request.
         */
        default boolean finishesPendingSteps() {
            return false;
        }
    }

    private record AsyncGeneratorRequest(AsyncGeneratorRequestKind kind, JSValue value, JSPromise promise) {
    }

    public enum AsyncGeneratorRequestKind {
        NEXT,
        RETURN,
        THROW
    }

    /**
     * Async generator states based on ES2018.
     */
    public enum AsyncGeneratorState {
        /** Awaiting a return value */
        AWAITING_RETURN,
        /** Generator has completed */
        COMPLETED,
        /**
         * Completed, and settling the requests queued while it ran: a request made meanwhile, by a getter a settlement
         * runs, is queued behind them.
         */
        DRAINING_QUEUE,
        /** Currently executing */
        EXECUTING,
        /** Created but not started */
        SUSPENDED_START,
        /** Suspended at a yield point */
        SUSPENDED_YIELD
    }

    /**
     * Functional interface for simple async yield functions.
     */
    @FunctionalInterface
    public interface AsyncYieldFunction {
        /**
         * Yield the next value.
         *
         * @param inputValue
         *            Value passed to next()
         * @return A promise that resolves to {value, done}
         */
        JSPromise yieldNext(JSValue inputValue);
    }
}
