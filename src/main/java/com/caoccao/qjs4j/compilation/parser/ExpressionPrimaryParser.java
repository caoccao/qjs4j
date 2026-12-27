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
import com.caoccao.qjs4j.compilation.ast.UnaryExpression.UnaryOperator;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.compilation.lexer.Token;
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.regexp.RegExpLiteralValue;
import com.caoccao.qjs4j.utils.Ascii;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

final class ExpressionPrimaryParser extends GrammarProduction {

    ExpressionPrimaryParser(ParserContext parserContext) {
        super(parserContext);
    }

    /**
     * Where a call is, for stack traces and errors: at the name right before its arguments, as V8 has it, whether that
     * is a variable or a property, or else at the parenthesis.
     *
     * @param callee
     *            the callee
     * @param parenthesis
     *            the location of the opening parenthesis
     */
    private SourceLocation callLocation(Expression callee, SourceLocation parenthesis) {
        if (parserContext.isParenthesizedExpression(callee)) {
            return parenthesis;
        }
        if (callee instanceof Identifier) {
            return callee.getLocation();
        }
        return callee instanceof MemberExpression member && !member.isComputed()
                && member.getProperty() instanceof Identifier name
                && !ParserContext.isAlwaysReservedIdentifierName(name.getName()) ? name.getLocation() : parenthesis;
    }

    private boolean continuesOptionalChain(Expression base) {
        return base.isPartOfOptionalChain() && !parserContext.isParenthesizedExpression(base);
    }

    private CallExpression createCallExpression(Expression callee, List<Expression> arguments, boolean optional,
            SourceLocation location) {
        CallExpression callExpression = new CallExpression(callee, arguments, optional, continuesOptionalChain(callee),
                location);
        if (callExpression.isDirectEvalCall()) {
            parserContext.recordDirectEvalCall(location.offset());
        }
        return callExpression;
    }

    private MemberExpression createMemberExpression(Expression object, Expression property, boolean computed,
            boolean optional, SourceLocation location) {
        return new MemberExpression(object, property, computed, optional, continuesOptionalChain(object), location);
    }

    /**
     * {@code async (a, ...b)}: a call of a function that is named {@code async}, or the parameters of an async arrow
     * function. Both are read the same way, because only {@code =>} tells them apart.
     *
     * @return the call, or before {@code =>} a sequence of the parameters, even if there is only one or none
     */
    private Expression parseAsyncCallOrParameters(Expression async) {
        SourceLocation location = tokens.getLocation();
        boolean enclosingAwaitIsIdentifier = parserContext.awaitIsIdentifier;
        parserContext.awaitIsIdentifier = false;
        List<Expression> arguments = parseCallArguments(true);
        if (tokens.match(TokenType.ARROW)) {
            if (parserContext.awaitIsIdentifier) {
                throw new JSSyntaxErrorException("'await' is not a valid identifier name in an async function");
            }
            parserContext.awaitIsIdentifier = enclosingAwaitIsIdentifier;
            AssignmentPatterns.checkRestParameter(parserContext, arguments);
            return new SequenceExpression(arguments, location);
        }
        parserContext.awaitIsIdentifier |= enclosingAwaitIsIdentifier;
        parserContext.rejectShorthandInitializer();
        return createCallExpression(async, arguments, false, async.getLocation());
    }

    private List<Expression> parseCallArguments() {
        return parseCallArguments(false);
    }

    /**
     * {@code (a, ...b)}, in which a comma can follow the last argument, but not stand for one.
     *
     * @param cover
     *            whether the arguments can still become parameters, so that shorthand initializers are allowed in them
     */
    private List<Expression> parseCallArguments(boolean cover) {
        tokens.advance();
        List<Expression> args = new ArrayList<>();
        boolean savedIn = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;
        while (!tokens.match(TokenType.RPAREN)) {
            SourceLocation spreadLocation = tokens.match(TokenType.ELLIPSIS) ? tokens.consumeLocation() : null;
            Expression argument = cover
                    ? parserContext.expressions.parseCoverElement()
                    : parserContext.expressions.parseAssignmentExpression();
            if (cover && spreadLocation != null && tokens.match(TokenType.COMMA)) {
                parserContext.markSpreadBeforeComma(argument);
            }
            args.add(spreadLocation != null ? new SpreadElement(argument, spreadLocation) : argument);
            if (!tokens.consumeIf(TokenType.COMMA)) {
                break;
            }
        }
        parserContext.inOperatorAllowed = savedIn;
        if (!tokens.consumeIf(TokenType.RPAREN)) {
            throw new JSSyntaxErrorException("missing ) after argument list");
        }
        return args;
    }

