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

import java.util.List;

/**
 * Base sealed class for all AST nodes.
 */
public abstract sealed class ASTNode
        permits Pattern, Statement, ModuleItem, Program, RestParameter, VariableDeclarator, TryStatement.CatchClause,
        SwitchStatement.SwitchCase, ClassElement, ObjectProperty, ImportSpecifier, ExportSpecifier {
    private short cachedQueries;
    private final SourceLocation location;

    protected ASTNode(SourceLocation location) {
        this.location = location;
    }

    public final boolean containsAwait() {
        return SyntaxQuery.AWAIT.in(this);
    }

    /**
     * Whether this code contains a call of a function, of a constructor or of a template tag. Calls inside a nested
     * function do not count, but those in a class body do. Calls the language makes itself, such as a getter's, cannot
     * be seen here.
     */
    public final boolean containsCall() {
        return SyntaxQuery.CALL.in(this);
    }

    /**
     * Whether this code can capture a binding: a closure or a direct eval anywhere in it, nested functions included.
     *
     * @return true when a binding declared around this code may outlive an iteration of it
     */
    public final boolean containsClosure() {
        return SyntaxQuery.CLOSURE.in(this);
    }

    /** Whether this code calls eval directly, outside the functions in it. */
    public final boolean containsDirectEvalCall() {
        return SyntaxQuery.DIRECT_EVAL_CALL.in(this);
    }

    /**
     * Whether an arrow function in this code of a derived constructor calls {@code super()}.
     *
     * @return true when {@code super()} can return elsewhere than in the constructor's own code
     */
    public final boolean containsSuperCallInArrowFunction() {
        return SyntaxQuery.ARROW_SUPER_CALL.in(this);
    }

    /**
     * Whether this node contains what the query asks for. Leaves and function boundaries do not suspend the enclosing
     * evaluation; a function boundary is itself a closure.
     */
    boolean containsSuspension(SyntaxQuery kind) {
        return false;
    }

    public final boolean containsYield() {
        return SyntaxQuery.YIELD.in(this);
    }

    public final SourceLocation getLocation() {
        return location;
    }

    enum SyntaxQuery {
        /** A super call in an arrow function, which can run apart from the code around it. */
        ARROW_SUPER_CALL(1024),
        /** An await expression, a for-await-of loop or an await using declaration. */
        AWAIT(1),
        /** A call, a constructor invocation or a tagged template. */
        CALL(256),
        /**
         * Code that can capture a binding: a function, an arrow function, a class, or a direct eval, which can create
         * any of them.
         */
        CLOSURE(64),
        /** A direct eval call, which can declare variables in the function around it. */
        DIRECT_EVAL_CALL(16384),
        /** Direct eval that can introduce a var arguments binding. */
        DIRECT_EVAL_VAR_ARGUMENTS(16),
        /** A super call, also in an arrow function. */
        SUPER_CALL(4096),
        /** A yield expression. */
        YIELD(4);

        private final int found;
        // Each query has a known bit and a result bit. A single short holds all the cached answers.
        private final int known;

        SyntaxQuery(int known) {
            this.known = known;
            found = known << 1;
        }

        void cache(ASTNode node, boolean result) {
            node.cachedQueries = (short) ((node.cachedQueries & ~found) | known | (result ? found : 0));
        }

        Boolean cachedResult(ASTNode node) {
            int bits = node.cachedQueries;
            return (bits & known) == 0 ? null : Boolean.valueOf((bits & found) != 0);
        }

        boolean in(ASTNode node) {
            if (node == null) {
                return false;
            }
            Boolean cached = cachedResult(node);
            if (cached != null) {
                return cached;
            }
            boolean result = this == DIRECT_EVAL_VAR_ARGUMENTS
                    ? node instanceof Expression expression && expression.computeDirectEvalVarArguments()
                    : node.containsSuspension(this);
            cache(node, result);
            return result;
        }

        boolean in(List<? extends ASTNode> nodes) {
            if (nodes != null) {
                for (ASTNode node : nodes) {
                    if (in(node)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
