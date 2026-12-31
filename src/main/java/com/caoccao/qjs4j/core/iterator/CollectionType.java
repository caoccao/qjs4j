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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSMap;
import com.caoccao.qjs4j.core.JSSet;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSTypedArray;
import com.caoccao.qjs4j.core.JSValue;

/** The built-in collections whose iterators run no script. */
public enum CollectionType {
    ARRAY(JSArray.class),
    MAP(JSMap.class),
    SET(JSSet.class),
    /** Strings give their code points. */
    STRING(JSString.class),
    TYPED_ARRAY(JSTypedArray.class);

    private final Class<? extends JSValue> type;

    CollectionType(Class<? extends JSValue> type) {
        this.type = type;
    }

    public Class<? extends JSValue> getCollectionClass() {
        return type;
    }

    /** Whether the collection has entries with keys instead of elements with indices. */
    public boolean isKeyed() {
        return this == MAP || this == SET;
    }

    /** The type of a value, or null if it is no such collection. */
    public static CollectionType of(JSValue value) {
        for (CollectionType type : values()) {
            if (type.type.isInstance(value)) {
                return type;
            }
        }
        return null;
    }
}