    private Expression parseCallChain(Expression expr) {
        // V8 locates a property at its name before the first call or optional link of a chain, and at its dot after it.
        boolean member = !(expr instanceof CallExpression) || parserContext.isParenthesizedExpression(expr);
        while (true) {
            switch (tokens.current().type()) {
                case TEMPLATE_SPAN, TEMPLATE_TAIL -> {
                    if (expr.isPartOfOptionalChain() && !parserContext.isParenthesizedExpression(expr)) {
                        throw new JSSyntaxErrorException("Invalid tagged template on optional chain");
                    }
                    expr = parseTaggedTemplate(expr);
                }
                case LPAREN -> {
                    if (expr instanceof Identifier identifier && JSKeyword.IMPORT.equals(identifier.getName())) {
                        throw new JSSyntaxErrorException("Unexpected token '('");
                    }
                    expr = parseCallSuffix(expr);
                    member = false;
                }
                case OPTIONAL_CHAINING -> {
                    expr = parseOptionalLink(expr);
                    member = false;
                }
                case DOT -> {
                    SourceLocation dot = tokens.consumeLocation();
                    expr = parseNamedMember(expr, member ? tokens.getLocation() : dot);
                }
                case LBRACKET -> expr = parseComputedMember(expr, false, tokens.getLocation());
                default -> {
                    return expr;
                }
            }
        }
    }

    Expression parseCallExpression() {
        boolean startsWithAsync = tokens.match(TokenType.ASYNC);
        Expression expr = parseMemberExpression();
        if (startsWithAsync && expr instanceof Identifier && tokens.match(TokenType.LPAREN)
                && !tokens.hasNewlineBefore()) {
            expr = parseAsyncCallOrParameters(expr);
        }
        return parseCallChain(expr);
    }

    private Expression parseCallSuffix(Expression callee) {
        SourceLocation location = callLocation(callee, tokens.getLocation());
        return createCallExpression(callee, parseCallArguments(), false, location);
    }

    /** {@code object[property]}, located at its bracket or, when it is optional, at the {@code ?.} before it. */
    private Expression parseComputedMember(Expression object, boolean optional, SourceLocation location) {
        tokens.expect(TokenType.LBRACKET);
        boolean savedIn = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;
        Expression property = parserContext.expressions.parseExpression();
        parserContext.inOperatorAllowed = savedIn;
        tokens.expect(TokenType.RBRACKET);
        return createMemberExpression(object, property, true, optional, location);
    }

    private SpreadElement parseCoverRestElement() {
        SourceLocation location = tokens.consumeLocation();
        Expression argument = switch (tokens.current().type()) {
            case LBRACKET -> parserContext.objectAndArray.parseArrayExpression();
            case LBRACE -> parserContext.objectAndArray.parseObjectExpression();
            default -> parserContext.parseIdentifier();
        };
        if (tokens.match(TokenType.ASSIGN)) {
            throw new JSSyntaxErrorException("Rest parameter may not have a default initializer");
        }
        if (tokens.match(TokenType.COMMA)) {
            throw new JSSyntaxErrorException("Rest parameter must be last formal parameter");
        }
        return new SpreadElement(argument, location);
    }

