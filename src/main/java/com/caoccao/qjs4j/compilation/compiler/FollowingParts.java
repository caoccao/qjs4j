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

import java.util.ArrayList;
import java.util.List;

/**
 * What V8 prints after a {@code yield*} whose operand is not iterable. It does not stop there, so its message goes on
 * with the rest of the expression around it, as in {@code yield* (intermediate value).y is not iterable}, and has a
 * value for each part of the function that follows.
 */
final class FollowingParts {
    /** Whether the iterable is awaited. V8 prints the arguments of a call only then. */
    private final boolean async;
    /** The calls whose callees have the {@code yield*} in them, from the inside to the outside. */
    private final List<InvocationExpression> calls = new ArrayList<>();
    /** Whether nothing has been evaluated before the {@code yield*} since the position of a statement was set. */
    private boolean first = true;
    /** Whether V8 looks at the expression that has the {@code yield*} at all. */
    private boolean reached = true;
    /** Whether the position of a statement has been set by a comma around the {@code yield*}. */
    private boolean restarted;
    private final int statementPosition;
    private final YieldExpression target;
    private final StringBuilder text = new StringBuilder();

    private FollowingParts(YieldExpression target, boolean async, int statementPosition) {
        this.async = async;
        this.statementPosition = statementPosition;
        this.target = target;
    }

    private void append(Expression expression) {
        text.append(CallPrinter.printFollowing(expression, async));
    }

    private void appendValues(int count) {
        if (text.length() < CallPrinter.MAX_LENGTH) {
            text.append(CallPrinter.INTERMEDIATE_VALUE.repeat(Math.min(count, CallPrinter.MAX_PARTS)));
        }
    }

    /** Record whether something is evaluated before the expression around the {@code yield*} that was visited last. */
    private void evaluateBefore(boolean evaluated) {
        first &= restarted || !evaluated;
    }

    /** The index of the last expression that starts before the {@code yield*} or with it, or -1. */
    private int indexOf(List<? extends Expression> expressions) {
        int index = expressions.size() - 1;
        while (index >= 0 && (expressions.get(index) == null || !isAt(expressions.get(index)))) {
            index--;
        }
        return index;
    }

    /** Whether an expression starts before the {@code yield*} or with it. */
    private boolean isAt(Expression expression) {
        return expression != null && start(expression) <= target.getLocation().offset();
    }

    private boolean isIn(Statement statement) {
        return statement.getLocation().offset() <= target.getLocation().offset();
    }

    /** Go down to the {@code yield*}, and append what follows it on the way back. */
    private void visit(Expression expression) {
        if (expression == target || expression == null) {
            reached &= expression != null;
        } else if (expression instanceof MemberExpression member) {
            visitMember(member);
        } else if (expression instanceof BinaryExpression binary) {
            visitBinary(binary);
        } else if (expression instanceof SequenceExpression sequence) {
            int index = indexOf(sequence.getExpressions());
            visitOperand(sequence.getExpressions(), index);
            // V8 takes each operand but the first for a statement.
            restarted |= index > 0;
            visitOperandsAfter(sequence.getExpressions(), index, " , ", ")");
        } else if (expression instanceof UnaryExpression unary) {
            visit(unary.getOperand());
            text.append(unary.isPrefix() ? "" : unary.getOperator().displayText()).append(')');
        } else if (expression instanceof ConditionalExpression conditional) {
            visitConditional(conditional);
        } else if (expression instanceof AssignmentExpression assignment) {
            visitAssignment(assignment);
        } else if (expression instanceof CallExpression call) {
            visitCall(call.getCallee(), call.getArguments());
            calls.add(call);
        } else if (expression instanceof NewExpression call) {
            visitCall(call.getCallee(), call.getArguments());
            calls.add(call);
        } else if (expression instanceof TaggedTemplateExpression call) {
            visitCall(call.getTag(), call.getQuasi().getExpressions());
        } else if (expression instanceof ArrayExpression array) {
            int index = indexOf(array.getElements());
            visitOperand(array.getElements(), index);
            // V8 creates the array from a spread element at its start, and before any other element.
            evaluateBefore(index != 0 || !(array.getElements().get(0) instanceof SpreadElement));
            visitOperandsAfter(array.getElements(), index, ",", "]");
        } else if (expression instanceof ObjectExpression object) {
            visitObject(object);
        } else if (expression instanceof TemplateLiteral template) {
            int index = indexOf(template.getExpressions());
            visitOperand(template.getExpressions(), index);
            evaluateBefore(index > 0 || !template.getQuasis().get(0).isEmpty());
            visitOperandsAfter(template.getExpressions(), index, "", "");
        } else if (expression instanceof SpreadElement spread) {
            visit(spread.getArgument());
            text.append(')');
        } else if (expression instanceof YieldExpression yield) {
            visit(yield.getArgument());
        } else if (expression instanceof AwaitExpression await) {
            visit(await.getArgument());
        } else if (expression instanceof ClassExpression type) {
            visitClass(type, type.getSuperClass(), type.getBody());
        } else {
            reached = false;
        }
    }

