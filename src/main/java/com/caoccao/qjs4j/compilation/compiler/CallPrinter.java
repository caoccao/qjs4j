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
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.utils.regexp.RegExpLiteralValue;
import com.caoccao.qjs4j.utils.DtoaConverter;
import com.caoccao.qjs4j.utils.ExponentialFunctions;
import com.caoccao.qjs4j.vm.bytecode.CallSites;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * Names an expression in an error the way V8's CallPrinter does, as in {@code TypeError: o.a.b is not a function}.
 * <p>
 * The name is the source of the expression as V8's syntax tree has it: a string key is printed as a property access
 * ({@code o['a']} is {@code o.a}), an inner call's arguments as {@code (...)}, an operation in parentheses and
 * constants already folded, and an expression that has no short spelling as {@code (intermediate value)}. It is
 * computed when the code is compiled. Rebuilding it at run time from the property reads that preceded the call would
 * name the wrong expression whenever a computed key or a call was evaluated in between
 * ({@code [Symbol.Symbol.iterator] is not a function} for {@code o[Symbol.iterator]()}).
 */
final class CallPrinter {
    static final String INTERMEDIATE_VALUE = "(intermediate value)";
    /** How many levels of the expression a name has. Those below, at the start of a very long chain, have no name. */
    private static final int MAX_DEPTH = 200;
    /** How long a name can be, for literals and functions of any size. V8 has no limit. */
    static final int MAX_LENGTH = 1_000;
    /** How many parts without a name of their own a name can list. */
    static final int MAX_PARTS = MAX_LENGTH / INTERMEDIATE_VALUE.length();
    private static final String NEW_TARGET = "new.target";
    /** What {@link #constant(Expression)} returns for the literal {@code null}. */
    private static final Object NULL = new Object();
    /** Whether the expression is a call that an iteration takes its iterable from. */
    private boolean calls;
    private int depth;
    /** Whether the expression is iterated synchronously. V8 leaves out the arguments of its calls then. */
    private final boolean iterated;
    /** The offset of the instruction that fails. A call there is one whose result is not what an iteration needs. */
    private final int position;
    private final StringBuilder text = new StringBuilder();

    private CallPrinter(boolean iterated, int position) {
        this.iterated = iterated;
        this.position = position;
    }

    /**
     * Print an expression, or that it is an intermediate value.
     *
     * @param continuesChain
     *            whether the expression is the object or the callee of the next link of its optional chain. V8 prints
     *            no chain as a whole.
     */
    private void append(Expression expression, boolean continuesChain) {
        int start = text.length();
        if (depth < MAX_DEPTH && (!expression.isPartOfOptionalChain() || continuesChain)) {
            depth++;
            visit(expression);
            depth--;
        }
        if (text.length() == start) {
            text.append(INTERMEDIATE_VALUE);
        }
    }

    private void appendArray(ArrayExpression array) {
        text.append('[');
        String separator = "";
        for (Expression element : array.getElements()) {
            if (text.length() > MAX_LENGTH) {
                break;
            }
            text.append(separator);
            separator = ",";
            if (element != null) {
                append(element, false);
            }
        }
        text.append(']');
    }

    private void appendBinary(BinaryExpression binary) {
        BinaryOperator operator = binary.getOperator();
        boolean negated = operator == BinaryOperator.NE || operator == BinaryOperator.STRICT_NE;
        List<Object> operands = new ArrayList<>();
        collectOperands(binary, operands);
        if (operands.size() == 1) {
            appendConstant(operands.get(0));
            return;
        }
        String separator = " " + printedOperator(operator).displayText() + " ";
        text.append(negated ? "(!(" : "(");
        for (int i = 0; i < operands.size() && text.length() <= MAX_LENGTH; i++) {
            if (i > 0) {
                text.append(separator);
            }
            if (operands.get(i) instanceof Expression expression) {
                append(expression, false);
            } else {
                appendConstant(operands.get(i));
            }
        }
        text.append(negated ? "))" : ")");
    }

