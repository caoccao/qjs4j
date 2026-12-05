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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSCall;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.iterator.JSAsyncIterator;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.core.property.PropertyKey;

/**
 * Array.fromAsync: the specification's asynchronous closure, run as a state machine whose every {@code Await} is a
 * PromiseResolve and one reaction, as in V8, so that a step suspends exactly where the closure would and continues in
 * the job V8 continues it in.
 * <p>
 * Once the iterator is open and the result constructed, a failure anywhere in the loop closes the iterator before the
 * promise rejects — a failing {@code next()} or result included, as V8 does; the specification closes only for the
 * mapper and the definition, and Test262 accepts either. A failure getting or calling {@code return()} leaves the
 * original error to reject with at once: V8 never settles the promise then, which no caller can rely on.
 */
final class ArrayFromAsync {
    private JSObject arrayLike;

    /** The error the promise rejects with once the iterator is closed. */
    private JSValue closeError;
    private final JSContext context;
    private long index;
    /** The async iterator, or the sync iterator that {@link #syncIterator} says to wrap. */
    private JSObject iterator;
    private long length;
    private final JSValue mapper;
    private final JSValue mapThis;
    private JSValue nextMethod;
    private JSPromise.ReactionRecord onFulfilled;
    private JSPromise.ReactionRecord onRejected;
    private final JSPromise promise;
    private Step step;
    /** Whether {@link #iterator} is a sync iterator, read through CreateAsyncFromSyncIterator's methods. */
    private boolean syncIterator;
    private JSObject target;
    private ArrayFromAsync(JSContext context, JSValue mapper, JSValue mapThis) {
        this.context = context;
        this.mapper = mapper;
        this.mapThis = mapThis;
        promise = context.createJSPromise();
    }

    /** The next array-like element: read it and await it, or set the length once every index has been read. */
    private void arrayLikeStep() {
        if (index >= length) {
            finish(length);
            return;
        }
        JSValue value = arrayLike.get(PropertyKey.fromIndexString(index));
        if (!promise.rejectPendingException(context)) {
            await(value, Step.ARRAY_LIKE_VALUE);
        }
    }

    /**
     * Await: PromiseResolve the value and continue with {@code next} in the job its settlement queues. A
     * {@code constructor} getter that throws is the await's own failure.
     */
    private void await(JSValue value, Step next) {
        JSPromise awaited = JSPromise.promiseResolve(context, value);
        if (awaited == null) {
            resumeRejected(next, context.takeExecutionException());
            return;
        }
        step = next;
        if (onFulfilled == null) {
            onFulfilled = new JSPromise.ReactionRecord(
                    new JSNativeFunction(context, "onFulfilled", 1,
                            (ctx, receiver, args) -> resume(true, JSValue.argumentOrUndefined(args, 0))),
                    null, context);
            onRejected = new JSPromise.ReactionRecord(
                    new JSNativeFunction(context, "onRejected", 1,
                            (ctx, receiver, args) -> resume(false, JSValue.argumentOrUndefined(args, 0))),
                    null, context);
        }
        awaited.addReactions(onFulfilled, onRejected);
    }

    /**
     * AsyncIteratorClose with a throw completion: call {@code return()}, await what it gives, then reject with the
     * error, whatever the close did.
     */
    private void close(JSValue error) {
        JSValue result;
        try {
            if (syncIterator) {
                result = JSAsyncIterator.asyncFromSyncReturn(context, iterator);
            } else {
                JSValue returnMethod = iterator.get(PropertyKey.RETURN);
                if (context.hasPendingException() || returnMethod.isNullOrUndefined()) {
                    context.clearPendingException();
                    promise.reject(error);
                    return;
                }
                result = JSCall.call(context, returnMethod, iterator);
            }
        } catch (RuntimeException e) {
            // The close's own failure is discarded like a pending one; an engine failure is not.
            context.takeRejectionReason(e);
            promise.reject(error);
            return;
        }
        if (context.hasPendingException()) {
            context.clearPendingException();
            promise.reject(error);
            return;
        }
        closeError = error;
        await(result, Step.CLOSE);
    }

