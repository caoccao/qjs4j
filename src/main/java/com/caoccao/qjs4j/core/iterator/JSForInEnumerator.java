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
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSProxy;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.property.PrototypeWalk;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Enumerator for for-in loops. Iterates over enumerable properties of an object.
 */
public class JSForInEnumerator {
    private final JSContext context;
    private int index;
    private final List<String> keys;
    private final JSObject rootObject;

    /** Collect the keys of a value; what script that this runs throws is left pending in the context. */
    public JSForInEnumerator(JSContext context, JSValue object) {
        this.context = context;
        this.keys = new ArrayList<>();
        this.index = 0;
        this.rootObject = object instanceof JSObject jsObject ? jsObject : null;
        if (rootObject != null) {
            collectKeys();
        }
    }

    /**
     * EnumerateObjectProperties uses [[OwnPropertyKeys]] and then [[GetOwnProperty]] of each object of the prototype
     * chain. A proxy is asked for its properties when the loop reaches them, as in V8: {@link #next} looks up every key
     * again.
     * <p>
     * As in V8, a loop over an object that is not a proxy itself leaves out the keys behind the first proxy of its
     * prototype chain. The specification includes them.
     */
    private void collectKeys() {
        Set<String> seenPropertyNames = new HashSet<>();
        PrototypeWalk walk = new PrototypeWalk(context);
        boolean endsAtProxy = !(rootObject instanceof JSProxy);
        for (JSObject object = rootObject; object != null; object = walk.next(object)) {
            // getOwnPropertyKeys() is the object-internal implementation point for exotics.
            for (JSPropertyKey key : object.getOwnPropertyKeys()) {
                // For-in includes string keys (array index keys are emitted as strings), but not symbols.
                if (key.isSymbol()) {
                    continue;
                }
                boolean enumerable = object instanceof JSProxy || object.isOwnPropertyEnumerable(key);
                if (context.hasPendingException()) {
                    return;
                }
                String propertyName = key.toPropertyString();
                if (seenPropertyNames.add(propertyName) && enumerable) {
                    keys.add(propertyName);
                }
            }
            if (context.hasPendingException()) {
                return;
            }
            if (endsAtProxy && object instanceof JSProxy) {
                // V8 has asked for the next prototype by the time it stops, which the proxy's trap can observe.
                walk.next(object);
                return;
            }
        }
    }

    /**
     * Get the next property key, or null if iteration is complete.
     */
    public JSValue next() {
        while (index < keys.size()) {
            String key = keys.get(index++);
            if (rootObject.isPropertyEnumerable(JSPropertyKey.fromString(key)) || context.hasPendingException()) {
                return new JSString(key);
            }
        }
        return JSUndefined.INSTANCE;
    }
}