    private void appendConstant(Object value) {
        if (value instanceof String string) {
            text.append(quote(string));
        } else if (value instanceof Double number) {
            text.append(DtoaConverter.convert(number));
        } else if (value instanceof BigInteger) {
            text.append(INTERMEDIATE_VALUE);
        } else {
            text.append(value == NULL ? "null" : value);
        }
    }

    private void appendIntermediateValues(int count) {
        text.append(INTERMEDIATE_VALUE.repeat(Math.min(count, MAX_PARTS)));
    }

    /** Print the property of a member expression as it is read from its object. */
    private void appendLink(MemberExpression member) {
        Expression property = member.getProperty();
        // A key that V8 puts together from several strings stays a computed one.
        String name = property instanceof PrivateIdentifier
                ? null
                : !member.isComputed()
                        ? ((Identifier) property).getName()
                        : !(property instanceof BinaryExpression) && constant(property) instanceof String key
                                ? key
                                : null;
        if (name != null) {
            text.append(member.isOptional() ? "?." : ".").append(name);
        } else {
            text.append(member.isOptional() ? "?.[" : "[");
            append(property, false);
            text.append(']');
        }
    }

    private void appendMember(MemberExpression member) {
        if (member.getObject().isSuperIdentifier()) {
            text.append(INTERMEDIATE_VALUE);
        } else {
            append(member.getObject(), member.continuesOptionalChain());
        }
        appendLink(member);
    }

    private void appendUnary(UnaryExpression unary) {
        String operator = unary.getOperator().displayText();
        text.append('(').append(unary.isPrefix() ? operator : "");
        append(unary.getOperand(), false);
        text.append(unary.isPrefix() ? "" : operator).append(')');
    }

    /** The operands of an operation, and of those of the same operator on its left that V8 collapses into it. */
    private void collectOperands(BinaryExpression binary, List<Object> operands) {
        BinaryOperator operator = binary.getOperator();
        List<Expression> rights = new ArrayList<>();
        rights.add(binary.getRight());
        while (isCollapsed(binary)) {
            binary = (BinaryExpression) binary.getLeft();
            rights.add(binary.getRight());
        }
        Object constant = constant(binary.getLeft());
        operands.add(constant != null ? constant : binary.getLeft());
        for (int i = rights.size() - 1; i >= 0; i--) {
            constant = constant(rights.get(i));
            int last = operands.size() - 1;
            Object folded = last == 0 || constant instanceof String && operator == BinaryOperator.ADD
                    ? fold(operator, operands.get(last), constant)
                    : null;
            if (folded != null) {
                operands.set(last, folded);
            } else {
                operands.add(constant != null ? constant : rights.get(i));
            }
        }
    }

    private String finish() {
        return text.length() <= MAX_LENGTH ? text.toString() : text.substring(0, MAX_LENGTH) + "...";
    }