    private void visitAssignment(AssignmentExpression assignment) {
        Expression left = assignment.getLeft();
        if (isAt(assignment.getRight())) {
            visit(assignment.getRight());
            evaluateBefore(left instanceof MemberExpression || assignment.getOperator() != AssignmentOperator.ASSIGN);
        } else {
            visit(left);
            appendValues(1);
        }
    }

    private void visitBinary(BinaryExpression binary) {
        List<Expression> operands = new ArrayList<>();
        BinaryExpression operation = binary;
        operands.add(operation.getRight());
        while (CallPrinter.isCollapsed(operation)) {
            operation = (BinaryExpression) operation.getLeft();
            operands.add(0, operation.getRight());
        }
        operands.add(0, operation.getLeft());
        int index = indexOf(operands);
        visitOperand(operands, index);
        evaluateBefore(index > 0);
        BinaryOperator operator = binary.getOperator();
        boolean negated = operator == BinaryOperator.NE || operator == BinaryOperator.STRICT_NE;
        visitOperandsAfter(operands, index, " " + CallPrinter.printedOperator(operator).displayText() + " ",
                negated ? "))" : ")");
    }

    private void visitCall(Expression callee, List<Expression> arguments) {
        int index = indexOf(arguments);
        if (index < 0) {
            visit(callee);
        } else {
            visit(arguments.get(index));
            evaluateBefore(true);
            appendValues(arguments.size() - 1 - index);
        }
    }

    private void visitClass(ASTNode type, Expression parent, List<ClassElement> members) {
        if (isAt(parent)
                && (members.isEmpty() || members.get(0).getLocation().offset() > target.getLocation().offset())) {
            visit(parent);
            // V8 creates the scope of the class first, for which it leaves out a position in the class.
            evaluateBefore(statementPosition < type.getLocation().offset());
            appendValues(CallPrinter.countMembers(members));
        } else {
            reached = false;
        }
    }

    private void visitConditional(ConditionalExpression conditional) {
        if (isAt(conditional.getAlternate())) {
            visit(conditional.getAlternate());
            evaluateBefore(CallPrinter.constant(conditional.getTest()) == null);
        } else if (isAt(conditional.getConsequent())) {
            visit(conditional.getConsequent());
            evaluateBefore(CallPrinter.constant(conditional.getTest()) == null);
            appendValues(1);
        } else {
            visit(conditional.getTest());
            appendValues(2);
        }
    }

    private void visitDeclaration(VariableDeclaration declaration) {
        VariableDeclarator around = null;
        for (VariableDeclarator declarator : declaration.getDeclarations()) {
            if (declarator.getInitializer() != null
                    && declarator.getInitializerLocation().offset() <= target.getLocation().offset()) {
                around = declarator;
            }
        }
        if (around != null) {
            visit(around.getInitializer());
        }
        for (VariableDeclarator declarator : declaration.getDeclarations()) {
            if (declarator.getInitializer() == null) {
                if (declaration.getKind() == VariableKind.LET
                        && declarator.getLocation().offset() > target.getLocation().offset()) {
                    appendValues(1);
                }
            } else if (declarator.getInitializerLocation().offset() > target.getLocation().offset()) {
                appendValues(1);
            }
        }
    }

    /** The head of a statement and its body, which is null when it is empty: {@code for (x of yield* o);}. */
    private void visitHead(Expression head, Statement body) {
        if (body != null && isIn(body)) {
            visitStatement(body);
            return;
        }
        if (head != null) {
            visit(head);
        }
        appendValues(1);
    }

    private void visitMember(MemberExpression member) {
        boolean inKey = member.isComputed() && isAt(member.getProperty());
        if (inKey) {
            visit(member.getProperty());
            evaluateBefore(true);
            text.append(']');
        } else {
            visit(member.getObject());
            text.append(CallPrinter.printLink(member, async));
        }
    }

    private void visitObject(ObjectExpression object) {
        List<ObjectExpressionProperty> properties = object.getProperties();
        int index = properties.size() - 1;
        while (index > 0 && !isAt(properties.get(index).getValue())) {
            index--;
        }
        // V8 does not look at computed keys.
        reached &= index >= 0 && isAt(properties.get(index).getValue());
        if (reached) {
            visit(properties.get(index).getValue());
            appendValues(properties.size() - 1 - index);
            text.append('}');
        }
        evaluateBefore(true);
    }

    private void visitOperand(List<? extends Expression> operands, int index) {
        visit(index < 0 ? null : operands.get(index));
    }

    private void visitOperandsAfter(List<? extends Expression> operands, int index, String separator, String end) {
        for (int i = index + 1; i < operands.size() && text.length() < CallPrinter.MAX_LENGTH; i++) {
            text.append(separator);
            if (operands.get(i) != null) {
                append(operands.get(i));
            }
        }
        text.append(end);
    }