    /** CreateDataPropertyOrThrow at the index, then the next step; a failed definition closes the iterator. */
    private void define(JSValue value) {
        if (!ArrayFrom.define(context, target, index, value)) {
            fail(context.takeExecutionException());
            return;
        }
        index++;
        if (arrayLike != null) {
            arrayLikeStep();
        } else {
            iteratorStep();
        }
    }

    /** A failure in the loop: close the iterator first, or reject at once on the array-like path. */
    private void fail(JSValue error) {
        if (iterator != null) {
            close(error);
        } else {
            promise.reject(error);
        }
    }

    /** Set(A, "length", k, true), then resolve the promise with A, which adopts A when it is a thenable. */
    private void finish(long finalLength) {
        boolean success = target.setWithResult(PropertyKey.LENGTH, JSNumber.of(finalLength));
        if (!context.hasPendingException()) {
            if (success) {
                promise.resolve(context, target);
                return;
            }
            context.throwTypeError(
                    "Cannot assign to read only property 'length' of " + target.getObjectDescriptionForError(false));
        }
        fail(context.takeExecutionException());
    }

    /** GetMethod(asyncItems, key), reading a primitive's property from its prototype: null when absent. */
    private JSValue getMethod(JSValue items, PropertyKey key, String name) {
        JSValue method;
        if (items instanceof JSObject object) {
            method = object.get(key);
        } else {
            JSObject prototype = context.getPrimitivePrototype(items);
            if (prototype == null) {
                context.throwTypeError("Cannot read properties of " + (items instanceof JSNull ? "null" : "undefined")
                        + " (reading 'Symbol(" + name + ")')");
                return null;
            }
            method = prototype.get(key, items);
        }
        if (context.hasPendingException() || method.isNullOrUndefined()) {
            return null;
        }
        if (!JSTypeChecking.isCallable(method)) {
            context.throwTypeError("Array.fromAsync requires that the property of the first argument, items[" + name
                    + "], when exists, be a function");
            return null;
        }
        return method;
    }

    /** Call {@code next()} and await its result. */
    private void iteratorStep() {
        JSValue result;
        if (syncIterator) {
            result = JSAsyncIterator.asyncFromSyncNext(context, iterator, nextMethod);
        } else if (!JSTypeChecking.isCallable(nextMethod)) {
            context.throwTypeError(JSCall.describeNonCallable(nextMethod) + " is not a function");
            result = null;
        } else {
            result = JSCall.call(context, nextMethod, iterator);
        }
        if (context.hasPendingException()) {
            fail(context.takeExecutionException());
            return;
        }
        await(result, Step.NEXT_RESULT);
    }

    /** IteratorComplete and IteratorValue of an awaited result, then the mapper or the definition. */
    private void nextResult(JSValue result) {
        if (!(result instanceof JSObject resultObject)) {
            context.throwTypeError("Iterator result Array.fromAsync is not an object");
            fail(context.takeExecutionException());
            return;
        }
        boolean done = JSTypeChecking.isTruthy(resultObject.get(PropertyKey.DONE));
        if (context.hasPendingException()) {
            fail(context.takeExecutionException());
            return;
        }
        if (done) {
            finish(index);
            return;
        }
        JSValue value = resultObject.get(PropertyKey.VALUE);
        if (context.hasPendingException()) {
            fail(context.takeExecutionException());
            return;
        }
        if (mapper.isUndefined()) {
            define(value);
            return;
        }
        JSValue mapped = JSCall.call(context, mapper, mapThis, value, JSNumber.of(index));
        if (context.hasPendingException()) {
            fail(context.takeExecutionException());
            return;
        }
        await(mapped, Step.MAPPED_VALUE);
    }

    /** A reaction job: continue the closure where it was suspended, with what the await settled to. */
    private JSValue resume(boolean fulfilled, JSValue value) {
        Step resumed = step;
        try {
            if (fulfilled) {
                resumeFulfilled(resumed, value);
            } else {
                resumeRejected(resumed, value);
            }
        } catch (RuntimeException e) {
            // A mapper or a definition raised a script error as a Java exception; nothing in the close step throws.
            fail(context.takeRejectionReason(e));
        }
        return JSUndefined.INSTANCE;
    }

