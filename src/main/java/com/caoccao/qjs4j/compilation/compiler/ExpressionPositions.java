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
import com.caoccao.qjs4j.compilation.ast.UnaryExpression.UnaryOperator;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;

import java.util.List;

/**
 * Where V8 locates an expression, as offsets in the source. V8 names what an error is about by looking for the
 * expression at the position of the instruction that failed, so two expressions with the same position get the same
 * name: in {@code for (x of o.f())} the error of the call names the iterable.
 */
final class ExpressionPositions {
    /** The position of an expression that V8 finds by none. */
    static final int NONE = -1;

    private ExpressionPositions() {
    }

    private static Expression anchor(Expression expression) {
        while (true) {
            if (expression.isPartOfOptionalChain()) {
                return expression;
            } else if (expression instanceof SequenceExpression sequence) {
                // V8 puts a comma at its right operand, but several of them into one operation at the first operand.
                List<Expression> operands = sequence.getExpressions();
                expression = operands.get(operands.size() == 2 ? 1 : 0);
            } else if (expression instanceof BinaryExpression binary && CallPrinter.isCollapsed(binary)) {
                expression = CallPrinter.firstOperand(binary);
            } else {
                return expression;
            }
        }
    }

    /**
     * The call that V8 finds when an instruction fails whose position is that of the whole expression, which some
     * expressions take over from one of their operands.
     *
     * @return the call, which can be the expression itself; null when the position is not that of a call
     */
    static Expression callAt(Expression expression) {
        Expression operand = anchor(expression);
        return isCall(operand) && !operand.isPartOfOptionalChain() ? operand : null;
    }

    /**
     * The call that starts at an offset where an expression starts, too.
     *
     * @return the call, or null when none does
     */
    static Expression callAtStart(Expression expression, int offset) {
        while (true) {
            if (isCall(expression) && expression.getLocation().offset() == offset) {
                return expression;
            }
            if (expression instanceof MemberExpression member) {
                expression = member.getObject();
            } else if (expression instanceof CallExpression call) {
                expression = call.getCallee();
            } else if (expression instanceof TaggedTemplateExpression call) {
                expression = call.getTag();
            } else if (expression instanceof BinaryExpression binary) {
                expression = binary.getLeft();
            } else if (expression instanceof ConditionalExpression conditional) {
                expression = conditional.getTest();
            } else if (expression instanceof SequenceExpression sequence) {
                expression = sequence.getExpressions().get(0);
            } else if (expression instanceof UnaryExpression unary && !unary.isPrefix()) {
                expression = unary.getOperand();
            } else {
                return null;
            }
        }
    }

    static boolean isCall(Expression expression) {
        return expression instanceof InvocationExpression || expression instanceof TaggedTemplateExpression;
    }

    /**
     * The expression whose position is in effect once the value of an expression has been computed, for an instruction
     * that follows and has no position of its own.
     *
     * @param expression
     *            the expression
     * @param first
     *            whether nothing has been evaluated in the statement before it. V8 keeps the position of the statement
     *            for a variable read there.
     * @return the expression, or null when that of the statement or of an earlier expression remains in effect. For an
     *         assignment to a pattern it is the pattern, whose targets have the last positions.
     */
    static Expression last(Expression expression, boolean first) {
        while (true) {
            if (expression instanceof Identifier identifier) {
                return first || JSKeyword.THIS.equals(identifier.getName()) ? null : expression;
            } else if (expression instanceof SequenceExpression sequence) {
                Expression operand = sequence.getExpressions().get(sequence.getExpressions().size() - 1);
                Expression last = last(operand, true);
                return last == null ? operand : last;
            } else if (expression instanceof ConditionalExpression conditional) {
                Expression last = last(conditional.getAlternate(), false);
                if (last == null) {
                    last = last(conditional.getConsequent(), false);
                }
                if (last != null) {
                    return last;
                }
                expression = conditional.getTest();
            } else if (expression instanceof BinaryExpression binary && !binary.getOperator().isEagerOperator()) {
                Expression last = last(binary.getRight(), first && binary.getLeft() instanceof Literal);
                if (last != null || binary.getLeft() instanceof Literal) {
                    return last;
                }
                expression = binary.getLeft();
            } else if (expression instanceof UnaryExpression unary && (unary.getOperator() == UnaryOperator.NOT
                    || unary.getOperator() == UnaryOperator.TYPEOF || unary.getOperator() == UnaryOperator.VOID)) {
                expression = unary.getOperand();
            } else if (expression instanceof UnaryExpression unary && unary.getOperator() == UnaryOperator.DELETE
                    && unary.getOperand() instanceof MemberExpression member) {
                Expression last = member.isComputed() ? last(member.getProperty(), false) : null;
                if (last != null) {
                    return last;
                }
                expression = member.getObject();
            } else if (expression instanceof ObjectExpression object) {
                return lastProperty(object);
            } else if (expression instanceof AssignmentExpression assignment
                    && (assignment.getLeft() instanceof ObjectExpression
                            || assignment.getLeft() instanceof ArrayExpression)) {
                return assignment.getLeft();
            } else if (CallPrinter.constant(expression) != null || expression instanceof Literal
                    || expression instanceof ArrayExpression || expression instanceof FunctionNode
                    || expression instanceof ClassExpression || expression instanceof ImportExpression) {
                return null;
            } else {
                return expression;
            }
        }
    }

    private static Expression lastProperty(ObjectExpression object) {
        List<ObjectExpressionProperty> properties = object.getProperties();
        for (int i = properties.size() - 1; i >= 0; i--) {
            ObjectExpressionProperty property = properties.get(i);
            Expression value = property.getValue();
            boolean accessor = "get".equals(property.getKind()) || "set".equals(property.getKind());
            if (!accessor && !(value instanceof Literal)) {
                boolean spread = "spread".equals(property.getKind());
                boolean first = spread && i == 0;
                Expression last = last(value, first);
                if (last != null
                        || !first && !(value instanceof ArrayExpression || value instanceof ObjectExpression)) {
                    return last != null ? last : value;
                }
            }
        }
        return null;
    }

    /** The offset of an expression, or {@link #NONE} for an optional chain, which V8 locates nowhere. */
    static int of(Expression expression) {
        return expression.isPartOfOptionalChain() ? NONE : anchor(expression).getLocation().offset();
    }
}