    /** {@code import.meta}, {@code import.defer(specifier)} or {@code import(specifier, options)}. */
    private Expression parseImportExpression(SourceLocation location) {
        tokens.requireUnescapedToken("Unexpected token IMPORT");
        tokens.advance(); // consume 'import'
        if (tokens.match(TokenType.DOT)) {
            if (tokens.nextIs(TokenType.IDENTIFIER) && "meta".equals(tokens.next().value())
                    && !tokens.next().escaped()) {
                if (!parserContext.moduleMode) {
                    throw new JSSyntaxErrorException("Cannot use 'import.meta' outside a module");
                }
                // import.meta
                tokens.advance(); // consume '.'
                tokens.advance(); // consume 'meta'
                return new Identifier("import.meta", location);
            } else if (tokens.nextIs(TokenType.IDENTIFIER) && "defer".equals(tokens.next().value())
                    && !tokens.next().escaped()) {
                // import.defer(specifier)
                tokens.advance(); // consume '.'
                tokens.advance(); // consume 'defer'
                tokens.expect(TokenType.LPAREN);
                Expression source = parserContext.expressions.parseAssignmentExpression();
                tokens.expect(TokenType.RPAREN);
                return new ImportExpression(source, null, true, location);
            } else {
                throw new JSSyntaxErrorException("The only valid meta property for import is 'import.meta'");
            }
        } else if (tokens.consumeIf(TokenType.LPAREN)) {
            boolean savedInOperatorAllowed = parserContext.inOperatorAllowed;
            parserContext.inOperatorAllowed = true;
            try {
                Expression source = parserContext.expressions.parseAssignmentExpression();
                Expression options = null;
                if (tokens.consumeIf(TokenType.COMMA)) {
                    if (!tokens.match(TokenType.RPAREN)) {
                        options = parserContext.expressions.parseAssignmentExpression();
                        if (tokens.consumeIf(TokenType.COMMA)) {
                        }
                    }
                }
                tokens.expect(TokenType.RPAREN);
                return new ImportExpression(source, options, location);
            } finally {
                parserContext.inOperatorAllowed = savedInOperatorAllowed;
            }
        } else {
            throw new JSSyntaxErrorException("Unexpected token " + tokens.current().type());
        }
    }

    /** {@code true}, {@code false} or {@code null}, which may not be written with an escape. */
    private Expression parseKeywordLiteral(Object value, SourceLocation location) {
        tokens.requireUnescapedToken("Keyword must not contain escaped characters");
        tokens.advance();
        return new Literal(value, location);
    }

    Expression parseMemberExpression() {
        if (tokens.match(TokenType.NEW)) {
            SourceLocation location = tokens.getLocation();
            tokens.requireUnescapedToken("Unexpected token NEW");
            tokens.advance();

            // Handle new.target meta-property
            if (tokens.match(TokenType.DOT) && tokens.nextIs(TokenType.IDENTIFIER)
                    && JSKeyword.TARGET.equals(tokens.next().value())) {
                if (tokens.next().escaped()) {
                    throw new JSSyntaxErrorException("'new.target' must not contain escaped characters");
                }
                if (parserContext.newTargetNesting == 0 && !parserContext.inClassInitializer) {
                    if (parserContext.isEval) {
                        if (!parserContext.allowNewTargetInEval) {
                            throw new JSSyntaxErrorException("new.target expression is not allowed here");
                        }
                    } else {
                        throw new JSSyntaxErrorException("new.target expression is not allowed here");
                    }
                }
                tokens.advance(); // consume '.'
                tokens.advance(); // consume 'target'
                return new Identifier("new.target", location);
            }

            boolean startsWithImport = tokens.match(TokenType.IMPORT);
            if (startsWithImport && tokens.nextIs(TokenType.LPAREN)) {
                throw new JSSyntaxErrorException("Unexpected import call in constructor position");
            }

            Expression callee = parseMemberExpression();
            if (startsWithImport && callee instanceof ImportExpression) {
                throw new JSSyntaxErrorException("Unexpected import call in constructor position");
            }

            while (true) {
                if (tokens.consumeIf(TokenType.DOT)) {
                    callee = parseNamedMember(callee, tokens.getLocation());
                } else if (tokens.match(TokenType.LBRACKET)) {
                    // A computed member is located at its `[`, as in the call loop and as V8 reports it.
                    callee = parseComputedMember(callee, false, tokens.getLocation());
                } else if (tokens.match(TokenType.TEMPLATE_SPAN) || tokens.match(TokenType.TEMPLATE_TAIL)) {
                    // No optional chain can reach here: `new a?.b` is rejected, and a parenthesized
                    // chain such as `new (a?.b)`x`` is an ordinary tag.
                    callee = parseTaggedTemplate(callee);
                } else {
                    break;
                }
            }
            if (tokens.match(TokenType.OPTIONAL_CHAINING)) {
                throw new JSSyntaxErrorException("Invalid optional chain from new expression");
            }

            List<Expression> args = tokens.match(TokenType.LPAREN) ? parseCallArguments() : new ArrayList<>();
            return new NewExpression(callee, args, location);
        }

        Expression expr = parsePrimaryExpression();
        while (true) {
            if (tokens.match(TokenType.DOT)) {
                tokens.advance();
                expr = parseNamedMember(expr, tokens.getLocation());
            } else if (tokens.match(TokenType.LBRACKET)) {
                // A computed member is located at its `[`, as in the call loop and as V8 reports it.
                expr = parseComputedMember(expr, false, tokens.getLocation());
            } else {
                break;
            }
        }
        return expr;
    }

