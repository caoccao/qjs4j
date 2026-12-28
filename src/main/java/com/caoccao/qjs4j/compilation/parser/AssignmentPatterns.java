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

package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.ArrayList;
import java.util.List;

/** Interprets the array/object cover grammar in arrow parameters and destructuring assignments. */
final class AssignmentPatterns {

    private AssignmentPatterns() {
    }

    /** The rest element of a pattern is its last one and has no default value. */
    private static void checkRest(ParserContext parserContext, Expression argument) {
        if (parserContext.isSpreadBeforeComma(argument)) {
            throw new JSSyntaxErrorException("Rest element must be last element");
        }
        if (argument instanceof AssignmentExpression) {
            throw new JSSyntaxErrorException("Rest element cannot have a default initializer");
        }
    }

    /** The rest parameter of an async arrow function, read as an argument, is its last one and has no default value. */
    static void checkRestParameter(ParserContext parserContext, List<Expression> parameters) {
        for (Expression parameter : parameters) {
            if (parameter instanceof SpreadElement rest) {
                if (parserContext.isSpreadBeforeComma(rest.getArgument())) {
                    throw new JSSyntaxErrorException("Rest parameter must be last formal parameter");
                }
                if (rest.getArgument() instanceof AssignmentExpression) {
                    throw new JSSyntaxErrorException("Rest parameter may not have a default initializer");
                }
            }
        }
    }

    private static ArrayPattern convertArrowArrayExpressionToPattern(ParserContext parserContext,
            ArrayExpression arrayExpression) {
        List<Pattern> elements = new ArrayList<>();
        for (Expression elementExpression : arrayExpression.getElements()) {
            if (elementExpression == null) {
                elements.add(null);
            } else if (elementExpression instanceof SpreadElement spreadElement) {
                checkRest(parserContext, spreadElement.getArgument());
                Pattern restArgumentPattern = convertArrowExpressionToPattern(parserContext,
                        spreadElement.getArgument());
                elements.add(new RestElement(restArgumentPattern, spreadElement.getLocation()));
            } else {
                elements.add(convertArrowExpressionToPattern(parserContext, elementExpression));
            }
        }
        return new ArrayPattern(elements, arrayExpression.getLocation());
    }

    private static Pattern convertArrowExpressionToPattern(ParserContext parserContext, Expression expression) {
        if (parserContext.isParenthesizedExpression(expression)) {
            // ((a)) => 1, ([(a)]) => 1: neither a parameter nor a part of it can be parenthesized.
            throw invalidTarget();
        }
        if (expression instanceof Identifier identifier && ParserContext.isIdentifierReference(identifier)) {
            parserContext.validateBindingIdentifier(identifier.getName());
            return identifier;
        }
        if (expression instanceof ObjectExpression objectExpression) {
            return convertArrowObjectExpressionToPattern(parserContext, objectExpression);
        }
        if (expression instanceof ArrayExpression arrayExpression) {
            return convertArrowArrayExpressionToPattern(parserContext, arrayExpression);
        }
        if (expression instanceof AssignmentExpression assignmentExpression
                && assignmentExpression.getOperator() == AssignmentOperator.ASSIGN) {
            Pattern leftPattern = convertArrowExpressionToPattern(parserContext, assignmentExpression.getLeft());
            return new AssignmentPattern(leftPattern, assignmentExpression.getRight(),
                    assignmentExpression.getLocation());
        }
        throw invalidBinding(expression);
    }

    private static ObjectPattern convertArrowObjectExpressionToPattern(ParserContext parserContext,
            ObjectExpression objectExpression) {
        List<ObjectPatternProperty> properties = new ArrayList<>();
        RestElement restElement = null;
        for (ObjectExpressionProperty property : objectExpression.getProperties()) {
            if ("spread".equals(property.getKind())) {
                checkRest(parserContext, property.getValue());
                if (!(property.getValue() instanceof Identifier)) {
                    throw new JSSyntaxErrorException("`...` must be followed by an identifier in declaration contexts");
                }
                Pattern restArgumentPattern = convertArrowExpressionToPattern(parserContext, property.getValue());
                restElement = new RestElement(restArgumentPattern, property.getValue().getLocation());
                continue;
            }
            if (!"init".equals(property.getKind())) {
                throw invalidTarget();
            }
            if (property.getKey() instanceof PrivateIdentifier) {
                throw invalidTarget();
            }
            Pattern valuePattern = convertArrowExpressionToPattern(parserContext, property.getValue());
            properties.add(new ObjectPatternProperty(property.getKey(), valuePattern, property.isComputed(),
                    property.isShorthand()));
        }
        return new ObjectPattern(properties, restElement, objectExpression.getLocation());
    }

