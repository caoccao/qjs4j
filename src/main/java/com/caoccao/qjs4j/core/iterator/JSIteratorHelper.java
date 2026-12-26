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
import com.caoccao.qjs4j.core.value.JSInternalValue;
import com.caoccao.qjs4j.core.value.JSStackValue;

/**
 * The synchronous iteration protocol as the built-ins and spread run it: GetIterator, IteratorStepValue, IterableToList
 * and IteratorClose.
 * <p>
 * Every iterable goes through its {@code Symbol.iterator} method, a string's included, and every step goes through the
 * {@code next} method read once when the iterator was opened. The engine's own iterators are stepped in Java only when
 * that {@code next} is the intrinsic one for their kind; see {@link IteratorRecord}.
 */
public final class JSIteratorHelper {
    /** Distinct from every JavaScript value, including a yielded undefined. */
    public static final JSInternalValue ITERATOR_DONE = new JSInternalValue("iterator done");

    private JSIteratorHelper() {
    }

    /**
     * IteratorClose for a completion that is not a throw, worded as a built-in reports it; see
     * {@link #close(JSContext, JSObject, CloseWording)}.
     *
     * @param context
     *            the execution context, with no exception pending
     * @param iterator
     *            the iterator to close
     * @return true when the iterator closed; false with an exception pending
     */
    public static boolean close(JSContext context, JSObject iterator) {
        return close(context, iterator, CloseWording.BUILT_IN);
    }

    /**
     * IteratorClose(iteratorRecord, completion) (ES2024 7.4.10) for a completion that is not a throw: a normal
     * completion, or the return completion of an iterator helper's {@code return()}. A {@code return} that is
     * {@code undefined} or {@code null} closes nothing; otherwise it must be callable, and its result an object.
     *
     * @param context
     *            the execution context, with no exception pending
     * @param iterator
     *            the iterator to close
     * @param wording
     *            how a result that is not an object is reported
     * @return true when the iterator closed; false with an exception pending: reading {@code return} threw,
     *         {@code return} is not callable, {@code return()} threw, or its result is not an object
     */
    public static boolean close(JSContext context, JSObject iterator, CloseWording wording) {
        JSValue result;
        try {
            JSValue method = iterator.get(JSPropertyKey.RETURN);
            if (context.hasPendingException()) {
                return false;
            }
            if (method instanceof JSUndefined || method instanceof JSNull) {
                return true;
            }
            if (!JSTypeChecking.isCallable(method)) {
                context.throwTypeError(JSCall.describeNonCallable(method) + " is not a function");
                return false;
            }
            result = JSCall.call(context, method, iterator);
        } catch (RuntimeException exception) {
            // A script error that left a bytecode return() as a Java exception; an engine defect is rethrown.
            context.setPendingException(context.takeRejectionReason(exception));
            return false;
        }
        if (context.hasPendingException()) {
            return false;
        }
        if (!(result instanceof JSObject)) {
            context.throwTypeError(wording.notAnObject(result));
            return false;
        }
        return true;
    }

    /**
     * IteratorClose(iteratorRecord, completion) (ES2024 7.4.10) for a throw completion: the pending error is set aside
     * while {@code return()} runs and is pending again afterwards, whatever {@code return()} did. Reading
     * {@code return}, a {@code return} that is not callable, a {@code return()} that throws and a result that is not an
     * object all leave the original error in place, as the specification's step 5 does. An engine defect is not a
     * script error and propagates.
     *
     * @param context
     *            the execution context, with the original error pending; with none, nothing is pending afterwards
     * @param iterator
     *            the iterator to close
     */
    public static void closeAfterThrow(JSContext context, JSObject iterator) {
        JSValue error = context.takePendingException();
        try {
            JSValue method = iterator.get(JSPropertyKey.RETURN);
            if (!context.hasPendingException() && JSTypeChecking.isCallable(method)) {
                JSCall.call(context, method, iterator);
            }
        } catch (RuntimeException exception) {
            context.takeRejectionReason(exception);
        }
        context.clearPendingException();
        if (error != null) {
            context.setPendingException(error);
        }
    }

    /** Read an indexed property for an array iterator, using dense storage only for plain own elements. */
    public static JSValue getArrayLikeValue(JSObject arrayLike, long index) {
        // A plain element in dense storage reads the same as [[Get]] without building a key; a hole, an accessor or
        // an element kept in the shape takes the ordinary path.
        if (arrayLike instanceof JSArray array && index >= 0 && index <= Integer.MAX_VALUE) {
            JSValue element = array.getDenseElement((int) index);
            if (element != null) {
                return element;
            }
        }
        return arrayLike.get(JSPropertyKey.fromIndexString(index));
    }

