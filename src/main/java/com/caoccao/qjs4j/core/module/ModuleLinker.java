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

import com.caoccao.qjs4j.compilation.ast.ModuleEntries;
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSError;
import com.caoccao.qjs4j.exceptions.JSException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Links a graph of loaded modules (ES2024 16.2.1.6.1.1): resolves every name that a module asks another one for, and
 * creates the variables and the functions of all of them, before the first statement of any runs. A graph that asks for
 * a name nothing provides never begins to be evaluated, and in a cycle a module can call the functions of one that has
 * not been evaluated yet.
 */
final class ModuleLinker {
    private static final Set<String> MODULE_TYPES = Set.of("bytes", "json", "text");
    private final JSContext context;

    private final ModuleLoader loader;

    ModuleLinker(JSContext context, ModuleLoader loader) {
        this.context = context;
        this.loader = loader;
    }

    private void collectUnlinked(ModuleRecord module, List<SourceTextModule> modules, Set<ModuleRecord> visited) {
        if (module instanceof SourceTextModule sourceModule && sourceModule.status == SourceTextModule.Status.UNLINKED
                && visited.add(module)) {
            sourceModule.dependencies.values().forEach(dependency -> collectUnlinked(dependency, modules, visited));
            modules.add(sourceModule);
        }
    }

    /**
     * Create the error for a declaration that cannot be linked, at the declaration. A location is an offset into some
     * source, so the error has the name of the source as well.
     *
     * @param root
     *            the module whose graph is linked, whose errors do not say which module they are in
     * @param module
     *            the module of the declaration
     * @param location
     *            where the declaration writes what cannot be linked
     * @param typeError
     *            true for a module that cannot be loaded, false for one that does not provide what is asked of it
     */
    JSException createError(String message, ModuleRecord root, ModuleRecord module, SourceLocation location,
            boolean typeError) {
        String located = module == root
                ? message
                : message + " (imported by " + module.specifier + ":" + location.line() + ":" + location.column() + ")";
        JSError error = typeError
                ? context.throwTypeError(located, location)
                : context.throwSyntaxError(located, location);
        error.setSourceName(module.specifier);
        return loader.createException(error);
    }

    /**
     * Link a module, and those it names that are not linked yet.
     *
     * @throws JSException
     *             when a declaration asks for a name that nothing provides, or for an attribute the engine does not
     *             know
     */
    void link(SourceTextModule root) {
        List<SourceTextModule> modules = new ArrayList<>();
        collectUnlinked(root, modules, new HashSet<>());
        modules.forEach(module -> resolveNames(root, module));
        modules.forEach(module -> requireSupportedAttributes(root, module));
        boolean linked = false;
        try {
            modules.forEach(SourceTextModule::createVariables);
            modules.forEach(SourceTextModule::importVariables);
            modules.forEach(SourceTextModule::instantiateFunctions);
            linked = true;
        } finally {
            if (!linked) {
                loader.addInterrupted(modules);
            }
        }
    }

    /**
     * Require that the engine knows the attributes of an import (ES2024 16.2.1.7 HostGetSupportedImportAttributes).
     */
    void requireSupportedAttributes(Map<String, String> attributes) {
        Map.Entry<String, String> unsupported = findUnsupportedAttribute(attributes);
        if (unsupported != null) {
            throw loader.createException(context.throwTypeError(describeUnsupportedAttribute(unsupported)));
        }
    }

    private void requireSupportedAttributes(SourceTextModule root, SourceTextModule module) {
        for (ModuleEntries.Request request : module.entries.requests()) {
            Map.Entry<String, String> unsupported = findUnsupportedAttribute(request.attributes());
            if (unsupported != null) {
                throw createError(describeUnsupportedAttribute(unsupported), root, module, request.location(), true);
            }
        }
    }

    private void resolveName(SourceTextModule root, SourceTextModule module, Name name) {
        ResolvedBinding export = module.resolve(name.request, name.importedName, new HashSet<>());
        if (export != null && export != ResolvedBinding.AMBIGUOUS) {
            return;
        }
        String message;
        if (export != null) {
            message = "The requested module '" + name.request.specifier()
                    + "' contains conflicting star exports for name '" + name.importedName + "'";
        } else if (module.dependencies.get(name.request) instanceof SyntheticModule synthetic) {
            message = synthetic.kind + " modules do not support named exports";
        } else {
            message = "The requested module '" + name.request.specifier() + "' does not provide an export named '"
                    + name.importedName + "'";
        }
        throw createError(message, root, module, name.location, false);
    }

    /** Require that every name the module asks another one for is one variable. */
    private void resolveNames(SourceTextModule root, SourceTextModule module) {
        Stream.concat(
                module.entries.imports().stream()
                        .map(binding -> new Name(binding.request(), binding.importedName(), binding.location())),
                module.entries.exports().stream()
                        .map(export -> new Name(export.request(), export.importedName(), export.location())))
                .filter(name -> name.importedName != null)
                .sorted(Comparator.comparingInt(name -> name.location.offset()))
                .forEach(name -> resolveName(root, module, name));
    }

    private static String describeUnsupportedAttribute(Map.Entry<String, String> attribute) {
        return "Import attribute \"" + attribute.getKey() + "\" with value \"" + attribute.getValue()
                + "\" is not supported";
    }

    /** The first attribute that the engine does not know, or null. */
    private static Map.Entry<String, String> findUnsupportedAttribute(Map<String, String> attributes) {
        for (Map.Entry<String, String> attribute : attributes.entrySet()) {
            if (!"type".equals(attribute.getKey()) || !MODULE_TYPES.contains(attribute.getValue())) {
                return attribute;
            }
        }
        return null;
    }

    /** A name that a declaration asks another module for. */
    private record Name(ModuleEntries.Request request, String importedName, SourceLocation location) {
    }
}
