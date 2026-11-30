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

import java.util.Iterator;

/**
 * Represents an async iterator in JavaScript. Based on ES2018 async iteration protocol.
 * <p>
 * Async iterators return promises that resolve to iterator results: - next() returns {@code Promise<{value, done}>} -
 * Used by for-await-of loops - Identified by Symbol.asyncIterator
 */
public class JSAsyncIterator extends JSObject {
    public static final String NAME = "AsyncIterator";
    private final JSContext context;
    private final AsyncIteratorFunction iteratorFunction;
    /**
     * The underlying iterator object, used for calling return() to close.
     */
    private JSObject underlyingIterator;

    /**
     * Create a new async iterator.
     *
     * @param iteratorFunction
     *            The function that produces values
     * @param context
     *            The execution context
     */
    public JSAsyncIterator(AsyncIteratorFunction iteratorFunction, JSContext context) {
        super(context);
        this.iteratorFunction = iteratorFunction;
        this.context = context;

        // Add next() method
        this.set(PropertyKey.NEXT,
                new JSNativeFunction(context, "next", 0, (childContext, thisArg, args) -> iteratorFunction.next()));

        // Make this iterable via Symbol.asyncIterator
        JSSymbol asyncIteratorSymbol = JSSymbol.getWellKnownSymbol("asyncIterator");
        if (asyncIteratorSymbol != null) {
            this.set(PropertyKey.fromSymbol(asyncIteratorSymbol), new JSNativeFunction(context,
                    "[Symbol.asyncIterator]", 0, (childContext, thisArg, args) -> thisArg));
        }
    }

    /**
     * AsyncIteratorClose for a throw completion: call return() on the underlying iterator object and give what must be
     * awaited before the original error is rethrown. The original error wins whatever the close does, so an error
     * getting or calling return() is discarded and leaves nothing to await, as does a missing return(). What return()
     * gives is awaited as {@code Await} would: a promise directly, a thenable through its {@code then}.
     *
     * @return the promise to await before rejecting with the original error, or null when there is nothing to await
     */
    public JSPromise close() {
        JSObject iter = underlyingIterator;
        if (iter == null) {
            return null;
        }
        JSValue result;
        try {
            JSValue returnMethod = iter.get(PropertyKey.RETURN);
            if (context.hasPendingException()) {
                context.clearAllPendingExceptions();
                return null;
            }
            if (!JSTypeChecking.isCallable(returnMethod)) {
                return null;
            }
            result = JSCall.call(context, returnMethod, iter);
        } catch (RuntimeException e) {
            // A script error raised as a Java exception is discarded like a pending one; an engine failure is not.
            context.takeRejectionReason(e);
            return null;
        }
        if (context.hasPendingException()) {
            context.clearAllPendingExceptions();
            return null;
        }
        if (result instanceof JSPromise promise) {
            return promise;
        }
        JSPromise promise = context.createJSPromise();
        promise.resolve(context, result);
        return promise;
    }

    /**
     * Call the async iterator's next() method.
     *
     * @return A promise that resolves to {value, done}
     */
    public JSPromise next() {
        return iteratorFunction.next();
    }

    /**
     * Set the underlying iterator object so that close() can call its return() method.
     */
    public void setUnderlyingIterator(JSObject underlyingIterator) {
        this.underlyingIterator = underlyingIterator;
    }

    @Override
    public String toString() {
        return "[object AsyncIterator]";
    }

    /**
     * %AsyncFromSyncIteratorPrototype%.next of the wrapper CreateAsyncFromSyncIterator makes, called without the
     * wrapper: the promise for the sync iterator's next result, its value awaited.
     *
     * @param context
     *            the context
     * @param syncIterator
     *            the sync iterator
     * @param next
     *            its {@code next} method, read when it was opened
     * @return the promise
     */
    public static JSPromise asyncFromSyncNext(JSContext context, JSObject syncIterator, JSValue next) {
        return AsyncFromSyncIterator.next(context, syncIterator, next, JSValue.NO_ARGS);
    }

