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

package com.caoccao.qjs4j.compilation.ast;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The declarations a variable scope — a function body, a class static block or a program — hoists, recorded by the
 * parser as it reads them so that neither the parser's early errors nor the compiler walk the statements again to find
 * them. A node built from statements without the parser derives them with
 * {@link HoistedDeclarationCollector#collect(List, boolean)} on first use instead.
 *
 * @param varDeclarators
 *            the declarators of every {@code var} declaration in the scope, nested blocks included and nested functions
 *            excluded, in source order (VarScopedDeclarations, ES2024 8.2.7, less the function declarations)
 * @param annexBFunctionNames
 *            the names of the non-async, non-generator function declarations nested in blocks, {@code if} branches,
 *            loops, {@code try} statements or labels that also get a {@code var} binding in sloppy mode (Annex B,
 *            block-level functions), in source order: those whose replacement by {@code var F} would not clash with a
 *            {@code let}, {@code const}, {@code using}, {@code class} or function declaration of an enclosing block or
 *            {@code switch} (of a {@code switch}, only its async and generator functions count), a lexical loop head, a
 *            destructuring {@code catch} parameter, or a {@code let}, {@code const}, {@code using} or {@code class}
 *            declaration at the top level of the scope; empty for a scope known to be strict mode code
 */
public record HoistedDeclarations(List<VariableDeclarator> varDeclarators, Set<String> annexBFunctionNames) {
    /** No hoisted declarations. */
    public static final HoistedDeclarations EMPTY = new HoistedDeclarations(List.of(), Set.of());

    /**
     * Take read-only snapshots of the collections, so changing the ones given changes nothing here.
     */
    public HoistedDeclarations {
        varDeclarators = List.copyOf(varDeclarators);
        annexBFunctionNames = annexBFunctionNames.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(annexBFunctionNames));
    }
}
