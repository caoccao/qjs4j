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

import java.util.Collection;
import java.util.Collections;

import java.util.List;

/**
 * Represents a variable declaration statement.
 */
public final class VariableDeclaration extends Statement {
    private final List<VariableDeclarator> declarations;
    private final VariableKind kind;

    public VariableDeclaration(List<VariableDeclarator> declarations, VariableKind kind, SourceLocation location) {
        super(location);
        this.declarations = declarations == null ? null : Collections.unmodifiableList(declarations);
        this.kind = kind;
    }

    /** Append the BoundNames of this declaration in source order. */
    public void collectBoundNames(Collection<String> names) {
        for (VariableDeclarator declarator : declarations) {
            declarator.collectBoundNames(names);
        }
    }

    @Override
    boolean containsSuspension(SyntaxQuery query) {
        // An await using declaration awaits its resources' disposal when its scope is left.
        return (query == SyntaxQuery.AWAIT && kind == VariableKind.AWAIT_USING) || query.in(declarations);
    }

    /** The declarators, read-only: to change them, build a new declaration from a changed list. */
    public List<VariableDeclarator> getDeclarations() {
        return declarations;
    }

    public VariableKind getKind() {
        return kind;
    }
}
