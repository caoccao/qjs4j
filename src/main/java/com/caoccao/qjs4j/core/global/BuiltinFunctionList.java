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

package com.caoccao.qjs4j.core.global;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.iterator.CollectionIteration;
import com.caoccao.qjs4j.core.iterator.CollectionType;
import com.caoccao.qjs4j.core.iterator.IteratorKind;
import com.caoccao.qjs4j.vm.loop.BuiltinCode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Ordered native property definitions. Metadata is shared, while functions and descriptors belong to the target realm.
 */
final class BuiltinFunctionList {
    private final Entry[] entries;

    BuiltinFunctionList(Consumer<Builder> define) {
        Builder builder = new Builder();
        define.accept(builder);
        entries = builder.entries.toArray(new Entry[builder.entries.size()]);
    }

    void install(JSObject target) {
        JSContext context = target.getContext();
        for (Entry entry : entries) {
            if (entry.original != null) {
                target.defineProperty(entry.key, target.get(entry.original),
                        JSPropertyDescriptor.DataState.ConfigurableWritable);
                continue;
            }
            JSNativeFunction function = new JSNativeFunction(context, entry.name, entry.length,
                    entry.callback.forRealm(context));
            if (entry.transparent) {
                function.markCallerTransparent();
            }
            if (entry.getter) {
                target.defineProperty(entry.key, function, JSPropertyDescriptor.AccessorState.Configurable);
            } else {
                target.defineProperty(entry.key, function, JSPropertyDescriptor.DataState.ConfigurableWritable);
            }
        }
    }

    static final class Builder {
        private final List<Entry> entries = new ArrayList<>();

        /** Another name for a function that comes earlier in the list. */
        void alias(String name, String original) {
            entries.add(new Entry(JSPropertyKey.fromString(name), name, 0, null, false, false,
                    JSPropertyKey.fromString(original)));
        }

        void getter(String name, JSNativeCallback callback) {
            entries.add(new Entry(JSPropertyKey.fromString(name), "get " + name, 0, callback, true, false, null));
        }

        /** A callback that returns an iterator over its receiver. */
        void iterating(String name, JSNativeCallback callback, CollectionType type, IteratorKind kind) {
            method(name, 0, new JSNativeCallback.Iterating(callback, new CollectionIteration(type, kind)));
        }

        void method(Method method, JSNativeCallback callback) {
            entries.add(new Entry(method.key, method.key.asString(), method.length, callback, false, false, null));
        }

        void method(String name, int length, JSNativeCallback callback) {
            entries.add(new Entry(JSPropertyKey.fromString(name), name, length, callback, false, false, null));
        }

        /** A callback that is pure on primitive arguments and computes a function if they are numbers. */
        void numeric(Method method, JSNativeCallback callback, NumberFunction function) {
            numeric(method.key.asString(), method.length, callback, function);
        }

        /** A callback that is pure on primitive arguments and computes a function if they are numbers. */
        void numeric(String name, int length, JSNativeCallback callback, NumberFunction function) {
            method(name, length, new JSNativeCallback.Primitive(callback, JSValue.class, function));
        }

        /** Bring the properties into an order. One that is not named comes last. */
        void order(String... names) {
            List<String> order = List.of(names);
            entries.sort(Comparator.comparingInt(entry -> {
                int position = order.indexOf(entry.key.asString());
                return position < 0 ? order.size() : position;
            }));
        }

        /** A callback that is pure on a receiver of the given type and primitive arguments. */
        void pure(Class<? extends JSValue> receiver, Method method, JSNativeCallback callback) {
            method(method, new JSNativeCallback.Primitive(callback, receiver));
        }

        /** A callback that is pure on a receiver of the given type and primitive arguments. */
        void pure(Class<? extends JSValue> receiver, String name, int length, JSNativeCallback callback) {
            method(name, length, new JSNativeCallback.Primitive(callback, receiver));
        }

        /** A callback that only looks at the elements of an array. */
        void scanning(Method method, JSNativeCallback callback, JSNativeCallback.Query.Answer answer) {
            scanning(method.key.asString(), method.length, callback, answer);
        }

