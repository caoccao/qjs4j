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
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

/**
 * The synchronous iteration protocol as the built-ins and spread run it: GetIterator, IteratorStepValue, IterableToList
 * and IteratorClose.
 * <p>
 * Every iterable goes through its {@code Symbol.iterator} method, a string's included, and every step goes through the
 * {@code next} method read once when the iterator was opened. The engine's own iterators are stepped in Java only when
 * that {@code next} is the intrinsic one for their kind; see {@link IteratorRecord}.
 */
public final class JSIteratorHelper {
    private JSIteratorHelper() {
    }

    /**
     * IteratorClose (ES2024 7.4.6). Calls the iterator's return() method if it exists to signal early termination.
     *
     * @param context
     *            The execution context
     * @param iterator
     *            The iterator to close
     */
    public static void closeIterator(JSContext context, JSValue iterator) {
        if (!(iterator instanceof JSObject iteratorObj)) {
            return;
        }
        JSValue returnMethod = iteratorObj.get(PropertyKey.RETURN);
        if (returnMethod instanceof JSFunction returnFunc) {
            returnFunc.call(context, iterator);
        }
    }

    /**
     * IteratorClose with a throw completion (ES2024 7.4.6): call the iterator's {@code return()} with the pending
     * exception set aside, then restore it. Reading {@code return}, a {@code return} that is not callable, and a
     * {@code return()} that throws all leave the original error in place, as the specification's step 5 does.
     *
     * @param context
     *            the execution context, with the original error pending
     * @param iterator
     *            the iterator to close
     */
    public static void closeIteratorAfterThrow(JSContext context, JSObject iterator) {
        JSValue error = context.takePendingException();
        try {
            JSValue returnMethod = iterator.get(PropertyKey.RETURN);
            if (!context.hasPendingException() && JSTypeChecking.isCallable(returnMethod)) {
                JSCall.call(context, returnMethod, iterator);
            }
        } catch (JSException | JSVirtualMachineException e) {
            // A script error from return(), however it surfaced: the original error wins.
        }
        context.clearPendingException();
        if (error != null) {
            context.setPendingException(error);
        }
    }

    public static JSObject createResult(JSContext context, JSValue value, boolean done) {
        JSObject result = context.createJSObject();
        result.set(PropertyKey.VALUE, value);
        result.set(PropertyKey.DONE, JSBoolean.valueOf(done));
        return result;
    }

    /**
     * GetIterator(value, sync) (ES2024 7.4.3): read {@code value[Symbol.iterator]} once, call it, and read the
     * iterator's {@code next} once. A primitive's method is read from its intrinsic prototype with the primitive as the
     * receiver, as GetV does, so a string is iterated by whatever {@code String.prototype[Symbol.iterator]} is, and no
     * wrapper is allocated.
     *
     * @param context
     *            the execution context
     * @param value
     *            the value to iterate
     * @return the iterator record; null with no exception pending when the value has no callable
     *         {@code Symbol.iterator} method, for the caller to report (see {@link #throwNotIterable}); null with an
     *         exception pending when reading or calling the method failed or its result is not an object
     */
    public static IteratorRecord getIterator(JSContext context, JSValue value) {
        JSValue method;
        if (value instanceof JSObject object) {
            method = object.get(PropertyKey.SYMBOL_ITERATOR);
        } else {
            JSObject prototype = context.getPrimitivePrototype(value);
            if (prototype == null) {
                // null and undefined
                return null;
            }
            method = prototype.get(PropertyKey.SYMBOL_ITERATOR, value);
        }
        // A callable proxy is an iterator method as much as a function is.
        if (context.hasPendingException() || !JSTypeChecking.isCallable(method)) {
            return null;
        }
        return getIteratorFromMethod(context, value, method);
    }

    /**
     * GetIteratorFromMethod (ES2024 7.4.2): call an iterator method already read from the value, and read the
     * iterator's {@code next} once. The {@code next} is not checked here: a step that calls one that is not callable
     * throws, as the specification and V8 do.
     *
     * @param context
     *            the execution context
     * @param value
     *            the iterable, the method's {@code this}
     * @param method
     *            the callable {@code Symbol.iterator} method
     * @return the iterator record, or null with an exception pending
     */
    public static IteratorRecord getIteratorFromMethod(JSContext context, JSValue value, JSValue method) {
        JSValue iterator = JSCall.call(context, method, value);
        if (context.hasPendingException()) {
            return null;
        }
        if (!(iterator instanceof JSObject iteratorObject)) {
            return context.rejectTypeError("Result of the Symbol.iterator method is not an object");
        }
        JSValue nextMethod = iteratorObject.get(PropertyKey.NEXT);
        return context.hasPendingException() ? null : new IteratorRecord(context, iteratorObject, nextMethod);
    }

