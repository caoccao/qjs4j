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
 * Represents a function declaration.
 */
public final class FunctionDeclaration extends Declaration implements OrdinaryFunctionNode {
    private final BlockStatement body;
    private final FunctionParameters functionParameters;
    private final Identifier id;
    private final boolean isAsync;
    private final boolean isGenerator;
    private final boolean needsArguments;

    public FunctionDeclaration(Identifier id, FunctionParameters functionParameters, BlockStatement body,
            boolean isAsync, boolean isGenerator, boolean needsArguments, SourceLocation location) {
        super(location);
        this.id = id;
        this.functionParameters = functionParameters;
        this.body = body;
        this.isAsync = isAsync;
        this.isGenerator = isGenerator;
        this.needsArguments = needsArguments;
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        // A function suspends nothing around it, and is itself a closure.
        return kind == SyntaxQuery.CLOSURE;
    }

    @Override
    public BlockStatement getBody() {
        return body;
    }

    @Override
    public FunctionParameters getFunctionParameters() {
        return functionParameters;
    }

    @Override
    public Identifier getId() {
        return id;
    }

    public boolean isAnnexBSimpleDeclaration() {
        return !isAsync && !isGenerator;
    }

    @Override
    public boolean isAsync() {
        return isAsync;
    }

    @Override
    public boolean isGenerator() {
        return isGenerator;
    }

    @Override
    public boolean needsArguments() {
        return needsArguments;
    }
}
