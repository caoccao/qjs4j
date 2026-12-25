/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.property.InstanceLayout;
import com.caoccao.qjs4j.core.property.JSShape;

/** Creates the object or the array of a literal with its final layout and storage of exactly the right size. */
final class LiteralCreation extends Creation {
    /** The layout of an object, or null for an array. */
    private final InstanceLayout layout;
    /** The root of the shapes of the realm whose objects get the layout, or null for an array. */
    private final JSShape root;

    /**
     * @param sources
     *            the registers of the elements, or of the property values in the order of the slots
     */
    private LiteralCreation(JSShape root, InstanceLayout layout, int[] sources) {
        super(sources);
        this.root = root;
        this.layout = layout;
    }

    /** Create the array of these numbers, which becomes its storage. */
    @Override
    public JSValue create(JSContext context, double[] elements) {
        return context.createJSArray(elements);
    }

    /**
     * Create the array or the object with these values, which become its storage.
     *
     * @return null for the code of another realm
     */
    @Override
    public JSValue create(JSContext context, JSValue base, JSValue[] elements) {
        if (layout == null) {
            return context.createJSArray(elements, true);
        }
        return root == context.getRootShape() ? layout.create(context, context.getObjectPrototype(), elements) : null;
    }

    @Override
    LiteralCreation from(int[] sources) {
        return new LiteralCreation(root, layout, sources);
    }

    /** Properties hold references. */
    @Override
    boolean takesNumbers() {
        return layout == null;
    }

    /** An array with an element for each register. */
    static LiteralCreation ofArray(int[] elements) {
        return new LiteralCreation(null, null, elements);
    }

    /**
     * An object of the realm.
     *
     * @param layout
     *            a layout with a property for each register
     */
    static LiteralCreation ofObject(JSContext context, InstanceLayout layout, int[] values) {
        return new LiteralCreation(context.getRootShape(), layout, values);
    }
}
