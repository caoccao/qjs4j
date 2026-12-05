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
import com.caoccao.qjs4j.core.collection.JSMap;
import com.caoccao.qjs4j.core.collection.JSSet;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.property.PropertyDescriptor;
import com.caoccao.qjs4j.core.property.PropertyKey;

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
            this.set(PropertyKey.NEXT, nextMethod);
        }

        // Only set own toStringTag if no shared prototype provides it
        if (toStringTag != null && iterProto == null) {
            defineProperty(PropertyKey.SYMBOL_TO_STRING_TAG, PropertyDescriptor
                    .dataDescriptor(new JSString(toStringTag), PropertyDescriptor.DataState.Configurable));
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
     * Get the next value in the iteration. Returns an object with 'value' and 'done' properties.
     */
    public JSObject next() {
        return step().toObject();
    }

    /**
     * Advance the iteration without building the {@code {value, done}} result object: what {@link #next()} does before
     * wrapping the answer. A {@code for...of} over an engine iterator whose {@code next} is the intrinsic one steps
     * through here.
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

    @Override
    public String toString() {
        return "[object Iterator]";
    }

    /**
     * Create an array iterator.
     */
    public static JSIterator arrayIterator(JSContext context, JSArray array) {
        return new JSIterator(context, arrayValues(context, array), "Array Iterator", false);
    }

    static IteratorFunction arrayValues(JSContext context, JSArray array) {
        return new IteratorFunction() {
            private int index;

            @Override
            public IteratorResult next() {
                return index < array.getLength()
                        ? IteratorResult.of(context, array.get(index++))
                        : IteratorResult.done(context);
            }
        };
    }

    /**
     * Create a Map entries iterator.
     */
    public static JSIterator mapEntriesIterator(JSContext context, JSMap map) {
        return mapIterator(context, map, IteratorKind.ENTRIES);
    }

    private static JSIterator mapIterator(JSContext context, JSMap map, IteratorKind kind) {
        JSMap.IterationCursor cursor = map.createIterationCursor();
        return new JSIterator(context, () -> {
            JSMap.IterationEntry entry = map.nextIterationEntry(cursor);
            if (entry == null) {
                return IteratorResult.done(context);
            }
            JSValue value = switch (kind) {
                case KEYS -> entry.key();
                case VALUES -> entry.value();
                case ENTRIES -> context.createJSArray(entry.key(), entry.value());
            };
            return IteratorResult.of(context, value);
        }, "Map Iterator", false);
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
        JSSet.IterationCursor cursor = set.createIterationCursor();
        return new JSIterator(context, () -> {
            JSValue value = set.nextIterationValue(cursor);
            if (value == null) {
                return IteratorResult.done(context);
            }
            return IteratorResult.of(context, entries ? context.createJSArray(value, value) : value);
        }, "Set Iterator", false);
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
        private static final PropertyKey[] RESULT_KEYS = {PropertyKey.VALUE, PropertyKey.DONE};
        private final JSContext context;
        public final boolean done;
        public final JSValue value;

        public IteratorResult(JSContext context, JSValue value, boolean done) {
            this.context = context;
            this.value = value;
            this.done = done;
        }

        public JSObject toObject() {
            JSValue doneValue = JSBoolean.valueOf(done);
            JSObject obj = context.createJSObject();
            obj.initProperties(RESULT_KEYS.clone(), new PropertyDescriptor[]{PropertyDescriptor.defaultData(value),
                    PropertyDescriptor.defaultData(doneValue)}, new JSValue[]{value, doneValue});
            return obj;
        }

        public static IteratorResult done(JSContext context) {
            return new IteratorResult(context, JSUndefined.INSTANCE, true);
        }

        public static IteratorResult of(JSContext context, JSValue value) {
            return new IteratorResult(context, value, false);
        }
    }
}
