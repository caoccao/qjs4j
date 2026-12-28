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
 * Represents an arrow function expression.
 */
public final class ArrowFunctionExpression extends Expression implements FunctionNode {
    private final ASTNode body;
    private final FunctionParameters functionParameters;
    private final boolean isAsync;

    public ArrowFunctionExpression(FunctionParameters functionParameters, ASTNode body, boolean isAsync,
            SourceLocation location) {
        super(location);
        this.functionParameters = functionParameters;
        this.body = body;
        this.isAsync = isAsync;
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        // A function suspends nothing around it, and is itself a closure. The constructor around it has its super
        // calls.
        return switch (kind) {
            case ARROW_SUPER_CALL, SUPER_CALL ->
                functionParameters.contains(SyntaxQuery.SUPER_CALL::in) || SyntaxQuery.SUPER_CALL.in(body);
            case CLOSURE -> true;
            default -> false;
        };
    }

    public ASTNode getBody() {
        return body;
    }

    @Override
    public FunctionParameters getFunctionParameters() {
        return functionParameters;
    }

    @Override
    public boolean isAnonymousFunction() {
        return true;
    }

    public boolean isAsync() {
        return isAsync;
    }
}