    Expression parseMemberPropertyName() {
        TokenType type = tokens.current().type();
        if (type.isIdentifierName()) {
            return tokens.consumeIdentifierName();
        }
        if (type == TokenType.PRIVATE_NAME) {
            return parserContext.consumePrivateName();
        }
        if (type == TokenType.EOF) {
            throw new JSSyntaxErrorException("Unexpected end of input");
        }
        throw tokens.unexpectedToken();
    }

    private Expression parseNamedMember(Expression base, SourceLocation location) {
        return createMemberExpression(base, parseMemberPropertyName(), false, false, location);
    }

    /** A number literal, which strict code may not write with a leading zero: neither 010, which is octal, nor 08. */
    private Expression parseNumberToken(SourceLocation location) {
        String value = tokens.current().value();
        if (parserContext.strictMode && value.length() > 1 && value.charAt(0) == '0'
                && Ascii.isDigit(value.charAt(1))) {
            throw new JSSyntaxErrorException(radixOf(value) == 8
                    ? "Octal literals are not allowed in strict mode."
                    : "Decimals with leading zeros are not allowed in strict mode.");
        }
        tokens.advance();
        return parseNumericLiteral(value, location, false);
    }

    private Expression parseOptionalLink(Expression base) {
        SourceLocation location = tokens.consumeLocation();
        if (tokens.match(TokenType.LPAREN)) {
            return createCallExpression(base, parseCallArguments(), true, location);
        }
        if (tokens.match(TokenType.LBRACKET)) {
            return parseComputedMember(base, true, location);
        }
        return createMemberExpression(base, parseMemberPropertyName(), false, true, location);
    }

    /**
     * A parenthesized expression, or an arrow function's parameter list, which it covers. Both are read the same way
     * whatever they start with, because only {@code =>} tells them apart.
     *
     * @return the expression, or before {@code =>} a sequence of the parameters, even if there is only one or none
     */
    private Expression parseParenthesized(SourceLocation location) {
        tokens.advance();
        List<Expression> elements = new ArrayList<>();
        // `()`, `(a,)` and `(a, ...b)` are parameter lists and nothing else. This is the token that makes them one.
        Token parametersOnly = null;
        boolean savedIn = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;
        do {
            if (tokens.match(TokenType.RPAREN)) {
                parametersOnly = tokens.current();
                break;
            }
            if (tokens.match(TokenType.ELLIPSIS)) {
                parametersOnly = tokens.current();
                elements.add(parseCoverRestElement());
                break;
            }
            elements.add(parserContext.expressions.parseCoverElement());
        } while (tokens.consumeIf(TokenType.COMMA));
        parserContext.inOperatorAllowed = savedIn;
        tokens.expect(TokenType.RPAREN);

        if (tokens.match(TokenType.ARROW)) {
            return new SequenceExpression(elements, location);
        }
        if (parametersOnly != null) {
            throw tokens.unexpectedToken(parametersOnly);
        }
        parserContext.rejectShorthandInitializer();
        Expression expression = elements.size() == 1 ? elements.get(0) : new SequenceExpression(elements, location);
        parserContext.markParenthesizedExpression(expression);
        return expression;
    }

