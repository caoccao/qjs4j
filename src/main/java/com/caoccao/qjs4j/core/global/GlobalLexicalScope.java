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

package com.caoccao.qjs4j.core.global;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSValue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The realm's global lexical environment, and the declaration tables that GlobalDeclarationInstantiation checks
 * against.
 * <p>
 * Following QuickJS's {@code global_var_obj} pattern: {@code let}, {@code const} and {@code class} at the top level of
 * a script do not become properties of the global object, so they live here instead; {@code var} and function
 * declarations do become properties, and only their names are tracked, so a later script's {@code let} of the same name
 * can be rejected.
 * <p>
 * A plain state holder with no reference back to the context. {@link JSContext} keeps the public accessors the VM and
 * {@code JSGlobalObject} already call and delegates to this class.
 */
public final class GlobalLexicalScope {
    /**
     * The value a {@code let}/{@code const} binding holds between its declaration being registered and its initializer
     * running — the temporal dead zone, as a value.
     */
    private static final JSValue UNINITIALIZED = new JSSymbol("GlobalLexicalUninitialized");
    private boolean activeFunctionBindingConfigurable;
    private Set<String> activeFunctionBindingInitializations;
    private final Set<String> constDeclarations = new HashSet<>();
    /**
     * Advanced whenever a name gains a binding here. A cache that found a name on the global object rather than here
     * holds the epoch it looked in, and the name can only have gained a binding since if the epoch has moved.
     */
    private int epoch;
    /**
     * The bindings, each a cell that keeps its identity for the life of the realm, so a cache can hold the cell and
     * read or write the binding without a lookup.
     */
    private final Map<String, Binding> lexicalBindings = new HashMap<>();
    private final Set<String> lexicalDeclarations = new HashSet<>();
    private final Set<String> varDeclarations = new HashSet<>();

    public GlobalLexicalScope() {
        activeFunctionBindingConfigurable = false;
        activeFunctionBindingInitializations = null;
    }

    /**
     * Drop everything this holds.
     * <p>
     * Called from {@link JSContext#close()}: a closed context must own nothing, and the binding tables reach every
     * value a script bound at the top level.
     */
    public void clear() {
        // A global variable cache of a function that outlives the realm still holds its binding's cell.
        for (Binding binding : lexicalBindings.values()) {
            binding.value = UNINITIALIZED;
        }
        lexicalBindings.clear();
        epoch++;
        constDeclarations.clear();
        lexicalDeclarations.clear();
        varDeclarations.clear();
        activeFunctionBindingInitializations = null;
    }

    public boolean consumeFunctionBindingInitialization(String name) {
        return activeFunctionBindingInitializations != null && activeFunctionBindingInitializations.remove(name);
    }

    /**
     * Register the declarations of a top-level script, after GlobalDeclarationInstantiation's checks have passed.
     * <p>
     * Each {@code let}/{@code const} name starts in the temporal dead zone, and an existing cell keeps its value when
     * its declaration is registered.
     *
     * @param newConstDeclarations
     *            the {@code const} names
     * @param newLexicalDeclarations
     *            the {@code let}, {@code const} and {@code class} names
     * @param newVarDeclarations
     *            the {@code var} and function names
     */
    public void declareScriptGlobals(Set<String> newConstDeclarations, Set<String> newLexicalDeclarations,
            Set<String> newVarDeclarations) {
        constDeclarations.addAll(newConstDeclarations);
        lexicalDeclarations.addAll(newLexicalDeclarations);
        varDeclarations.addAll(newVarDeclarations);
        for (String lexicalName : newLexicalDeclarations) {
            Binding binding = lexicalBindings.get(lexicalName);
            if (binding == null) {
                lexicalBindings.put(lexicalName,
                        new Binding(UNINITIALIZED, newConstDeclarations.contains(lexicalName)));
                epoch++;
            } else if (newConstDeclarations.contains(lexicalName)) {
                binding.constant = true;
            }
        }
    }

    /**
     * The binding cell of a name, which a cache may keep, or null when the name has no binding here.
     *
     * @param name
     *            the name
     * @return the cell, or null
     */
    public Binding getBinding(String name) {
        return lexicalBindings.get(name);
    }

    public Set<String> getBindingNames() {
        return new HashSet<>(lexicalBindings.keySet());
    }

    public int getEpoch() {
        return epoch;
    }

    public boolean hasConstDeclaration(String name) {
        return constDeclarations.contains(name);
    }

    public boolean hasLexicalBinding(String name) {
        return lexicalBindings.containsKey(name);
    }

    public boolean hasLexicalDeclaration(String name) {
        return lexicalDeclarations.contains(name);
    }

    public boolean hasVarDeclaration(String name) {
        return varDeclarations.contains(name);
    }

    public boolean isActiveFunctionBindingConfigurable() {
        return activeFunctionBindingConfigurable;
    }

    public boolean isBindingInitialized(String name) {
        Binding binding = lexicalBindings.get(name);
        return binding != null && binding.value != UNINITIALIZED;
    }

    /**
     * The binding's stored value in one lookup: null when there is no binding by this name, and a value
     * {@link #isUninitialized} recognizes while it is in its temporal dead zone.
     */
    public JSValue readBinding(String name) {
        Binding binding = lexicalBindings.get(name);
        return binding != null ? binding.value : null;
    }

    public void setFunctionBindingInitializations(Set<String> functionNames, boolean configurable) {
        activeFunctionBindingConfigurable = configurable;
        activeFunctionBindingInitializations = functionNames;
    }

    public void writeBinding(String name, JSValue value) {
        Binding binding = lexicalBindings.get(name);
        if (binding == null) {
            lexicalBindings.put(name, new Binding(value, hasConstDeclaration(name)));
            epoch++;
        } else {
            binding.value = value;
        }
    }

    /**
     * Whether a value {@link #readBinding} returned marks a binding still in its temporal dead zone.
     */
    public static boolean isUninitialized(JSValue value) {
        return value == UNINITIALIZED;
    }

    /**
     * A global lexical binding: the slot a {@code let}, {@code const} or {@code class} declared at the top level of a
     * script lives in.
     */
    public static final class Binding {
        private boolean constant;
        private JSValue value;

        private Binding(JSValue value, boolean constant) {
            this.constant = constant;
            this.value = value;
        }

        public boolean assign(JSValue newValue) {
            if (!isAssignable()) {
                return false;
            }
            value = newValue;
            return true;
        }

        public JSValue getInitializedValue() {
            return value == UNINITIALIZED ? null : value;
        }

        /** Whether an assignment succeeds: the binding is neither a constant nor in its temporal dead zone. */
        public boolean isAssignable() {
            return !constant && value != UNINITIALIZED;
        }
    }
}
