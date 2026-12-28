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
 * Represents a JavaScript Set object. Sets maintain insertion order and use SameValueZero equality for values.
 */
public final class JSSet extends JSKeyedCollection {
    public static final String NAME = "Set";

    /**
     * Create an empty Set.
     */
    public JSSet(JSContext context) {
        super(context);
    }

    public IterationCursor createIterationCursor() {
        return new IterationCursor(data.cursor());
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    public JSValue nextIterationValue(IterationCursor cursor) {
        return cursor.cursor.next();
    }

    /**
     * Add a value to the Set.
     */
    public void setAdd(JSValue value) {
        JSValue key = OrderedHashTable.normalizeKey(value);
        data.putIfAbsent(key, key);
    }

    /**
     * Clear all values from the Set.
     */
    public void setClear() {
        data.clear();
    }

    /**
     * Delete a value from the Set.
     */
    public boolean setDelete(JSValue value) {
        return data.remove(value);
    }

    /**
     * Check if the Set has a value.
     */
    public boolean setHas(JSValue value) {
        return data.containsKey(value);
    }

    @Override
    public String toString() {
        return "[object Set]";
    }

    /**
     * Get all values as an iterable.
     */
    public Iterable<JSValue> values() {
        return data.keys();
    }

    public static JSObject create(JSContext context, JSValue... args) {
        JSObject prototype = JSCall.newTargetPrototype(context, NAME);
        if (context.hasPendingException()) {
            return CollectionInitializer.returnAbruptResult(context, prototype);
        }
        JSSet setObject = context.createJSSet();
        setObject.setPrototype(prototype);
        return CollectionInitializer.initializeFromIterable(context, setObject, args, false);
    }

    public static final class IterationCursor {
        private final OrderedHashTable.Cursor<JSValue> cursor;

        private IterationCursor(OrderedHashTable.Cursor<JSValue> cursor) {
            this.cursor = cursor;
        }

        /** Read the next values without moving. */
        int peek(JSValue[] values) {
            return cursor.peek(values, null);
        }

        void skip(int count) {
            cursor.skip(count);
        }
    }
}