    /**
     * GetIterator(value, sync) (ES2024 7.4.3): read {@code value[Symbol.iterator]} once (see
     * {@link #getIteratorMethod}), call it, and read the iterator's {@code next} once.
     *
     * @param context
     *            the execution context
     * @param value
     *            the value to iterate
     * @return the iterator record, or null with an exception pending: V8's TypeError when the value has no callable
     *         {@code Symbol.iterator} method (see {@link #throwNotIterable}), or what reading or calling the method
     *         threw, or the TypeError for a result that is not an object
     */
    public static IteratorRecord getIterator(JSContext context, JSValue value) {
        JSValue method = getIteratorMethod(context, value);
        if (method == null) {
            return null;
        }
        // A callable proxy is an iterator method as much as a function is.
        if (!JSTypeChecking.isCallable(method)) {
            throwNotIterable(context, value);
            return null;
        }
        return getIteratorFromMethod(context, value, method);
    }

    /**
     * GetIteratorDirect (ES2024 7.4.4): an iterator record for an object that is already an iterator, with its
     * {@code next} read once.
     *
     * @param context
     *            the execution context
     * @param iterator
     *            the iterator
     * @return the iterator record, or null with an exception pending when reading {@code next} threw
     */
    public static IteratorRecord getIteratorDirect(JSContext context, JSObject iterator) {
        JSValue nextMethod = iterator.get(JSPropertyKey.NEXT);
        return context.hasPendingException() ? null : new IteratorRecord(context, iterator, nextMethod);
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
        JSValue nextMethod = iteratorObject.get(JSPropertyKey.NEXT);
        return context.hasPendingException() ? null : new IteratorRecord(context, iteratorObject, nextMethod);
    }

    /**
     * The value's {@code Symbol.iterator} property, read once and not checked: the first step of GetIterator, for a
     * caller that words its own TypeError for a value that has no callable method. A primitive's is read from its
     * intrinsic prototype with the primitive as the receiver, as GetV does, so a string is iterated by whatever
     * {@code String.prototype[Symbol.iterator]} is, and no wrapper is allocated.
     *
     * @param context
     *            the execution context
     * @param value
     *            the value to iterate
     * @return the property's value, {@code undefined} for {@code null} and {@code undefined}; null with an exception
     *         pending when the read threw
     */
    public static JSValue getIteratorMethod(JSContext context, JSValue value) {
        JSValue method;
        if (value instanceof JSObject object) {
            method = object.get(JSPropertyKey.SYMBOL_ITERATOR);
        } else {
            JSObject prototype = context.getPrimitivePrototype(value);
            if (prototype == null) {
                return JSUndefined.INSTANCE;
            }
            method = prototype.get(JSPropertyKey.SYMBOL_ITERATOR, value);
        }
        return context.hasPendingException() ? null : method;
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
        return record == null ? null : record.toList(context);
    }

