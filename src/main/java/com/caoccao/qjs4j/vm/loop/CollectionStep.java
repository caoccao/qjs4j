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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSCollectionCursor;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSIterator;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSTypedArray;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.collection.JSKeyedCollection;
import com.caoccao.qjs4j.core.function.NumberMethod;
import com.caoccao.qjs4j.core.iterator.CollectionIteration;
import com.caoccao.qjs4j.core.iterator.CollectionType;
import com.caoccao.qjs4j.core.iterator.IteratorKind;
import com.caoccao.qjs4j.core.property.IterationGuard;

/**
 * What a {@code for...of} loop inside of a plan does with a collection. There is no iterator. The loop counts for
 * itself, from which follows where it is in an array or a string. For a map or a set, it has a
 * {@link JSCollectionCursor}. V8 inlines the methods of the iterators and then does without the objects.
 * <p>
 * The constants have a class of their own each, so that HotSpot knows what the code of a plan calls.
 */
public enum CollectionStep implements JSNativeCallback.Pure {
    /** The code point at a position in a string. */
    CHARACTER {
        @Override
        JSValue read(JSValue source, int index) {
            String text = ((JSString) source).value();
            return index < text.length() ? JSIterator.characterAt(text, index) : null;
        }
    },
    /** The key of the entry that {@link #ADVANCE} has found. */
    KEY {
        @Override
        JSValue read(JSValue source, int index) {
            return JSCollectionCursor.key(source);
        }
    },
    /** The value of that entry. */
    VALUE {
        @Override
        JSValue read(JSValue source, int index) {
            return JSCollectionCursor.value(source);
        }
    };

    /** Go to the entry with a number. The result is one if there is such an entry, and zero otherwise. */
    public static final NumberMethod ADVANCE = new NumberMethod(
            (cursor, index) -> JSCollectionCursor.advance(cursor, (int) index) ? 1 : 0, 1, 1, null);
    /** An index that an array or a typed array has. */
    static final NumberMethod INDEX = new NumberMethod(
            (source, index) -> index < ValueLoop.lengthOf(source) ? index : JSArray.HOLE, 1, 32, null);
    /** The position behind the code point at a position in a string. Behind the end, there is no use for it. */
    static final NumberMethod NEXT_POSITION = new NumberMethod((source, index) -> {
        String text = ((JSString) source).value();
        int position = (int) index;
        return position + (position < text.length() ? JSIterator.lengthAt(text, position) : 1);
    }, 1, 31, null);
    /** The number of elements of a typed array, whatever its {@code length} says. */
    static final NumberMethod TYPED_LENGTH = new NumberMethod((source, ignored) -> ((JSTypedArray) source).getLength(),
            0, 32, null);

