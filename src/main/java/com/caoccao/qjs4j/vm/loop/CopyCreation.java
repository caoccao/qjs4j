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
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.property.CopyLayout;
import com.caoccao.qjs4j.core.property.JSShape;

import java.util.Arrays;
import java.util.List;

/**
 * Creates the object of a literal that copies the properties of other objects, such as
 * <code>{...state, count: 1}</code>, or that of a rest pattern. It remembers the layouts for the first shapes of the
 * sources, like a polymorphic inline cache. The generated code of a plan has those that it knew at the time as
 * constants.
 */
public final class CopyCreation extends Creation {
    /** The names that the first source leaves out, or null. */
    private final JSShape excluded;
    /** The name of the property that each source register holds, or null for an object to copy. */
    private final JSPropertyKey[] keys;
    private final Layouts layouts;
    /** The root of the shapes of the realm for which the plan was made. */
    private final JSShape root;

    CopyCreation(JSShape root, JSPropertyKey[] keys, JSShape excluded, int[] sources) {
        this(root, keys, excluded, sources, new Layouts());
    }

    private CopyCreation(JSShape root, JSPropertyKey[] keys, JSShape excluded, int[] sources, Layouts layouts) {
        super(sources);
        this.root = root;
        this.keys = keys;
        this.excluded = excluded;
        this.layouts = layouts;
    }

    /**
     * Create the object from its shape and the value of each slot, which it takes over.
     *
     * @return null for the code of another realm
     */
    public JSValue create(JSContext context, JSShape shape, JSValue[] values) {
        return root == context.getRootShape() ? CopyLayout.create(context, shape, values) : null;
    }

    @Override
    public JSValue create(JSContext context, JSValue base, JSValue[] elements) {
        for (CopyLayout layout : layouts.known) {
            if (layout.matches(elements)) {
                return root == context.getRootShape() ? layout.create(context, elements) : null;
            }
        }
        return createOther(context, elements);
    }

    /** Create an object with a layout that is not known. */
    private JSValue createOther(JSContext context, JSValue[] elements) {
        if (root != context.getRootShape()) {
            return null;
        }
        if (layouts.known.length < Layouts.MAX_LAYOUTS) {
            CopyLayout layout = CopyLayout.of(context, keys, excluded, elements);
            if (layout != null) {
                layouts.add(layout);
                return layout.create(context, elements);
            }
        }
        JSObject object = context.createJSObject();
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] != null) {
                object.defineProperty(keys[i], elements[i], JSPropertyDescriptor.DataState.All);
            } else if (elements[i] instanceof JSObject source) {
                if (!object.copyProperties(source, i == 0 ? excluded : null, false)) {
                    return null;
                }
            } else if (!CopyLayout.isEmpty(elements[i])) {
                return null;
            }
        }
        return object;
    }

    @Override
    CopyCreation from(int[] sources) {
        return new CopyCreation(root, keys, excluded, sources, layouts);
    }

    /** The layouts so far. */
    public List<CopyLayout> layouts() {
        return List.of(layouts.known);
    }

    /** What all forms of one creation have learned. */
    private static final class Layouts {
        static final int MAX_LAYOUTS = 4;
        CopyLayout[] known = new CopyLayout[0];

        void add(CopyLayout layout) {
            known = Arrays.copyOf(known, known.length + 1);
            known[known.length - 1] = layout;
        }
    }

    /**
     * Checks that a literal can copy the properties of a value without running script, in the form of a pure callback.
     * It is a class of its own, because HotSpot compiles a method that several kinds of loops share for all of them.
     */
    enum SourceCheck implements JSNativeCallback.Pure {
        INSTANCE;

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return CopyLayout.isCopyable(receiver) ? receiver : null;
        }
    }
}
