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
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.core.property.PrototypeWalk;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Enumerator for for-in loops. Iterates over enumerable properties of an object.
 */
public class JSForInEnumerator {
    /** The most prototypes to look at before the names are collected in the ordinary way. */
    private static final int MAX_PROTOTYPES = 8;
    private final JSContext context;
    private int index;
    /** The names to go through, which the enumerator does not change. */
    private JSValue[] names;
    private final JSObject rootObject;
    /** The shape of the object if all of the names are those of its own properties, or null. */
    private JSShape shape;
    private int version;

    /** Collect the keys of a value; what script that this runs throws is left pending in the context. */
    public JSForInEnumerator(JSContext context, JSValue object) {
        this.context = context;
        this.names = JSValue.NO_ARGS;
        this.index = 0;
        this.rootObject = object instanceof JSObject jsObject ? jsObject : null;
        if (rootObject != null && !findOwnNames()) {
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
        List<JSValue> keys = new ArrayList<>();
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
                    keys.add(new JSString(propertyName));
                }
            }
            if (context.hasPendingException()) {
                return;
            }
            if (endsAtProxy && object instanceof JSProxy) {
                // V8 has asked for the next prototype by the time it stops, which the proxy's trap can observe.
                walk.next(object);
                break;
            }
        }
        names = keys.toArray(JSValue.NO_ARGS);
    }

    /**
     * Take the names from the shape of the object if nothing on its prototype chain has a property to add. V8 has an
     * enum cache for this case, which is by far the most common one.
     *
     * @return false when the names have to be collected
     */
    private boolean findOwnNames() {
        JSShape own = rootObject.getPlainShape();
        if (own == null) {
            return false;
        }
        JSObject object = rootObject.getPrototype();
        for (int i = 0; object != null; i++) {
            JSShape inherited = object.getPlainShape();
            if (i == MAX_PROTOTYPES || inherited == null || inherited.getEnumerableProperties().getNameCount() != 0) {
                return false;
            }
            object = object.getPrototype();
        }
        names = own.getEnumerableProperties().getNames();
        shape = own;
        version = own.getVersion();
        return true;
    }

    /**
     * Get the next property key, or null if iteration is complete.
     */
    public JSValue next() {
        while (index < names.length) {
            JSValue name = names[index++];
            // The loop leaves out a property that its body has deleted. With the same shape, all of them are there.
            if (shape != null && rootObject.getPlainShape() == shape && shape.getVersion() == version
                    || rootObject.isPropertyEnumerable(JSPropertyKey.fromString(((JSString) name).value()))
                    || context.hasPendingException()) {
                return name;
            }
        }
        return JSUndefined.INSTANCE;
    }
}
