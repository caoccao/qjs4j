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

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;

import java.util.ArrayList;
import java.util.List;

/**
 * The layout a constructor gives its instances: the shape of a finished instance, and the prototype chain on which the
 * constructor's assignments do nothing but add properties. V8 keeps the same facts in a constructor's initial map.
 * <p>
 * An assignment adds a property only while no object on the prototype chain has one of the name, which could be a
 * setter or read-only. The layout holds the shapes of the chain it was built for, not its objects, so it keeps no
 * prototype alive. A chain of plain objects with the same shapes lacks the same names.
 */
public final class InstanceLayout {
    /** The shapes of the prototypes, none for an object without one, or null if any prototype will do. */
    private final JSShape[] chain;
    private final int[] chainVersions;
    private final JSShape shape;

    private InstanceLayout(JSShape shape, JSShape[] chain) {
        this.shape = shape;
        this.chain = chain;
        chainVersions = new int[chain == null ? 0 : chain.length];
        for (int i = 0; i < chainVersions.length; i++) {
            chainVersions[i] = chain[i].getVersion();
        }
    }

    /**
     * Create an instance with all of its properties. The caller has checked the prototype.
     *
     * @param context
     *            the realm of the running code
     * @param prototype
     *            the instance's prototype
     * @param values
     *            the property values in the order of the slots, which the instance takes over
     * @return the instance
     */
    public JSObject create(JSContext context, JSObject prototype, JSValue[] values) {
        return PROPERTY_LAYOUT.create(context, prototype, shape, values);
    }

    /** Whether instances that inherit from the prototype still get this layout. Runs no script. */
    public boolean matches(JSObject prototype) {
        JSShape[] shapes = chain;
        if (shapes == null) {
            return true;
        }
        JSObject current = prototype;
        for (int i = 0; i < shapes.length; i++) {
            if (current == null || current.getClass() != JSObject.class || PROPERTY_LAYOUT.shape(current) != shapes[i]
                    || shapes[i].getVersion() != chainVersions[i]) {
                return false;
            }
            current = PROPERTY_LAYOUT.prototype(current);
        }
        return current == null;
    }

    /** The shape of a finished instance. */
    JSShape shape() {
        return shape;
    }

    /** Follows the stores of a constructor on a new object. Each store answers its slot, or -1 to give up. */
    public static final class Builder {
        /** The most prototypes to check for each instance. */
        private static final int MAX_CHAIN_LENGTH = 8;
        private static final int PRIVATE_DATA = JSShape.WRITABLE | JSShape.CONFIGURABLE;
        private boolean assigns;
        /** The prototype chain, or null when an assignment on it could do more than add a property. */
        private final List<JSObject> chain;
        private JSShape shape;

        public Builder(JSContext context, JSObject prototype) {
            this(context.getRootShape(), prototype);
        }

        /** Follow the stores on an object that has properties already. */
        Builder(JSShape shape, JSObject prototype) {
            chain = plainChain(prototype);
            this.shape = shape;
        }

        private int add(JSPropertyKey key, int flags) {
            shape = shape.addProperty(key, flags);
            // An object whose shape has left the shared tree changes it in place, so instances cannot share it.
            return shape.isShared() ? shape.getPropertyCount() - 1 : -1;
        }

        /** An assignment: {@code this.x = value}. */
        public int assign(JSPropertyKey key) {
            int slot = shape.getPropertyOffset(key);
            if (slot >= 0) {
                return slot;
            }
            return inheritsNothing(key) ? add(key, JSShape.DEFAULT_DATA) : -1;
        }

        public InstanceLayout build() {
            return new InstanceLayout(shape,
                    assigns ? chain.stream().map(PROPERTY_LAYOUT::shape).toArray(JSShape[]::new) : null);
        }

        /** A class field, which defines the property whatever the prototype chain has. */
        public int define(JSPropertyKey key) {
            int slot = shape.getPropertyOffset(key);
            return slot >= 0 ? slot : add(key, JSShape.DEFAULT_DATA);
        }

        /** A private field, which an object can get only once. */
        public int definePrivate(JSPropertyKey name) {
            return shape.getPropertyOffset(name) >= 0 ? -1 : add(name, PRIVATE_DATA);
        }

        /** The slot of an own property, or -1. */
        public int find(JSPropertyKey key) {
            return shape.getPropertyOffset(key);
        }

        /** Whether all prototypes are plain objects, so that the layout can tell whether they are still the same. */
        boolean hasChain() {
            return chain != null;
        }

        /** Whether a prototype has a property of a name. The layout only matches prototypes that do from then on. */
        boolean inherits(JSPropertyKey key) {
            if (chain == null || inheritsNothing(key)) {
                return false;
            }
            assigns = true;
            return true;
        }

        /**
         * Whether the prototype chain has no property of a name, so that an assignment adds one to the instance. The
         * layout only {@linkplain #matches matches} such prototypes from then on.
         */
        public boolean inheritsNothing(JSPropertyKey key) {
            if (chain == null) {
                return false;
            }
            for (JSObject object : chain) {
                if (PROPERTY_LAYOUT.offset(object, key) >= 0) {
                    return false;
                }
            }
            assigns = true;
            return true;
        }

        private static List<JSObject> plainChain(JSObject prototype) {
            List<JSObject> chain = new ArrayList<>();
            for (JSObject object = prototype; object != null; object = PROPERTY_LAYOUT.prototype(object)) {
                if (chain.size() == MAX_CHAIN_LENGTH || object.getClass() != JSObject.class) {
                    return null;
                }
                chain.add(object);
            }
            return chain;
        }
    }
}