    /** Print an expression, or nothing when it has no spelling of its own. */
    private void visit(Expression expression) {
        Object constant = constant(expression);
        if (constant != null) {
            appendConstant(constant);
        } else if (expression instanceof Identifier identifier) {
            String name = identifier.getName();
            text.append(!isMetaProperty(identifier) ? name : NEW_TARGET.equals(name) ? "." + name : "");
        } else if (expression instanceof PrivateIdentifier identifier) {
            text.append('#').append(identifier.getName());
        } else if (expression instanceof MemberExpression member) {
            appendMember(member);
        } else if (expression instanceof CallExpression call) {
            calls |= call.getLocation().offset() == position;
            append(call.getCallee(), call.continuesOptionalChain());
            text.append(iterated ? "" : "(...)");
        } else if (expression instanceof TaggedTemplateExpression call) {
            calls |= call.getLocation().offset() == position;
            append(call.getTag(), false);
            text.append(iterated ? "" : "(...)");
        } else if (expression instanceof NewExpression call) {
            calls |= call.getLocation().offset() == position;
            if (iterated) {
                append(call.getCallee(), false);
            }
        } else if (expression instanceof Literal literal) {
            text.append(((RegExpLiteralValue) literal.getValue()).source());
        } else if (expression instanceof UnaryExpression unary) {
            appendUnary(unary);
        } else if (expression instanceof BinaryExpression binary) {
            appendBinary(binary);
        } else if (expression instanceof ArrayExpression array) {
            appendArray(array);
        } else if (expression instanceof ObjectExpression object) {
            text.append('{');
            appendIntermediateValues(object.getProperties().size());
            text.append('}');
        } else if (expression instanceof AssignmentExpression assignment) {
            append(assignment.getLeft(), false);
        } else if (expression instanceof SequenceExpression sequence) {
            text.append('(');
            String separator = "";
            for (Expression operand : sequence.getExpressions()) {
                // V8 prints the comma as it prints any binary operator: (0 , o.f).
                text.append(separator);
                separator = " , ";
                append(operand, false);
            }
            text.append(')');
        } else if (expression instanceof ConditionalExpression conditional) {
            appendIntermediateValues(3);
            while (conditional.isChained()) {
                appendIntermediateValues(2);
                conditional = (ConditionalExpression) conditional.getAlternate();
            }
        } else if (expression instanceof TemplateLiteral template) {
            // V8 prints a template by its substitutions alone.
            template.getExpressions().forEach(substitution -> append(substitution, false));
        } else if (expression instanceof SpreadElement spread) {
            text.append("(...");
            append(spread.getArgument(), false);
            text.append(')');
        } else if (expression instanceof ImportExpression call) {
            text.append(call.isDefer() ? "import.defer(" : "import(");
            append(call.getSource(), false);
            if (call.getOptions() != null) {
                text.append(", ");
                append(call.getOptions(), false);
            }
            text.append(')');
        } else if (expression instanceof FunctionNode function) {
            appendIntermediateValues(countStatements(function));
        } else if (expression instanceof ClassExpression type) {
            appendIntermediateValues((type.getSuperClass() == null ? 0 : 1) + countMembers(type.getBody()));
        }
    }

    /**
     * The value of an expression that V8's parser replaces by a literal.
     *
     * @return a double, a string, a boolean, a big integer or {@link #NULL}; null for any other expression
     */
    static Object constant(Expression expression) {
        if (expression instanceof Literal literal) {
            Object value = literal.getValue();
            if (value instanceof RegExpLiteralValue) {
                return null;
            }
            return value == null
                    ? NULL
                    : value instanceof Number number && !(value instanceof BigInteger) ? number.doubleValue() : value;
        }
        if (expression instanceof TemplateLiteral template) {
            return template.getExpressions().isEmpty() ? template.getQuasis().get(0) : null;
        }
        if (expression instanceof UnaryExpression unary) {
            return constantUnary(unary);
        }
        return expression instanceof BinaryExpression binary ? constantBinary(binary) : null;
    }

    private static Object constantBinary(BinaryExpression binary) {
        // A sum can have any number of terms. Go down to the first one in a loop, and give up if it is not constant.
        List<BinaryExpression> operations = new ArrayList<>();
        Expression first = binary;
        while (first instanceof BinaryExpression operation && operation.getOperator().isEagerOperator()) {
            operations.add(operation);
            first = operation.getLeft();
        }
        Object value = first instanceof BinaryExpression ? null : constant(first);
        for (int i = operations.size() - 1; i >= 0 && value != null; i--) {
            value = fold(operations.get(i).getOperator(), value, constant(operations.get(i).getRight()));
        }
        return value;
    }

    private static Object constantUnary(UnaryExpression unary) {
        UnaryOperator operator = unary.getOperator();
        if (operator != UnaryOperator.NOT && operator != UnaryOperator.MINUS && operator != UnaryOperator.PLUS
                && operator != UnaryOperator.BIT_NOT) {
            return null;
        }
        Object operand = constant(unary.getOperand());
        if (operand == null) {
            return null;
        }
        if (operator == UnaryOperator.NOT) {
            return operand == NULL || operand.equals(Boolean.FALSE) || operand.equals("")
                    || operand.equals(BigInteger.ZERO)
                    || operand instanceof Double number && (number == 0 || number.isNaN());
        }
        if (!(operand instanceof Double number)) {
            return null;
        }
        return switch (operator) {
            case MINUS -> -number;
            case BIT_NOT -> (double) ~JSTypeConversions.toInt32(number);
            default -> number;
        };
    }