    /**
     * %AsyncFromSyncIteratorPrototype%.return of the wrapper CreateAsyncFromSyncIterator makes, called without the
     * wrapper and without an argument: the promise for what the sync iterator's {@code return()} gives, or for a done
     * result when it has none.
     *
     * @param context
     *            the context
     * @param syncIterator
     *            the sync iterator
     * @return the promise
     */
    public static JSPromise asyncFromSyncReturn(JSContext context, JSObject syncIterator) {
        return AsyncFromSyncIterator.returnMethod(context, syncIterator, JSValue.NO_ARGS);
    }

    public static JSPromise awaitIteratorValue(JSContext context, JSPromise promise) {
        JSPromise resultPromise = context.createJSPromise();
        JSNativeFunction onFulfilled = resultHandler(context, "onFulfilled", resultPromise, false);
        promise.addReactions(new JSPromise.ReactionRecord(onFulfilled, resultPromise, context),
                new JSPromise.ReactionRecord(resultPromise.rejectHandler(context, "onRejected"), resultPromise,
                        context));
        return resultPromise;
    }

    /**
     * CreateAsyncFromSyncIterator: the async iterator a {@code for await} loop or an async generator's {@code yield*}
     * uses for a sync iterable. Its {@code return} and {@code throw} are %AsyncFromSyncIteratorPrototype%'s, so closing
     * the loop or delegating a request awaits a promise exactly as for the wrapper the specification creates; its
     * {@code next} is {@link #createAsyncFromSyncNextMethod}, which the caller reads once.
     *
     * @param context
     *            the context
     * @param syncIterator
     *            the sync iterator
     * @return the wrapper
     */
    public static JSObject createAsyncFromSyncIterator(JSContext context, JSObject syncIterator) {
        // Defined, not assigned: the wrapper is an ordinary object, and assignment would run a setter that script
        // installed on Object.prototype, merely because a loop started.
        JSObject wrapper = context.createJSObject();
        wrapper.defineProperty(PropertyKey.RETURN, new JSNativeFunction(context, "return", 1,
                (childContext, thisArg, args) -> AsyncFromSyncIterator.returnMethod(childContext, syncIterator, args)),
                PropertyDescriptor.DataState.ConfigurableWritable);
        wrapper.defineProperty(PropertyKey.THROW, new JSNativeFunction(context, "throw", 1,
                (childContext, thisArg, args) -> AsyncFromSyncIterator.throwMethod(childContext, syncIterator, args)),
                PropertyDescriptor.DataState.ConfigurableWritable);
        return wrapper;
    }

    /**
     * The object a loop over a sync iterable closes through.
     *
     * @param context
     *            the context
     * @param syncIterator
     *            the sync iterator
     * @return the wrapper, whose {@code return} awaits as %AsyncFromSyncIteratorPrototype%.return does
     * @deprecated use {@link #createAsyncFromSyncIterator(JSContext, JSObject)}, whose wrapper also has {@code throw}
     */
    @Deprecated
    public static JSObject createAsyncFromSyncIteratorForClose(JSContext context, JSObject syncIterator) {
        return createAsyncFromSyncIterator(context, syncIterator);
    }

    /**
     * %AsyncFromSyncIteratorPrototype%.next for a sync iterator, with the sync next method read when it was wrapped.
     */
    public static JSNativeFunction createAsyncFromSyncNextMethod(JSContext context, JSObject iterator, JSValue next) {
        return new JSNativeFunction(context, "next", 1,
                (child, receiver, args) -> AsyncFromSyncIterator.next(child, iterator, next, args));
    }

    /**
     * Create an async-from-sync iterator result promise. Per ES spec AsyncFromSyncIteratorContinuation: resolves the
     * value via PromiseResolve before placing it in the iterator result. This means if value is a promise/thenable, it
     * gets awaited.
     *
     * @param context
     *            The execution context
     * @param value
     *            The iterator value (may be a promise/thenable)
     * @param done
     *            Whether iteration is complete
     * @return A promise that resolves to the iterator result (with resolved value)
     */
    public static JSPromise createAsyncFromSyncResultPromise(JSContext context, JSValue value, boolean done) {
        return createAsyncFromSyncResultPromise(context, value, done, null);
    }