    /**
     * Read an iterator result in order. A getter can throw or resume the generator again, so the result object itself
     * determines completion. A completed step never reads value.
     */
    public static JSStackValue stepValue(JSContext context, JSObject result) {
        JSValue done = result.get(JSPropertyKey.DONE);
        if (context.hasPendingException() || JSTypeConversions.toBoolean(done).isBooleanTrue()) {
            return ITERATOR_DONE;
        }
        JSValue value = result.get(JSPropertyKey.VALUE);
        if (context.hasPendingException()) {
            return ITERATOR_DONE;
        }
        return value == null ? JSUndefined.INSTANCE : value;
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
     * The wording of IteratorClose's TypeError for a {@code return()} result that is not an object. V8 words it by what
     * closes the iterator, and a script that matches on a message sees V8's text.
     */
    public enum CloseWording {
        /**
         * A built-in, such as a Set method or an iterator helper: {@code return called on non-object}.
         */
        BUILT_IN,
        /**
         * A statement or expression, such as {@code for-of}, destructuring or {@code yield*}:
         * {@code Iterator result 1 is not an object}.
         */
        STATEMENT;

        String notAnObject(JSValue result) {
            return this == STATEMENT
                    ? "Iterator result " + JSAsyncIterator.describeIteratorResult(result) + " is not an object"
                    : "return called on non-object";
        }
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
        /** How many values to read ahead at a time. */
        public static final int BATCH_SIZE = 256;
        /** The iterator of a built-in collection when a step can deliver the value directly. */
        private final JSIterator intrinsicCollectionIterator;
        /** The generator when a step may resume it directly, otherwise null. */
        private final JSGenerator intrinsicGenerator;
        /** Other intrinsic iterators use their ordinary Java step. */
        private final JSIterator intrinsicIterator;
        private final JSObject iterator;
        private final JSValue nextMethod;
        private JSValue value = JSUndefined.INSTANCE;

        IteratorRecord(JSContext context, JSObject iterator, JSValue nextMethod) {
            this.iterator = iterator;
            this.nextMethod = nextMethod;
            JSIterator intrinsic = iterator instanceof JSIterator engineIterator
                    && context.isIteratorNextIntrinsicFor(nextMethod, engineIterator) ? engineIterator : null;
            // Choose once so a String spread need not check for a collection on every step.
            intrinsicCollectionIterator = intrinsic != null && intrinsic.isCollectionIterator() ? intrinsic : null;
            intrinsicIterator = intrinsicCollectionIterator == null ? intrinsic : null;
            intrinsicGenerator = iterator instanceof JSGenerator generator && generator.getContext() == context
                    && context.isGeneratorNextIntrinsic(nextMethod) ? generator : null;
        }

        /**
         * IteratorStepValue (ES2024 7.4.8): advance the iterator and read the value, which {@link #value()} then gives.
         * A step that fails does not close the iterator, as the specification's {@code ?} does not. A script error from
         * a bytecode {@code next} that left it as a Java exception is pending afterwards, like any other; an engine
         * defect propagates.
         *
         * @param context
         *            the execution context
         * @return true with a value; false when the iterator is done, or when the step failed, which a pending
         *         exception tells apart: {@code next} threw or is not callable, its result is not an object, or reading
         *         {@code done} or {@code value} threw
         */
        public boolean advance(JSContext context) {
            try {
                if (intrinsicIterator != null) {
                    JSIterator.IteratorResult step = intrinsicIterator.step();
                    if (step.done || context.hasPendingException()) {
                        return false;
                    }
                    value = step.value;
                    return true;
                }
                JSStackValue step;
                if (intrinsicCollectionIterator != null) {
                    step = intrinsicCollectionIterator.stepValue();
                } else if (intrinsicGenerator != null) {
                    step = intrinsicGenerator.step();
                } else {
                    JSValue result = JSCall.call(context, nextMethod, iterator);
                    if (context.hasPendingException()) {
                        return false;
                    }
                    if (!(result instanceof JSObject resultObject)) {
                        context.throwTypeError("Iterator result " + JSAsyncIterator.describeIteratorResult(result)
                                + " is not an object");
                        return false;
                    }
                    step = stepValue(context, resultObject);
                }
                if (step == ITERATOR_DONE || context.hasPendingException()) {
                    return false;
                }
                value = (JSValue) step;
                return true;
            } catch (RuntimeException exception) {
                context.setPendingException(context.takeRejectionReason(exception));
                return false;
            }
        }

        /**
         * Append the values that the iterator can give without running script to an array, in batches. Only an iterator
         * over the values of a built-in collection can. Take the remaining values one step at a time.
         *
         * @param list
         *            the array, not the one that the iterator reads
         * @return the number of values appended
         */
        public int appendTo(JSArray list) {
            JSIterator source = getPeekable();
            int appended = 0;
            int count = source == null ? 0 : BATCH_SIZE;
            while (count == BATCH_SIZE) {
                JSIterator.Ahead ahead = source.peek(BATCH_SIZE);
                count = ahead.count();
                if (count == 0 || !list.pushDense(ahead.values(), count)) {
                    break;
                }
                source.skip(count);
                appended += count;
            }
            return appended;
        }

        /**
         * IteratorClose with a completion that is not a throw, worded as a built-in reports it; see
         * {@link JSIteratorHelper#close(JSContext, JSObject, CloseWording)}.
         *
         * @param context
         *            the execution context, with no exception pending
         * @return true when the iterator closed; false with an exception pending
         */
        public boolean close(JSContext context) {
            return JSIteratorHelper.close(context, iterator);
        }

        /**
         * IteratorClose with a throw completion; see {@link JSIteratorHelper#closeAfterThrow(JSContext, JSObject)}.
         *
         * @param context
         *            the execution context, with the original error pending
         */
        public void closeAfterThrow(JSContext context) {
            JSIteratorHelper.closeAfterThrow(context, iterator);
        }

        /**
         * The iterator when a caller can {@link JSIterator#peek read its values ahead}, as long as nothing the caller
         * does with them runs script. Each entry of a map needs an array of its own, which leaves nothing to save.
         *
         * @return the iterator, or null when its values have to be taken one step at a time
         */
        public JSIterator getPeekable() {
            JSIterator source = intrinsicCollectionIterator != null ? intrinsicCollectionIterator : intrinsicIterator;
            return source != null && source.canPeek() && !source.hasPairs() ? source : null;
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
         * IteratorToList (ES2024 7.4.12): every remaining value, in order.
         *
         * @param context
         *            the execution context
         * @return the values, or null with an exception pending
         */
        public JSArray toList(JSContext context) {
            JSArray list = context.createJSArray();
            appendTo(list);
            while (advance(context)) {
                list.push(value);
            }
            return context.hasPendingException() ? null : list;
        }

        /**
         * The value of the last step that {@link #advance(JSContext)} reported.
         *
         * @return the value
         */
        public JSValue value() {
            return value;
        }
    }
}