    private void resumeFulfilled(Step resumed, JSValue value) {
        if (resumed == Step.NEXT_RESULT) {
            nextResult(value);
        } else if (resumed == Step.ARRAY_LIKE_VALUE && !mapper.isUndefined()) {
            JSValue mapped = JSCall.call(context, mapper, mapThis, value, JSNumber.of(index));
            if (!promise.rejectPendingException(context)) {
                await(mapped, Step.ARRAY_LIKE_MAPPED_VALUE);
            }
        } else if (resumed == Step.CLOSE) {
            promise.reject(closeError);
        } else {
            // An element without a mapper, or a mapped value.
            define(value);
        }
    }

    private void resumeRejected(Step resumed, JSValue reason) {
        if (resumed == Step.CLOSE) {
            promise.reject(closeError);
        } else {
            fail(reason);
        }
    }

    /** The closure up to its first await. */
    private void start(JSValue constructor, JSValue items) {
        if (!mapper.isUndefined() && !JSTypeChecking.isCallable(mapper)) {
            context.throwTypeError(JSCall.describeValue(mapper) + " is not a function");
            promise.rejectPendingException(context);
            return;
        }
        JSValue method = getMethod(items, PropertyKey.SYMBOL_ASYNC_ITERATOR, "Symbol.asyncIterator");
        if (method == null && !context.hasPendingException()) {
            method = getMethod(items, PropertyKey.SYMBOL_ITERATOR, "Symbol.iterator");
            syncIterator = method != null;
        }
        if (promise.rejectPendingException(context)) {
            return;
        }
        if (method != null) {
            // GetIteratorFromMethod, then Construct(C) or ArrayCreate(0).
            JSValue opened = JSCall.call(context, method, items);
            if (promise.rejectPendingException(context)) {
                return;
            }
            if (!(opened instanceof JSObject openedObject)) {
                context.throwTypeError("Result of the Symbol.iterator method is not an object");
                promise.rejectPendingException(context);
                return;
            }
            JSValue next = openedObject.get(PropertyKey.NEXT);
            if (promise.rejectPendingException(context)) {
                return;
            }
            target = ArrayFrom.construct(context, constructor, JSValue.NO_ARGS, 0, "Array.fromAsync");
            if (promise.rejectPendingException(context)) {
                return;
            }
            iterator = openedObject;
            nextMethod = next;
            iteratorStep();
            return;
        }
        // Neither iterable: an array-like, whose length can exceed the int range when C is not Array.
        arrayLike = ArrayPrototype.toObjectChecked(context, items);
        if (promise.rejectPendingException(context)) {
            return;
        }
        length = ArrayPrototype.lengthOfArrayLike(context, arrayLike);
        if (promise.rejectPendingException(context)) {
            return;
        }
        if (!JSTypeChecking.isConstructor(constructor) && length > 0xFFFF_FFFFL) {
            context.throwRangeError("Invalid array length");
            promise.rejectPendingException(context);
            return;
        }
        target = ArrayFrom.construct(context, constructor, new JSValue[]{JSNumber.of(length)}, length,
                "Array.fromAsync");
        if (!promise.rejectPendingException(context)) {
            arrayLikeStep();
        }
    }

    static JSValue from(JSContext context, JSValue constructor, JSValue[] args) {
        ArrayFromAsync operation = new ArrayFromAsync(context, JSValue.argumentOrUndefined(args, 1),
                JSValue.argumentOrUndefined(args, 2));
        try {
            operation.start(constructor, JSValue.argumentOrUndefined(args, 0));
        } catch (RuntimeException e) {
            operation.fail(context.takeRejectionReason(e));
        }
        return operation.promise;
    }

    /** Where the closure is suspended. */
    private enum Step {
        /** Awaiting the mapped value of the array-like's element. */
        ARRAY_LIKE_MAPPED_VALUE,
        /** Awaiting the value read at the array-like's index. */
        ARRAY_LIKE_VALUE,
        /** Awaiting what {@code return()} gave, before rejecting with {@link #closeError}. */
        CLOSE,
        /** Awaiting a mapped value from the iterator. */
        MAPPED_VALUE,
        /** Awaiting a {@code next()} result. */
        NEXT_RESULT
    }
}
