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

package com.caoccao.qjs4j.core.iterator;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.JSAsyncGenerator.AsyncGeneratorRequestKind;

/**
 * Drives one bytecode async generator through its suspended awaits and yields. A {@code yield*} is compiled into the
 * generator's own bytecode, so its delegation is a sequence of awaits and {@code ASYNC_YIELD_STAR} yields like any
 * other code.
 */
public final class AsyncGeneratorExecution implements JSAsyncGenerator.AsyncGeneratorFunction {
    private final JSContext context;
    private final JSGenerator driver;
    private final JSAsyncGenerator generator;
    /**
     * The await reactions, by resume kind and request kind; immutable, so every await of a kind shares one while the
     * generator runs for the same evaluation.
     */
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
        if (reaction == null || reaction.evaluation() != context.getRuntime().getPendingEvaluation()) {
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
    public JSPromise executeNext(JSValue inputValue, AsyncGeneratorRequestKind requestKind) {
        JSPromise request = context.createJSPromise();
        request.markHandled();
        if (state.isCompleted()) {
            request.fulfill(context.createIteratorResult(JSUndefined.INSTANCE, true));
            return request;
        }
        try {
            AsyncGeneratorRequestKind resumeKind = requestKind;
            if (requestKind == AsyncGeneratorRequestKind.RETURN && !state.hasPendingResumeRecord()) {
                // AsyncGeneratorUnwrapYieldResumption: a return request reaches the body only where it is suspended at
                // a yield or a yield* step (one that has not started completes without running it), and its value is
                // awaited first, so finally blocks run, or the delegate's return() is called, after the await; a
                // rejection, or a constructor getter that throws, resumes with a throw completion instead. A request
                // resumed from an await carries its pending record and is not awaited again.
                JSPromise awaited = JSPromise.promiseResolve(context, inputValue);
                if (awaited == null) {
                    inputValue = context.takeExecutionException();
                    resumeKind = AsyncGeneratorRequestKind.THROW;
                } else {
                    awaited.addReactions(awaitReaction(JSGeneratorState.ResumeKind.RETURN, requestKind),
                            awaitReaction(JSGeneratorState.ResumeKind.THROW, requestKind));
                    return request;
                }
            }
            JSObject result = switch (resumeKind) {
                case NEXT -> driver.next(inputValue);
                case RETURN -> driver.returnMethod(inputValue);
                case THROW -> driver.throwMethod(inputValue);
            };
            if (state.isAwaitSuspended()) {
                JSPromise awaited = context.getVirtualMachine().consumeAwaitSuspensionPromise();
                if (awaited == null) {
                    request.reject(new JSString("Async generator await suspension promise is missing"));
                } else {
                    awaited.addReactions(awaitReaction(JSGeneratorState.ResumeKind.NEXT, requestKind),
                            awaitReaction(JSGeneratorState.ResumeKind.THROW, requestKind));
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
