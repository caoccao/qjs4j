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

/**
 * %AsyncFromSyncIteratorPrototype%: the {@code next}, {@code return} and {@code throw} of the async iterator that
 * CreateAsyncFromSyncIterator wraps around a synchronous one, for {@code for await} and {@code yield*} in an async
 * generator. Each returns a promise for the sync result, with its value awaited (AsyncFromSyncIteratorContinuation).
 */
final class AsyncFromSyncIterator {
    private AsyncFromSyncIterator() {
    }

    /**
     * Call one of the sync iterator's methods and continue with its result, or reject with the error the call raised or
     * a TypeError when the result is not an object.
     * <p>
     * For {@code next}, V8 also closes the sync iterator when the step fails before its value is awaited — the call
     * throws, the result is not an object, or reading {@code done} or {@code value} throws — and a {@code for await}
     * loop, a {@code yield*} and {@code Array.fromAsync} observe that close; the specification closes only when the
     * value rejects, and Test262 accepts either.
     */
    private static JSPromise callAndContinue(JSContext context, JSObject syncIterator, JSValue method, JSValue[] args,
            boolean closeOnRejection, boolean closeOnAbrupt) {
        JSObject iteratorToClose = closeOnAbrupt ? syncIterator : null;
        JSValue result;
        try {
            result = JSCall.call(context, method, syncIterator, args);
        } catch (RuntimeException e) {
            return closeAndReject(context, iteratorToClose, context.takeRejectionReason(e));
        }
        if (context.hasPendingException()) {
            return closeAndReject(context, iteratorToClose, context.takeExecutionException());
        }
        if (!(result instanceof JSObject resultObject)) {
            JSValue error = context.throwTypeError(
                    "Iterator result " + JSAsyncIterator.describeIteratorResult(result) + " is not an object");
            context.clearPendingException();
            return closeAndReject(context, iteratorToClose, error);
        }
        return continueWithResult(context, resultObject, closeOnRejection ? syncIterator : null, iteratorToClose);
    }

    /** Close the sync iterator, when given, and give a promise rejected with the step's error. */
    private static JSPromise closeAndReject(JSContext context, JSObject iteratorToClose, JSValue error) {
        closeSyncIteratorAfterRejection(context, iteratorToClose);
        return JSAsyncIterator.createRejectedPromise(context, error);
    }

    private static void closeSyncIteratorAfterRejection(JSContext context, JSObject iterator) {
        if (iterator == null) {
            return;
        }
        try {
            JSValue method = iterator.get(PropertyKey.RETURN);
            if (!context.hasPendingException() && !method.isNullOrUndefined()) {
                JSCall.call(context, method, iterator);
            }
        } catch (RuntimeException e) {
            // IteratorClose with a throw completion preserves the original rejection; an engine failure propagates.
            context.takeRejectionReason(e);
        } finally {
            context.clearAllPendingExceptions();
        }
    }

    static JSPromise continueWith(JSContext context, JSValue value, boolean done, JSObject syncIterator) {
        JSPromise valueWrapperPromise = JSPromise.promiseResolve(context, value);
        if (valueWrapperPromise == null) {
            JSValue reason = context.takeExecutionException();
            if (!done) {
                closeSyncIteratorAfterRejection(context, syncIterator);
            }
            return JSAsyncIterator.createRejectedPromise(context, reason);
        }

        JSPromise resultPromise = context.createJSPromise();
        valueWrapperPromise.observe(context, JSAsyncIterator.resultHandler(context, "onResolve", resultPromise, done),
                new JSNativeFunction(context, "onReject", 1, (callbackContext, callbackThisArg, callbackArgs) -> {
                    JSValue reason = JSValue.argumentOrUndefined(callbackArgs, 0);
                    if (!done) {
                        closeSyncIteratorAfterRejection(context, syncIterator);
                    }
                    resultPromise.reject(reason);
                    return JSUndefined.INSTANCE;
                }));
        return resultPromise;
    }

