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
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.property.CachedLayout;
import com.caoccao.qjs4j.core.property.JSShape;

import java.util.ArrayList;
import java.util.List;

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

/**
 * A private field that the steps of a plan read, in the form of a pure callback, or store. An object without the field,
 * or with a method or an accessor under the name, leaves the iteration to the interpreter.
 * <p>
 * It remembers the first layouts of the objects, from which the generated code makes constants. No script can change
 * what it finds, so unlike the cache of a property it can add to them at any time.
 */
public final class PrivateField implements JSNativeCallback.Pure {
    private static final int MAX_LAYOUTS = 4;
    /** The layouts of the objects so far. Their fields can be replaced. */
    private final ArrayList<CachedLayout> layouts = new ArrayList<>();
    /** The private name of one evaluation of a class. */
    private final JSSymbol name;

    public PrivateField(JSSymbol name) {
        this.name = name;
    }

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        int slot = findSlot(receiver);
        if (slot >= 0) {
            return PROPERTY_LAYOUT.read((JSObject) receiver, slot);
        }
        // A private method cannot be replaced.
        return receiver instanceof JSObject object ? PROPERTY_LAYOUT.accessPrivateField(object, name, null) : null;
    }

    /** Where an object has the field for a store, or -1. */
    public int findSlot(JSValue receiver) {
        for (int i = 0; i < layouts.size(); i++) {
            CachedLayout layout = layouts.get(i);
            if (CachedLayout.matches(receiver, layout.type(), layout.shape(), layout.version())) {
                return layout.offset();
            }
        }
        if (!(receiver instanceof JSObject object)) {
            return -1;
        }
        int slot = PROPERTY_LAYOUT.findWritable(object, name);
        if (slot >= 0 && layouts.size() < MAX_LAYOUTS) {
            JSShape shape = PROPERTY_LAYOUT.namedShape(object);
            if (shape != null) {
                layouts.add(new CachedLayout(JSObject.class, shape,
                        shape.isShared() ? CachedLayout.FIXED : shape.getVersion(), slot, false));
            }
        }
        return slot;
    }

    /** The layouts so far. */
    public List<CachedLayout> getLayouts() {
        return new ArrayList<>(layouts);
    }
}