    /** The next() continuation closes a non-completed sync iterator if awaiting its value rejects. */
    public static JSPromise createAsyncFromSyncResultPromise(JSContext context, JSValue value, boolean done,
            JSObject syncIterator) {
        return AsyncFromSyncIterator.continueWith(context, value, done, syncIterator);
    }

    /**
     * Create an IteratorResult object that resolves in a promise.
     *
     * @param context
     *            The execution context
     * @param value
     *            The iterator value
     * @param done
     *            Whether iteration is complete
     * @return A promise that resolves to the iterator result
     */
    public static JSPromise createIteratorResultPromise(JSContext context, JSValue value, boolean done) {
        JSPromise promise = context.createJSPromise();
        JSObject result = JSIteratorHelper.createResult(context, value, done);
        promise.fulfill(result);
        return promise;
    }

    static JSPromise createRejectedPromise(JSContext context, JSValue reason) {
        JSPromise promise = context.createJSPromise();
        promise.reject(reason);
        return promise;
    }

    /**
     * A primitive iterator result as V8 names it in "Iterator result X is not an object", without running any script.
     *
     * @param value
     *            the primitive
     * @return its description
     */
    public static String describeIteratorResult(JSValue value) {
        if (value instanceof JSSymbol symbol) {
            return symbol.toString();
        }
        return JSTypeConversions.toJavaString(null, value);
    }

    /**
     * Execute a for-await-of loop. Iterates asynchronously, waiting for each promise to resolve.
     *
     * @param context
     *            The execution context
     * @param iterable
     *            The iterable to loop over
     * @param callback
     *            The callback to execute for each value
     * @return A promise that resolves when iteration is complete
     */
    public static JSPromise forAwaitOf(JSContext context, JSValue iterable, AsyncIterationCallback callback) {
        JSAsyncIterator iterator = getAsyncIterator(iterable, context);
        if (iterator != null) {
            return forAwaitOfIterator(context, iterator, callback);
        }
        if (context.hasPendingException()) {
            return rejectPendingException(context);
        }
        return rejectTypeError(context, "Object is not async iterable");
    }

    /**
     * Execute a for-await-of loop using an already-obtained async iterator.
     */
    public static JSPromise forAwaitOfIterator(JSContext context, JSAsyncIterator iterator,
            AsyncIterationCallback callback) {
        return new AsyncIteratorLoop(context, iterator, callback).start();
    }

    /**
     * Create an async iterator from an array. Returns values one at a time asynchronously.
     *
     * @param array
     *            The array to iterate
     * @param context
     *            The execution context
     * @return An async iterator
     */
    public static JSAsyncIterator fromArray(JSArray array, JSContext context) {
        return new JSAsyncIterator(new AsyncIteratorFunction() {
            private int index = 0;

            @Override
            public JSPromise next() {
                if (index >= array.getLength()) {
                    return createIteratorResultPromise(context, JSUndefined.INSTANCE, true);
                }
                JSValue value = array.get(index++);
                return createIteratorResultPromise(context, value, false);
            }
        }, context);
    }

    /**
     * Create an async iterator from a Java Iterable. Useful for wrapping Java collections.
     *
     * @param iterable
     *            The Java iterable
     * @param context
     *            The execution context
     * @return An async iterator
     */
    public static JSAsyncIterator fromIterable(Iterable<JSValue> iterable, JSContext context) {
        Iterator<JSValue> javaIterator = iterable.iterator();
        return new JSAsyncIterator(() -> {
            if (!javaIterator.hasNext()) {
                return createIteratorResultPromise(context, JSUndefined.INSTANCE, true);
            }
            JSValue value = javaIterator.next();
            return createIteratorResultPromise(context, value, false);
        }, context);
    }

