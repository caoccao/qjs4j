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
package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.vm.VarRef;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/** A module of a realm (ES2024 16.2.1.5): one with source text, or one whose only export the engine makes. */
abstract sealed class ModuleRecord permits SourceTextModule, SyntheticModule {
    final JSContext context;
    private JSDeferredModuleNamespace deferredNamespace;
    private JSImportNamespaceObject namespace;
    /** The key that the host's module loader resolved, or the name that the host gave to source it evaluates. */
    final String specifier;

    ModuleRecord(JSContext context, String specifier) {
        this.context = context;
        this.specifier = specifier;
    }

    /**
     * Add the names that the module may export (ES2024 GetExportedNames). {@link #resolveExport} tells which of them it
     * does: not one that two {@code export *} provide differently, nor the {@code default} of another module.
     *
     * @param names
     *            the names so far
     * @param visited
     *            the modules whose names are among them already
     */
    abstract void collectExportedNames(Set<String> names, Set<ModuleRecord> visited);

    /** The namespace that evaluates the module when it is first used. */
    final JSDeferredModuleNamespace getDeferredNamespace() {
        if (deferredNamespace == null) {
            deferredNamespace = new JSDeferredModuleNamespace(context, this);
        }
        return deferredNamespace;
    }

    /** The namespace of the module, whose names resolve once the modules it names are loaded. */
    final JSImportNamespaceObject getNamespace() {
        if (namespace == null) {
            SortedMap<String, VarRef> exports = new TreeMap<>();
            // A module can export its own namespace.
            namespace = new JSImportNamespaceObject(context, exports);
            Set<String> names = new LinkedHashSet<>();
            collectExportedNames(names, new HashSet<>());
            for (String name : names) {
                ResolvedBinding export = resolveExport(name, new HashSet<>());
                if (export != null && export != ResolvedBinding.AMBIGUOUS) {
                    exports.put(name, export.getVariable());
                }
            }
        }
        return namespace;
    }

    abstract VarRef getVariable(String name);

    /**
     * Find the variable that an exported name is (ES2024 ResolveExport).
     *
     * @param resolveSet
     *            the requests in progress, which end a circular one
     * @return the variable; null when nothing provides the name, or {@link ResolvedBinding#AMBIGUOUS} when two
     *         {@code export *} provide different variables
     */
    abstract ResolvedBinding resolveExport(String name, Set<ResolvedBinding> resolveSet);
}