    /** The values that {@link Append} reads ahead at a time. */
    private static final int WINDOW = 256;

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0), JSUndefined.INSTANCE);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
        return read(receiver, (int) first);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        return read(receiver, first instanceof JSNumber index ? (int) index.value() : 0);
    }

    abstract JSValue read(JSValue source, int index);

    /** Whether a value is a collection that a plan can iterate. */
    private static boolean accepts(JSContext context, CollectionType type, Class<? extends JSValue> collection,
            boolean implicit, JSValue value) {
        if (!collection.isInstance(value) || value instanceof JSTypedArray array && array.isOutOfBounds()) {
            return false;
        }
        if (!implicit || !(value instanceof JSObject object)) {
            return true;
        }
        IterationGuard guard = context.getIterationGuard(type);
        return guard != null && guard.covers(object);
    }

    /**
     * Append what the iterator of a collection gives to an array that the plan has created. The result is the array.
     */
    record Append(CollectionType type, IteratorKind kind, Class<? extends JSValue> collection,
            boolean implicit) implements JSNativeCallback.Pure {
        Append(CollectionType type, IteratorKind kind, boolean implicit) {
            this(type, kind, type.getCollectionClass(), implicit);
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, 1, JSValue.argumentOrUndefined(args, 0), JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return accepts(context, type, collection, implicit, first)
                    && append(context, (JSArray) receiver, first, type, kind) ? receiver : null;
        }

        /** Return false if an element takes script to read. The array is of no use then. */
        static boolean append(JSContext context, JSArray array, JSValue source, CollectionType type,
                IteratorKind kind) {
            if (type == CollectionType.ARRAY && kind == IteratorKind.VALUES) {
                JSArray elements = (JSArray) source;
                return array.pushDense(elements) == elements.getLength();
            }
            if (type.isKeyed()) {
                return ((JSKeyedCollection) source).appendTo(context, array, kind);
            }
            if (type == CollectionType.STRING) {
                String text = ((JSString) source).value();
                JSValue[] values = new JSValue[text.length()];
                int count = 0;
                for (int i = 0; i < values.length; count++) {
                    JSString character = JSIterator.characterAt(text, i);
                    values[count] = character;
                    i += character.length();
                }
                return array.pushDense(values, count);
            }
            return appendIterator(context, array, source, type, kind);
        }

        /** Keep the look-ahead loop out of the dispatch method so C2 can inline the bulk copies. */
        private static boolean appendIterator(JSContext context, JSArray array, JSValue source, CollectionType type,
                IteratorKind kind) {
            JSIterator iterator = new CollectionIteration(type, kind).createIterator(context, source, 0);
            long copied = 0;
            for (JSIterator.Ahead next = iterator.peek(WINDOW); next.count() > 0; next = iterator.peek(WINDOW)) {
                JSValue[] values = next.values();
                for (int i = 0; next.seconds() != null && i < next.count(); i++) {
                    values[i] = context.createJSArray(new JSValue[]{values[i], next.seconds()[i]}, true);
                }
                if (!array.pushDense(values, next.count())) {
                    return false;
                }
                iterator.skip(next.count());
                copied += next.count();
            }
            // An empty peek can also mean the next element has a getter. Only the interpreter may take that step.
            return copied == (source instanceof JSArray list ? list.getLength() : ((JSTypedArray) source).getLength());
        }
    }

    /**
     * Create an array of what the iterator of a collection gives. If there is an argument, it has to be the array
     * constructor of the realm.
     */
    record Collect(CollectionType type, IteratorKind kind, Class<? extends JSValue> collection,
            boolean implicit) implements JSNativeCallback.Pure {
        Collect(CollectionType type, IteratorKind kind, boolean implicit) {
            this(type, kind, type.getCollectionClass(), implicit);
        }

        private boolean canCollect(JSContext context, JSValue receiver, int arity, JSValue first) {
            return (arity == 0 || context.isArrayConstructor(first))
                    && accepts(context, type, collection, implicit, receiver);
        }

        boolean copiesElements() {
            return type == CollectionType.ARRAY && kind == IteratorKind.VALUES;
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0), JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!canCollect(context, receiver, arity, first)) {
                return null;
            }
            JSArray array = context.createJSArray();
            return Append.append(context, array, receiver, type, kind) ? array : null;
        }
    }

    /**
     * What the readers of an unobserved array need from its iterator. The same constructor and iteration guards apply
     * even when the only result is a count. An indexed read can use the source itself while nothing changes it.
     */
    record Projection(Collect collect, boolean elements) implements JSNativeCallback.Pure {
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0), JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!collect.canCollect(context, receiver, arity, first)) {
                return null;
            }
            // Iterating a hole can run an inherited getter, even for an index the loop never reads.
            if (receiver instanceof JSArray array && array.hasFastElements()) {
                if (!elements) {
                    return JSNumber.of(array.getLength());
                }
                // Out-of-range reads must also see the same prototypes as those of a fresh array.
                if (array.getPrototype() != null && array.getPrototype() == context.getCachedArrayPrototype()) {
                    return array;
                }
            } else if (receiver instanceof JSKeyedCollection keyed) {
                return JSNumber.of(keyed.size());
            } else if (receiver instanceof JSString string) {
                String text = string.value();
                return JSNumber.of(text.codePointCount(0, text.length()));
            } else if (receiver instanceof JSTypedArray view && !view.getBuffer().isShared()) {
                long length = view.getLength();
                return length <= 0xFFFF_FFFFL ? JSNumber.of(length) : null;
            }
            // A frozen array, for example, can still be copied in bulk.
            JSArray copy = (JSArray) collect.evaluate(context, receiver, arity, first, second);
            return elements || copy == null ? copy : JSNumber.of(copy.getLength());
        }
    }

    /**
     * Start to go through a collection. The result is what the other steps take, or null if the interpreter has to
     * iterate the value.
     *
     * @param collection
     *            the class of the collection, which HotSpot knows here
     * @param implicit
     *            whether the loop looks for the iterator itself. Otherwise a method of the collection has created it.
     */
    record Start(CollectionType type, Class<? extends JSValue> collection, boolean keyed,
            boolean implicit) implements JSNativeCallback.Pure {
        Start(CollectionType type, boolean implicit) {
            this(type, type.getCollectionClass(), type.isKeyed(), implicit);
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!accepts(context, type, collection, implicit, receiver)) {
                return null;
            }
            return keyed ? new JSCollectionCursor(context, (JSKeyedCollection) receiver) : receiver;
        }
    }
}
