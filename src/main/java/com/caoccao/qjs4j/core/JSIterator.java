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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.iterator.IteratorKind;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.value.JSStackValue;

/**
 * Represents a JavaScript Iterator object. Based on ES2020 Iterator protocol.
 * <p>
 * An iterator is an object that implements the iterator protocol by having a next() method that returns an object with
 * two properties: value and done.
 */
public final class JSIterator extends JSObject {
    public static final String NAME = "Iterator";
    private final JSContext context;
    private boolean exhausted;
    private final IteratorFunction iteratorFunction;
    /**
     * The iterator's kind, the {@code Symbol.toStringTag} it was created with ("Array Iterator", "Map Iterator", …), or
     * null for a generic one. Its prototype's {@code next} steps only an iterator of the same kind, whatever the
     * JavaScript properties of either say.
     */
    private final String toStringTag;

    /**
     * Create an iterator with the given iteration logic.
     */
    public JSIterator(JSContext context, IteratorFunction iteratorFunction) {
        this(context, iteratorFunction, null, true);
    }

    /**
     * Create an iterator with the given iteration logic and optional toStringTag.
     */
    public JSIterator(JSContext context, IteratorFunction iteratorFunction, String toStringTag) {
        this(context, iteratorFunction, toStringTag, true);
    }

