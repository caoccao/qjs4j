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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.builtins.iterator.IteratorPrototype.IteratorObjectKind;
import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

import java.util.ArrayList;
import java.util.List;

import static com.caoccao.qjs4j.builtins.iterator.IteratorPrototype.*;

/**
 * State and algorithms for the lazy Iterator helpers and Iterator.concat. Each helper is a generator-like object with
 * the states of the specification's abstract closure: suspended at its start until the first {@code next()}, running,
 * suspended at a yield, and completed.
 */
final class IteratorHelpers {
    private IteratorHelpers() {
    }

    /**
     * Iterator.concat(...items): each item must be an object with a callable {@code Symbol.iterator} method, which is
     * read now and called when the concatenation reaches the item.
     */
    static JSValue concat(JSContext context, JSValue[] args) {
        List<ConcatSource> sources = new ArrayList<>(args.length);
        for (JSValue arg : args) {
            if (!(arg instanceof JSObject sourceObject)) {
                return context.throwTypeError("Iterator.concat called on non-object");
            }
            JSValue iteratorMethod = getMethod(context, sourceObject, JSPropertyKey.SYMBOL_ITERATOR);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (iteratorMethod == null) {
                return context.throwTypeError(JSCall.describeValue(sourceObject) + " is not iterable");
            }
            sources.add(new ConcatSource(sourceObject, iteratorMethod));
        }
        return new ConcatCursor(sources).create(context, context);
    }

    static JSValue createHelper(JSContext context, JSValue thisArg, JSValue[] args, HelperOperation operation) {
        JSObject iterator = requireObject(context, thisArg, operation.methodName);
        if (iterator == null) {
            return context.getPendingException();
        }
        JSValue callback = null;
        long count = 0;
        if (operation == HelperOperation.DROP || operation == HelperOperation.TAKE) {
            Long limit = toPositiveLimit(context, args);
            if (limit == null) {
                JSIteratorHelper.closeAfterThrow(context, iterator);
                return context.getPendingException();
            }
            count = limit;
        } else {
            callback = requireCallback(context, iterator, args,
                    operation == HelperOperation.FLAT_MAP ? operation.methodName : null);
            if (callback == null) {
                return context.getPendingException();
            }
        }
        JSIteratorHelper.IteratorRecord iterated = JSIteratorHelper.getIteratorDirect(context, iterator);
        if (iterated == null) {
            return context.getPendingException();
        }
        if (operation == HelperOperation.FLAT_MAP) {
            return new FlatMapCursor(iterated, callback).create(context, context);
        }
        IteratorHelper helper = new IteratorHelper(iterated, operation, callback, count);
        return helper.create(context, iterator.getContext());
    }

    /**
     * ToNumber and ToIntegerOrInfinity of take's or drop's limit, which must not be NaN, negative, or finite and beyond
     * the safe integers.
     *
     * @return the limit, with +Infinity as {@code Number.MAX_SAFE_INTEGER}; null with an exception pending
     */
    private static Long toPositiveLimit(JSContext context, JSValue[] args) {
        JSValue limitValue = JSValue.argumentOrUndefined(args, 0);
        // ToPrimitive leaves a script error pending; an engine defect propagates.
        double number = JSTypeConversions.toDouble(context, limitValue);
        if (context.hasPendingException()) {
            return null;
        }
        if (Double.isNaN(number) || number <= -1
                || number > NumberPrototype.MAX_SAFE_INTEGER && !Double.isInfinite(number)) {
            return context.rejectRangeError(JSCall.describeValue(limitValue) + " must be positive");
        }
        if (Double.isInfinite(number)) {
            return NumberPrototype.MAX_SAFE_INTEGER;
        }
        return (long) number;
    }

    private static final class ConcatCursor extends IteratorCursor {
        JSIteratorHelper.IteratorRecord currentIterator;
        int sourceIndex;
        private final List<ConcatSource> sources;

        ConcatCursor(List<ConcatSource> sources) {
            this.sources = sources;
        }

        @Override
        JSValue advance(JSContext context) {
            while (sourceIndex < sources.size()) {
                if (currentIterator == null) {
                    ConcatSource source = sources.get(sourceIndex);
                    JSValue iteratorValue = callSafe(context, source.iteratorMethod(), source.sourceObject());
                    if (context.hasPendingException()) {
                        done = true;
                        return context.getPendingException();
                    }
                    if (!(iteratorValue instanceof JSObject iteratorObject)) {
                        done = true;
                        return context.throwTypeError(JSCall.describeValue(iteratorValue) + " is not iterable");
                    }
                    currentIterator = JSIteratorHelper.getIteratorDirect(context, iteratorObject);
                    if (currentIterator == null) {
                        done = true;
                        return context.getPendingException();
                    }
                }
                if (currentIterator.advance(context)) {
                    return iteratorResult(context, currentIterator.value(), false);
                }
                if (context.hasPendingException()) {
                    done = true;
                    return context.getPendingException();
                }
                currentIterator = null;
                sourceIndex++;
            }
            done = true;
            return completed(context);
        }

        @Override
        JSValue closeUnderlying(JSContext context) {
            JSIteratorHelper.IteratorRecord iterator = currentIterator;
            currentIterator = null;
            sourceIndex = sources.size();
            return iterator == null || JSIteratorHelper.close(context, iterator.iterator())
                    ? completed(context)
                    : context.getPendingException();
        }
    }

    private record ConcatSource(JSObject sourceObject, JSValue iteratorMethod) {
    }

    /**
     * Iterator.prototype.flatMap: each value of the underlying iterator is mapped to an iterable or iterator whose
     * values are yielded in turn.
     */
    private static final class FlatMapCursor extends IteratorCursor {
        private long index;
        private JSIteratorHelper.IteratorRecord innerIterator;
        private final JSIteratorHelper.IteratorRecord iterated;
        private final JSValue mapper;

