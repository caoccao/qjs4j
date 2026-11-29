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

/** Implements the next, return and throw paths for an async generator suspended at yield*. */
final class AsyncGeneratorDelegate {
    private AsyncGeneratorDelegate() {
    }

    /**
     * Await an async iterator's result object (yield* step 7: "If generatorKind is async, set innerResult to ?
     * Await(innerResult)"), then read its {@code done} and {@code value}. The value is passed on as it is: yield* over
     * an async iterator yields IteratorValue(innerResult) without awaiting it.
     */
    private static JSPromise awaitAndProcessIteratorResult(JSContext context, JSObject rawResult) {
        JSPromise awaited;
        if (rawResult instanceof JSPromise promiseResult) {
            awaited = promiseResult;
        } else {
            JSValue thenMethod = rawResult.get(PropertyKey.THEN);
            if (context.hasPendingException()) {
                return JSAsyncIterator.rejectPendingException(context);
            }
            awaited = context.createJSPromise();
            if (JSTypeChecking.isCallable(thenMethod)) {
                awaited.resolveThenable(context, rawResult, thenMethod);
            } else {
                awaited.fulfill(rawResult);
            }
        }
        JSPromise resultPromise = context.createJSPromise();
        awaited.observe(context, new JSNativeFunction(context, "onAwaitResult", 1, (childContext, thisArg, args) -> {
            if (!(JSValue.argumentOrUndefined(args, 0) instanceof JSObject result)) {
                rejectInvalidResult(childContext, resultPromise);
                return JSUndefined.INSTANCE;
            }
            JSValue doneValue = result.get(PropertyKey.DONE);
            if (resultPromise.rejectPendingException(childContext)) {
                return JSUndefined.INSTANCE;
            }
            boolean done = JSTypeConversions.toBoolean(doneValue).isBooleanTrue();
            JSValue value = result.get(PropertyKey.VALUE);
            if (!resultPromise.rejectPendingException(childContext)) {
                resultPromise.fulfill(JSIteratorHelper.createResult(childContext, value, done));
            }
            return JSUndefined.INSTANCE;
        }), resultPromise.rejectHandler(context, "onAwaitReject"));
        return resultPromise;
    }

    private static void awaitYieldStar(JSContext context, JSPromise source, JSPromise promise,
            JSObject delegateIterator, boolean nativeAsyncIterator, String onResolve, String onReject) {
        source.observe(context, new JSNativeFunction(context, onResolve, 1, (childContext, thisArg, args) -> {
            JSValue resolved = JSValue.argumentOrUndefined(args, 0);
            if (!(resolved instanceof JSObject resolvedObj)) {
                rejectInvalidResult(context, promise);
                return JSUndefined.INSTANCE;
            }
            fulfillResult(context, promise, resolvedObj, delegateIterator, nativeAsyncIterator);
            return JSUndefined.INSTANCE;
        }), promise.rejectHandler(context, onReject));
    }

    /**
     * Call the delegate's next, throw or return. An async iterator's result is awaited (yield* step 7: "If
     * generatorKind is async, set innerResult to ? Await(innerResult)"). A sync iterator's result goes through
     * AsyncFromSyncIteratorContinuation, which reads {@code done} and {@code value} and awaits only the value, never
     * the result object or a {@code then} on it. Only its next and throw close the iterator when the value rejects.
     */
    private static JSPromise callDelegatedMethod(JSContext context, JSObject iterator, JSValue method, JSValue argument,
            String name, boolean asyncIterator) {
        if (!(method instanceof JSFunction function)) {
            return JSAsyncIterator.rejectTypeError(context, "iterator " + name + " is not a function");
        }
        JSValue result = function.call(context, iterator, argument);
        if (context.hasPendingException()) {
            return JSAsyncIterator.rejectPendingException(context);
        }
        if (!(result instanceof JSObject object)) {
            return JSAsyncIterator.rejectTypeError(context, "iterator must return an object");
        }
        if (asyncIterator) {
            return awaitAndProcessIteratorResult(context, object);
        }
        return readDoneValueAndCreatePromise(context, object, "return".equals(name) ? null : iterator);
    }

