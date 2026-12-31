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
package com.caoccao.qjs4j.core.property;

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;

/**
 * Tells whether all the properties that a protocol of the specification reads from an object of a realm are still as
 * the realm has created them, so that a caller can do what they do without a lookup. V8 calls such a condition a
 * protector. The guard {@linkplain JSShape#isWatched() watches} the object: every change, also of a value, shows in the
 * version of its shape. As long as there is none, the answer takes two comparisons for any number of properties.
 */
public final class ProtocolGuard {
    /** Whether each property is an accessor. A script can also make its getter the value of a data property. */
    private final boolean[] accessors;
    /** The values of the data properties and the getters of the accessors. */
    private final JSValue[] expected;
    private final JSObject holder;
    private boolean intact;
    private final JSPropertyKey[] keys;
    private JSShape shape;
    private int version;

    /**
     * Guard the properties that an object has now.
     *
     * @param holder
     *            the object, which finds its named properties in the ordinary way
     * @param keys
     *            the names of own properties. An accessor has a getter.
     */
    public ProtocolGuard(JSObject holder, JSPropertyKey... keys) {
        this.holder = holder;
        this.keys = keys;
        accessors = new boolean[keys.length];
        expected = new JSValue[keys.length];
        for (int i = 0; i < keys.length; i++) {
            int offset = PROPERTY_LAYOUT.offset(holder, keys[i]);
            accessors[i] = isAccessor(offset);
            expected[i] = read(offset);
        }
        examine();
    }

    /** Compare the properties after a change, which can be one of other properties. */
    private boolean examine() {
        PROPERTY_LAYOUT.watch(holder);
        shape = PROPERTY_LAYOUT.shape(holder);
        version = shape.getVersion();
        intact = true;
        for (int i = 0; i < keys.length; i++) {
            int offset = PROPERTY_LAYOUT.offset(holder, keys[i]);
            intact &= offset >= 0 && isAccessor(offset) == accessors[i] && read(offset) == expected[i];
        }
        return intact;
    }

    private boolean isAccessor(int offset) {
        return (PROPERTY_LAYOUT.shape(holder).getFlagsAt(offset) & JSShape.ACCESSOR) != 0;
    }

    /** Whether the object still has all the properties of the realm. */
    public boolean isIntact() {
        JSShape current = PROPERTY_LAYOUT.shape(holder);
        return current == shape && current.getVersion() == version ? intact : examine();
    }

    /** The value or the getter of a property. */
    private JSValue read(int offset) {
        return isAccessor(offset) ? PROPERTY_LAYOUT.getter(holder, offset) : PROPERTY_LAYOUT.read(holder, offset);
    }
}