    /**
     * IterableToList (ES2024 7.4.11) of a value that must be iterable.
     *
     * @param context
     *            the execution context
     * @param items
     *            the iterable
     * @return the values, or null with an exception pending, V8's TypeError when the value is not iterable
     */
    public static JSArray iterableToList(JSContext context, JSValue items) {
        IteratorRecord record = getIterator(context, items);
        if (record == null) {
            if (!context.hasPendingException()) {
                throwNotIterable(context, items);
            }
            return null;
        }
        return record.toList(context);
    }

    /**
     * Throw V8's TypeError for a value a built-in found no callable {@code Symbol.iterator} method on, such as
     * {@code number 5 is not iterable (cannot read property Symbol(Symbol.iterator))}.
     *
     * @param context
     *            the execution context
     * @param value
     *            the value that is not iterable
     * @return the error, now pending
     */
    public static JSValue throwNotIterable(JSContext context, JSValue value) {
        return context.throwTypeError(
                JSCall.describeNonCallable(value) + " is not iterable (cannot read property Symbol(Symbol.iterator))");
    }

    /**
     * An Iterator Record (ES2024 7.4.1): an iterator and the {@code next} method read from it once, when it was opened.
     * <p>
     * A step calls that {@code next}, so an iterator's own {@code next}, or a replacement on its prototype, is what
     * runs. Two intrinsics are run without the call, doing what they would do:
     * <ul>
     * <li>the {@code next} of the engine's Array, Map, Set or String iterator prototype, on an iterator of its kind: a
     * step runs the iterator in Java, without building the {@code {value, done}} object the intrinsic would return and
     * reading it back. That object is fresh and has only data properties, so no script can tell the two apart;</li>
     * <li>{@code %GeneratorPrototype%.next}, on a generator: a step resumes the generator with {@code undefined}.</li>
     * </ul>
     */
    public static final class IteratorRecord {
        /** The generator when a step may resume it directly, otherwise null. */
        private final JSGenerator intrinsicGenerator;
        /** The iterator when a step may run it in Java, otherwise null. */
        private final JSIterator intrinsicIterator;
        private final JSObject iterator;
        private final JSValue nextMethod;

        IteratorRecord(JSContext context, JSObject iterator, JSValue nextMethod) {
            this.iterator = iterator;
            this.nextMethod = nextMethod;
            intrinsicIterator = iterator instanceof JSIterator engineIterator
                    && context.isIteratorNextIntrinsicFor(nextMethod, engineIterator) ? engineIterator : null;
            intrinsicGenerator = iterator instanceof JSGenerator generator
                    && context.isGeneratorNextIntrinsic(nextMethod) ? generator : null;
        }

        /**
         * The iterator, for IteratorClose.
         *
         * @return the iterator object
         */
        public JSObject iterator() {
            return iterator;
        }

        /**
         * The {@code next} method read when the iterator was opened.
         *
         * @return the method, possibly not callable
         */
        public JSValue nextMethod() {
            return nextMethod;
        }

        /**
         * IteratorStepValue (ES2024 7.4.8): advance the iterator and read the value. A step that fails does not close
         * the iterator, as the specification's {@code ?} does not.
         *
         * @param context
         *            the execution context
         * @return the value; null when the iterator is done, or when the step failed, which a pending exception tells
         *         apart: {@code next} threw or is not callable, its result is not an object, or reading {@code done} or
         *         {@code value} threw
         */
        public JSValue stepValue(JSContext context) {
            if (intrinsicIterator != null) {
                JSIterator.IteratorResult step = intrinsicIterator.step();
                return step.done || context.hasPendingException() ? null : step.value;
            }
            JSValue result = intrinsicGenerator != null
                    ? intrinsicGenerator.next(JSUndefined.INSTANCE)
                    : JSCall.call(context, nextMethod, iterator);
            if (context.hasPendingException()) {
                return null;
            }
            if (!(result instanceof JSObject resultObject)) {
                return context.rejectTypeError(
                        "Iterator result " + JSAsyncIterator.describeIteratorResult(result) + " is not an object");
            }
            JSValue done = resultObject.get(PropertyKey.DONE);
            if (context.hasPendingException() || JSTypeConversions.toBoolean(done).isBooleanTrue()) {
                return null;
            }
            JSValue value = resultObject.get(PropertyKey.VALUE);
            return context.hasPendingException() ? null : value;
        }

        /**
         * IteratorToList (ES2024 7.4.12): every remaining value, in order.
         *
         * @param context
         *            the execution context
         * @return the values, or null with an exception pending
         */
        public JSArray toList(JSContext context) {
            JSArray list = context.createJSArray();
            JSValue value;
            while ((value = stepValue(context)) != null) {
                list.push(value);
            }
            return context.hasPendingException() ? null : list;
        }
    }
}