    /**
     * AsyncFromSyncIteratorContinuation: read {@code done}, then {@code value}, await the value and resolve
     * {@code { value, done }}. A rejected value closes the sync iterator first when it was not done and
     * {@code iteratorToClose} is given; {@code abruptIteratorToClose}, when given, is closed if reading {@code done} or
     * {@code value} throws, of a done result too.
     */
    private static JSPromise continueWithResult(JSContext context, JSObject result, JSObject iteratorToClose,
            JSObject abruptIteratorToClose) {
        JSValue done = result.get(PropertyKey.DONE);
        if (context.hasPendingException()) {
            return closeAndReject(context, abruptIteratorToClose, context.takeExecutionException());
        }
        JSValue value = result.get(PropertyKey.VALUE);
        if (context.hasPendingException()) {
            return closeAndReject(context, abruptIteratorToClose, context.takeExecutionException());
        }
        return continueWith(context, value, JSTypeChecking.isTruthy(done), iteratorToClose);
    }

    /** %AsyncFromSyncIteratorPrototype%.next(value): the argument, when given, is passed on to the sync next. */
    static JSPromise next(JSContext context, JSObject syncIterator, JSValue next, JSValue[] args) {
        return callAndContinue(context, syncIterator, next, args.length > 0 ? new JSValue[]{args[0]} : JSValue.NO_ARGS,
                true, true);
    }

    /**
     * %AsyncFromSyncIteratorPrototype%.return(value): without a sync {@code return}, the result is
     * {@code { value, done: true }}; a rejected value does not close the iterator.
     */
    static JSPromise returnMethod(JSContext context, JSObject syncIterator, JSValue[] args) {
        // A getter's error is left pending, not thrown.
        JSValue method = syncIterator.get(PropertyKey.RETURN);
        if (context.hasPendingException()) {
            return JSAsyncIterator.rejectPendingException(context);
        }
        if (method.isNullOrUndefined()) {
            JSPromise promise = context.createJSPromise();
            promise.fulfill(JSIteratorHelper.createResult(context, JSValue.argumentOrUndefined(args, 0), true));
            return promise;
        }
        if (!JSTypeChecking.isCallable(method)) {
            return JSAsyncIterator.rejectTypeError(context, "iterator return is not a function");
        }
        return callAndContinue(context, syncIterator, method,
                args.length > 0 ? new JSValue[]{args[0]} : JSValue.NO_ARGS, false, false);
    }

    /**
     * %AsyncFromSyncIteratorPrototype%.throw(value): without a sync {@code throw}, the sync iterator is closed and the
     * promise rejects with a TypeError, or with the error closing it raised.
     */
    static JSPromise throwMethod(JSContext context, JSObject syncIterator, JSValue[] args) {
        JSValue method = syncIterator.get(PropertyKey.THROW);
        if (context.hasPendingException()) {
            return JSAsyncIterator.rejectPendingException(context);
        }
        if (method.isNullOrUndefined()) {
            // IteratorClose with a normal completion: an error getting or calling return(), or a result that is not
            // an object, rejects instead of the missing-method TypeError.
            try {
                JSValue close = syncIterator.get(PropertyKey.RETURN);
                if (context.hasPendingException()) {
                    return JSAsyncIterator.rejectPendingException(context);
                }
                if (!close.isNullOrUndefined()) {
                    JSValue closeResult = JSCall.call(context, close, syncIterator);
                    if (context.hasPendingException()) {
                        return JSAsyncIterator.rejectPendingException(context);
                    }
                    if (!(closeResult instanceof JSObject)) {
                        return JSAsyncIterator.rejectTypeError(context, "Iterator result "
                                + JSAsyncIterator.describeIteratorResult(closeResult) + " is not an object");
                    }
                }
            } catch (RuntimeException e) {
                return JSAsyncIterator.createRejectedPromise(context, context.takeRejectionReason(e));
            }
            return JSAsyncIterator.rejectTypeError(context, "The iterator does not provide a 'throw' method.");
        }
        if (!JSTypeChecking.isCallable(method)) {
            return JSAsyncIterator.rejectTypeError(context, "iterator throw is not a function");
        }
        return callAndContinue(context, syncIterator, method, new JSValue[]{JSValue.argumentOrUndefined(args, 0)}, true,
                false);
    }
}
