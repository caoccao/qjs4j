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

import com.caoccao.qjs4j.core.JSCollectionCursor;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSIterator;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;

/** What a built-in iterator goes through, and what it gives. */
public record CollectionIteration(CollectionType type, IteratorKind kind) {
    /**
     * Create the iterator that code which has done without one would have by now.
     *
     * @param source
     *            the collection, or the {@link JSCollectionCursor} of one with keys
     * @param index
     *            the number of values that the iterator has given, or the position in a string
     */
    public JSIterator createIterator(JSContext context, JSValue source, int index) {
        return switch (type) {
            case ARRAY, TYPED_ARRAY -> JSIterator.indexedIterator(context, (JSObject) source, kind, index);
            case MAP, SET -> ((JSCollectionCursor) source).createIterator(context, kind, index);
            case STRING -> JSIterator.stringIterator(context, (JSString) source, index);
        };
    }

    /** What a {@code for...of} loop over a collection does. */
    public static CollectionIteration of(CollectionType type) {
        return new CollectionIteration(type, type == CollectionType.MAP ? IteratorKind.ENTRIES : IteratorKind.VALUES);
    }
}
