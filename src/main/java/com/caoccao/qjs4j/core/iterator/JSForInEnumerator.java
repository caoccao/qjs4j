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
    /** The indices that the first names stand for, if all of the names are those of the object's own properties. */
    private int[] indices;
    /** The names to go through, which the enumerator does not change. */
    private JSValue[] names;
    private final JSObject rootObject;
    /** The shape of the object if all of the names are those of its own properties, or null. */
    private final JSShape shape;
    private int version;

    private JSForInEnumerator(JSContext context, JSObject object, JSValue[] names, int index) {
        this.context = context;
        this.names = names;
        this.index = index;
        rootObject = object;
        // Without elements, all of the names are in the shape. Otherwise each step looks for its own.
        shape = object.getPlainShape();
        if (shape != null) {
            indices = object.getElementIndices();
            version = shape.getVersion();
        }
    }

    /** Collect the keys of a value; what script that this runs throws is left pending in the context. */
    public JSForInEnumerator(JSContext context, JSValue object) {
        this.context = context;
        this.names = JSValue.NO_ARGS;
        this.index = 0;
        this.rootObject = object instanceof JSObject jsObject ? jsObject : null;
        shape = rootObject != null && hasOnlyOwnNames(rootObject) ? rootObject.getNamedShape() : null;
        if (shape != null) {
            indices = rootObject.getElementIndices();
            names = rootObject.getOrderedNames();
            version = shape.getVersion();
        } else if (rootObject != null) {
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

    /** Whether the object still has the property with a name. With the same shape, all of those in it are there. */
    private boolean isUnchanged(int position) {
        return position < indices.length
                ? rootObject.keepsElement(indices, position)
                : rootObject.getNamedShape() == shape && shape.getVersion() == version;
    }

    /**
     * Get the next property key, or null if iteration is complete.
     */
    public JSValue next() {
        while (index < names.length) {
            int position = index++;
            JSValue name = names[position];
            // The loop leaves out a property that its body has deleted.
            if (shape != null && isUnchanged(position)
                    || rootObject.isPropertyEnumerable(JSPropertyKey.fromString(((JSString) name).value()))
                    || context.hasPendingException()) {
                return name;
            }
        }
        return JSUndefined.INSTANCE;
    }

    /**
     * The enumerator of a loop over the own properties of a plain object that has had some of its names. Since then,
     * the object can have got elements, but it has no other new properties.
     *
     * @param list
     *            all names of the loop, in an array without holes
     * @param count
     *            the number of names that the loop has had
     */
    public static JSForInEnumerator at(JSContext context, JSObject object, JSArray list, int count) {
        JSValue[] names = new JSValue[(int) list.getLength()];
        for (int i = 0; i < names.length; i++) {
            names[i] = list.getDenseElement(i);
        }
        return new JSForInEnumerator(context, object, names, count);
    }

    /**
     * Whether the names of a plain object are all that a loop over it goes through, because nothing on its prototype
     * chain has a property to add. V8 has an enum cache for this case, which is by far the most common one.
     */
    public static boolean hasOnlyOwnNames(JSObject root) {
        if (root.findEnumerableProperties() == null) {
            return false;
        }
        JSObject object = root.getPrototype();
        for (int i = 0; object != null; i++) {
            JSShape inherited = object.getPlainShape();
            if (i == MAX_PROTOTYPES || inherited == null || inherited.getEnumerableProperties().getNameCount() != 0) {
                return false;
            }
            object = object.getPrototype();
        }
        return true;
    }
}
