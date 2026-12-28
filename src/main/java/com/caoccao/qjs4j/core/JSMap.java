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

import com.caoccao.qjs4j.core.collection.CollectionInitializer;
import com.caoccao.qjs4j.core.collection.JSKeyedCollection;
import com.caoccao.qjs4j.core.collection.OrderedHashTable;

import java.util.*;

/**
 * Represents a JavaScript Map object. Maps maintain insertion order and use SameValueZero equality for keys.
 */
public final class JSMap extends JSKeyedCollection {
    public static final String NAME = "Map";

    /**
     * Create an empty Map.
     */
    public JSMap(JSContext context) {
        super(context);
    }

    public IterationCursor createIterationCursor() {
        return new IterationCursor(data.cursor());
    }

    /**
     * Get all entries as an iterable.
     */
    public Iterable<Map.Entry<JSValue, JSValue>> entries() {
        List<Map.Entry<JSValue, JSValue>> entries = new ArrayList<>(data.size());
        var cursor = data.cursor();
        for (var node = cursor.nextEntry(); node != null; node = cursor.nextEntry()) {
            entries.add(Map.entry(node.key(), node.value()));
        }
        return entries;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /**
     * Get all keys as an iterable.
     */
    public Iterable<JSValue> keys() {
        return data.keys();
    }

    /**
     * Clear all entries from the Map.
     */
    public void mapClear() {
        data.clear();
    }

    /**
     * Delete a key from the Map.
     */
    public boolean mapDelete(JSValue key) {
        return data.remove(key);
    }

    /**
     * Get a value from the Map by key.
     */
    public JSValue mapGet(JSValue key) {
        return data.getOrDefault(key, JSUndefined.INSTANCE);
    }

    /**
     * Check if the Map has a key.
     */
    public boolean mapHas(JSValue key) {
        return data.containsKey(key);
    }

    /**
     * Set a key-value pair in the Map.
     */
    public void mapSet(JSValue key, JSValue value) {
        data.put(key, value);
    }

    public IterationEntry nextIterationEntry(IterationCursor cursor) {
        var node = cursor.cursor.nextEntry();
        return node == null ? null : new IterationEntry(node.key(), node.value());
    }

    @Override
    public String toString() {
        return "[object Map]";
    }

    /**
     * Get all values as an iterable.
     */
    public Iterable<JSValue> values() {
        List<JSValue> values = new ArrayList<>(data.size());
        for (JSValue value : data.values()) {
            values.add(value);
        }
        return values;
    }

    public static JSObject create(JSContext context, JSValue... args) {
        JSObject prototype = JSCall.newTargetPrototype(context, NAME);
        if (context.hasPendingException()) {
            return CollectionInitializer.returnAbruptResult(context, prototype);
        }
        JSMap mapObject = context.createJSMap();
        mapObject.setPrototype(prototype);
        return CollectionInitializer.initializeFromIterable(context, mapObject, args, true);
    }

    public static final class IterationCursor {
        private final OrderedHashTable.Cursor<JSValue> cursor;

        private IterationCursor(OrderedHashTable.Cursor<JSValue> cursor) {
            this.cursor = cursor;
        }

        /** Read the next keys and values without moving. Either array can be null. */
        int peek(JSValue[] keys, JSValue[] values) {
            return cursor.peek(keys, values);
        }

        void skip(int count) {
            cursor.skip(count);
        }
    }

    public record IterationEntry(JSValue key, JSValue value) {
    }
}
