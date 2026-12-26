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

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyKey;

import java.util.*;

/**
 * Enumerator for for-in loops. Iterates over enumerable properties of an object.
 */
public class JSForInEnumerator {
    private final JSContext context;
    private int index;
    private final List<String> keys;
    private final JSObject rootObject;

    /** Collect the keys of a value; what script that this runs throws is left pending in the context. */
    public JSForInEnumerator(JSContext context, JSValue obj) {
        this.context = context;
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
        List<JSPropertyKey> ownKeys = obj.getOwnPropertyKeys();
        for (JSPropertyKey key : ownKeys) {
            // For-in includes string keys (array index keys are emitted as strings), but not symbols.
            if (key.isSymbol()) {
                continue;
            }
            boolean enumerable = obj.isOwnPropertyEnumerable(key);
            if (context.hasPendingException()) {
                return;
            }
            String propertyName = key.toPropertyString();
            if (!seenPropertyNames.add(propertyName)) {
                continue;
            }
            if (enumerable) {
                keys.add(propertyName);
            }
        }

        if (context.hasPendingException()) {
            return;
        }
        // Walk up the prototype chain
        JSObject prototype = obj.getPrototype();
        if (prototype != null && !context.hasPendingException()) {
            collectKeys(prototype, visitedObjects, seenPropertyNames);
        }
    }

    /**
     * Get the next property key, or null if iteration is complete.
     */
    public JSValue next() {
        while (index < keys.size()) {
            String key = keys.get(index++);
            if (rootObject == null || rootObject.isPropertyEnumerable(JSPropertyKey.fromString(key))
                    || context.hasPendingException()) {
                return new JSString(key);
            }
        }
        return JSUndefined.INSTANCE;
    }
}
