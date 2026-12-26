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
 * Creates the instance of a class whose constructors are a part of the plan, with its final layout and storage of
 * exactly the right size.
 */
final class InstanceCreation extends Creation {
    private final InstanceLayout layout;
    /** The root of the shapes of the realm whose objects get the layout. */
    private final JSShape root;

    /**
     * @param layout
     *            a layout with a property for each register
     */
    InstanceCreation(JSShape root, InstanceLayout layout, int[] sources) {
        super(sources);
        this.root = root;
        this.layout = layout;
    }

    /**
     * @param base
     *            the prototype of the instances
     * @return null for the code of another realm
     */
    @Override
    public JSValue create(JSContext context, JSValue base, JSValue[] elements) {
        return root == context.getRootShape() ? layout.create(context, (JSObject) base, elements) : null;
    }

    @Override
    InstanceCreation from(int[] sources) {
        return new InstanceCreation(root, layout, sources);
    }
}
