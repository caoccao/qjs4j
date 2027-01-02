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
package com.caoccao.qjs4j.compilation.ast;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the {@code import} and {@code export} declarations of a module say, in source order: the entries of a Source
 * Text Module Record (ES2024 16.2.1.7.1).
 *
 * @param requests
 *            the modules that the declarations name
 * @param imports
 *            the bindings that the imports create
 * @param exports
 *            the names that the module provides
 * @param hasExportDeclaration
 *            whether there is an {@code export} declaration, which can be an empty list
 */
public record ModuleEntries(List<Request> requests, List<Import> imports, List<Export> exports,
        boolean hasExportDeclaration) {
    public static final ModuleEntries NONE = new ModuleEntries(List.of(), List.of(), List.of(), false);

    /** The local names of the imports. */
    public Set<String> importedNames() {
        return Collections.unmodifiableSet(imports.stream().map(Import::localName).collect(Collectors.toSet()));
    }

    /**
     * A name that a module provides.
     *
     * @param exportedName
     *            the name, or null for {@code export *}, which provides the names of another module
     * @param localName
     *            the binding of the module that the name is, or null when it comes from another module
     * @param request
     *            the other module, or null
     * @param importedName
     *            the name in the other module, or null for its namespace and for {@code export *}
     * @param location
     *            where the declaration writes the imported name, or null without one
     */
    public record Export(String exportedName, String localName, Request request, String importedName,
            SourceLocation location) {
    }

    /**
     * A binding that an import creates.
     *
     * @param request
     *            the module it comes from
     * @param importedName
     *            the name in that module, or null for its namespace
     * @param localName
     *            the name of the binding
     * @param location
     *            where the declaration writes the imported name
     */
    public record Import(Request request, String importedName, String localName, SourceLocation location) {
    }

    /**
     * A module that a declaration names.
     *
     * @param specifier
     *            the specifier
     * @param attributes
     *            the import attributes
     * @param deferred
     *            whether this is an {@code import defer}, which does not evaluate the module
     * @param location
     *            where the declaration writes the specifier
     */
    public record Request(String specifier, Map<String, String> attributes, boolean deferred, SourceLocation location) {
    }
}