    /**
     * Create an async iterator from a regular iterator. Per ES spec CreateAsyncFromSyncIterator: values from the sync
     * iterator are resolved via PromiseResolve before being placed in the iterator result. This means promise values
     * are awaited/unwrapped.
     *
     * @param iterator
     *            The synchronous iterator
     * @param context
     *            The execution context
     * @return An async iterator
     */
    public static JSAsyncIterator fromIterator(JSIterator iterator, JSContext context) {
        return wrap(context, iterator, () -> {
            // Per ES spec: IfAbruptRejectPromise - catch sync iterator next() exceptions
            JSObject result;
            try {
                result = iterator.next();
            } catch (RuntimeException e) {
                return createRejectedPromise(context, context.takeRejectionReason(e));
            }
            if (context.hasPendingException()) {
                return rejectPendingException(context);
            }
            JSValue value = result.get(PropertyKey.VALUE);
            JSValue doneValue = result.get("done");
            boolean done = doneValue instanceof JSBoolean && ((JSBoolean) doneValue).value();
            return createAsyncFromSyncResultPromise(context, value, done);
        });
    }

    /**
     * Create an async iterator that produces values from a promise. When the promise resolves, yields the value once
     * and then completes.
     *
     * @param context
     *            The execution context
     * @param promise
     *            The promise to await
     * @return An async iterator
     */
    public static JSAsyncIterator fromPromise(JSContext context, JSPromise promise) {
        return new JSAsyncIterator(new AsyncIteratorFunction() {
            private boolean consumed = false;

            @Override
            public JSPromise next() {
                if (consumed) {
                    return createIteratorResultPromise(context, JSUndefined.INSTANCE, true);
                }
                consumed = true;

                // Return a promise that waits for the input promise
                return awaitIteratorValue(context, promise);
            }
        }, context);
    }

    /**
     * Get an async iterator from a value. Checks for Symbol.asyncIterator, falls back to Symbol.iterator.
     *
     * @param iterable
     *            The value to get an iterator from
     * @param context
     *            The execution context
     * @return An async iterator, or null if not iterable
     */
    public static JSAsyncIterator getAsyncIterator(JSValue iterable, JSContext context) {
        if (!(iterable instanceof JSObject object)) {
            return null;
        }
        JSAsyncIterator iterator = open(context, object, true);
        return iterator != null ? iterator : open(context, object, false);
    }

    /**
     * Check if a value is async iterable.
     *
     * @param value
     *            The value to check
     * @return True if the value has Symbol.asyncIterator or Symbol.iterator
     */
    public static boolean isAsyncIterable(JSValue value) {
        return value instanceof JSObject object
                && (JSTypeChecking.isCallable(object.get(PropertyKey.SYMBOL_ASYNC_ITERATOR))
                        || JSTypeChecking.isCallable(object.get(PropertyKey.SYMBOL_ITERATOR)));
    }

    private static JSAsyncIterator open(JSContext context, JSObject object, boolean async) {
        JSValue method = object.get(async ? PropertyKey.SYMBOL_ASYNC_ITERATOR : PropertyKey.SYMBOL_ITERATOR);
        return JSTypeChecking.isCallable(method)
                ? wrapIterator(context, JSCall.call(context, method, object), async)
                : null;
    }

    static JSPromise rejectPendingException(JSContext context) {
        return createRejectedPromise(context, context.takeExecutionException());
    }

    static JSPromise rejectTypeError(JSContext context, String message) {
        JSValue error = context.throwTypeError(message);
        context.clearAllPendingExceptions();
        return createRejectedPromise(context, error);
    }

    static JSNativeFunction resultHandler(JSContext context, String name, JSPromise promise, boolean done) {
        return new JSNativeFunction(context, name, 1, (child, receiver, args) -> {
            JSValue value = JSValue.argumentOrUndefined(args, 0);
            promise.fulfill(JSIteratorHelper.createResult(context, value, done));
            return JSUndefined.INSTANCE;
        });
    }

