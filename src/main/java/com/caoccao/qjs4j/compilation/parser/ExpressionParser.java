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

package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

final class ExpressionParser extends GrammarProduction {

    ExpressionParser(ParserContext parserContext) {
        super(parserContext);
    }

    private ArrowFunctionExpression finishArrow(FunctionParams params, ASTNode body, boolean async,
            SourceLocation location) {
        ParameterEarlyErrors.validateArrow(parserContext, params, body);
        if (body instanceof BlockStatement block) {
            ParameterEarlyErrors.validateFormalsBodyDuplicate(params,
                    DeclarationEarlyErrors.collectFunctionBodyLexicalNames(block.getBody()));
        }
        return new ArrowFunctionExpression(params, body, async, location.withEndOffset(tokens.previousEnd()));
    }

    private ArrowFunctionExpression parseArrowBody(FunctionParams params, boolean async, SourceLocation location) {
        int enclosingAsyncNesting = parserContext.enterArrowFunction(async);
        boolean enclosingStaticInit = parserContext.inClassStaticInit;
        parserContext.inClassStaticInit = false;
        ASTNode body;
        try {
            body = readArrowBody();
        } finally {
            parserContext.inClassStaticInit = enclosingStaticInit;
            parserContext.exitArrowFunction(enclosingAsyncNesting);
        }
        return finishArrow(params, body, async, location);
    }

    /** Read an expression that is no part of a pattern, whatever comes after it. */
    Expression parseAssignmentExpression() {
        // Not through readStandalone(), whose frames would use up the stack that nested expressions need.
        SourceLocation enclosing = parserContext.shorthandInitializer;
        parserContext.shorthandInitializer = null;
        Expression expression = readAssignmentExpression();
        parserContext.rejectShorthandInitializer();
        parserContext.shorthandInitializer = enclosing;
        return expression;
    }

    private Expression parseBinaryExpression(int minimumPrecedence) {
        Expression left = minimumPrecedence <= BinaryOperator.Precedence.RELATIONAL.level
                && parserContext.inOperatorAllowed && tokens.match(TokenType.PRIVATE_NAME)
                && tokens.nextIs(TokenType.IN) ? parserContext.consumePrivateName() : parseExponentiationExpression();
        while (true) {
            BinaryOperator infix = BinaryOperator.infixOperator(tokens.current().type());
            if (infix == null || infix.precedence().level < minimumPrecedence
                    || (infix == BinaryOperator.IN && !parserContext.inOperatorAllowed)) {
                return left;
            }
            SourceLocation location = tokens.consumeLocation();
            // Only strictly tighter operators belong to the right operand of a left-associative operator.
            Expression right = parseBinaryExpression(infix.precedence().level + 1);
            left = new BinaryExpression(infix, left, right, location);
        }
    }

    private Expression parseConditionalExpression() {
        Expression test = parseLogicalOrExpression();

        if (tokens.match(TokenType.QUESTION)) {
            SourceLocation location = tokens.consumeLocation();
            boolean savedInOperatorAllowed = parserContext.inOperatorAllowed;
            parserContext.inOperatorAllowed = true;
            Expression consequent = parseAssignmentExpression();
            parserContext.inOperatorAllowed = savedInOperatorAllowed;
            tokens.expect(TokenType.COLON);
            Expression alternate = parseAssignmentExpression();

            return new ConditionalExpression(test, consequent, alternate, location);
        }

        return test;
    }

    /**
     * Read an element of an array literal, an object literal or a list in parentheses, which can be part of a pattern
     * together with it.
     */
    Expression parseCoverElement() {
        SourceLocation earlier = parserContext.shorthandInitializer;
        parserContext.shorthandInitializer = null;
        Expression expression = readAssignmentExpression();
        if (earlier != null) {
            parserContext.shorthandInitializer = earlier;
        }
        return expression;
    }

    private Expression parseExponentiationExpression() {
        TokenType firstTokenType = tokens.current().type();
        Expression left = parserContext.primary.parseUnaryExpression();

        if (tokens.match(TokenType.EXP)) {
            if (isDisallowedExponentiationUnaryBaseToken(firstTokenType)
                    || (left instanceof AwaitExpression && !parserContext.isParenthesizedExpression(left))) {
                throw new JSSyntaxErrorException("Unary operator used immediately before exponentiation expression");
            }
            SourceLocation location = tokens.consumeLocation();
            Expression right = parseExponentiationExpression();
            return new BinaryExpression(BinaryOperator.EXP, left, right, location);
        }

        return left;
    }

