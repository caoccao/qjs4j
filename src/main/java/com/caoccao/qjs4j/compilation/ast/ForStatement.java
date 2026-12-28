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
 * Represents a for statement.
 */
public final class ForStatement extends ForLoop {
    private final Expression test;
    private final Expression update;

    public ForStatement(ASTNode initializer, Expression test, Expression update, Statement body,
            SourceLocation location) {
        super(initializer, body, location);
        this.test = test;
        this.update = update;
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        return kind.in(head) || kind.in(test) || kind.in(update) || kind.in(body);
    }

    public ASTNode getInitializer() {
        return head;
    }

    public Expression getTest() {
        return test;
    }

    public Expression getUpdate() {
        return update;
    }

}