    /** How many members of a class V8 prints. */
    static int countMembers(List<ClassElement> members) {
        return (int) members.stream()
                .filter(element -> element instanceof MethodDefinition method && !method.isConstructor()).count();
    }

    private static int countStatements(BlockStatement body) {
        return (int) body.getBody().stream().filter(statement -> !(statement instanceof FunctionDeclaration)).count();
    }

    /** How many parts of a function V8 prints as an intermediate value each. */
    private static int countStatements(FunctionNode function) {
        int count = function.getFunctionParameters().hasNonSimpleParameters() ? 1 : 0;
        if (function instanceof FunctionExpression expression) {
            return count + (expression.isGenerator() ? 1 : 0) + countStatements(expression.getBody());
        }
        return count + (((ArrowFunctionExpression) function).getBody() instanceof BlockStatement block
                ? countStatements(block)
                : 1);
    }

    /**
     * What gives the value of the object pattern of a parameter with a default value. V8 has a conditional expression
     * there.
     */
    static String describeDefaultedParameter() {
        return INTERMEDIATE_VALUE + INTERMEDIATE_VALUE + INTERMEDIATE_VALUE;
    }

    /**
     * V8's TypeError for an object pattern whose value is null or undefined, with placeholders for the value and, where
     * no source names it, for its description: {@code Cannot destructure property 'a' of 'obj.x' as it is undefined.}
     *
     * @param first
     *            the first property that the pattern reads, or null when it checks the value before it reads any
     * @param source
     *            the source's name; null when V8 finds none
     * @param key
     *            the property whose value a nested pattern takes apart, which names it when it reads nothing itself; or
     *            null
     * @return the message template
     */
    static String describeNotDestructurable(String first, String source, String key) {
        if (source == null) {
            return "Cannot read properties of " + CallSites.VALUE + (first == null ? "" : " (reading '" + first + "')");
        }
        String property = first != null ? first : key;
        return "Cannot destructure " + (property == null ? "'" : "property '" + property + "' of '") + source
                + "' as it is " + CallSites.VALUE + ".";
    }

    /** The first operand of an operation, or of the innermost one that is collapsed into it. */
    static Expression firstOperand(BinaryExpression binary) {
        while (isCollapsed(binary)) {
            binary = (BinaryExpression) binary.getLeft();
        }
        return binary.getLeft();
    }

    /** @return the value of an operation on constants that V8's parser computes, or null when it leaves it */
    private static Object fold(BinaryOperator operator, Object left, Object right) {
        if (left instanceof String first && right instanceof String second) {
            return operator == BinaryOperator.ADD ? first + second : null;
        }
        if (!(left instanceof Double) || !(right instanceof Double)) {
            return null;
        }
        double leftNumber = (Double) left;
        double rightNumber = (Double) right;
        int shift = JSTypeConversions.toInt32(rightNumber) & 0x1F;
        return switch (operator) {
            case ADD -> leftNumber + rightNumber;
            case SUB -> leftNumber - rightNumber;
            case MUL -> leftNumber * rightNumber;
            case DIV -> leftNumber / rightNumber;
            case MOD -> leftNumber % rightNumber;
            case EXP -> ExponentialFunctions.pow(leftNumber, rightNumber);
            case BIT_AND -> (double) (JSTypeConversions.toInt32(leftNumber) & JSTypeConversions.toInt32(rightNumber));
            case BIT_OR -> (double) (JSTypeConversions.toInt32(leftNumber) | JSTypeConversions.toInt32(rightNumber));
            case BIT_XOR -> (double) (JSTypeConversions.toInt32(leftNumber) ^ JSTypeConversions.toInt32(rightNumber));
            case LSHIFT -> (double) (JSTypeConversions.toInt32(leftNumber) << shift);
            case RSHIFT -> (double) (JSTypeConversions.toInt32(leftNumber) >> shift);
            case URSHIFT -> (double) (Integer.toUnsignedLong(JSTypeConversions.toInt32(leftNumber)) >>> shift);
            default -> null;
        };
    }

