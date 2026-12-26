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

import java.util.List;

/**
 * The callee and arguments shared by calls and constructor invocations.
 */
public abstract sealed class InvocationExpression extends Expression permits NewExpression, CallExpression {
    private final List<Expression> arguments;
    private final Expression callee;

    InvocationExpression(Expression callee, List<Expression> arguments, SourceLocation location) {
        super(location);
        this.callee = callee;
        this.arguments = arguments;
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        return kind == SyntaxQuery.CALL || kind.in(callee) || kind.in(arguments);
    }

    public List<Expression> getArguments() {
        return arguments;
    }

    public Expression getCallee() {
        return callee;
    }

    public boolean hasSpreadArgument() {
        for (Expression argument : arguments) {
            if (argument instanceof SpreadElement) {
                return true;
            }
        }
        return false;
    }
}
