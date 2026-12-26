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
package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;

/**
 * A module namespace exotic object (ES2024 10.4.6): its string-keyed properties are the variables that a module
 * exports, which may be another module's, so a read finds the variable's value at that time.
 */
public final class JSImportNamespaceObject extends JSModuleNamespace {
    private final SortedMap<String, VarRef> exports;

    /**
     * @param exports
     *            the exported variables by name, in the order of the names' code units
     */
    public JSImportNamespaceObject(JSContext context, SortedMap<String, VarRef> exports) {
        super(context);
        this.exports = exports;
        setPrototype(null);
        definePropertyInternal(JSPropertyKey.SYMBOL_TO_STRING_TAG,
                JSPropertyDescriptor.dataDescriptor(new JSString("Module"), JSPropertyDescriptor.DataState.None));
        preventExtensions();
    }

    @Override
    public boolean defineProperty(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        if (key.isSymbol()) {
            return super.defineProperty(key, descriptor);
        }
        JSPropertyDescriptor current = getOwnPropertyDescriptorRaw(key);
        return current != null && descriptor.acceptsDataAttributes(JSPropertyDescriptor.DataState.EnumerableWritable)
                && (!descriptor.hasValue() || sameValue(descriptor.getValue(), current.getValue()));
    }

    @Override
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        if (key.isSymbol()) {
            return super.delete(key, throwOnFailure);
        }
        if (findVariable(key) == null) {
            return true;
        }
        if (throwOnFailure) {
            context.getRunningContext()
                    .throwTypeError("Cannot delete property '" + key.toPropertyString() + "' of [object Module]");
        }
        return false;
    }

    @Override
    public JSPropertyKey[] enumerableKeys() {
        List<JSPropertyKey> keys = new ArrayList<>(exports.size());
        for (Map.Entry<String, VarRef> export : exports.entrySet()) {
            if (isUninitialized(export.getValue(), "Cannot access '" + export.getKey() + "' before initialization")) {
                return new JSPropertyKey[0];
            }
            keys.add(JSPropertyKey.fromString(export.getKey()));
        }
        return keys.toArray(new JSPropertyKey[0]);
    }

    /** The variable that a property is, or null when the module exports nothing of the name. */
    private VarRef findVariable(JSPropertyKey key) {
        return key.isSymbol() ? null : exports.get(key.toPropertyString());
    }

    @Override
    protected JSPropertyDescriptor getOwnPropertyDescriptorRaw(JSPropertyKey key) {
        VarRef variable = findVariable(key);
        if (variable == null) {
            return super.getOwnPropertyDescriptorRaw(key);
        }
        return isUninitialized(variable, key.toPropertyString() + " is not defined")
                ? null
                : JSPropertyDescriptor.dataDescriptor(variable.get(),
                        JSPropertyDescriptor.DataState.EnumerableWritable);
    }

    @Override
    public List<JSPropertyKey> getOwnPropertyKeys() {
        List<JSPropertyKey> keys = new ArrayList<>(exports.size() + 1);
        exports.keySet().forEach(name -> keys.add(JSPropertyKey.fromString(name)));
        keys.addAll(super.getOwnPropertyKeys());
        return keys;
    }

    @Override
    protected boolean has(JSPropertyKey key, int depth) {
        return findVariable(key) != null || super.has(key, depth);
    }

    @Override
    public boolean hasOwnProperty(JSPropertyKey key) {
        VarRef variable = findVariable(key);
        return variable == null
                ? super.hasOwnProperty(key)
                : !isUninitialized(variable, key.toPropertyString() + " is not defined");
    }

    @Override
    protected boolean interceptsPropertyLookup(JSPropertyKey key) {
        // An export exists for [[HasProperty]] before its variable has a value, unlike for [[GetOwnProperty]].
        return findVariable(key) != null;
    }

    /** Whether a variable is in its temporal dead zone, which leaves a ReferenceError pending. */
    private boolean isUninitialized(VarRef variable, String message) {
        if (variable.get() != VirtualMachine.UNINITIALIZED_MARKER) {
            return false;
        }
        context.getRunningContext().throwReferenceError(message);
        return true;
    }

    @Override
    protected JSValue lookupOwnForGet(JSPropertyKey key, JSValue receiver) {
        VarRef variable = findVariable(key);
        if (variable == null) {
            return super.lookupOwnForGet(key, receiver);
        }
        return isUninitialized(variable, "Cannot access '" + key.toPropertyString() + "' before initialization")
                ? JSUndefined.INSTANCE
                : variable.get();
    }
}
