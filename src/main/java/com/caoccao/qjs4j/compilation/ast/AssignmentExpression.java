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
 * Represents an assignment expression.
 */
public final class AssignmentExpression extends Expression {
    private final Expression left;
    private final boolean leftIsIdentifierReference;
    private final AssignmentOperator operator;
    private final Expression right;

    public AssignmentExpression(Expression left, AssignmentOperator operator, Expression right,
            boolean leftIsIdentifierReference, SourceLocation location) {
        super(location);
        this.left = left;
        this.operator = operator;
        this.right = right;
        this.leftIsIdentifierReference = leftIsIdentifierReference;
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        return kind.in(left) || kind.in(right);
    }

    public Expression getLeft() {
        return left;
    }

    /**
     * The variable that names an anonymous function assigned to it: {@code a = function () {}} does, but
     * {@code (a) = function () {}} and {@code o.a = function () {}} do not.
     *
     * @return the variable, or null when there is none
     */
    public Identifier getNamingTarget() {
        return leftIsIdentifierReference ? (Identifier) left : null;
    }

    public AssignmentOperator getOperator() {
        return operator;
    }

    public Expression getRight() {
        return right;
    }

}
