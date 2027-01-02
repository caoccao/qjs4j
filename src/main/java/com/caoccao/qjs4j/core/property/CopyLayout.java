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

import com.caoccao.qjs4j.core.JSBigInt;
import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNull;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

import java.util.Arrays;

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

/**
 * The object that a literal such as <code>{...state, count: 1}</code> creates when the objects from which it copies
 * have certain shapes. The parts of the literal are its properties and its sources, in order. All values find their
 * places at once, so the object starts with its final shape and with storage of exactly the right size.
 */
public final class CopyLayout {
    /** For a part that has another object as its source, how to copy it, or null for a part without properties. */
    private final PropertyCopy[] copies;
    private final JSShape shape;
    /** For each part, the slot of the property that it defines, or -1 for a source. */
    private final int[] slots;
    /** For each part, the shape of its source, or null when that has no properties to copy, or is a property. */
    private final JSShape[] sources;
    private final int[] versions;

    private CopyLayout(JSShape shape, JSShape[] sources, int[] versions, PropertyCopy[] copies, int[] slots) {
        this.shape = shape;
        this.sources = sources;
        this.versions = versions;
        this.copies = copies;
        this.slots = slots;
    }

    /**
     * Create the object.
     *
     * @param elements
     *            the value of each part. The layout {@link #matches} them.
     */
    public JSObject create(JSContext context, JSValue[] elements) {
        PropertyCopy[] copies = this.copies;
        int[] slots = this.slots;
        PropertyCopy first = copies[0];
        JSValue[] values;
        int next = 0;
        if (first != null && first.isWhole()) {
            values = Arrays.copyOf(PROPERTY_LAYOUT.values((JSObject) elements[0]), shape.getPropertyCount());
            next = 1;
        } else {
            values = new JSValue[shape.getPropertyCount()];
        }
        for (int i = next; i < slots.length; i++) {
            if (slots[i] >= 0) {
                values[slots[i]] = elements[i];
            } else if (copies[i] != null) {
                copies[i].transfer(PROPERTY_LAYOUT.values((JSObject) elements[i]), values);
            }
        }
        JSObject object = create(context, shape, values);
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] < 0 && elements[i] instanceof JSObject source) {
                PROPERTY_LAYOUT.copyElements(object, source);
            }
        }
        return object;
    }

    /** Whether a part has a source without properties. */
    public boolean isEmptySource(int part) {
        return slots[part] < 0 && sources[part] == null;
    }

    /** Whether the sources have the shapes for which this layout was made. */
    public boolean matches(JSValue[] elements) {
        JSShape[] sources = this.sources;
        for (int i = 0; i < sources.length; i++) {
            if (slots[i] < 0 && (sources[i] == null
                    ? !isEmpty(elements[i])
                    : !(elements[i] instanceof JSObject source) || PROPERTY_LAYOUT.namedShape(source) != sources[i]
                            || !isVersion(sources[i], versions[i]))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Where the value of each slot comes from.
     *
     * @return the part for each slot. If the part has a source, {@code offsets} gets the offset of the property there,
     *         and otherwise -1.
     */
    public int[] resolve(int[] offsets) {
        int[] parts = new int[shape.getPropertyCount()];
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] >= 0) {
                parts[slots[i]] = i;
                offsets[slots[i]] = -1;
            } else if (copies[i] != null) {
                copies[i].resolve(i, parts, offsets);
            }
        }
        return parts;
    }

    /** The shape of the new object. */
    public JSShape shape() {
        return shape;
    }

    /** For each part, the shape of its source, or null when that has no properties to copy, or is a property. */
    public JSShape[] sources() {
        return sources;
    }

    /** For each part, the version of the shape of its source, or {@link CachedLayout#FIXED}. */
    public int[] versions() {
        return versions;
    }

    /** Create an object literal of the realm from its shape and the value of each slot, which it takes over. */
    public static JSObject create(JSContext context, JSShape shape, JSValue[] values) {
        return PROPERTY_LAYOUT.create(context, context.getObjectPrototype(), shape, values);
    }

    /**
     * Whether a value can be a source: copying its properties runs no script, and all of them are in its shape or its
     * elements if it has any.
     */
    public static boolean isCopyable(JSValue value) {
        if (value instanceof JSObject object) {
            EnumerableProperties properties = object.findEnumerableProperties();
            return properties != null && !properties.hasAccessors();
        }
        return isEmpty(value);
    }

    /** Whether a value is a primitive without properties to copy. No value is none. */
    public static boolean isEmpty(JSValue value) {
        return value instanceof JSUndefined || value instanceof JSNull || value instanceof JSBoolean
                || value instanceof JSNumber || value instanceof JSBigInt || value instanceof JSSymbol;
    }

    private static boolean isVersion(JSShape shape, int version) {
        return version == CachedLayout.FIXED || shape.getVersion() == version;
    }

    /** Whether a value is a plain object without elements that has the shape. */
    public static boolean matches(JSValue value, JSShape shape, int version) {
        return value instanceof JSObject object && PROPERTY_LAYOUT.plainShape(object) == shape
                && isVersion(shape, version);
    }

    /**
     * The layout for these values.
     *
     * @param keys
     *            the name of each part that is a property, which is no array index and not private, and null for a
     *            source
     * @param excluded
     *            the names that the first source leaves out, or null
     * @return null when a source is not {@linkplain #isCopyable copyable}, or when the shapes of the realm cannot
     *         describe the object
     */
    public static CopyLayout of(JSContext context, JSPropertyKey[] keys, JSShape excluded, JSValue[] elements) {
        JSShape shape = context.getRootShape();
        JSShape[] sources = new JSShape[keys.length];
        int[] versions = new int[keys.length];
        PropertyCopy[] copies = new PropertyCopy[keys.length];
        int[] slots = new int[keys.length];
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] != null) {
                slots[i] = shape.getPropertyOffset(keys[i]);
                if (slots[i] < 0) {
                    slots[i] = shape.getPropertyCount();
                    shape = shape.addProperty(keys[i], JSShape.DEFAULT_DATA);
                }
            } else {
                slots[i] = -1;
                if (elements[i] instanceof JSObject object) {
                    JSShape source = PROPERTY_LAYOUT.namedShape(object);
                    copies[i] = source == null ? null : source.findCopy(shape, i == 0 ? excluded : null, false, null);
                    if (copies[i] == null) {
                        return null;
                    }
                    sources[i] = source;
                    versions[i] = source.isShared() ? CachedLayout.FIXED : source.getVersion();
                    shape = copies[i].shape();
                } else if (!isEmpty(elements[i])) {
                    return null;
                }
            }
            if (!shape.isShared()) {
                return null;
            }
        }
        return new CopyLayout(shape, sources, versions, copies, slots);
    }

    /** The property of a source at an offset. */
    public static JSValue read(JSValue source, int offset) {
        return PROPERTY_LAYOUT.read((JSObject) source, offset);
    }
}
