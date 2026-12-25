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

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;

import java.util.*;
import java.util.function.Predicate;

/**
 * Caller bindings temporarily installed on the global object for one direct eval. A local or capture of the caller is
 * bound to its {@link VarRef}, which the eval code reads and writes through, so nothing is copied back when the eval
 * ends; a var of eval code and an immutable name are bound to a value of their own.
 */
final class EvalGlobalOverlay {

    private final Set<String> absentKeys = new HashSet<>();
    private final JSObject global;
    /** The caller's bindings that a var of eval code hides, which come back when the var is deleted. */
    private final Map<String, VarRef> hiddenHomes = new HashMap<>();
    /**
     * The caller's bindings the overlay binds names to: the property of each name only mirrors its binding, which the
     * eval code reads and writes, as do the functions that capture it.
     */
    private final Map<String, VarRef> homes = new HashMap<>();
    private final Set<String> immutableNames = new HashSet<>();
    private final Map<String, JSPropertyDescriptor> savedDescriptors = new HashMap<>();
    private final Map<String, JSValue> savedGlobals = new HashMap<>();
    private final Set<String> touchedOverlayKeys = new HashSet<>();

    EvalGlobalOverlay(JSObject global) {
        this.global = global;
    }

    /**
     * Bind a name to a value of its own, which the eval code reads and writes on the overlay: that of a var of eval
     * code, which hides the binding of the caller's that the name had.
     *
     * @param name
     *            the name, or null for none
     * @param value
     *            the value
     */
    void bind(String name, JSValue value) {
        if (name == null) {
            return;
        }
        JSPropertyKey key = JSPropertyKey.fromString(name);
        JSValue overlayValue = value != null ? value : JSUndefined.INSTANCE;
        VarRef home = homes.remove(name);
        boolean immutable = immutableNames.contains(name);
        if (home == null && immutable && !hiddenHomes.containsKey(name)) {
            // A function expression's name, which only its property holds.
            home = new VarRef(global.get(key));
        }
        if (home != null) {
            hiddenHomes.put(name, home);
        }
        remember(name);
        if (immutable || global.getContext().hasEvalOverlayBinding(name)) {
            setProperty(global, key, overlayValue, JSPropertyDescriptor.DataState.All);
        } else {
            global.set(key, overlayValue);
        }
    }

    /**
     * Bind a name to a binding of the caller's, which the eval code reads and writes in place.
     *
     * @param name
     *            the name
     * @param home
     *            the binding
     */
    void bind(String name, VarRef home) {
        bind(name, home.get());
        homes.put(name, home);
        hiddenHomes.remove(name);
    }

    /**
     * Bind the vars eval code declared in a frame's function.
     *
     * @param frame
     *            the frame
     * @param inParameterList
     *            whether this is for code of the parameter list, which sees only the vars that eval code there declared
     * @param names
     *            the names to bind, without those of nearer bindings, which the vars do not hide: those a block or
     *            catch clause around the call declares, for one
     */
    void bindDynamicVariables(StackFrame frame, boolean inParameterList, Predicate<String> names) {
        Map<String, JSValue> bindings = frame.getDynamicVarBindings(inParameterList);
        if (bindings != null) {
            for (var binding : bindings.entrySet()) {
                if (names.test(binding.getKey())) {
                    bind(binding.getKey(), binding.getValue());
                }
            }
        }
    }

    /**
     * Bind a name to a value that the eval code cannot change: a function expression's name.
     *
     * @param name
     *            the name
     * @param value
     *            the value
     */
    void bindImmutable(String name, JSValue value) {
        // It takes the place of a binding that the name had.
        homes.remove(name);
        remember(name);
        makeImmutable(name, value);
    }

    /** Restore the immutable self binding while a named function evaluates its parameter defaults. */
    void bindParameterFunction(StackFrame callerFrame, JSBytecodeFunction callerBytecodeFunction) {
        if (callerBytecodeFunction == null || !callerBytecodeFunction.isOwnParameterScopeActive(callerFrame)) {
            return;
        }
        int selfLocalIndex = callerBytecodeFunction.getSelfLocalIndex();
        JSValue[] locals = callerFrame.getLocals();
        if (locals == null || selfLocalIndex < 0 || selfLocalIndex >= locals.length) {
            return;
        }
        String name = callerBytecodeFunction.getParameterScopeFunctionName();
        JSValue selfValue = locals[selfLocalIndex] != null ? locals[selfLocalIndex] : JSUndefined.INSTANCE;
        bindImmutable(name, selfValue);
    }

    /** Whether a name has been bound. */
    boolean isBound(String name) {
        return touchedOverlayKeys.contains(name);
    }

    /** Whether the name is on the overlay, from which a var that was deleted has been taken off. */
    boolean isInstalled(String name) {
        return savedGlobals.containsKey(name) || absentKeys.contains(name);
    }

    void makeImmutable(String name, JSValue value) {
        setProperty(global, JSPropertyKey.fromString(name), value == null ? JSUndefined.INSTANCE : value,
                JSPropertyDescriptor.DataState.EnumerableConfigurable);
        immutableNames.add(name);
    }

    void push(JSEvalEnvironment environment, Set<String> constants) {
        environment.setCallerBindings(homes, hiddenHomes, immutableNames, constants);
        global.getContext().pushEvalOverlay(savedGlobals, savedDescriptors, absentKeys, environment, constants);
    }

    private void remember(String name) {
        if (touchedOverlayKeys.add(name)) {
            JSPropertyKey key = JSPropertyKey.fromString(name);
            if (global.has(key)) {
                savedGlobals.put(name, global.get(key));
                JSPropertyDescriptor descriptor = global.getOwnPropertyDescriptor(key);
                if (descriptor != null) {
                    savedDescriptors.put(name, descriptor);
                }
            } else {
                absentKeys.add(name);
            }
        }
    }

    void restore(Set<String> retainedVars, JSContext caller) {
        for (String name : immutableNames) {
            if (name != null && !name.isEmpty()) {
                // A global var stays, as it is not configurable. That is no error, also when the caller is strict.
                global.delete(JSPropertyKey.fromString(name), false);
            }
        }
        for (var entry : savedGlobals.entrySet()) {
            String name = entry.getKey();
            if (retainedVars != null && retainedVars.contains(name) && !caller.hasGlobalLexDeclaration(name)) {
                continue;
            }
            JSPropertyKey key = JSPropertyKey.fromString(name);
            JSPropertyDescriptor descriptor = savedDescriptors.get(name);
            if (descriptor == null) {
                global.set(key, entry.getValue());
            } else {
                if (descriptor.isDataDescriptor()) {
                    descriptor.setValue(entry.getValue());
                }
                global.defineProperty(key, descriptor);
            }
        }
        for (String name : absentKeys) {
            global.delete(JSPropertyKey.fromString(name));
        }
    }

    /** Give an overlaid name another value. A global var, which is not configurable, keeps its attributes. */
    static void setProperty(JSObject global, JSPropertyKey key, JSValue value,
            JSPropertyDescriptor.DataState attributes) {
        JSPropertyDescriptor current = global.getOwnPropertyDescriptor(key);
        if (current != null && !current.isConfigurable() && current.isDataDescriptor() && current.isWritable()) {
            global.set(key, value);
        } else {
            global.defineProperty(key, value, attributes);
        }
    }
}
