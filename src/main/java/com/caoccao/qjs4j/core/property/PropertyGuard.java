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
 * Tells whether an object of a realm still has one of its properties as the realm has created it, so a caller can do
 * without the lookup and without what the property does. V8 calls such a condition a protector. V8 is told of a change,
 * and a guard looks for one on each use: the shape of the object shows that nothing has been added, removed or
 * redefined since the last time, and one more comparison that the property has the same value or getter.
 */
public final class PropertyGuard {
    private final JSValue expected;
    /** Whether the property is an accessor with the expected getter. */
    private final boolean getter;
    private final JSObject holder;
    private final JSPropertyKey key;
    /** Where the property is, or -1 when it is missing or of the other kind. */
    private int offset;
    private JSShape shape;
    private int version;

    private PropertyGuard(JSObject holder, JSPropertyKey key, JSValue expected, boolean getter) {
        this.holder = holder;
        this.key = key;
        this.expected = expected;
        this.getter = getter;
    }

    /** The value or the getter that the property has had when the realm was created. */
    public JSValue getExpected() {
        return expected;
    }

    /**
     * Whether an object that inherits from the holder directly finds the property of the realm there.
     *
     * @param object
     *            an object that finds its named properties in the ordinary way
     * @return false when the ordinary lookup has to find out
     */
    public boolean isInheritedBy(JSObject object) {
        if (PROPERTY_LAYOUT.prototype(object) != holder) {
            return false;
        }
        JSShape own = PROPERTY_LAYOUT.shape(object);
        return (own.getPropertyCount() == 0 || own.getPropertyOffset(key) < 0) && isIntact();
    }

    /**
     * Whether an object finds the property of the realm by way of its own prototype, which inherits from the holder.
     *
     * @param object
     *            an object that finds its named properties in the ordinary way, and so does its prototype
     */
    public boolean isInheritedThrough(JSObject object) {
        JSObject prototype = PROPERTY_LAYOUT.prototype(object);
        JSShape own = PROPERTY_LAYOUT.shape(object);
        return prototype != null && (own.getPropertyCount() == 0 || own.getPropertyOffset(key) < 0)
                && PROPERTY_LAYOUT.ordinary(prototype) && isInheritedBy(prototype);
    }

    /** Whether the property is the one of the realm. */
    public boolean isIntact() {
        JSShape current = PROPERTY_LAYOUT.shape(holder);
        if (current != shape || current.getVersion() != version) {
            locate(current);
        }
        return offset >= 0
                && (getter ? PROPERTY_LAYOUT.getter(holder, offset) : PROPERTY_LAYOUT.read(holder, offset)) == expected;
    }

    private void locate(JSShape current) {
        shape = current;
        version = current.getVersion();
        int position = PROPERTY_LAYOUT.offset(holder, key);
        offset = position >= 0 && (current.getFlagsAt(position) & JSShape.ACCESSOR) != 0 == getter ? position : -1;
    }

    /**
     * Guard the data property that an object has now.
     *
     * @param holder
     *            the object, which finds its named properties in the ordinary way
     * @param key
     *            the name of an own data property
     */
    public static PropertyGuard ofData(JSObject holder, JSPropertyKey key) {
        return new PropertyGuard(holder, key, PROPERTY_LAYOUT.read(holder, PROPERTY_LAYOUT.offset(holder, key)), false);
    }

    /**
     * Guard the accessor property that an object has now.
     *
     * @param holder
     *            the object, which finds its named properties in the ordinary way
     * @param key
     *            the name of an own accessor property
     */
    public static PropertyGuard ofGetter(JSObject holder, JSPropertyKey key) {
        return new PropertyGuard(holder, key, PROPERTY_LAYOUT.getter(holder, PROPERTY_LAYOUT.offset(holder, key)),
                true);
    }
}
