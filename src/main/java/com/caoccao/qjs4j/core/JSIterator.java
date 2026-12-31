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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.collection.JSKeyedCollection;
import com.caoccao.qjs4j.core.collection.OrderedHashTable;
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
    /** The kind of every iterator over an array or a typed array. */
    public static final String ARRAY_ITERATOR = "Array Iterator";
    public static final String NAME = "Iterator";
    /** The kind of the iterators that {@code matchAll} returns. */
    public static final String REG_EXP_STRING_ITERATOR = "RegExp String Iterator";
    /** The tag of the iterators over {@code Intl.Segmenter.prototype.segment()}. */
    public static final String SEGMENT_ITERATOR = "Segmenter String Iterator";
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
        JSObject iteratorPrototype = (toStringTag != null) ? context.getIteratorPrototype(toStringTag) : null;
        if (iteratorPrototype != null) {
            this.setPrototype(iteratorPrototype);
        } else {
            context.transferPrototype(this, NAME);
        }

        if (defineOwnNext && iteratorPrototype == null) {
            // Set up 'next' as an own property for iterator kinds that do not
            // rely on prototype-dispatched next semantics.
            // When a shared prototype exists, the prototype's next() handles dispatch.
            JSNativeFunction nextMethod = new JSNativeFunction(context, "next", 0, (childContext, thisArg, args) -> {
                if (thisArg instanceof JSIterator iterator) {
                    return iterator.next();
                }
                return this.next();
            });
            nextMethod.initializePrototypeChain(context);
            this.set(JSPropertyKey.NEXT, nextMethod);
        }

        // Only set own toStringTag if no shared prototype provides it
        if (toStringTag != null && iteratorPrototype == null) {
            defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG, JSPropertyDescriptor
                    .dataDescriptor(new JSString(toStringTag), JSPropertyDescriptor.DataState.Configurable));
        }
    }

    /** Whether {@link #peek} can read the values of this iterator. Any other can only be stepped. */
    public boolean canPeek() {
        return iteratorFunction instanceof Lookahead ahead && ahead.canPeek();
    }

    /** The collection whose values {@link #peek} reads, or null for a string. */
    public JSObject getSource() {
        return ((Lookahead) iteratorFunction).source();
    }

    /**
     * The kind this iterator was created with: its {@code Symbol.toStringTag}, or null for a generic iterator.
     *
     * @return the tag, such as "Set Iterator"
     */
    public String getToStringTag() {
        return toStringTag;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /**
     * Whether each value is a new array of two, as from {@code entries()}. {@link #peek} gives its elements instead.
     */
    public boolean hasPairs() {
        return iteratorFunction instanceof Lookahead ahead && ahead.hasPairs();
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
     * Read the next values without taking them, as far as that runs no script. The caller {@link #skip skips} the ones
     * it has used. Until then nothing may change what is iterated.
     *
     * @param limit
     *            the most values to read
     * @return the values
     */
    public Ahead peek(int limit) {
        return ((Lookahead) iteratorFunction).peek(limit);
    }

    /**
     * Read the next values without taking them like {@link #peek}, for a caller that only uses numbers.
     *
     * @return the numbers. For any other value, {@link JSArray#isDenseNumber} is false. Fewer than asked for means the
     *         same as there.
     */
    public double[] peekNumbers(int limit) {
        return ((Lookahead) iteratorFunction).peekNumbers(limit);
    }

    /** Take a number of values that {@link #peek} has read. */
    public void skip(int count) {
        ((Lookahead) iteratorFunction).skip(count);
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
        return new JSIterator(context, new ArrayValues(context, array), ARRAY_ITERATOR, false);
    }

    /**
     * Create an array iterator that has already passed some elements.
     *
     * @param index
     *            the index of the element that the next step reads
     */
    public static JSIterator arrayIterator(JSContext context, JSArray array, int index) {
        ArrayValues values = new ArrayValues(context, array);
        values.index = index;
        return new JSIterator(context, values, ARRAY_ITERATOR, false);
    }

    static IteratorFunction arrayValues(JSContext context, JSArray array) {
        return new ArrayValues(context, array);
    }

    /** The code point of a string at a position, as a string. */
    public static JSString characterAt(String text, int position) {
        char unit = text.charAt(position);
        return Character.isHighSurrogate(unit) && lengthAt(text, position) == 2
                ? new JSString(text.substring(position, position + 2))
                : JSString.of(unit);
    }

    /**
     * Create an iterator over a map or a set that has already passed some entries.
     *
     * @param next
     *            the entry that the next step gives
     */
    static JSIterator entryIterator(JSContext context, JSKeyedCollection collection, IteratorKind kind,
            OrderedHashTable.Node<JSValue> next) {
        OrderedHashTable.Cursor<JSValue> cursor = new OrderedHashTable.Cursor<>(next);
        return collection instanceof JSMap map
                ? new JSIterator(context, new MapValues(context, map, kind, new JSMap.IterationCursor(cursor)),
                        "Map Iterator", false)
                : new JSIterator(context, new SetValues(context, (JSSet) collection, kind == IteratorKind.ENTRIES,
                        new JSSet.IterationCursor(cursor)), "Set Iterator", false);
    }

    /**
     * Create an iterator over the indices, the elements or both of an array, a typed array or an array-like object.
     */
    public static JSIterator indexedIterator(JSContext context, JSObject source, IteratorKind kind) {
        return kind == IteratorKind.VALUES && source instanceof JSArray array
                ? arrayIterator(context, array)
                : new JSIterator(context, new IndexedValues(context, source, kind), ARRAY_ITERATOR, false);
    }

    /** Create such an iterator that has already passed some elements. */
    public static JSIterator indexedIterator(JSContext context, JSObject source, IteratorKind kind, int index) {
        if (kind == IteratorKind.VALUES && source instanceof JSArray array) {
            return arrayIterator(context, array, index);
        }
        IndexedValues values = new IndexedValues(context, source, kind);
        values.index = index;
        return new JSIterator(context, values, ARRAY_ITERATOR, false);
    }

    /** The number of code units of the code point at a position. */
    public static int lengthAt(String text, int position) {
        return Character.charCount(text.codePointAt(position));
    }

    /**
     * Create a Map entries iterator.
     */
    public static JSIterator mapEntriesIterator(JSContext context, JSMap map) {
        return mapIterator(context, map, IteratorKind.ENTRIES);
    }

    private static JSIterator mapIterator(JSContext context, JSMap map, IteratorKind kind) {
        return new JSIterator(context, new MapValues(context, map, kind, map.createIterationCursor()), "Map Iterator",
                false);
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

    /** An array of two, which an iterator over entries gives for each of them. */
    private static JSArray pair(JSContext context, JSValue first, JSValue second) {
        return context.createJSArray(new JSValue[]{first, second}, true);
    }

    /**
     * Create a Set entries iterator. Returns [value, value] pairs (Set uses value twice for consistency with Map).
     */
    public static JSIterator setEntriesIterator(JSContext context, JSSet set) {
        return setIterator(context, set, true);
    }

    private static JSIterator setIterator(JSContext context, JSSet set, boolean entries) {
        return new JSIterator(context, new SetValues(context, set, entries, set.createIterationCursor()),
                "Set Iterator", false);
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
        return stringIterator(context, string, 0);
    }

    /**
     * Create a string iterator that goes on from a position.
     */
    public static JSIterator stringIterator(JSContext context, JSString string, int index) {
        StringValues values = new StringValues(context, string.value());
        values.index = index;
        return new JSIterator(context, values, "String Iterator", false);
    }

    /**
     * Values that an iterator will give, read before it does.
     *
     * @param values
     *            the values, or the first element of each pair
     * @param seconds
     *            the second element of each pair, or null when the values are not {@link JSIterator#hasPairs() pairs}
     * @param count
     *            the number of values. Fewer than asked for means that the step after them is the last one or has to
     *            run script.
     */
    public record Ahead(JSValue[] values, JSValue[] seconds, int count) {
        private static final Ahead NONE = new Ahead(new JSValue[0], new JSValue[0], 0);

        /** The values as numbers. For any other value, {@link JSArray#isDenseNumber} is false. */
        public double[] toNumbers() {
            double[] numbers = new double[count];
            for (int i = 0; i < count; i++) {
                numbers[i] = JSArray.toDenseNumber(values[i]);
            }
            return numbers;
        }
    }

    /** The same cursor backs direct iteration and calls to next(), including calls from an element getter. */
    private static final class ArrayValues extends CollectionValues implements Lookahead {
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

        @Override
        public Ahead peek(int limit) {
            if (array == null) {
                return Ahead.NONE;
            }
            JSValue[] values = new JSValue[(int) Math.min(limit, Math.max(array.getLength() - index, 0))];
            return new Ahead(values, null, array.copyDense(index, values));
        }

        @Override
        public double[] peekNumbers(int limit) {
            double[] numbers = array == null
                    ? null
                    : array.copyUnboxed(index, (int) Math.min(limit, Math.max(array.getLength() - index, 0)));
            return numbers != null ? numbers : peek(limit).toNumbers();
        }

        @Override
        public void skip(int count) {
            index += count;
        }

        @Override
        public JSObject source() {
            return array;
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

    /** The indices or elements of anything with a length, one step at a time. */
    private static final class IndexedValues extends CollectionValues implements Lookahead {
        private long index;
        private final IteratorKind kind;
        /** Cleared on exhaustion, so a retained iterator releases the object and stays done if it grows. */
        private JSObject source;

        private IndexedValues(JSContext context, JSObject source, IteratorKind kind) {
            super(context);
            this.source = source;
            this.kind = kind;
        }

        @Override
        public boolean canPeek() {
            return source == null || source instanceof JSArray || source instanceof JSTypedArray;
        }

        /** An element that reading takes no script for, or null. */
        private JSValue elementAt(long position) {
            return source instanceof JSArray array
                    ? position <= Integer.MAX_VALUE ? array.getDenseElement((int) position) : null
                    : ((JSTypedArray) source).getElementOrUndefined(position);
        }

        private JSValue get(long position) {
            return source instanceof JSTypedArray typed
                    ? typed.getElementOrUndefined(position)
                    : JSIteratorHelper.getArrayLikeValue(source, position);
        }

        private long getLength() {
            if (source instanceof JSArray array) {
                // An array's length is an own data property that no script can turn into an accessor.
                return array.getLength();
            }
            return source instanceof JSTypedArray typed
                    ? typed.getLength()
                    : JSTypeConversions.toLength(context, source.get(JSPropertyKey.LENGTH));
        }

        @Override
        public boolean hasPairs() {
            return kind == IteratorKind.ENTRIES;
        }

        @Override
        JSStackValue nextValue() {
            if (source == null) {
                return JSIteratorHelper.ITERATOR_DONE;
            }
            if (source instanceof JSTypedArray typed && typed.isOutOfBounds()) {
                source = null;
                context.throwTypeError(
                        "Cannot perform Array Iterator.prototype.next on a typed array backed by a detached or out-of-bounds buffer");
                return JSIteratorHelper.ITERATOR_DONE;
            }
            if (index >= getLength()) {
                source = null;
                return JSIteratorHelper.ITERATOR_DONE;
            }
            // Advance before [[Get]], which may throw or re-enter this iterator.
            long current = index++;
            return switch (kind) {
                case KEYS -> JSNumber.of(current);
                case VALUES -> get(current);
                case ENTRIES -> pair(context, JSNumber.of(current), get(current));
            };
        }

        @Override
        public Ahead peek(int limit) {
            if (source == null || source instanceof JSTypedArray typed && typed.isOutOfBounds()) {
                return Ahead.NONE;
            }
            int size = (int) Math.min(limit, Math.max(getLength() - index, 0));
            JSValue[] values = new JSValue[size];
            JSValue[] elements = kind == IteratorKind.ENTRIES ? new JSValue[size] : values;
            int count = 0;
            for (; count < size; count++) {
                if (kind != IteratorKind.KEYS) {
                    JSValue element = elementAt(index + count);
                    if (element == null) {
                        break;
                    }
                    elements[count] = element;
                }
                if (kind != IteratorKind.VALUES) {
                    values[count] = JSNumber.of(index + count);
                }
            }
            return new Ahead(values, kind == IteratorKind.ENTRIES ? elements : null, count);
        }

        @Override
        public void skip(int count) {
            index += count;
        }

        @Override
        public JSObject source() {
            return source;
        }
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

    /** An iteration whose next values can be read before they are taken. See {@link JSIterator#peek}. */
    private interface Lookahead {
        default boolean canPeek() {
            return true;
        }

        default boolean hasPairs() {
            return false;
        }

        Ahead peek(int limit);

        default double[] peekNumbers(int limit) {
            return peek(limit).toNumbers();
        }

        void skip(int count);

        /** The object whose changes would make the values that have been read ahead wrong, or null. */
        JSObject source();
    }

    private static final class MapValues extends CollectionValues implements Lookahead {
        private final JSMap.IterationCursor cursor;
        private final IteratorKind kind;
        /** Cleared on exhaustion, so a retained iterator releases its map. */
        private JSMap map;

        private MapValues(JSContext context, JSMap map, IteratorKind kind, JSMap.IterationCursor cursor) {
            super(context);
            this.map = map;
            this.kind = kind;
            this.cursor = cursor;
        }

        @Override
        public boolean hasPairs() {
            return kind == IteratorKind.ENTRIES;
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
                case ENTRIES -> pair(context, entry.key(), entry.value());
            };
        }

        @Override
        public Ahead peek(int limit) {
            if (map == null) {
                return Ahead.NONE;
            }
            int size = Math.min(limit, map.size());
            JSValue[] keys = kind == IteratorKind.VALUES ? null : new JSValue[size];
            JSValue[] values = kind == IteratorKind.KEYS ? null : new JSValue[size];
            int count = cursor.peek(keys, values);
            return keys == null ? new Ahead(values, null, count) : new Ahead(keys, values, count);
        }

        @Override
        public void skip(int count) {
            cursor.skip(count);
        }

        @Override
        public JSObject source() {
            return map;
        }
    }

    private static final class SetValues extends CollectionValues implements Lookahead {
        private final JSSet.IterationCursor cursor;
        private final boolean entries;
        /** Cleared on exhaustion, so a retained iterator releases its set. */
        private JSSet set;

        private SetValues(JSContext context, JSSet set, boolean entries, JSSet.IterationCursor cursor) {
            super(context);
            this.set = set;
            this.entries = entries;
            this.cursor = cursor;
        }

        @Override
        public boolean hasPairs() {
            return entries;
        }

        @Override
        JSStackValue nextValue() {
            JSValue value = set == null ? null : set.nextIterationValue(cursor);
            if (value == null) {
                set = null;
                return JSIteratorHelper.ITERATOR_DONE;
            }
            return entries ? pair(context, value, value) : value;
        }

        @Override
        public Ahead peek(int limit) {
            if (set == null) {
                return Ahead.NONE;
            }
            JSValue[] values = new JSValue[Math.min(limit, set.size())];
            return new Ahead(values, entries ? values : null, cursor.peek(values));
        }

        @Override
        public void skip(int count) {
            cursor.skip(count);
        }

        @Override
        public JSObject source() {
            return set;
        }
    }

    /** The code points of a string. */
    private static final class StringValues implements IteratorFunction, Lookahead {
        private final JSContext context;
        private int index;
        private final String text;

        private StringValues(JSContext context, String text) {
            this.context = context;
            this.text = text;
        }

        @Override
        public IteratorResult next() {
            if (index >= text.length()) {
                return IteratorResult.done(context);
            }
            JSString character = characterAt(text, index);
            index += character.length();
            return IteratorResult.of(context, character);
        }

        @Override
        public Ahead peek(int limit) {
            JSValue[] values = new JSValue[Math.min(limit, text.length() - index)];
            int position = index;
            int count = 0;
            while (position < text.length() && count < values.length) {
                JSString character = characterAt(text, position);
                values[count++] = character;
                position += character.length();
            }
            return new Ahead(values, null, count);
        }

        @Override
        public void skip(int count) {
            for (int i = 0; i < count; i++) {
                index += lengthAt(text, index);
            }
        }

        @Override
        public JSObject source() {
            return null;
        }
    }
}