        FlatMapCursor(JSIteratorHelper.IteratorRecord iterated, JSValue mapper) {
            this.iterated = iterated;
            this.mapper = mapper;
        }

        @Override
        JSValue advance(JSContext context) {
            while (true) {
                if (innerIterator != null) {
                    if (innerIterator.advance(context)) {
                        return iteratorResult(context, innerIterator.value(), false);
                    }
                    innerIterator = null;
                    if (context.hasPendingException()) {
                        // IfAbruptCloseIterator(innerValue, iterated): the outer iterator is closed, the inner is not.
                        return fail(context);
                    }
                    continue;
                }
                if (!iterated.advance(context)) {
                    done = true;
                    return context.hasPendingException() ? context.getPendingException() : completed(context);
                }
                JSValue mapped = callSafe(context, mapper, JSUndefined.INSTANCE, iterated.value(),
                        JSNumber.of(index++));
                if (context.hasPendingException()) {
                    return fail(context);
                }
                innerIterator = getIteratorFlattenable(context, mapped,
                        "Iterator.prototype.flatMap called on non-object");
                if (innerIterator == null) {
                    return fail(context);
                }
            }
        }

        @Override
        JSValue closeUnderlying(JSContext context) {
            JSIteratorHelper.IteratorRecord inner = innerIterator;
            innerIterator = null;
            // The inner iterator first; an error closing it is a throw completion for the outer one.
            if (inner != null && !JSIteratorHelper.close(context, inner.iterator())) {
                iterated.closeAfterThrow(context);
                return context.getPendingException();
            }
            return JSIteratorHelper.close(context, iterated.iterator())
                    ? completed(context)
                    : context.getPendingException();
        }

        private JSValue fail(JSContext context) {
            done = true;
            iterated.closeAfterThrow(context);
            return context.getPendingException();
        }
    }

    enum HelperOperation {
        DROP("drop"),
        FILTER("filter"),
        FLAT_MAP("flatMap"),
        MAP("map"),
        TAKE("take");

        private final String methodName;

        HelperOperation(String name) {
            methodName = "Iterator.prototype." + name;
        }
    }

    /**
     * The generator states of a helper. {@link #done} is the completed state; {@link #started} tells suspended-start
     * from suspended-yield, which {@code return()} treats differently: from suspended-start the helper completes before
     * the underlying iterator is closed, so a {@code next()} from inside that close sees it done; from suspended-yield
     * the helper is running while it closes, so such a {@code next()} throws.
     */
    private abstract static class IteratorCursor {
        boolean done;
        boolean running;
        boolean started;

        abstract JSValue advance(JSContext context);

        /**
         * Close what the helper is iterating, as {@code return()} does.
         *
         * @return the done result; the error, pending, when a close failed
         */
        abstract JSValue closeUnderlying(JSContext context);

        final JSObject create(JSContext context, JSContext returnContext) {
            return createIteratorObject(context, new JSNativeFunction(context, "next", 0, this::next),
                    new JSNativeFunction(returnContext, "return", 0, this::returnMethod), IteratorObjectKind.HELPER);
        }

        final JSValue next(JSContext context, JSValue thisArg, JSValue[] args) {
            if (running) {
                return context.throwTypeError("Generator is already running");
            }
            if (done) {
                return completed(context);
            }
            started = true;
            running = true;
            try {
                return advance(context);
            } finally {
                running = false;
            }
        }

        final JSValue returnMethod(JSContext context, JSValue thisArg, JSValue[] args) {
            if (running) {
                return context.throwTypeError("Generator is already running");
            }
            if (done) {
                return completed(context);
            }
            done = true;
            if (!started) {
                return closeUnderlying(context);
            }
            running = true;
            try {
                return closeUnderlying(context);
            } finally {
                running = false;
            }
        }
    }

    /** Iterator.prototype.map, filter, take and drop. */
    private static final class IteratorHelper extends IteratorCursor {
        private final JSValue callback;
        private long index;
        private final JSIteratorHelper.IteratorRecord iterated;
        private final HelperOperation operation;
        private long remaining;

        IteratorHelper(JSIteratorHelper.IteratorRecord iterated, HelperOperation operation, JSValue callback,
                long remaining) {
            this.iterated = iterated;
            this.operation = operation;
            this.callback = callback;
            this.remaining = remaining;
        }

        @Override
        JSValue advance(JSContext context) {
            if (operation == HelperOperation.TAKE && remaining-- <= 0) {
                done = true;
                return closeUnderlying(context);
            }
            while (true) {
                if (!iterated.advance(context)) {
                    done = true;
                    return context.hasPendingException() ? context.getPendingException() : completed(context);
                }
                if (operation == HelperOperation.DROP && remaining > 0) {
                    remaining--;
                    continue;
                }
                if (callback == null) {
                    return iteratorResult(context, iterated.value(), false);
                }
                JSValue result = callSafe(context, callback, JSUndefined.INSTANCE, iterated.value(),
                        JSNumber.of(index++));
                if (context.hasPendingException()) {
                    done = true;
                    iterated.closeAfterThrow(context);
                    return context.getPendingException();
                }
                if (operation == HelperOperation.MAP) {
                    return iteratorResult(context, result, false);
                }
                if (JSTypeChecking.isTruthy(result)) {
                    return iteratorResult(context, iterated.value(), false);
                }
            }
        }

        @Override
        JSValue closeUnderlying(JSContext context) {
            return JSIteratorHelper.close(context, iterated.iterator())
                    ? completed(context)
                    : context.getPendingException();
        }
    }
}