    Expression parsePostfixExpression() {
        Expression expr = parseCallExpression();

        if (!tokens.hasNewlineBefore() && (tokens.match(TokenType.INC) || tokens.match(TokenType.DEC))) {
            if (expr instanceof Identifier identifier) {
                String identifierName = identifier.getName();
                if ("import.meta".equals(identifierName) || "new.target".equals(identifierName)
                        || JSKeyword.THIS.equals(identifierName)) {
                    throw new JSSyntaxErrorException("Invalid left-hand side expression in postfix operation");
                }
                if (parserContext.strictMode
                        && (JSKeyword.EVAL.equals(identifierName) || JSKeyword.ARGUMENTS.equals(identifierName))) {
                    throw new JSSyntaxErrorException("Invalid left-hand side expression in postfix operation");
                }
            }
            // In strict mode, CallExpression as update operand is an early SyntaxError (spec 13.4.1)
            if (parserContext.strictMode && expr instanceof CallExpression) {
                throw new JSSyntaxErrorException("Invalid left-hand side expression in postfix operation");
            }
            if (expr.containsOptionalChain()) {
                throw new JSSyntaxErrorException("Invalid left-hand side expression in postfix operation");
            }
            UnaryOperator op = tokens.match(TokenType.INC) ? UnaryOperator.INC : UnaryOperator.DEC;
            SourceLocation location = tokens.consumeLocation();
            return new UnaryExpression(op, expr, false, location);
        }

        return expr;
    }

    Expression parsePrimaryExpression() {
        SourceLocation location = tokens.getLocation();

        return switch (tokens.current().type()) {
            case NUMBER -> parseNumberToken(location);
            case BIGINT -> parseNumericLiteral(tokens.consumeValue(), location, true);
            case STRING -> new Literal(tokens.consumeValue(), location);
            case TEMPLATE_SPAN, TEMPLATE_TAIL -> parserContext.templates.parseTemplateLiteral(false);
            case TRUE -> parseKeywordLiteral(true, location);
            case FALSE -> parseKeywordLiteral(false, location);
            case NULL -> parseKeywordLiteral(null, location);
            case ASYNC -> tokens.nextOnSameLine(TokenType.FUNCTION)
                    ? parserContext.functions.parseFunctionExpression(true, tokens.consumeLocation())
                    : parserContext.parseIdentifier();
            case IDENTIFIER, AS, AWAIT, YIELD, FROM, OF, LET -> parserContext.parseIdentifier();
            case PRIVATE_NAME -> throw privateNameOutsideIn();
            case THIS -> {
                tokens.advance();
                yield new Identifier(JSKeyword.THIS, location);
            }
            case LPAREN -> parseParenthesized(location);
            case DIV, DIV_ASSIGN -> {
                // An operand that starts with a slash is a regular expression, as in V8's ParsePrimaryExpression().
                String value = tokens.rescanAsRegex().value();
                tokens.advance();
                yield new Literal(new RegExpLiteralValue(value), location);
            }
            case LBRACKET -> parserContext.objectAndArray.parseArrayExpression();
            case LBRACE -> parserContext.objectAndArray.parseObjectExpression();
            case FUNCTION -> parserContext.functions.parseFunctionExpression();
            case CLASS -> parserContext.classes().parseClassExpression();
            case AT -> {
                parserContext.classes().parseDecoratorList();
                // After decorators, must be a class expression
                if (!tokens.match(TokenType.CLASS)) {
                    throw new JSSyntaxErrorException("Decorators are not valid here");
                }
                yield parserContext.classes().parseClassExpression();
            }
            case IMPORT -> parseImportExpression(location);
            case SUPER -> parseSuper(location);
            default -> throw tokens.unexpectedToken();
        };
    }

