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

/**
 * Represents a member access expression.
 */
public final class MemberExpression extends Expression {
    private final boolean computed;
    private final boolean continuesOptionalChain;
    private final Expression object;
    private final boolean optional;
    private final boolean optionalChainInside;
    private final Expression property;

    /**
     * @param continuesOptionalChain
     *            whether the object is an earlier part of the same optional chain, which parentheses around it end
     */
    public MemberExpression(Expression object, Expression property, boolean computed, boolean optional,
            boolean continuesOptionalChain, SourceLocation location) {
        super(location);
        this.object = object;
        this.property = property;
        this.computed = computed;
        this.optional = optional;
        this.continuesOptionalChain = continuesOptionalChain;
        // Computed once from the object's own answer, so asking costs O(1) rather than a walk down the
        // chain: the parser asks for every link it adds, which made a long member chain quadratic.
        this.optionalChainInside = optional || object.containsOptionalChain();
    }

    public MemberExpression(Expression object, Expression property, boolean computed, boolean optional,
            SourceLocation location) {
        this(object, property, computed, optional, object != null && object.isPartOfOptionalChain(), location);
    }

    @Override
    public boolean containsOptionalChain() {
        return optionalChainInside;
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        return kind.in(object) || kind.in(property);
    }

    /** Whether the object is an earlier part of the same optional chain. */
    public boolean continuesOptionalChain() {
        return continuesOptionalChain;
    }

    public Expression getObject() {
        return object;
    }

    public Expression getProperty() {
        return property;
    }

    public boolean isComputed() {
        return computed;
    }

    public boolean isOptional() {
        return optional;
    }

    @Override
    public boolean isPartOfOptionalChain() {
        return optional || continuesOptionalChain;
    }
}
