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

/**
 * Where compiled code is among the entries of a map or a set that it iterates. The code has it in place of an iterator,
 * so no script ever sees one. It counts the entries by itself. A step only moves the cursor if the count says so, which
 * makes it possible to repeat the last one.
 */
public final class JSCollectionCursor extends JSObject {
    private final JSKeyedCollection collection;
    /** The entry with the number {@link #position}, or the place of the next one that is added. */
    private OrderedHashTable.Node<JSValue> entry;
    private int position;

    public JSCollectionCursor(JSContext context, JSKeyedCollection collection) {
        super(context);
        this.collection = collection;
        entry = collection.firstEntry();
    }

    /** Create the iterator that has given as many values. */
    public JSIterator createIterator(JSContext context, IteratorKind kind, int index) {
        return JSIterator.entryIterator(context, collection, kind, index == position ? entry : entry.next());
    }

    /**
     * Move to an entry.
     *
     * @param index
     *            its number, which is the last one or the one after it
     * @return whether there is such an entry
     */
    public static boolean advance(JSValue value, int index) {
        JSCollectionCursor cursor = (JSCollectionCursor) value;
        OrderedHashTable.Node<JSValue> entry = cursor.entry;
        if (index != cursor.position) {
            entry = entry.next();
            cursor.position = index;
        }
        if (entry.key() == null) {
            entry = entry.skipDeleted();
        }
        cursor.entry = entry;
        return entry.key() != null;
    }

    /** The key of the entry that the cursor has moved to, or null if there is none. */
    public static JSValue key(JSValue cursor) {
        return ((JSCollectionCursor) cursor).entry.key();
    }

    /** The value of the entry that the cursor has moved to, or null if there is none. */
    public static JSValue value(JSValue cursor) {
        return ((JSCollectionCursor) cursor).entry.value();
    }
}
