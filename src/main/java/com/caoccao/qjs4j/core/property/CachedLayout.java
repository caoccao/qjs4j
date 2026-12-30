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

import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSValue;

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

/**
 * What a {@link JSPropertyCache} knows about the receivers of one kind. A compiler makes constants of it, so the code
 * compares a receiver with them and need not search the cache. Like the cache, a layout keeps no object of a script
 * alive.
 *
 * @param type
 *            the class of the receivers
 * @param shape
 *            their shape
 * @param version
 *            the version of a shape that can change, or {@link #FIXED}
 * @param offset
 *            where the object that has the property keeps it
 * @param inherited
 *            whether that object is a prototype of the receivers
 */
public record CachedLayout(Class<?> type, JSShape shape, int version, int offset, boolean inherited) {
    /** The version of a shared shape, which never changes. */
    public static final int FIXED = -1;

    /**
     * Whether a receiver has the layout and inherits from a prototype. As long as no prototype changes, it finds the
     * same value under an inherited name as another receiver for which this is true.
     *
     * @param prototype
     *            the prototype of the other receiver, or null as long as there is none
     */
    public static boolean inherits(JSValue receiver, Class<?> type, JSShape shape, int version, JSObject prototype) {
        return prototype != null && receiver.getClass() == type && matches((JSObject) receiver, shape, version)
                && PROPERTY_LAYOUT.prototype((JSObject) receiver) == prototype;
    }

    /** Whether a receiver has the layout, and a prototype. Objects with and without one can have the same shape. */
    public static boolean isHeir(JSValue receiver, Class<?> type, JSShape shape, int version) {
        return matches(receiver, type, shape, version) && PROPERTY_LAYOUT.prototype((JSObject) receiver) != null;
    }

    /** Whether a receiver has the layout. */
    public static boolean matches(JSValue receiver, Class<?> type, JSShape shape, int version) {
        return receiver.getClass() == type && matches((JSObject) receiver, shape, version);
    }

    private static boolean matches(JSObject object, JSShape shape, int version) {
        return PROPERTY_LAYOUT.shape(object) == shape && (version == FIXED || shape.getVersion() == version);
    }

    public static JSObject prototypeOf(JSValue receiver) {
        return PROPERTY_LAYOUT.prototype((JSObject) receiver);
    }

    /** The own property of a receiver that has the layout, or null for any other receiver. */
    public static JSValue read(JSValue receiver, Class<?> type, JSShape shape, int version, int offset) {
        return receiver.getClass() == type && matches((JSObject) receiver, shape, version)
                ? PROPERTY_LAYOUT.read((JSObject) receiver, offset)
                : null;
    }

    /** Whether an assignment only replaces the value of a property that a plain object with the layout has. */
    public static boolean replaces(JSValue receiver, JSShape shape, int version, JSObject global) {
        return receiver.getClass() == JSObject.class && receiver != global
                && matches((JSObject) receiver, shape, version);
    }
}