    static void fulfillResult(JSContext context, JSPromise promise, JSObject iteratorResultObject,
            JSObject delegateIterator, boolean nativeAsyncIterator) {
        // yield* in an async generator awaits an async iterator's result (ES2024 27.6.3.8 step 7.a.ii: "If
        // generatorKind is async, set innerResult to ? Await(innerResult)"). A sync iterator's result is read as it is:
        // CreateAsyncFromSyncIterator awaits only its value, never the result object or a then method on it.
        if (nativeAsyncIterator) {
            if (iteratorResultObject instanceof JSPromise promiseResult) {
                awaitYieldStar(context, promiseResult, promise, delegateIterator, nativeAsyncIterator,
                        "onAwaitInnerResult", "onAwaitInnerReject");
                return;
            }

            // A thenable result is awaited as Await does: its `then` runs in a later job, with resolving functions
            // that honour only the first settlement.
            JSValue thenMethod = iteratorResultObject.get(PropertyKey.THEN);
            if (promise.rejectPendingException(context)) {
                return;
            }
            if (JSTypeChecking.isCallable(thenMethod)) {
                JSPromise thenablePromise = context.createJSPromise();
                thenablePromise.resolveThenable(context, iteratorResultObject, thenMethod);
                awaitYieldStar(context, thenablePromise, promise, delegateIterator, nativeAsyncIterator,
                        "onThenableResolve", "onThenableReject");
                return;
            }
        }

        // A sync iterator's result, or an async iterator's result that is neither a promise nor a thenable.
        JSValue doneValue = iteratorResultObject.get(PropertyKey.DONE);
        if (promise.rejectPendingException(context)) {
            return;
        }
        boolean done = JSTypeConversions.toBoolean(doneValue) == JSBoolean.TRUE;
        JSValue value = iteratorResultObject.get(PropertyKey.VALUE);
        if (promise.rejectPendingException(context)) {
            return;
        }
        if (nativeAsyncIterator) {
            // For native async iterators, pass value directly without unwrapping.
            // yield* should not await the value from IteratorValue.
            JSObject result = JSIteratorHelper.createResult(context, value, done);
            promise.fulfill(result);
        } else {
            // For sync-wrapped iterators, use createAsyncFromSyncResultPromise
            // to properly await/unwrap Promise values per AsyncFromSyncIterator spec.
            JSPromise resultPromise = unwrapDelegatedValue(context, delegateIterator, value, done);
            resultPromise.forwardTo(context, promise, "onResolve", "onReject");
        }
    }

    static JSPromise next(JSContext context, JSObject delegateIterator, JSValue inputValue, JSFunction cachedNextMethod,
            boolean asyncIterator) {
        JSValue method = cachedNextMethod != null ? cachedNextMethod : delegateIterator.get(PropertyKey.NEXT);
        if (cachedNextMethod == null && context.hasPendingException()) {
            return JSAsyncIterator.rejectPendingException(context);
        }
        try {
            return callDelegatedMethod(context, delegateIterator, method, inputValue, "next", asyncIterator);
        } catch (RuntimeException e) {
            return JSAsyncIterator.createRejectedPromise(context, context.takeRejectionReason(e));
        }
    }

    /**
     * Read done and value from an iterator result object (done before value per spec), and create a promise resolving
     * to {value, done}.
     */
    private static JSPromise readDoneValueAndCreatePromise(JSContext context, JSObject result,
            JSObject delegateIterator) {
        JSValue doneValue = result.get(PropertyKey.DONE);
        if (context.hasPendingException()) {
            return JSAsyncIterator.rejectPendingException(context);
        }
        boolean done = JSTypeConversions.toBoolean(doneValue).isBooleanTrue();
        JSValue value = result.get(PropertyKey.VALUE);
        if (context.hasPendingException()) {
            return JSAsyncIterator.rejectPendingException(context);
        }
        return unwrapDelegatedValue(context, delegateIterator, value, done);
    }

    private static void rejectInvalidResult(JSContext context, JSPromise promise) {
        JSValue error = context.throwTypeError("Iterator result is not an object");
        context.clearPendingException();
        promise.reject(error);
    }

