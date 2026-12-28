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

import java.util.Collection;

public final class VariableDeclarator extends ASTNode {
    private final Pattern id;
    private final Expression initializer;
    private final SourceLocation initializerLocation;

    public VariableDeclarator(Pattern id, Expression initializer) {
        this(id, initializer, initializer == null ? null : initializer.getLocation());
    }

    /**
     * @param id
     *            the name or the pattern
     * @param initializer
     *            the initializer, or null
     * @param initializerLocation
     *            where the initializer starts, which is not where the expression is located when that is, for example,
     *            at its operator; null without an initializer
     */
    public VariableDeclarator(Pattern id, Expression initializer, SourceLocation initializerLocation) {
        super(SourceLocation.firstOf(id, initializer));
        this.id = id;
        this.initializer = initializer;
        this.initializerLocation = initializerLocation;
    }

    public void collectBoundNames(Collection<String> names) {
        if (id instanceof Identifier identifier) {
            names.add(identifier.getName());
        } else if (id != null) {
            names.addAll(id.getBoundNames());
        }
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        return kind.in(id) || kind.in(initializer);
    }

    public Pattern getId() {
        return id;
    }

    public Expression getInitializer() {
        return initializer;
    }

    public SourceLocation getInitializerLocation() {
        return initializerLocation;
    }
}