    Expression parsePropertyName() {
        TokenType type = tokens.current().type();
        if (type != TokenType.NULL && type.isIdentifierName()) {
            return tokens.consumeIdentifierName();
        }
        SourceLocation location = tokens.getLocation();
        return switch (type) {
            case PRIVATE_NAME -> parserContext.consumePrivateName();
            case STRING -> new Literal(tokens.consumeValue(), location);
            case NUMBER -> parseNumberToken(location);
            case BIGINT -> parseNumericLiteral(tokens.consumeValue(), location, true);
            case LBRACKET -> {
                tokens.advance();
                // Allow 'in' operator inside computed property names
                boolean savedInOperatorAllowed = parserContext.inOperatorAllowed;
                parserContext.inOperatorAllowed = true;
                Expression expr = parserContext.expressions.parseAssignmentExpression();
                parserContext.inOperatorAllowed = savedInOperatorAllowed;
                tokens.expect(TokenType.RBRACKET);
                yield expr;
            }
            case NULL -> {
                tokens.advance();
                yield new Literal(null, location);
            }
            default -> throw new JSSyntaxErrorException("Unexpected end of input");
        };
    }

    /** {@code super} as a call in a derived constructor or as the base of a property access. */
    private Expression parseSuper(SourceLocation location) {
        tokens.advance();
        if (tokens.match(TokenType.LPAREN)) {
            if (parserContext.inDerivedConstructor) {
                return new Identifier(JSKeyword.SUPER, location);
            }
            throw new JSSyntaxErrorException("'super' keyword unexpected here");
        }
        if (parserContext.superPropertyAllowed && (tokens.match(TokenType.DOT) || tokens.match(TokenType.LBRACKET))) {
            return new Identifier(JSKeyword.SUPER, location);
        }
        throw new JSSyntaxErrorException("'super' keyword unexpected here");
    }

    private Expression parseTaggedTemplate(Expression tag) {
        SourceLocation location = tokens.getLocation();
        return new TaggedTemplateExpression(tag, parserContext.templates.parseTemplateLiteral(true), location);
    }

