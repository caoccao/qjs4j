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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.property.InstanceLayout;
import com.caoccao.qjs4j.core.property.JSShape;

/**
 * Creates the object of a literal with at least one integer as a key, such as <code>{0: x, name: y}</code>. It is a
 * class of its own, because the code for {@link LiteralCreation} is a large part of the work for a small object.
 */
final class ElementsCreation extends Creation {
    /** For each source, the index of the element that it is, or -1 for a property with a name. */
    private final int[] indices;
    /** The layout of the properties with names. */
    private final InstanceLayout layout;
    private final int nameCount;
    /** The root of the shapes of the realm whose objects get the layout. */
    private final JSShape root;

    /**
     * @param sources
     *            the registers of the property values, those of the named ones in the order of the slots
     */
    ElementsCreation(JSShape root, InstanceLayout layout, int[] indices, int[] sources) {
        super(sources);
        this.root = root;
        this.layout = layout;
        this.indices = indices;
        int count = 0;
        for (int index : indices) {
            count += index < 0 ? 1 : 0;
        }
        nameCount = count;
    }

    @Override
    public JSValue create(JSContext context, JSValue base, JSValue[] elements) {
        if (root != context.getRootShape()) {
            return null;
        }
        JSValue[] values = nameCount == 0 ? JSValue.NO_ARGS : new JSValue[nameCount];
        int count = 0;
        for (int i = 0; i < indices.length; i++) {
            if (indices[i] < 0) {
                values[count++] = elements[i];
            }
        }
        JSObject object = layout.create(context, context.getObjectPrototype(), values);
        for (int i = 0; i < indices.length; i++) {
            if (indices[i] >= 0) {
                object.storeElement(indices[i], elements[i]);
            }
        }
        return object;
    }

    @Override
    ElementsCreation from(int[] sources) {
        return new ElementsCreation(root, layout, indices, sources);
    }
}