    /**
     * Convert an async iterable to an array. Waits for all values to be produced asynchronously.
     *
     * @param context
     *            The execution context
     * @param iterable
     *            The async iterable
     * @return A promise that resolves to an array of all values
     */
    public static JSPromise toArray(JSContext context, JSValue iterable) {
        JSPromise resultPromise = context.createJSPromise();
        JSArray array = context.createJSArray();

        // Use for-await-of to collect all values
        forAwaitOf(context, iterable, (value) -> {
            array.push(value);
            // Return immediately resolved promise
            JSPromise resolved = context.createJSPromise();
            resolved.fulfill(JSUndefined.INSTANCE);
            return resolved;
        }).addReactions(new JSPromise.ReactionRecord(
                new JSNativeFunction(context, "onComplete", 1, (childContext, thisArg, args) -> {
                    resultPromise.fulfill(array);
                    return JSUndefined.INSTANCE;
                }), resultPromise, context),
                new JSPromise.ReactionRecord(resultPromise.rejectHandler(context, "onError"), resultPromise, context));

        return resultPromise;
    }

    private static JSAsyncIterator wrap(JSContext context, JSObject iterator, AsyncIteratorFunction next) {
        JSAsyncIterator wrapper = new JSAsyncIterator(next, context);
        wrapper.setUnderlyingIterator(iterator);
        return wrapper;
    }

    /**
     * Wrap any JSObject that has a next() method as an async iterator. The next() method is expected to return a
     * Promise that resolves to {value, done}.
     */
    public static JSAsyncIterator wrapAsAsyncIterator(JSObject iterObj, JSContext context) {
        JSValue nextMethod = iterObj.get(PropertyKey.NEXT);
        if (!JSTypeChecking.isCallable(nextMethod)) {
            return null;
        }
        return wrap(context, iterObj, () -> {
            JSValue result;
            try {
                result = JSCall.call(context, nextMethod, iterObj);
            } catch (RuntimeException e) {
                return createRejectedPromise(context, context.takeRejectionReason(e));
            }
            if (context.hasPendingException()) {
                return rejectPendingException(context);
            }
            // Await(nextResult): a thenable is adopted before its done and value are read, as a loop would.
            JSPromise awaited = JSPromise.promiseResolve(context, result);
            return awaited != null ? awaited : rejectPendingException(context);
        });
    }

    public static JSAsyncIterator wrapIterator(JSContext context, JSValue value, boolean async) {
        if (!(value instanceof JSObject object)) {
            return null;
        }
        if (async) {
            return object instanceof JSAsyncIterator iterator ? iterator : wrapAsAsyncIterator(object, context);
        }
        // An engine iterator is stepped through the `next` script can see, which it may have replaced.
        return wrapSyncAsAsyncIterator(object, context);
    }

    /**
     * Wrap a sync iterator JSObject (has next() returning {value, done}) as an async iterator.
     */
    public static JSAsyncIterator wrapSyncAsAsyncIterator(JSObject iterObj, JSContext context) {
        JSValue nextMethod = iterObj.get(PropertyKey.NEXT);
        if (!JSTypeChecking.isCallable(nextMethod)) {
            return null;
        }
        return wrap(context, iterObj, () -> AsyncFromSyncIterator.next(context, iterObj, nextMethod, JSValue.NO_ARGS));
    }

    /**
     * Functional interface for async iterator next() implementation.
     */
    @FunctionalInterface
    public interface AsyncIterationCallback {
        /**
         * Process an iteration value. Called asynchronously for each value.
         *
         * @param value
         *            The current value
         * @return A promise that resolves when processing is complete
         */
        JSPromise iterate(JSValue value);
    }

    @FunctionalInterface
    public interface AsyncIteratorFunction {
        /**
         * Get the next value asynchronously.
         *
         * @return A promise that resolves to an IteratorResult
         */
        JSPromise next();
    }
}
