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

import com.caoccao.qjs4j.core.*;

/** Layout operations used by the bytecode caches after validating a property lookup. */
public abstract class ObjectLayout {
    /** The longest prototype chain that {@link #lacks} follows. */
    private static final int MAX_LACKING_LINKS = 8;

    /**
     * Read (value is null) or write an own private data field. The private symbol is already the shape's lookup key. No
     * prototype can supply a missing field, and freezing the receiver does not freeze its private fields. Return null
     * without writing when the caller must use the full descriptor path.
     */
    public final JSValue accessPrivateField(JSObject object, JSSymbol name, JSValue value) {
        if (object.getClass() != JSObject.class || !name.isPrivateName()) {
            return null;
        }
        JSShape shape = shape(object);
        int offset = shape.getPropertyOffsetByRawKey(name);
        if (offset < 0) {
            return null;
        }
        int flags = shape.getFlagsAt(offset);
        if ((flags & JSShape.ACCESSOR) != 0) {
            return null;
        }
        if (value == null) {
            return read(object, offset);
        }
        if ((flags & JSShape.WRITABLE) == 0) {
            return null;
        }
        write(object, offset, value);
        return value;
    }

    protected abstract void add(JSObject object, JSPropertyKey key, JSValue value);

    protected abstract void add(JSObject object, JSShape shape, JSValue value);

    /** Add the elements of a source to a new plain object. */
    protected abstract void copyElements(JSObject object, JSObject source);

    /** An object with a finished shape. It takes over the values, one for each property. */
    protected abstract JSObject create(JSContext context, JSObject prototype, JSShape shape, JSValue[] values);

    protected abstract boolean extensible(JSObject object);

    /**
     * Where a plain object has a data property that an assignment can replace.
     *
     * @param rawKey
     *            a string that is no array index, or a private name. Freezing an object does not freeze its private
     *            fields.
     * @return -1 when the assignment does more than that, or fails
     */
    public final int findWritable(JSObject object, Object rawKey) {
        if (object.getClass() != JSObject.class) {
            return -1;
        }
        JSShape shape = shape(object);
        if (shape.isWatched()) {
            return -1;
        }
        int offset = shape.getPropertyOffsetByRawKey(rawKey);
        return offset >= 0 && (shape.getFlagsAt(offset) & (JSShape.ACCESSOR | JSShape.WRITABLE)) == JSShape.WRITABLE
                && (rawKey instanceof JSSymbol || !frozen(object)) ? offset : -1;
    }

    protected abstract boolean frozen(JSObject object);

    /** The getter of the accessor property at an offset, or null if it has none. */
    protected abstract JSObject getter(JSObject object, int offset);

    /**
     * Whether neither an object nor what it inherits from has a property.
     *
     * @param key
     *            the name of the property, which is no array index
     * @return false when it has one, or when the ordinary lookup has to find out
     */
    public final boolean lacks(JSObject object, JSPropertyKey key) {
        JSObject link = object;
        for (int i = 0; i < MAX_LACKING_LINKS; i++) {
            if (!ordinary(link) || offset(link, key) >= 0) {
                return false;
            }
            link = prototype(link);
            if (link == null) {
                return true;
            }
        }
        return false;
    }

    /** The shape of a plain object, which has all own properties of the object except for its elements, or null. */
    public abstract JSShape namedShape(JSObject object);

    protected abstract int offset(JSObject object, JSPropertyKey key);

    protected abstract boolean ordinary(JSObject object);

    /** Whether an object finds a property in the ordinary way, although it can have others that it does not. */
    protected abstract boolean ordinary(JSObject object, JSPropertyKey key);

    /** The shape of a plain object, if it has all own properties of the object, or null. */
    public abstract JSShape plainShape(JSObject object);

    protected abstract JSObject prototype(JSObject object);

    public abstract JSValue read(JSObject object, int offset);

    /** Replace the value of a property that {@link #findWritable} has found. */
    public final void replace(JSObject object, int offset, JSValue value) {
        write(object, offset, value);
    }

    /** Plain objects with the same own property layout and the same start of the prototype chain. */
    public final boolean sameShapeAndPrototype(JSObject first, JSObject other) {
        return first.getClass() == JSObject.class && other.getClass() == JSObject.class && shape(first) == shape(other)
                && prototype(first) == prototype(other);
    }

    protected abstract JSShape shape(JSObject object);

    /** The values of an object by their offsets. */
    protected abstract JSValue[] values(JSObject object);

    /** Let every change of an own property of the object, also of its value, advance the version of its shape. */
    protected abstract void watch(JSObject object);

    protected abstract void write(JSObject object, int offset, JSValue value);
}
