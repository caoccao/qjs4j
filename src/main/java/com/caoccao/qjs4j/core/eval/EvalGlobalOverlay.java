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
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;

import java.util.*;

/**
 * Caller bindings temporarily installed on the global object for one direct eval. A local or capture of the caller is
 * bound to its {@link VarRef}, which the eval code reads and writes through, so nothing is copied back when the eval
 * ends; a with object's property, a var of eval code and an immutable name are bound to a value of their own.
 */
final class EvalGlobalOverlay {

    private final Set<String> absentKeys = new HashSet<>();
    private final JSObject global;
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
     * Bind a name to a value of its own, which the eval code reads and writes on the overlay.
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
        homes.remove(name);
        remember(name);
        JSPropertyKey key = JSPropertyKey.fromString(name);
        JSValue overlayValue = value != null ? value : JSUndefined.INSTANCE;
        if (global.getContext().hasEvalOverlayBinding(name)) {
            JSPropertyDescriptor current = global.getOwnPropertyDescriptor(key);
            if (current != null && !current.isConfigurable() && current.isDataDescriptor() && current.isWritable()) {
                // A global var keeps its descriptor when a nested eval overlays its value.
                global.set(key, overlayValue);
            } else {
                global.createDataProperty(key, overlayValue);
            }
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
    }

    /**
     * Bind the vars eval code declared in a frame's function.
     *
     * @param frame
     *            the frame
     * @param nearerNames
     *            the names of nearer bindings, which the vars do not hide: those a block or catch clause around the
     *            call declares, for one
     */
    void bindDynamicVariables(StackFrame frame, Set<String> nearerNames) {
        Map<String, JSValue> bindings = frame.getDynamicVarBindings();
        if (bindings != null) {
            for (var entry : bindings.entrySet()) {
                if (!nearerNames.contains(entry.getKey())) {
                    bind(entry.getKey(), entry.getValue());
                }
            }
        }
    }

    /**
     * Bind the locals of an enclosing frame that are in scope.
     *
     * @param frame
     *            the frame
     * @param scope
     *            its locals that are in scope
     * @param localVarNameSet
     *            the names bound already, by the eval's caller
     */
    void bindFrameLocals(StackFrame frame, DirectEvalScope scope, Set<String> localVarNameSet) {
        if (frame == null || !(frame.getFunction() instanceof JSBytecodeFunction lexicalBytecodeFunction)) {
            return;
        }
        String[] lexicalLocalVarNames = lexicalBytecodeFunction.getBytecode().getLocalVarNames();
        JSValue[] lexicalLocals = frame.getLocals();
        if (lexicalLocalVarNames == null || lexicalLocals == null) {
            return;
        }
        for (int localIndex : scope.getLocalIndexes()) {
            String localName = lexicalLocalVarNames[localIndex];
            if (localName == null || localName.startsWith("#")) {
                continue;
            }
            if (localVarNameSet != null && localVarNameSet.contains(localName)) {
                continue;
            }
            if (touchedOverlayKeys.contains(localName)) {
                continue;
            }
            if (global.getContext().hasEvalOverlayBinding(localName)) {
                continue;
            }
            JSValue lexicalValue = lexicalLocals[localIndex];
            if (lexicalValue instanceof JSSymbol symbolValue
                    && "UninitializedMarker".equals(symbolValue.getDescription())) {
                continue;
            }
            bind(localName,
                    scope.isInParameterList()
                            ? frame.getOrCreateParameterVarRef(localIndex)
                            : frame.getOrCreateLocalVarRef(localIndex));
        }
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
        remember(name);
        homes.remove(name);
        makeImmutable(name, selfValue);
    }

    /** The names bound so far, nearest first. */
    Set<String> boundNames() {
        return touchedOverlayKeys;
    }

    /** The caller's bindings the overlay binds names to, by name; see {@link #bind(String, VarRef)}. */
    Map<String, VarRef> homes() {
        return homes;
    }

    void makeImmutable(String name, JSValue value) {
        global.defineProperty(JSPropertyKey.fromString(name), value == null ? JSUndefined.INSTANCE : value,
                JSPropertyDescriptor.DataState.EnumerableConfigurable);
        immutableNames.add(name);
    }

    void push(JSEvalEnvironment environment, Set<String> constants) {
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
                global.delete(JSPropertyKey.fromString(name));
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

}