    /** Append what V8 prints of a statement after the {@code yield*} in it. */
    private void visitStatement(Statement statement) {
        if (statement instanceof ExpressionStatement expression) {
            visit(expression.getExpression());
        } else if (statement instanceof ReturnStatement result) {
            visit(result.getArgument());
        } else if (statement instanceof ThrowStatement error) {
            visit(error.getArgument());
        } else if (statement instanceof ClassDeclaration type) {
            visitClass(type, type.getSuperClass(), type.getBody());
        } else if (statement instanceof BlockStatement block) {
            visitStatements(block.getBody());
        } else if (statement instanceof LabeledStatement labeled) {
            visitStatement(labeled.getBody());
        } else if (statement instanceof IfStatement conditional) {
            Statement alternate = conditional.getAlternate();
            if (alternate != null && isIn(alternate)) {
                visitStatement(alternate);
            } else {
                visitHead(conditional.getTest(), conditional.getConsequent());
                appendValues(alternate == null ? 0 : 1);
            }
        } else if (statement instanceof DoWhileStatement loop) {
            if (isAt(loop.getTest())) {
                visit(loop.getTest());
            } else if (loop.getBody() != null) {
                visitStatement(loop.getBody());
                appendValues(1);
            }
        } else if (statement instanceof WhileLoop loop) {
            visitHead(loop.getTest(), loop.getBody());
        } else if (statement instanceof ForStatement loop) {
            visitHead(null, loop.getBody());
        } else if (statement instanceof ForEachStatement loop) {
            visitHead(loop.getRight(), loop.getBody());
        } else if (statement instanceof WithStatement with) {
            visitHead(with.getObject(), with.getBody());
        } else if (statement instanceof TryStatement attempt) {
            visitTry(attempt);
        } else if (statement instanceof SwitchStatement choice) {
            visitSwitch(choice);
        } else if (statement instanceof VariableDeclaration declaration) {
            visitDeclaration(declaration);
        }
    }

    /** Append what V8 prints of the statements after the {@code yield*} in one of them. */
    private void visitStatements(List<Statement> statements) {
        int index = statements.size() - 1;
        while (index > 0 && (statements.get(index) instanceof FunctionDeclaration
                || statements.get(index).getLocation().offset() > target.getLocation().offset())) {
            index--;
        }
        if (index >= 0) {
            visitStatement(statements.get(index));
            appendValues(count(statements.subList(index + 1, statements.size())));
        }
    }

    private void visitSwitch(SwitchStatement choice) {
        List<SwitchStatement.SwitchCase> cases = choice.getCases();
        int index = cases.size() - 1;
        while (index >= 0) {
            List<Statement> consequent = cases.get(index).getConsequent();
            if (!consequent.isEmpty() && isIn(consequent.get(0))) {
                visitStatements(consequent);
                break;
            }
            index--;
        }
        if (index < 0) {
            visit(choice.getDiscriminant());
        }
        for (SwitchStatement.SwitchCase clause : cases.subList(index + 1, cases.size())) {
            appendValues((clause.getTest() == null ? 0 : 1) + count(clause.getConsequent()));
        }
    }

    private void visitTry(TryStatement attempt) {
        BlockStatement finalizer = attempt.getFinalizer();
        TryStatement.CatchClause handler = attempt.getHandler();
        if (finalizer != null && isIn(finalizer)) {
            visitStatement(finalizer);
            return;
        }
        if (handler != null && isIn(handler.getBody())) {
            visitStatement(handler.getBody());
        } else {
            visitStatement(attempt.getBlock());
            appendValues(handler == null ? 0 : 1);
        }
        appendValues(finalizer == null ? 0 : 1);
    }

    /** How many of the statements V8's syntax tree has. It has the functions that they declare elsewhere. */
    private static int count(List<Statement> statements) {
        return (int) statements.stream().filter(statement -> !(statement instanceof FunctionDeclaration)).count();
    }

    /**
     * Describe what is after a {@code yield*}.
     *
     * @param body
     *            the body of the function, or null for code that is not in one
     * @param target
     *            the {@code yield*}
     * @param async
     *            whether it awaits what it iterates
     * @param statementPosition
     *            the position of the statement, or of what V8 takes for one, that has it
     * @return the place
     */
    static Place describe(BlockStatement body, YieldExpression target, boolean async, int statementPosition) {
        FollowingParts parts = new FollowingParts(target, async, statementPosition);
        if (body != null) {
            parts.visitStatements(body.getBody());
        }
        return new Place(parts.text.toString(), parts.first, parts.reached, parts.calls);
    }

    /** Where an expression starts, which is not its location when that is the one of an operator. */
    private static int start(Expression expression) {
        while (true) {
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
            } else if (expression instanceof AssignmentExpression assignment) {
                expression = assignment.getLeft();
            } else if (expression instanceof SequenceExpression sequence) {
                expression = sequence.getExpressions().get(0);
            } else if (expression instanceof UnaryExpression unary && !unary.isPrefix()) {
                expression = unary.getOperand();
            } else {
                return expression.getLocation().offset();
            }
        }
    }

    /**
     * Where a {@code yield*} is.
     *
     * @param text
     *            what V8 prints after it
     * @param first
     *            whether nothing has been evaluated before it since the position of a statement was set
     * @param reached
     *            whether V8 finds it
     * @param calls
     *            the calls whose callees have it in them, from the inside to the outside
     */
    record Place(String text, boolean first, boolean reached, List<InvocationExpression> calls) {
    }
}
