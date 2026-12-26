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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.compilation.ast.*;

import java.util.List;

/**
 * Counts the parts of a function that come after an expression as V8 visits its syntax tree. V8 does not stop at a
 * {@code yield*} whose operand is not iterable, so its message has a value for each of them.
 */
final class FollowingParts {
    private FollowingParts() {
    }

    /**
     * @param body
     *            the body of the function, or null for code that is not in one
     * @param offset
     *            the offset of the expression
     * @return how many statements, and other parts of the statements around the expression, follow it
     */
    static int count(BlockStatement body, int offset) {
        return body == null ? 0 : countAfter(body.getBody(), offset);
    }

    /** How many of the statements V8's syntax tree has. It has the functions that they declare elsewhere. */
    private static int count(List<Statement> statements) {
        return (int) statements.stream().filter(statement -> !(statement instanceof FunctionDeclaration)).count();
    }

    /** How many parts of the statements V8 visits after the one that contains an offset. */
    private static int countAfter(List<Statement> statements, int offset) {
        int index = statements.size() - 1;
        while (index > 0 && (statements.get(index) instanceof FunctionDeclaration
                || statements.get(index).getLocation().offset() > offset)) {
            index--;
        }
        return index < 0
                ? 0
                : countAfter(statements.get(index), offset) + count(statements.subList(index + 1, statements.size()));
    }

    /** How many parts of a statement, and of those in it, V8 visits after the one that contains an offset. */
    private static int countAfter(Statement statement, int offset) {
        if (statement instanceof BlockStatement block) {
            return countAfter(block.getBody(), offset);
        } else if (statement instanceof LabeledStatement labeled) {
            return countAfter(labeled.getBody(), offset);
        } else if (statement instanceof IfStatement conditional) {
            Statement alternate = conditional.getAlternate();
            if (alternate != null && alternate.getLocation().offset() <= offset) {
                return countAfter(alternate, offset);
            }
            return (alternate == null ? 0 : 1) + countAfterHead(conditional.getConsequent(), offset);
        } else if (statement instanceof DoWhileStatement loop) {
            return loop.getBody() == null ? 0 : 1 + countAfter(loop.getBody(), offset);
        } else if (statement instanceof WhileLoop loop) {
            return countAfterHead(loop.getBody(), offset);
        } else if (statement instanceof ForStatement loop) {
            return countAfterHead(loop.getBody(), offset);
        } else if (statement instanceof ForEachStatement loop) {
            return countAfterHead(loop.getBody(), offset);
        } else if (statement instanceof WithStatement with) {
            return countAfterHead(with.getBody(), offset);
        } else if (statement instanceof TryStatement attempt) {
            BlockStatement finalizer = attempt.getFinalizer();
            if (finalizer != null && finalizer.getLocation().offset() <= offset) {
                return countAfter(finalizer, offset);
            }
            int after = finalizer == null ? 0 : 1;
            TryStatement.CatchClause handler = attempt.getHandler();
            if (handler == null) {
                return after + countAfter(attempt.getBlock(), offset);
            }
            return after + (handler.getBody().getLocation().offset() <= offset
                    ? countAfter(handler.getBody(), offset)
                    : 1 + countAfter(attempt.getBlock(), offset));
        } else if (statement instanceof SwitchStatement choice) {
            int after = 0;
            for (int i = choice.getCases().size() - 1; i >= 0; i--) {
                SwitchStatement.SwitchCase clause = choice.getCases().get(i);
                List<Statement> consequent = clause.getConsequent();
                if (!consequent.isEmpty() && consequent.get(0).getLocation().offset() <= offset) {
                    return after + countAfter(consequent, offset);
                }
                after += count(consequent) + (clause.getTest() == null ? 0 : 1);
            }
            return after;
        } else if (statement instanceof VariableDeclaration declaration) {
            return (int) declaration.getDeclarations().stream()
                    .filter(declarator -> declarator.getInit() == null
                            ? declaration.getKind() == VariableKind.LET && declarator.getLocation().offset() > offset
                            : declarator.getInitLocation().offset() > offset)
                    .count();
        }
        return 0;
    }

    private static int countAfterHead(Statement body, int offset) {
        // There is no body when it is empty: for (x of yield* o);
        return body != null && body.getLocation().offset() <= offset ? countAfter(body, offset) : 1;
    }
}
