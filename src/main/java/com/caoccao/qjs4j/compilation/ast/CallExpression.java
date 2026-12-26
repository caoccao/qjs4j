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

import com.caoccao.qjs4j.compilation.lexer.JSKeyword;

import java.util.List;

/**
 * Represents a function call expression.
 */
public final class CallExpression extends InvocationExpression {
    private final boolean continuesOptionalChain;
    private final boolean optional;
    private final boolean optionalChainInside;

    /**
     * @param continuesOptionalChain
     *            whether the callee is an earlier part of the same optional chain, which parentheses around it end
     */
    public CallExpression(Expression callee, List<Expression> arguments, boolean optional,
            boolean continuesOptionalChain, SourceLocation location) {
        super(callee, arguments, location);
        this.optional = optional;
        this.continuesOptionalChain = continuesOptionalChain;
        // See MemberExpression: cached so the parser's per-link question costs O(1).
        this.optionalChainInside = optional || callee.containsOptionalChain();
    }

    public CallExpression(Expression callee, List<Expression> arguments, boolean optional, SourceLocation location) {
        this(callee, arguments, optional, callee != null && callee.isPartOfOptionalChain(), location);
    }

    @Override
    public boolean containsOptionalChain() {
        return optionalChainInside;
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        // A direct eval can declare a function or class that captures the caller's bindings.
        return (kind == SyntaxQuery.CLOSURE || kind == SyntaxQuery.DIRECT_EVAL_CALL) && isDirectEvalCall()
                || kind == SyntaxQuery.SUPER_CALL && isSuperCall() || super.containsSuspension(kind);
    }

    /** Whether the callee is an earlier part of the same optional chain. */
    public boolean continuesOptionalChain() {
        return continuesOptionalChain;
    }

    @Override
    public boolean hasTailCallInTailPosition() {
        return getArguments().stream().noneMatch(arg -> arg instanceof SpreadElement) && !isSuperCall();
    }

    public boolean isDirectEvalCall() {
        if (isOptional()) {
            return false;
        }
        if (!(getCallee() instanceof Identifier calleeIdentifier)) {
            return false;
        }
        return JSKeyword.EVAL.equals(calleeIdentifier.getName());
    }

    public boolean isOptional() {
        return optional;
    }

    @Override
    public boolean isPartOfOptionalChain() {
        return optional || continuesOptionalChain;
    }

    /** Whether this is {@code super(...)}, the call of the parent's constructor. */
    public boolean isSuperCall() {
        return getCallee() instanceof Identifier callee && JSKeyword.SUPER.equals(callee.getName());
    }
}
