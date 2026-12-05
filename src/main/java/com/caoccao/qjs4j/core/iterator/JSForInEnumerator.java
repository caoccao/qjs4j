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

import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.property.PropertyKey;

import java.util.*;

/**
 * Enumerator for for-in loops. Iterates over enumerable properties of an object.
 */
public class JSForInEnumerator {
    private int index;
    private final List<String> keys;
    private final JSObject rootObject;

    public JSForInEnumerator(JSValue obj) {
        this.keys = new ArrayList<>();
        this.index = 0;
        this.rootObject = obj instanceof JSObject jsObject ? jsObject : null;

        // Collect all enumerable property keys
        if (rootObject != null) {
            // Identity-keyed on purpose: this guards against revisiting the same object, which is
            // a question about references, not about property values.
            collectKeys(rootObject, Collections.newSetFromMap(new IdentityHashMap<>()), new HashSet<>());
        }
    }

    private void collectKeys(JSObject obj, Set<JSObject> visitedObjects, Set<String> seenPropertyNames) {
        if (!visitedObjects.add(obj)) {
            return;
        }

        // EnumerateObjectProperties uses [[OwnPropertyKeys]] and then [[GetOwnProperty]].
        // getOwnPropertyKeys() is the object-internal implementation point for exotics.
        List<PropertyKey> ownKeys = obj.getOwnPropertyKeys();
        for (PropertyKey key : ownKeys) {
            // For-in includes string keys (array index keys are emitted as strings), but not symbols.
            if (key.isSymbol()) {
                continue;
            }
            boolean enumerable = obj.isOwnPropertyEnumerable(key);
            String propertyName = key.toPropertyString();
            if (!seenPropertyNames.add(propertyName)) {
                continue;
            }
            if (enumerable) {
                keys.add(propertyName);
            }
        }

        // Walk up the prototype chain
        JSObject prototype = obj.getPrototype();
        if (prototype != null) {
            collectKeys(prototype, visitedObjects, seenPropertyNames);
        }
    }

    /**
     * Get the next property key, or null if iteration is complete.
     */
    public JSValue next() {
        while (index < keys.size()) {
            String key = keys.get(index++);
            if (rootObject == null || rootObject.isPropertyEnumerable(PropertyKey.fromString(key))) {
                return new JSString(key);
            }
        }
        return JSUndefined.INSTANCE;
    }
}
