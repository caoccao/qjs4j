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

/**
 * An object or an array that a {@link GeneralValueLoop} creates from registers, in one step. It gets its final layout
 * and storage of exactly the right size. V8 folds the allocations of an object that is still being built in the same
 * way.
 */
public final class LiteralCreation {
    /** The layout of an object, or null for an array. */
    private final InstanceLayout layout;
    /** The root of the shapes of the realm whose objects get the layout, or null for an array. */
    private final JSShape root;
    /** The registers of the elements, or of the property values in the order of the slots. */
    private final int[] sources;

    private LiteralCreation(JSShape root, InstanceLayout layout, int[] sources) {
        this.root = root;
        this.layout = layout;
        this.sources = sources;
    }

    /**
     * @param unboxed
     *            whether to take the elements from the unboxed numbers
     * @return null for the code of another realm
     */
    JSValue create(JSContext context, boolean unboxed, double[] numbers, JSValue[] values) {
        int[] sources = this.sources;
        if (unboxed) {
            double[] elements = new double[sources.length];
            for (int i = 0; i < elements.length; i++) {
                elements[i] = numbers[sources[i]];
            }
            return create(context, elements);
        }
        JSValue[] elements = new JSValue[sources.length];
        for (int i = 0; i < elements.length; i++) {
            elements[i] = values[sources[i]];
        }
        return create(context, elements);
    }

    /** Create the array of these numbers, which becomes its storage. */
    public JSValue create(JSContext context, double[] elements) {
        return context.createJSArray(elements);
    }

    /**
     * Create the array or the object with these values, which become its storage.
     *
     * @return null for the code of another realm
     */
    public JSValue create(JSContext context, JSValue[] elements) {
        if (layout == null) {
            return context.createJSArray(elements, true);
        }
        return root == context.getRootShape() ? layout.create(context, context.getObjectPrototype(), elements) : null;
    }

    /** The same creation with the registers that the plan has for the values in the end. */
    LiteralCreation from(int[] sources) {
        return new LiteralCreation(root, layout, sources);
    }

    /** The register of each value. */
    public int[] sources() {
        return sources;
    }

    /** Whether the elements can be unboxed numbers. Properties hold references. */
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
