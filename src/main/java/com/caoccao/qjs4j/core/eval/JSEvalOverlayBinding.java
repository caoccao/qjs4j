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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;

import java.util.Map;

/**
 * One caller binding a direct eval exposes to the code in its lexical environment. While that eval runs, the binding is
 * a property of the global object. When a later eval, one this code cannot see, overlays the same name, the property
 * becomes that eval's and the binding's value lives in the saved globals the later overlay restores when it ends. Reads
 * and writes go to whichever of the two currently holds the value, so a function defined in an outer eval still reaches
 * the outer caller's local while an inner eval shadows the name. A binding of the caller's that the overlay shares, a
 * local or a capture, is read and written in place, the property only mirroring it.
 */
public final class JSEvalOverlayBinding {
    private final boolean constant;
    private final JSContext context;
    private final Map<String, JSValue> displaced;
    /** Whether the binding is a function expression's name, which sloppy code can assign without any effect. */
    private final boolean functionName;
    /**
     * The caller's binding itself, which the property only mirrors: the functions that capture it read and write it in
     * place, and so does a function an earlier eval created. Null for a binding the overlay holds on its own.
     */
    private final VarRef home;
    private final String name;

    public JSEvalOverlayBinding(JSContext context, String name, Map<String, JSValue> displaced, boolean constant,
            boolean functionName, VarRef home) {
        this.context = context;
        this.name = name;
        this.displaced = displaced;
        this.constant = constant;
        this.functionName = functionName;
        this.home = home;
    }

    /** The current value, or null when the name has none: it was absent from the global object when overlaid. */
    public JSValue get() {
        if (home != null) {
            return home.get();
        }
        if (displaced != null) {
            return displaced.get(name);
        }
        JSObject global = context.getGlobalObject();
        JSPropertyKey key = JSPropertyKey.fromString(name);
        JSValue value = global.get(key);
        return !(value instanceof JSUndefined) || global.has(key) ? value : null;
    }

    /** Whether a later overlay holds the global property, so the value lives in its saved globals. */
    public boolean isDisplaced() {
        return displaced != null;
    }

    /** An object whose property {@code name} reads and writes this binding, for a reference resolved later. */
    public JSObject referenceBase() {
        // A constant or a binding in its temporal dead zone is the caller's local, which has a home. A function
        // expression's name must not be taken for a global variable of the same name.
        if (home == null && displaced == null && !functionName) {
            return context.getGlobalObject();
        }
        JSNativeFunction getter = new JSNativeFunction(context, "get " + name, 0, (ctx, thisArg, args) -> {
            JSValue value = get();
            if (VirtualMachine.isUninitializedMarker(value)) {
                return uninitializedReference();
            }
            return value == null ? JSUndefined.INSTANCE : value;
        });
        getter.initializePrototypeChain(context);
        JSNativeFunction setter = new JSNativeFunction(context, "set " + name, 1, (ctx, thisArg, args) -> {
            set(JSValue.argumentOrUndefined(args, 0));
            return JSUndefined.INSTANCE;
        });
        setter.initializePrototypeChain(context);
        JSPropertyDescriptor descriptor = new JSPropertyDescriptor();
        descriptor.setGetter(getter);
        descriptor.setSetter(setter);
        descriptor.setEnumerable(true);
        descriptor.setConfigurable(true);
        JSObject holder = context.createJSObject();
        holder.defineProperty(JSPropertyKey.fromString(name), descriptor);
        return holder;
    }

    /**
     * Store the value where the binding currently lives. A displaced write lands in the later overlay's saved globals,
     * returns to the global object when that overlay ends, and reaches the caller's local when its own eval ends.
     */
    public void set(JSValue value) {
        // A binding in its temporal dead zone rejects the assignment before anything else, a constant's included.
        if (VirtualMachine.isUninitializedMarker(get())) {
            uninitializedReference();
            return;
        }
        if (constant || functionName) {
            // A const always throws; a named function expression's immutable name only throws in strict code.
            if (constant || context.isStrictMode()) {
                context.throwTypeError("Assignment to constant variable.");
            }
            return;
        }
        if (home != null) {
            home.set(value);
        }
        if (displaced != null) {
            displaced.put(name, value);
        } else {
            context.setInBareVariableAssignment(true);
            try {
                context.getGlobalObject().set(JSPropertyKey.fromString(name), value);
            } finally {
                context.setInBareVariableAssignment(false);
            }
        }
    }

    private JSValue uninitializedReference() {
        return context.throwReferenceError("Cannot access '" + name + "' before initialization");
    }
}
