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

import com.caoccao.qjs4j.core.iterator.JSAsyncGenerator.AsyncGeneratorRequestKind;

/**
 * Drives one bytecode async generator through its suspended awaits and yields. A {@code yield*} is compiled into the
 * generator's own bytecode, so its delegation is a sequence of awaits and {@code ASYNC_YIELD_STAR} yields like any
 * other code.
 */
public final class AsyncGeneratorExecution implements JSAsyncGenerator.AsyncGeneratorFunction {
    private final JSContext context;
    private final JSGenerator driver;
    private final JSAsyncGenerator generator;
    /** The await reactions, by resume kind and request kind; immutable, so every await of a kind shares one. */
    private final JSPromise.ReactionRecord[] reactions;
    private final JSGeneratorState state;

    private AsyncGeneratorExecution(JSContext context, JSGeneratorState state, JSGenerator driver) {
        this.context = context;
        this.state = state;
        this.driver = driver;
        reactions = new JSPromise.ReactionRecord[JSGeneratorState.ResumeKind.values().length
                * AsyncGeneratorRequestKind.values().length];
        generator = new JSAsyncGenerator(this, context);
    }

    /**
     * The reaction that resumes the body after an await. The step it runs finishes the request in this same job, or
     * suspends at another await whose reaction finishes it; the step's own promise then stays pending.
     */
    private JSPromise.ReactionRecord awaitReaction(JSGeneratorState.ResumeKind resumeKind,
            AsyncGeneratorRequestKind requestKind) {
        int index = resumeKind.ordinal() * AsyncGeneratorRequestKind.values().length + requestKind.ordinal();
        JSPromise.ReactionRecord reaction = reactions[index];
        if (reaction == null) {
            JSNativeFunction callback = new JSNativeFunction(context, "onAwait", 1, (childContext, thisArg, args) -> {
                state.setPendingResumeRecord(resumeKind, JSValue.argumentOrUndefined(args, 0));
                JSPromise resumed = executeNext(JSUndefined.INSTANCE, requestKind);
                if (resumed.getState() == JSPromise.PromiseState.FULFILLED) {
                    generator.completeCurrentRequest(resumed.getResult());
                } else if (resumed.getState() == JSPromise.PromiseState.REJECTED) {
                    generator.rejectCurrentRequest(resumed.getResult());
                }
                return JSUndefined.INSTANCE;
            });
            reaction = new JSPromise.ReactionRecord(callback, null, context);
            reactions[index] = reaction;
        }
        return reaction;
    }

    @Override
    public void close() {
        driver.completeReturnWithoutResume(JSUndefined.INSTANCE);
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
            AsyncGeneratorRequestKind resumeKind = kind;
            if (kind == AsyncGeneratorRequestKind.RETURN && !state.hasPendingResumeRecord()) {
                // AsyncGeneratorUnwrapYieldResumption: a return request reaches the body only where it is suspended at
                // a yield or a yield* step (one that has not started completes without running it), and its value is
                // awaited first, so finally blocks run, or the delegate's return() is called, after the await; a
                // rejection, or a constructor getter that throws, resumes with a throw completion instead. A request
                // resumed from an await carries its pending record and is not awaited again.
                JSPromise awaited;
                if (value instanceof JSPromise input) {
                    input.get(PropertyKey.CONSTRUCTOR);
                    awaited = input;
                } else {
                    awaited = context.createJSPromise();
                    awaited.resolve(context, value);
                }
                if (context.hasPendingException()) {
                    value = context.takeExecutionException();
                    resumeKind = AsyncGeneratorRequestKind.THROW;
                } else {
                    awaited.addReactions(awaitReaction(JSGeneratorState.ResumeKind.RETURN, kind),
                            awaitReaction(JSGeneratorState.ResumeKind.THROW, kind));
                    return request;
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
                    awaited.addReactions(awaitReaction(JSGeneratorState.ResumeKind.NEXT, kind),
                            awaitReaction(JSGeneratorState.ResumeKind.THROW, kind));
                }
            } else if (!request.rejectPendingException(context)) {
                // AsyncGeneratorCompleteStep: the bytecode has already awaited what the specification awaits (a
                // yielded value, a returned value, a return completion's value), and a yield* step's value is not
                // awaited at all, so the result completes the request as it is.
                request.fulfill(result);
            }
        } catch (RuntimeException exception) {
            request.reject(context.takeRejectionReason(exception));
        }
        return request;
    }

    @Override
    public boolean finishesPendingSteps() {
        return true;
    }

    public static JSAsyncGenerator create(JSContext context, JSGeneratorState state, JSGenerator driver) {
        return new AsyncGeneratorExecution(context, state, driver).generator;
    }
}