    Expression parseExpression() {
        SourceLocation location = tokens.getLocation();
        List<Expression> expressionsList = new ArrayList<>();

        expressionsList.add(parseAssignmentExpression());

        while (tokens.consumeIf(TokenType.COMMA)) {
            expressionsList.add(parseAssignmentExpression());
        }

        if (expressionsList.size() == 1) {
            return expressionsList.get(0);
        }

        return new SequenceExpression(expressionsList, location);
    }

    /** Read the first expression in the head of a for loop, which is a target before {@code in} and {@code of}. */
    Expression parseForHeadExpression() {
        return readStandalone(() -> {
            Expression expression = readAssignmentExpression();
            if (tokens.match(TokenType.IN) || tokens.match(TokenType.OF)) {
                parserContext.shorthandInitializer = null;
            }
            return expression;
        });
    }

    /** Read the LeftHandSideExpression that a class extends. */
    Expression parseHeritage() {
        return readStandalone(parserContext.primary::parseCallExpression);
    }

    private Expression parseLogicalAndExpression() {
        Expression left = parseBinaryExpression(BinaryOperator.Precedence.BIT_OR.level);

        boolean hasLogicalAnd = false;
        while (tokens.match(TokenType.LOGICAL_AND)) {
            hasLogicalAnd = true;
            SourceLocation location = tokens.consumeLocation();
            Expression right = parseBinaryExpression(BinaryOperator.Precedence.BIT_OR.level);
            left = new BinaryExpression(BinaryOperator.LOGICAL_AND, left, right, location);
        }

        if (hasLogicalAnd && tokens.match(TokenType.NULLISH_COALESCING)) {
            throw new JSSyntaxErrorException("cannot mix '??' with '&&' or '||'");
        }

        return left;
    }

    private Expression parseLogicalOrExpression() {
        Expression left = parseLogicalAndExpression();

        if (tokens.match(TokenType.NULLISH_COALESCING)) {
            // Parse CoalesceExpression: left ?? right ?? ...
            // Cannot mix with || or && (ES2020 spec)
            do {
                SourceLocation location = tokens.consumeLocation();
                Expression right = parseBinaryExpression(BinaryOperator.Precedence.BIT_OR.level);
                left = new BinaryExpression(BinaryOperator.NULLISH_COALESCING, left, right, location);
            } while (tokens.match(TokenType.NULLISH_COALESCING));
            if (tokens.match(TokenType.LOGICAL_OR) || tokens.match(TokenType.LOGICAL_AND)) {
                throw new JSSyntaxErrorException("cannot mix '??' with '&&' or '||'");
            }
            return left;
        }

        boolean hasLogicalOr = false;
        while (tokens.match(TokenType.LOGICAL_OR)) {
            hasLogicalOr = true;
            SourceLocation location = tokens.consumeLocation();
            Expression right = parseLogicalAndExpression();
            left = new BinaryExpression(BinaryOperator.LOGICAL_OR, left, right, location);
        }

        if (hasLogicalOr && tokens.match(TokenType.NULLISH_COALESCING)) {
            throw new JSSyntaxErrorException("cannot mix '??' with '&&' or '||'");
        }

        return left;
    }

    private boolean peekPastParensIsArrow() {
        TokenCursor.TokenPosition start = tokens.saveTokenPosition();
        try {
            tokens.advance();
            int depth = 1;
            while (depth > 0 && !tokens.match(TokenType.EOF)) {
                if (tokens.match(TokenType.LPAREN)) {
                    depth++;
                } else if (tokens.match(TokenType.RPAREN)) {
                    depth--;
                }
                if (depth > 0) {
                    tokens.advance();
                }
            }
            if (depth == 0) {
                tokens.advance();
                // ArrowParameters [no LineTerminator here] =>
                return tokens.match(TokenType.ARROW) && !tokens.hasNewlineBefore();
            }
            return false;
        } finally {
            tokens.restoreTokenPosition(start);
        }
    }

    private ASTNode readArrowBody() {
        if (!tokens.match(TokenType.LBRACE)) {
            return parseAssignmentExpression();
        }
        boolean savedIn = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;
        BlockStatement body = parserContext.statements.parseBlockStatementAsBody();
        parserContext.inOperatorAllowed = savedIn;
        return body;
    }