        void scanning(String name, int length, JSNativeCallback callback, JSNativeCallback.Query.Answer answer) {
            method(name, length, new JSNativeCallback.Query(callback, answer, JSNativeCallback.Contract.SCANNING));
        }

        /** Mark all functions of the list as {@linkplain JSNativeFunction#isCallerTransparent() transparent}. */
        void transparent() {
            entries.replaceAll(Entry::asTransparent);
        }

        /** Mark functions of the list as {@linkplain JSNativeFunction#isCallerTransparent() transparent}. */
        void transparent(String... names) {
            Set<String> marked = Set.of(names);
            entries.replaceAll(entry -> marked.contains(entry.name) ? entry.asTransparent() : entry);
        }

        /** A callback that calls a function of the script for each element of a collection. */
        void traversing(Method method, JSNativeCallback callback, BuiltinCode.Kind kind, CollectionType type) {
            method(method, new JSNativeCallback.Traversing(callback, new BuiltinCode(kind, type)));
        }
    }

    private record Entry(JSPropertyKey key, String name, int length, JSNativeCallback callback, boolean getter,
            boolean transparent, JSPropertyKey original) {
        private Entry asTransparent() {
            return new Entry(key, name, length, callback, getter, true, original);
        }
    }

    /** Names and lengths shared by multiple intrinsic function lists. */
    enum Method {
        ADD("add", 1),
        AT("at", 1),
        CLEAR("clear", 0),
        COMPARE("compare", 2),
        COPY_WITHIN("copyWithin", 2),
        DEFINE_PROPERTY("defineProperty", 3),
        DELETE("delete", 1),
        EQUALS("equals", 1),
        EVERY("every", 1),
        FILL("fill", 1),
        FILTER("filter", 1),
        FIND("find", 1),
        FIND_INDEX("findIndex", 1),
        FIND_LAST("findLast", 1),
        FIND_LAST_INDEX("findLastIndex", 1),
        FLAT_MAP("flatMap", 1),
        FOR_EACH("forEach", 1),
        FORMAT_RANGE("formatRange", 2),
        FORMAT_RANGE_TO_PARTS("formatRangeToParts", 2),
        FROM("from", 1),
        GET_OR_INSERT("getOrInsert", 2),
        GET_OR_INSERT_COMPUTED("getOrInsertComputed", 2),
        GET_OWN_PROPERTY_DESCRIPTOR("getOwnPropertyDescriptor", 2),
        GET_PROTOTYPE_OF("getPrototypeOf", 1),
        INCLUDES("includes", 1),
        INDEX_OF("indexOf", 1),
        IS_EXTENSIBLE("isExtensible", 1),
        IS_FINITE("isFinite", 1),
        IS_NA_N("isNaN", 1),
        JOIN("join", 1),
        LAST_INDEX_OF("lastIndexOf", 1),
        MAP("map", 1),
        PREVENT_EXTENSIONS("preventExtensions", 1),
        REDUCE("reduce", 1),
        REDUCE_RIGHT("reduceRight", 1),
        RESOLVED_OPTIONS("resolvedOptions", 0),
        REVERSE("reverse", 0),
        ROUND("round", 1),
        SET_PROTOTYPE_OF("setPrototypeOf", 2),
        SINCE("since", 1),
        SLICE("slice", 2),
        SOME("some", 1),
        SORT("sort", 1),
        SUBTRACT("subtract", 1),
        TO_LOCALE_STRING("toLocaleString", 0),
        TO_PLAIN_DATE_TIME("toPlainDateTime", 0),
        TO_PLAIN_TIME("toPlainTime", 0),
        TO_REVERSED("toReversed", 0),
        TO_SORTED("toSorted", 1),
        TO_ZONED_DATE_TIME("toZonedDateTime", 1),
        UNTIL("until", 1),
        VALUE_OF("valueOf", 0),
        WITH("with", 1),
        WITH_CALENDAR("withCalendar", 1),
        WITH_PLAIN_TIME("withPlainTime", 0);

        private final JSPropertyKey key;
        private final int length;

        Method(String name, int length) {
            this.key = JSPropertyKey.fromString(name);
            this.length = length;
        }
    }
}