    static JSPromise returnMethod(JSContext context, JSObject delegateIterator, JSValue argumentValue,
            boolean asyncIterator) {
        try {
            JSValue returnMethodValue = delegateIterator.get(PropertyKey.RETURN);
            if (context.hasPendingException()) {
                return JSAsyncIterator.rejectPendingException(context);
            }
            if (returnMethodValue.isNullOrUndefined()) {
                // Per ES2024 yield* return: "If generatorKind is async, set received.[[Value]] to ?
                // Await(received.[[Value]])"
                JSPromise returnAwaitPromise = context.createJSPromise();
                returnAwaitPromise.resolve(context, argumentValue);
                if (context.hasPendingException()) {
                    return JSAsyncIterator.rejectPendingException(context);
                }
                JSPromise returnResultPromise = context.createJSPromise();
                returnAwaitPromise.observe(
                        context, JSAsyncIterator.resultHandler(context, "onReturnUndefinedAwaitResolve",
                                returnResultPromise, true),
                        returnResultPromise.rejectHandler(context, "onReturnUndefinedAwaitReject"));
                return returnResultPromise;
            }
            return callDelegatedMethod(context, delegateIterator, returnMethodValue, argumentValue, "return",
                    asyncIterator);
        } catch (RuntimeException e) {
            return JSAsyncIterator.createRejectedPromise(context, context.takeRejectionReason(e));
        }
    }

    static JSPromise throwMethod(JSContext context, JSObject delegateIterator, JSValue argumentValue,
            boolean asyncIterator) {
        JSValue throwMethodValue = delegateIterator.get(PropertyKey.THROW);
        if (context.hasPendingException()) {
            return JSAsyncIterator.rejectPendingException(context);
        }
        if (throwMethodValue.isNullOrUndefined()) {
            JSValue returnMethodValue = delegateIterator.get(PropertyKey.RETURN);
            if (context.hasPendingException()) {
                return JSAsyncIterator.rejectPendingException(context);
            }
            if (!returnMethodValue.isNullOrUndefined()) {
                if (!(returnMethodValue instanceof JSFunction returnFunction)) {
                    return JSAsyncIterator.rejectTypeError(context, "iterator return is not a function");
                }
                JSValue closeResult = returnFunction.call(context, delegateIterator);
                if (context.hasPendingException()) {
                    return JSAsyncIterator.rejectPendingException(context);
                }
                if (!(closeResult instanceof JSObject)) {
                    return JSAsyncIterator.rejectTypeError(context, "iterator must return an object");
                }
            }
            return JSAsyncIterator.rejectTypeError(context, "The iterator does not provide a 'throw' method.");
        }
        return callDelegatedMethod(context, delegateIterator, throwMethodValue, argumentValue, "throw", asyncIterator);
    }

    private static JSPromise unwrapDelegatedValue(JSContext context, JSObject delegateIterator, JSValue value,
            boolean done) {
        JSPromise asyncFromSyncResultPromise = JSAsyncIterator.createAsyncFromSyncResultPromise(context, value, done);
        if (done || delegateIterator == null) {
            return asyncFromSyncResultPromise;
        }
        // Add close-on-rejection handling for non-done results
        JSPromise closeOnRejectionPromise = context.createJSPromise();
        asyncFromSyncResultPromise.observe(context, closeOnRejectionPromise.fulfillHandler(context, "onResolve"),
                new JSNativeFunction(context, "onReject", 1, (childCtx, thisArg, args) -> {
                    JSValue originalError = JSValue.argumentOrUndefined(args, 0);
                    JSValue returnMethodValue = delegateIterator.get(PropertyKey.RETURN);
                    if (childCtx.hasPendingException()) {
                        childCtx.clearAllPendingExceptions();
                    } else if (returnMethodValue instanceof JSFunction returnFunction) {
                        returnFunction.call(childCtx, delegateIterator);
                        if (childCtx.hasPendingException()) {
                            childCtx.clearAllPendingExceptions();
                        }
                    }
                    closeOnRejectionPromise.reject(originalError);
                    return JSUndefined.INSTANCE;
                }));
        return closeOnRejectionPromise;
    }
}