    /**
     * Read an AssignmentExpression. When it is an array or object literal, it can still become a pattern, so a
     * shorthand initializer in it is left in {@link ParserContext#shorthandInitializer}.
     */
    private Expression readAssignmentExpression() {
        SourceLocation location = tokens.getLocation();

        // ES2024 12.7.1: Escaped contextual keywords (e.g. \u0061sync) are IDENTIFIER tokens, so an escaped `async`
        // before `function` on the same line is an identifier followed by a token that cannot follow it, as V8
        // reports it.
        if (tokens.match(TokenType.IDENTIFIER) && tokens.current().escaped()
                && JSKeyword.ASYNC.equals(tokens.current().value()) && tokens.nextOnSameLine(TokenType.FUNCTION)) {
            throw new JSSyntaxErrorException("Unexpected token 'function'");
        }
        if (tokens.match(TokenType.ASYNC)) {
            SourceLocation asyncLocation = location;
            TokenCursor.TokenPosition start = tokens.saveTokenPosition();

            tokens.advance();

            if (!tokens.hasNewlineBefore()) {
                if (tokens.match(TokenType.FUNCTION)) {
                    Expression asyncFunc = parserContext.functions.parseFunctionExpression(true, asyncLocation);
                    return parserContext.primary.parsePostPrimaryExpression(asyncFunc);
                }

                if (tokens.current().type().isIdentifierCandidate() && tokens.nextIs(TokenType.ARROW)) {
                    Identifier param = parserContext.parseIdentifier();
                    parserContext.validateBindingIdentifier(param.getName(), true);
                    if (tokens.hasNewlineBefore()) {
                        // ArrowParameters [no LineTerminator here] =>
                        throw new JSSyntaxErrorException("Unexpected token '=>'");
                    }
                    tokens.expect(TokenType.ARROW);

                    return parseArrowBody(new FunctionParams(List.of(param), null, null), true, asyncLocation);
                }

                if (tokens.match(TokenType.LPAREN) && peekPastParensIsArrow()) {
                    int enclosingAsyncNesting = parserContext.enterArrowFunction(true);
                    boolean savedInClassStaticInit = parserContext.inClassStaticInit;
                    parserContext.inClassStaticInit = false;
                    try {
                        tokens.advance();
                        FunctionParams funcParams = parserContext.functions.parseFunctionParameters();
                        tokens.advance();

                        return finishArrow(funcParams, readArrowBody(), true, location);
                    } finally {
                        parserContext.inClassStaticInit = savedInClassStaticInit;
                        parserContext.exitArrowFunction(enclosingAsyncNesting);
                    }
                }
            }

            tokens.restoreTokenPosition(start);
        }

        // YieldExpression is at AssignmentExpression level per ES2024 spec (14.4)
        // It must NOT be parsed at UnaryExpression level (e.g. "void yield" must be SyntaxError in generators)
        if (tokens.match(TokenType.YIELD) && !parserContext.isYieldIdentifierAllowed()) {
            if (parserContext.generatorFunctionNesting > 0) {
                if (!parserContext.inFunctionBody) {
                    throw new JSSyntaxErrorException(
                            "'yield' expression not allowed in formal parameters of a generator function");
                }
                SourceLocation yieldLocation = tokens.consumeLocation();

                boolean delegate = false;
                // Per ES2024 14.4: yield [no LineTerminator here] * AssignmentExpression
                if (!tokens.hasNewlineBefore() && tokens.match(TokenType.MUL)) {
                    delegate = true;
                    tokens.advance();
                }

                Expression argument = null;
                // yield* requires an operand, which a line terminator can precede.
                if (delegate || !tokens.hasNewlineBefore() && !isAfterExpression(tokens.current().type())) {
                    argument = parseAssignmentExpression();
                }

                return new YieldExpression(argument, delegate, yieldLocation);
            }
            // In strict mode outside a generator, yield is a reserved word — fall through
            // to parseConditionalExpression which will error when it hits yield
        }

        Expression left = parseConditionalExpression();

        if (tokens.match(TokenType.ARROW) && !tokens.hasNewlineBefore()) {
            parserContext.shorthandInitializer = null;
            FunctionParams params;
            if (ParserContext.isIdentifierReference(left)) {
                params = AssignmentPatterns.convertArrowParameters(parserContext, List.of(left));
            } else if (left instanceof SequenceExpression parenthesized) {
                params = AssignmentPatterns.convertArrowParameters(parserContext, parenthesized.getExpressions());
            } else {
                // [a] => 1, a + b => 1, (a)(b) => 1, and an arrow's body before a second arrow: no parameter list.
                throw new JSSyntaxErrorException("Malformed arrow function parameter list");
            }

            tokens.advance();

            return parseArrowBody(params, false, location);
        }

        AssignmentOperator operator = AssignmentOperator.fromToken(tokens.current().type());
        if (!(left instanceof ArrayExpression) && !(left instanceof ObjectExpression)
                || operator != null && operator != AssignmentOperator.ASSIGN) {
            // The literal is part of a larger expression, as in `{a = 1}.b`.
            parserContext.rejectShorthandInitializer();
        }
        if (operator != null) {
            parserContext.shorthandInitializer = null;
            if (!(left instanceof Identifier) && !(left instanceof MemberExpression)
                    && !(left instanceof ArrayExpression) && !(left instanceof ObjectExpression)
                    && !(left instanceof CallExpression)) {
                throw new JSSyntaxErrorException("Invalid left-hand side in assignment");
            }
            // Only `=` has a pattern on its left, which is not in parentheses (spec 13.15.1).
            if ((operator != AssignmentOperator.ASSIGN || parserContext.isParenthesizedExpression(left))
                    && (left instanceof ObjectExpression || left instanceof ArrayExpression)) {
                throw new JSSyntaxErrorException("Invalid left-hand side in assignment");
            }
            if (left instanceof Identifier newTargetId && "new.target".equals(newTargetId.getName())) {
                throw new JSSyntaxErrorException("Invalid left-hand side in assignment");
            }
            if (left instanceof Identifier importMetaId && "import.meta".equals(importMetaId.getName())) {
                throw new JSSyntaxErrorException("Invalid left-hand side in assignment");
            }
            // PrimaryExpression: this — AssignmentTargetType is "invalid" (spec 13.2.1)
            if (left instanceof Identifier thisId && JSKeyword.THIS.equals(thisId.getName())) {
                throw new JSSyntaxErrorException("Invalid left-hand side in assignment");
            }
            // In strict mode, CallExpression as assignment LHS is an early SyntaxError
            // (follows QuickJS; V8 uses web-compat runtime error instead)
            if (parserContext.strictMode && left instanceof CallExpression) {
                throw new JSSyntaxErrorException("Invalid left-hand side in assignment");
            }
            // OptionalExpression is never a valid assignment target (spec 13.15.1)
            if (left.containsOptionalChain()) {
                throw new JSSyntaxErrorException("Invalid left-hand side in assignment");
            }
            if (parserContext.strictMode && left instanceof Identifier identifier) {
                String identifierName = identifier.getName();
                if (JSKeyword.EVAL.equals(identifierName) || JSKeyword.ARGUMENTS.equals(identifierName)) {
                    throw new JSSyntaxErrorException("Unexpected eval or arguments in strict mode");
                }
            }

            location = tokens.getLocation();
            tokens.advance();
            Expression right = parseAssignmentExpression();

            if (operator == AssignmentOperator.ASSIGN
                    && (left instanceof ArrayExpression || left instanceof ObjectExpression)) {
                AssignmentPatterns.validateAssignmentPatternTarget(parserContext, left);
            }

            // Only a variable that is not in parentheses names an anonymous function (ES2024 13.15.2).
            boolean isIdentifierRef = left instanceof Identifier && !parserContext.isParenthesizedExpression(left);
            return new AssignmentExpression(left, operator, right, isIdentifierRef, location);
        }

        return left;
    }

    /**
     * Read an expression that cannot become a pattern as a whole: a shorthand initializer in it is an error unless it
     * is in a pattern that the expression contains. One in the literal around the expression stays as it is.
     */
    private Expression readStandalone(Supplier<Expression> reader) {
        SourceLocation enclosing = parserContext.shorthandInitializer;
        parserContext.shorthandInitializer = null;
        Expression expression = reader.get();
        parserContext.rejectShorthandInitializer();
        parserContext.shorthandInitializer = enclosing;
        return expression;
    }

    void validateForInOfAssignmentTarget(Expression expression) {
        AssignmentPatterns.validateForInOfAssignmentTarget(parserContext, expression);
    }

    /**
     * Whether a token can only follow an AssignmentExpression, never start one: a {@code yield} in front of it has no
     * operand.
     */
    private static boolean isAfterExpression(TokenType type) {
        return switch (type) {
            case COLON, COMMA, EOF, IN, RBRACE, RBRACKET, RPAREN, SEMICOLON -> true;
            default -> false;
        };
    }

    private static boolean isDisallowedExponentiationUnaryBaseToken(TokenType tokenType) {
        return UnaryExpression.UnaryOperator.prefixOperator(tokenType) != null;
    }

}