    /** Whether V8's syntax tree has this operation and the one on its left, as in {@code a + b + c}, in one node. */
    static boolean isCollapsed(BinaryExpression binary) {
        return binary.getLeft() instanceof BinaryExpression left && left.getOperator() == binary.getOperator()
                && switch (binary.getOperator()) {
                    case ADD, BIT_AND, BIT_OR, BIT_XOR, DIV, LOGICAL_AND, LOGICAL_OR, LSHIFT, MOD, MUL,
                            NULLISH_COALESCING, RSHIFT, SUB, URSHIFT ->
                        true;
                    default -> false;
                };
    }

    /**
     * Whether this is {@code new.target}, which V8 has as a variable with a name of its own, or {@code import.meta}.
     */
    private static boolean isMetaProperty(Identifier identifier) {
        String name = identifier.getName();
        return NEW_TARGET.equals(name) || "import.meta".equals(name);
    }

    /**
     * Name an expression.
     *
     * @param expression
     *            the callee, or what gives the value of an object pattern
     * @return the name V8 prints
     */
    static String print(Expression expression) {
        return print(expression, false);
    }

    /**
     * Name an expression that can be the callee of the next link of its optional chain.
     *
     * @param expression
     *            the expression
     * @param continuesChain
     *            whether it is
     * @return the name V8 prints
     */
    static String print(Expression expression, boolean continuesChain) {
        // Most callees are a variable, or a property of one.
        if (expression instanceof Identifier identifier && !isMetaProperty(identifier)) {
            return identifier.getName();
        }
        if (expression instanceof MemberExpression member && !member.isComputed() && !member.isOptional()
                && member.getObject() instanceof Identifier object && !object.isSuperIdentifier()
                && !isMetaProperty(object) && member.getProperty() instanceof Identifier property) {
            return object.getName() + "." + property.getName();
        }
        CallPrinter printer = new CallPrinter(false, ExpressionPositions.NONE);
        printer.append(expression, continuesChain);
        return printer.finish();
    }

    /** The operator that V8 prints: it has an inequality as the negation of an equality. */
    static BinaryOperator printedOperator(BinaryOperator operator) {
        return switch (operator) {
            case NE -> BinaryOperator.EQ;
            case STRICT_NE -> BinaryOperator.STRICT_EQ;
            default -> operator;
        };
    }

    /**
     * Print an expression that follows one that is not iterable.
     *
     * @param expression
     *            the expression
     * @param async
     *            whether the iteration awaits the elements
     * @return what V8 prints
     */
    static String printFollowing(Expression expression, boolean async) {
        CallPrinter printer = new CallPrinter(!async, ExpressionPositions.NONE);
        printer.append(expression, false);
        return printer.finish();
    }

    /**
     * Name an expression that is iterated.
     *
     * @param iterable
     *            the expression
     * @param position
     *            the offset of the instruction that fails
     * @param async
     *            whether the iteration awaits the elements
     * @return the name, and whether V8 also takes a call in it for a possible cause
     */
    static CallSite printIterable(Expression iterable, int position, boolean async) {
        CallPrinter printer = new CallPrinter(!async, position);
        printer.append(iterable, false);
        return new CallSite(printer.finish(),
                printer.calls
                        ? async ? CallSites.Kind.ASYNC_CALL_ITERATION : CallSites.Kind.CALL_ITERATION
                        : async ? CallSites.Kind.ASYNC_ITERATION : CallSites.Kind.ITERATION);
    }

    /** Print how a property is read from an object that is not iterable, as in {@code .y} or {@code [k]}. */
    static String printLink(MemberExpression member, boolean async) {
        CallPrinter printer = new CallPrinter(!async, ExpressionPositions.NONE);
        printer.appendLink(member);
        return printer.finish();
    }

    private static String quote(String value) {
        return '"' + value + '"';
    }
}