    Expression parseUnaryExpression() {
        if (tokens.match(TokenType.AWAIT)) {
            if (tokens.current().escaped() && parserContext.isAwaitExpressionAllowed()) {
                throw new JSSyntaxErrorException("Keyword must not contain escaped characters");
            }
            if (!parserContext.inFunctionBody && parserContext.isAwaitExpressionAllowed()) {
                throw new JSSyntaxErrorException("Illegal await-expression in formal parameters of async function");
            }
            if (!parserContext.isAwaitExpressionAllowed()) {
                if (parserContext.isAwaitIdentifierAllowed()) {
                    return parsePostfixExpression();
                }
                throw new JSSyntaxErrorException("Unexpected reserved word");
            }
            SourceLocation location = tokens.consumeLocation();
            Expression argument = parseUnaryExpression();
            return new AwaitExpression(argument, location);
        }

        if (tokens.match(TokenType.YIELD)) {
            // In non-strict, non-generator contexts, yield is a valid identifier
            if (parserContext.isYieldIdentifierAllowed()) {
                return parsePostfixExpression();
            }
            // In strict mode outside a generator, yield is a reserved word
            if (parserContext.generatorFunctionNesting == 0) {
                throw new JSSyntaxErrorException("Unexpected strict mode reserved word");
            }
            // YieldExpression is only valid at AssignmentExpression level (spec 14.4),
            // not at UnaryExpression level. E.g. "void yield" must be SyntaxError.
            throw new JSSyntaxErrorException("Unexpected token 'yield'");
        }

        if (tokens.match(TokenType.INC) || tokens.match(TokenType.DEC)) {
            UnaryOperator op = tokens.match(TokenType.INC) ? UnaryOperator.INC : UnaryOperator.DEC;
            SourceLocation location = tokens.consumeLocation();
            Expression operand = parseUnaryExpression();
            if (operand instanceof Identifier identifier) {
                String identifierName = identifier.getName();
                if ("import.meta".equals(identifierName) || "new.target".equals(identifierName)
                        || JSKeyword.THIS.equals(identifierName)) {
                    throw new JSSyntaxErrorException("Invalid left-hand side expression in prefix operation");
                }
                if (parserContext.strictMode
                        && (JSKeyword.EVAL.equals(identifierName) || JSKeyword.ARGUMENTS.equals(identifierName))) {
                    throw new JSSyntaxErrorException("Invalid left-hand side expression in prefix operation");
                }
            }
            // In strict mode, CallExpression as update operand is an early SyntaxError (spec 13.4.1)
            if (parserContext.strictMode && operand instanceof CallExpression) {
                throw new JSSyntaxErrorException("Invalid left-hand side expression in prefix operation");
            }
            if (operand.containsOptionalChain()) {
                throw new JSSyntaxErrorException("Invalid left-hand side expression in prefix operation");
            }
            return new UnaryExpression(op, operand, true, location);
        }

        UnaryOperator op = UnaryOperator.prefixOperator(tokens.current().type());
        if (op != null) {
            SourceLocation location = tokens.consumeLocation();
            Expression operand = parseUnaryExpression();
            if (op == UnaryOperator.DELETE) {
                // The early error is stated over IdentifierReference. `this` and `new.target` are
                // parsed as Identifier nodes but are a PrimaryExpression and a MetaProperty, so
                // `delete this` and `delete new.target` are legal in strict mode and evaluate to
                // true.
                if (parserContext.strictMode && ParserContext.isIdentifierReference(operand)) {
                    throw new JSSyntaxErrorException("Delete of an unqualified identifier in strict mode.");
                }
                if (isPrivateDeleteTarget(operand)) {
                    throw new JSSyntaxErrorException("Private fields can not be deleted");
                }
            }
            return new UnaryExpression(op, operand, true, location);
        }

        return parsePostfixExpression();
    }

    /**
     * A private name begins an expression only as the left operand of {@code in}, which the relational parser takes
     * before it gets here: {@code (#x in o)} is a brand check, {@code (#x) in o} and {@code #x + 1} are errors.
     *
     * @return the error to throw
     */
    private JSSyntaxErrorException privateNameOutsideIn() {
        String name = tokens.current().value();
        String fieldName = name.substring(1);
        if (!parserContext.isPrivateNameAccessible(fieldName)) {
            return ParserContext.undeclaredPrivateName(fieldName);
        }
        return new JSSyntaxErrorException("Unexpected identifier '" + name + "'");
    }

    private static boolean isPrivateDeleteTarget(Expression expression) {
        if (expression instanceof MemberExpression memberExpression) {
            return memberExpression.getProperty() instanceof PrivateIdentifier;
        }
        return false;
    }

    private static Literal parseNumericLiteral(String token, SourceLocation location, boolean bigInt) {
        String digits = token.replace("_", "");
        int radix = radixOf(digits);
        if (radix != 10 && !Ascii.isDigit(digits.charAt(1))) {
            digits = digits.substring(2);
        }
        if (bigInt) {
            return new Literal(new BigInteger(digits, radix), location);
        }
        double value = radix == 10 ? Double.parseDouble(digits) : new BigInteger(digits, radix).doubleValue();
        int intValue = (int) value;
        return intValue == value ? new Literal(intValue, location) : new Literal(value, location);
    }

    /** The radix of a number literal: a prefix tells it, and a leading zero before nothing but octal digits. */
    private static int radixOf(String digits) {
        if (digits.length() < 2 || digits.charAt(0) != '0') {
            return 10;
        }
        return switch (digits.charAt(1)) {
            case 'x', 'X' -> 16;
            case 'o', 'O' -> 8;
            case 'b', 'B' -> 2;
            default -> digits.chars().allMatch(digit -> digit >= '0' && digit <= '7') ? 8 : 10;
        };
    }
}