    /**
     * Create an iterator with optional own next() installation.
     */
    public JSIterator(JSContext context, IteratorFunction iteratorFunction, String toStringTag, boolean defineOwnNext) {
        super(context);
        this.context = context;
        this.iteratorFunction = iteratorFunction;
        this.toStringTag = toStringTag;
        this.exhausted = false;

        // Use shared iterator-type-specific prototype if available
        JSObject iterProto = (toStringTag != null) ? context.getIteratorPrototype(toStringTag) : null;
        if (iterProto != null) {
            this.setPrototype(iterProto);
        } else {
            context.transferPrototype(this, NAME);
        }

        if (defineOwnNext && iterProto == null) {
            // Set up 'next' as an own property for iterator kinds that do not
            // rely on prototype-dispatched next semantics.
            // When a shared prototype exists, the prototype's next() handles dispatch.
            JSNativeFunction nextMethod = new JSNativeFunction(context, "next", 0, (childContext, thisArg, args) -> {
                if (thisArg instanceof JSIterator iter) {
                    return iter.next();
                }
                return this.next();
            });
            this.set(JSPropertyKey.NEXT, nextMethod);
        }

        // Only set own toStringTag if no shared prototype provides it
        if (toStringTag != null && iterProto == null) {
            defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG, JSPropertyDescriptor
                    .dataDescriptor(new JSString(toStringTag), JSPropertyDescriptor.DataState.Configurable));
        }
    }

    /**
     * The kind this iterator was created with: its {@code Symbol.toStringTag}, or null for a generic iterator.
     *
     * @return the tag, such as "Set Iterator"
     */
    public String getToStringTag() {
        return toStringTag;
    }

    /**
     * Whether {@link #stepValue()} takes the values of a built-in collection directly. Direct steps also require the
     * captured {@code next} to be intrinsic.
     */
    public boolean isCollectionIterator() {
        return iteratorFunction instanceof CollectionValues;
    }

    /**
     * Get the next value in the iteration. Returns an object with 'value' and 'done' properties.
     */
    public JSObject next() {
        return step().toObject();
    }

    /**
     * Advance the iteration without building the {@code {value, done}} result object: what {@link #next()} does before
     * wrapping the answer.
     *
     * @return the step's value and done flag
     */
    public IteratorResult step() {
        if (exhausted) {
            return IteratorResult.done(context);
        }
        IteratorResult result = iteratorFunction.next();
        if (result.done) {
            exhausted = true;
        }
        return result;
    }

    /**
     * Advance an iterator whose captured next method is intrinsic. The values of a built-in collection go straight to
     * the consumer without allocating an {@link IteratorResult} per element.
     *
     * @return the value, or {@link JSIteratorHelper#ITERATOR_DONE} on completion
     */
    public JSStackValue stepValue() {
        // Arrays have their own test, which lets the JIT compiler inline their step where other iterators run as well.
        if (iteratorFunction instanceof ArrayValues values) {
            return values.nextValue();
        }
        if (iteratorFunction instanceof CollectionValues values) {
            return values.nextValue();
        }
        IteratorResult result = step();
        return result.done ? JSIteratorHelper.ITERATOR_DONE : result.value;
    }

    @Override
    public String toString() {
        return "[object Iterator]";
    }

    /**
     * Step an intrinsic array values iterator only if the next element is a dense number. A miss, including the end of
     * the array, leaves the cursor for the ordinary step to process properties, re-entry and exhaustion.
     *
     * @return the number consumed, ITERATOR_DONE at the end, or null on a guard miss
     */
    public JSStackValue tryStepDenseNumber() {
        if (!(iteratorFunction instanceof ArrayValues values)) {
            return null;
        }
        if (values.array == null || values.index >= values.array.getLength()) {
            return JSIteratorHelper.ITERATOR_DONE;
        }
        if (values.index <= Integer.MAX_VALUE
                && values.array.getDenseElement((int) values.index) instanceof JSNumber number) {
            values.index++;
            return number;
        }
        return null;
    }

    /**
     * Create an array iterator.
     */
    public static JSIterator arrayIterator(JSContext context, JSArray array) {
        return new JSIterator(context, arrayValues(context, array), "Array Iterator", false);
    }

    static IteratorFunction arrayValues(JSContext context, JSArray array) {
        return new ArrayValues(context, array);
    }

    /**
     * Create a Map entries iterator.
     */
    public static JSIterator mapEntriesIterator(JSContext context, JSMap map) {
        return mapIterator(context, map, IteratorKind.ENTRIES);
    }

    private static JSIterator mapIterator(JSContext context, JSMap map, IteratorKind kind) {
        return new JSIterator(context, new MapValues(context, map, kind), "Map Iterator", false);
    }

    /**
     * Create a Map keys iterator.
     */
    public static JSIterator mapKeysIterator(JSContext context, JSMap map) {
        return mapIterator(context, map, IteratorKind.KEYS);
    }

    /**
     * Create a Map values iterator.
     */
    public static JSIterator mapValuesIterator(JSContext context, JSMap map) {
        return mapIterator(context, map, IteratorKind.VALUES);
    }

    /**
     * Create a Set entries iterator. Returns [value, value] pairs (Set uses value twice for consistency with Map).
     */
    public static JSIterator setEntriesIterator(JSContext context, JSSet set) {
        return setIterator(context, set, true);
    }

    private static JSIterator setIterator(JSContext context, JSSet set, boolean entries) {
        return new JSIterator(context, new SetValues(context, set, entries), "Set Iterator", false);
    }

    /**
     * Create a Set values iterator.
     */
    public static JSIterator setValuesIterator(JSContext context, JSSet set) {
        return setIterator(context, set, false);
    }

    /**
     * Create a string iterator.
     */
    public static JSIterator stringIterator(JSContext context, JSString string) {
        final String str = string.value();
        final int[] index = {0};
        return new JSIterator(context, () -> {
            if (index[0] < str.length()) {
                // Handle surrogate pairs for proper Unicode iteration
                int codePoint = str.codePointAt(index[0]);
                String character = new String(Character.toChars(codePoint));
                index[0] += Character.charCount(codePoint);
                return IteratorResult.of(context, new JSString(character));
            }
            return IteratorResult.done(context);
        }, "String Iterator", false);
    }

    /** The same cursor backs direct iteration and calls to next(), including calls from an element getter. */
    private static final class ArrayValues extends CollectionValues {
        /** Cleared on exhaustion, so a retained iterator releases its array and stays done if the array grows. */
        private JSArray array;
        private long index;

        private ArrayValues(JSContext context, JSArray array) {
            super(context);
            this.array = array;
        }

        @Override
        JSStackValue nextValue() {
            if (array == null || index >= array.getLength()) {
                array = null;
                return JSIteratorHelper.ITERATOR_DONE;
            }
            // Advance before [[Get]], which may throw or re-enter this iterator.
            return JSIteratorHelper.getArrayLikeValue(array, index++);
        }
    }

    /**
     * The iteration of a built-in collection, one value at a time. Once it has answered
     * {@link JSIteratorHelper#ITERATOR_DONE} it always does, whatever happens to the collection afterwards.
     */
    private abstract static class CollectionValues implements IteratorFunction {
        final JSContext context;

        private CollectionValues(JSContext context) {
            this.context = context;
        }

        @Override
        public final IteratorResult next() {
            JSStackValue value = nextValue();
            return value == JSIteratorHelper.ITERATOR_DONE
                    ? IteratorResult.done(context)
                    : IteratorResult.of(context, (JSValue) value);
        }

        /** The next value, or {@link JSIteratorHelper#ITERATOR_DONE}. */
        abstract JSStackValue nextValue();
    }

    /**
     * Functional interface for iterator logic.
     */
    @FunctionalInterface
    public interface IteratorFunction {
        /**
         * Get the next iteration result.
         *
         * @return IteratorResult with value and done status
         */
        IteratorResult next();
    }

    /**
     * Represents an iterator result: { value: any, done: boolean }
     */
    public static class IteratorResult {
        private final JSContext context;
        public final boolean done;
        public final JSValue value;

        public IteratorResult(JSContext context, JSValue value, boolean done) {
            this.context = context;
            this.value = value;
            this.done = done;
        }

        public JSObject toObject() {
            return context.createIteratorResult(value, done);
        }

        public static IteratorResult done(JSContext context) {
            return new IteratorResult(context, JSUndefined.INSTANCE, true);
        }

        public static IteratorResult of(JSContext context, JSValue value) {
            return new IteratorResult(context, value, false);
        }
    }

    private static final class MapValues extends CollectionValues {
        private final JSMap.IterationCursor cursor;
        private final IteratorKind kind;
        /** Cleared on exhaustion, so a retained iterator releases its map. */
        private JSMap map;

        private MapValues(JSContext context, JSMap map, IteratorKind kind) {
            super(context);
            this.map = map;
            this.kind = kind;
            cursor = map.createIterationCursor();
        }

        @Override
        JSStackValue nextValue() {
            JSMap.IterationEntry entry = map == null ? null : map.nextIterationEntry(cursor);
            if (entry == null) {
                map = null;
                return JSIteratorHelper.ITERATOR_DONE;
            }
            return switch (kind) {
                case KEYS -> entry.key();
                case VALUES -> entry.value();
                case ENTRIES -> context.createJSArray(new JSValue[]{entry.key(), entry.value()}, true);
            };
        }
    }

    private static final class SetValues extends CollectionValues {
        private final JSSet.IterationCursor cursor;
        private final boolean entries;
        /** Cleared on exhaustion, so a retained iterator releases its set. */
        private JSSet set;

        private SetValues(JSContext context, JSSet set, boolean entries) {
            super(context);
            this.set = set;
            this.entries = entries;
            cursor = set.createIterationCursor();
        }

        @Override
        JSStackValue nextValue() {
            JSValue value = set == null ? null : set.nextIterationValue(cursor);
            if (value == null) {
                set = null;
                return JSIteratorHelper.ITERATOR_DONE;
            }
            return entries ? context.createJSArray(new JSValue[]{value, value}, true) : value;
        }
    }
}