    /**
     * The parameters of an arrow function, read as expressions because its {@code =>} comes last.
     *
     * @param expressions
     *            what is in the parentheses, where only the last one can be a rest element, or the only parameter
     */
    static FunctionParameters convertArrowParameters(ParserContext parserContext, List<Expression> expressions) {
        List<Pattern> parameters = new ArrayList<>();
        List<Expression> defaults = new ArrayList<>();
        RestParameter restParameter = null;
        for (Expression expression : expressions) {
            if (expression instanceof SpreadElement rest) {
                Pattern argument = convertArrowExpressionToPattern(parserContext, rest.getArgument());
                restParameter = new RestParameter(argument, rest.getLocation());
                continue;
            }
            if (extractAssignmentTarget(expression) instanceof MemberExpression) {
                throw invalidTarget();
            }
            Pattern pattern = convertArrowExpressionToPattern(parserContext, expression);
            if (pattern instanceof AssignmentPattern withDefault) {
                parameters.add(withDefault.getLeft());
                defaults.add(withDefault.getRight());
            } else {
                parameters.add(pattern);
                defaults.add(null);
            }
        }
        return new FunctionParameters(parameters, defaults, restParameter);
    }

    private static Expression extractAssignmentTarget(Expression expression) {
        if (expression instanceof AssignmentExpression assignmentExpression
                && assignmentExpression.getOperator() == AssignmentOperator.ASSIGN) {
            return assignmentExpression.getLeft();
        }
        return expression;
    }

    /** The syntax error of an expression in a pattern that declares variables. */
    static JSSyntaxErrorException invalidBinding(Expression expression) {
        return expression instanceof MemberExpression && !expression.isPartOfOptionalChain()
                ? new JSSyntaxErrorException("Illegal property in declaration context")
                : invalidTarget();
    }

    private static JSSyntaxErrorException invalidTarget() {
        return new JSSyntaxErrorException("Invalid destructuring assignment target");
    }

    /** Whether an expression names a variable or a property that can be assigned. */
    private static boolean isReference(Expression expression) {
        return expression instanceof Identifier identifier
                ? !isReservedReference(identifier)
                : expression instanceof MemberExpression && !expression.isPartOfOptionalChain();
    }

    private static boolean isReservedReference(Identifier identifier) {
        return "import.meta".equals(identifier.getName()) || "new.target".equals(identifier.getName())
                || JSKeyword.THIS.equals(identifier.getName());
    }

    private static void validateArrayAssignmentPatternTarget(ParserContext parserContext,
            ArrayExpression arrayExpression) {
        for (Expression elementExpression : arrayExpression.getElements()) {
            if (elementExpression instanceof SpreadElement spreadElement) {
                validateRestTarget(parserContext, spreadElement.getArgument());
            } else if (elementExpression != null) {
                validateElement(parserContext, elementExpression);
            }
        }
    }

    static void validateAssignmentPatternTarget(ParserContext parserContext, Expression expression) {
        if (parserContext.isParenthesizedExpression(expression)) {
            if (expression instanceof ArrayExpression || expression instanceof ObjectExpression) {
                throw invalidTarget();
            }
        }
        if (expression instanceof Identifier identifier) {
            if (isReservedReference(identifier)) {
                throw invalidTarget();
            }
            // Per spec: IdentifierReference cannot be a ReservedWord.
            // This catches shorthand properties like { break } or { def\u0061ult } in destructuring.
            parserContext.validateBindingIdentifier(identifier.getName());
            if (parserContext.strictMode && (JSKeyword.EVAL.equals(identifier.getName())
                    || JSKeyword.ARGUMENTS.equals(identifier.getName()))) {
                throw new JSSyntaxErrorException("Unexpected eval or arguments in strict mode");
            }
            return;
        }
        if (expression instanceof MemberExpression memberExpression) {
            if (memberExpression.isPartOfOptionalChain()) {
                throw invalidTarget();
            }
            return;
        }
        if (expression instanceof ArrayExpression arrayExpression) {
            validateArrayAssignmentPatternTarget(parserContext, arrayExpression);
            return;
        }
        if (expression instanceof ObjectExpression objectExpression) {
            validateObjectAssignmentPatternTarget(parserContext, objectExpression);
            return;
        }
        throw invalidTarget();
    }

    private static void validateElement(ParserContext parserContext, Expression value) {
        Expression target = extractAssignmentTarget(value);
        if (target != value && parserContext.isParenthesizedExpression(value)) {
            throw invalidTarget();
        }
        validateAssignmentPatternTarget(parserContext, target);
    }

    static void validateForInOfAssignmentTarget(ParserContext parserContext, Expression expression) {
        if (expression instanceof CallExpression) {
            if (parserContext.strictMode) {
                throw new JSSyntaxErrorException("Invalid left-hand side in for-loop");
            }
            return;
        }
        validateAssignmentPatternTarget(parserContext, expression);
    }

    private static void validateObjectAssignmentPatternTarget(ParserContext parserContext,
            ObjectExpression objectExpression) {
        for (ObjectExpressionProperty property : objectExpression.getProperties()) {
            if ("spread".equals(property.getKind())) {
                Expression target = property.getValue();
                if (!isReference(target) && !parserContext.isSpreadBeforeComma(target)) {
                    throw new JSSyntaxErrorException(
                            "`...` must be followed by an assignable reference in assignment contexts");
                }
                validateRestTarget(parserContext, target);
                continue;
            }
            if (!"init".equals(property.getKind())) {
                throw invalidTarget();
            }
            validateElement(parserContext, property.getValue());
        }
    }

    private static void validateRestTarget(ParserContext parserContext, Expression value) {
        checkRest(parserContext, value);
        validateAssignmentPatternTarget(parserContext, value);
    }
}
