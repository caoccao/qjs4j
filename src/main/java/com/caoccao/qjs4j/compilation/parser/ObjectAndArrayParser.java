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
import com.caoccao.qjs4j.compilation.lexer.Token;
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** The expression and binding productions for array and object literals. */
final class ObjectAndArrayParser extends GrammarProduction {
    ObjectAndArrayParser(ParserContext context) {
        super(context);
    }

    /** Elisions and trailing commas use the same grammar in both forms. */
    private <T extends Pattern> List<T> parseArrayElements(Function<ObjectAndArrayParser, T> element,
            TokenType expectedAfterElement) {
        tokens.expect(TokenType.LBRACKET);
        List<T> elements = new ArrayList<>();
        boolean savedIn = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;
        while (!tokens.match(TokenType.RBRACKET) && !tokens.match(TokenType.EOF)) {
            if (tokens.consumeIf(TokenType.COMMA)) {
                elements.add(null);
            } else {
                elements.add(element.apply(this));
                if (!tokens.consumeIf(TokenType.COMMA)) {
                    if (!tokens.match(TokenType.RBRACKET) && !tokens.match(TokenType.EOF)) {
                        tokens.expect(expectedAfterElement);
                    }
                    break;
                }
            }
        }
        parserContext.inOperatorAllowed = savedIn;
        tokens.expect(TokenType.RBRACKET);
        return elements;
    }

    ArrayExpression parseArrayExpression() {
        SourceLocation location = tokens.getLocation();
        return new ArrayExpression(parseArrayElements(ObjectAndArrayParser::parseExpressionElement, TokenType.RBRACKET),
                location);
    }

    private ArrayPattern parseArrayPattern() {
        SourceLocation location = tokens.getLocation();
        return new ArrayPattern(parseArrayElements(ObjectAndArrayParser::parseBindingElement, TokenType.COMMA),
                location);
    }

    private Pattern parseBindingDefault(Pattern value) {
        if (!tokens.match(TokenType.ASSIGN)) {
            return value;
        }
        SourceLocation location = tokens.consumeLocation();
        return new AssignmentPattern(value, parserContext.expressions.parseAssignmentExpression(), location);
    }

    private Pattern parseBindingElement() {
        if (tokens.match(TokenType.ELLIPSIS)) {
            SourceLocation location = tokens.consumeLocation();
            Pattern argument = parseNestedPattern();
            if (tokens.match(TokenType.COMMA)) {
                throw new JSSyntaxErrorException("Rest element must be last element");
            }
            if (!tokens.match(TokenType.RBRACKET)) {
                tokens.expect(TokenType.RBRACKET);
            }
            return new RestElement(argument, location);
        }
        return parseBindingDefault(parseNestedPattern());
    }

    private Expression parseExpressionElement() {
        if (tokens.match(TokenType.ELLIPSIS)) {
            SourceLocation location = tokens.consumeLocation();
            return new SpreadElement(parseSpreadArgument(ExpressionParser::parseCoverElement), location);
        }
        return parserContext.expressions.parseCoverElement();
    }

    /** Parse what a part of another pattern is bound to. As V8 does, name an expression as what it is. */
    private Pattern parseNestedPattern() {
        TokenType type = tokens.current().type();
        boolean isOperator = type == TokenType.AWAIT && !parserContext.isAwaitIdentifierAllowed()
                || type == TokenType.YIELD && parserContext.generatorFunctionNesting > 0;
        if (type == TokenType.LBRACE || type == TokenType.LBRACKET || type.isIdentifierCandidate() && !isOperator
                || type == TokenType.RBRACE || type == TokenType.RBRACKET || type == TokenType.COMMA
                || type == TokenType.EOF) {
            return parsePattern();
        }
        throw AssignmentPatterns.invalidBinding(parserContext.expressions.parseAssignmentExpression());
    }

    Expression parseObjectExpression() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.LBRACE);

        List<ObjectExpressionProperty> properties = new ArrayList<>();
        boolean savedIn = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;

        while (!tokens.match(TokenType.RBRACE) && !tokens.match(TokenType.EOF)) {
            // Spread property: {...expr}
            if (tokens.match(TokenType.ELLIPSIS)) {
                tokens.advance();
                // The rest element of an object pattern is no pattern itself.
                Expression argument = parseSpreadArgument(ExpressionParser::parseAssignmentExpression);
                properties.add(new ObjectExpressionProperty(null, argument, "spread", false, false, false));
                if (!tokens.consumeIf(TokenType.COMMA)) {
                    break;
                }
                continue;
            }

            boolean isAsync = false;
            boolean isGenerator = false;

            // Capture the method start location before any modifiers (async, *)
            SourceLocation methodStartLocation = tokens.getLocation();

            // Check for 'async' modifier (only if NOT followed by colon, comma, etc.)
            if (tokens.match(TokenType.ASYNC)) {
                // Peek ahead to determine if this is a modifier or property name
                TokenType nextType = tokens.next().type();
                if (nextType == TokenType.COLON || nextType == TokenType.COMMA || nextType == TokenType.RBRACE
                        || nextType == TokenType.LPAREN || nextType == TokenType.ASSIGN) {
                    // { async: value }, { async, ... }, { async }, { async() {} }, { async = x }
                    // async is a property name, not a modifier
                } else if (tokens.nextOnSameLine()) {
                    // async is likely a modifier for method (an escaped async is an IDENTIFIER token, a name)
                    isAsync = true;
                    tokens.advance();
                }
            }

            // Check for generator *
            if (tokens.match(TokenType.MUL)) {
                isGenerator = true;
                tokens.advance();
            }

            // Check for getter/setter: get name() {} or set name(v) {}
            // Similar to parseClassElement logic
            // An escaped get or set is only a property name.
            if (!isAsync && !isGenerator && tokens.match(TokenType.IDENTIFIER) && !tokens.current().escaped()) {
                String name = tokens.current().value();
                if ((JSKeyword.GET.equals(name) || JSKeyword.SET.equals(name)) && !tokens.nextIs(TokenType.COLON)
                        && !tokens.nextIs(TokenType.COMMA) && !tokens.nextIs(TokenType.LPAREN)
                        && !tokens.nextIs(TokenType.RBRACE) && !tokens.nextIs(TokenType.ASSIGN)) {
                    String kind = name;
                    tokens.advance(); // consume 'get' or 'set'

                    // Parse property name after get/set (may be computed)
                    boolean computed = tokens.match(TokenType.LBRACKET);
                    Expression key = parseObjectKey();

                    FunctionExpression value = parseObjectMethod(kind, methodStartLocation, false, false);
                    properties.add(new ObjectExpressionProperty(key, value, kind, computed, false, false));

                    if (!tokens.consumeIf(TokenType.COMMA)) {
                        break;
                    }
                    continue;
                }
            }

            // If no async/generator prefix, update methodStartLocation to the property name position
            if (!isAsync && !isGenerator) {
                methodStartLocation = tokens.getLocation();
            }

            // Parse property name (can be identifier, string, number, or computed [expr])
            Token keyToken = tokens.current();
            boolean computed = tokens.match(TokenType.LBRACKET);
            Expression key = parseObjectKey();

            // Determine if this is a method or regular property
            if ((isAsync || isGenerator) && !tokens.match(TokenType.LPAREN)) {
                throw tokens.unexpectedToken();
            }
            if (tokens.match(TokenType.LPAREN)) {
                // Method shorthand: name() {} or async name() {} or *name() {} or async *name() {}
                FunctionExpression value = parseObjectMethod("method", methodStartLocation, isAsync, isGenerator);
                properties.add(new ObjectExpressionProperty(key, value, "init", computed, false, true));
            } else if (tokens.match(TokenType.COLON)) {
                // Regular property: key: value
                tokens.advance();
                Expression value = parserContext.expressions.parseCoverElement();
                properties.add(new ObjectExpressionProperty(key, value, "init", computed, false, false));
            } else if (!computed && key instanceof Identifier keyId && (tokens.match(TokenType.COMMA)
                    || tokens.match(TokenType.RBRACE) || tokens.match(TokenType.ASSIGN))) {
                // Shorthand property: {x} or CoverInitializedName: {x = defaultExpr}
                // Following QuickJS: the shorthand value is an IdentifierReference,
                // so yield/await must be valid identifiers in the current context.
                // Always-reserved words (e.g. this, break, if) can never be IdentifierReferences.
                if (parserContext.isAlwaysReservedIdentifier(keyId.getName())) {
                    throw tokens.unexpectedToken(keyToken);
                }
                if (parserContext.strictMode && parserContext.isStrictReservedIdentifier(keyId.getName())) {
                    throw new JSSyntaxErrorException("Unexpected strict mode reserved word");
                }
                if (JSKeyword.YIELD.equals(keyId.getName()) && !parserContext.isYieldIdentifierAllowed()) {
                    throw new JSSyntaxErrorException("Unexpected reserved word");
                }
                if (JSKeyword.AWAIT.equals(keyId.getName())) {
                    if (parserContext.isAwaitExpressionAllowed() || parserContext.inClassStaticInit) {
                        throw new JSSyntaxErrorException("Unexpected reserved word");
                    }
                    parserContext.awaitIsIdentifier = true;
                }
                // The shorthand value is an IdentifierReference to the variable.
                parserContext.recordArgumentsUse(keyId.getName());
                Expression value;
                if (tokens.match(TokenType.ASSIGN)) {
                    SourceLocation initializer = tokens.consumeLocation();
                    if (parserContext.shorthandInitializer == null) {
                        parserContext.shorthandInitializer = initializer;
                    }
                    Expression defaultValue = parserContext.expressions.parseAssignmentExpression();
                    value = new AssignmentExpression(keyId, AssignmentOperator.ASSIGN, defaultValue, true,
                            keyId.getLocation());
                } else {
                    value = keyId;
                }
                properties.add(new ObjectExpressionProperty(key, value, "init", false, true, false));
            } else {
                // Nothing else can follow a property name. Where a shorthand would end (`{ [k] }`, `{ 'a', }`,
                // `{ 1 = 2 }`) the key is what cannot be there, as V8 reports it; otherwise it is the next token
                // (`{ a b }`, `{ \u0067et x() {} }`).
                boolean shorthandPosition = tokens.match(TokenType.COMMA) || tokens.match(TokenType.RBRACE)
                        || tokens.match(TokenType.ASSIGN);
                throw new JSSyntaxErrorException(
                        parserContext.describeUnexpectedToken(shorthandPosition ? keyToken : tokens.current()));
            }

            if (!tokens.consumeIf(TokenType.COMMA)) {
                break;
            }
        }

        parserContext.inOperatorAllowed = savedIn;
        tokens.expect(TokenType.RBRACE);
        return new ObjectExpression(properties, location);
    }

    /** Parse the key of a property. Only a class has private ones. */
    private Expression parseObjectKey() {
        if (tokens.match(TokenType.PRIVATE_NAME)) {
            throw tokens.unexpectedToken();
        }
        return parserContext.primary.parsePropertyName();
    }

    private FunctionExpression parseObjectMethod(String kind, SourceLocation location, boolean async,
            boolean generator) {
        boolean saved = parserContext.superPropertyAllowed;
        parserContext.superPropertyAllowed = true;
        try {
            return parserContext.functions.parseMethod(kind, location, async, generator);
        } finally {
            parserContext.superPropertyAllowed = saved;
        }
    }

    private ObjectPattern parseObjectPattern() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.LBRACE);
        List<ObjectPatternProperty> properties = new ArrayList<>();
        RestElement restElement = null;
        boolean savedIn = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;
        while (!tokens.match(TokenType.RBRACE) && !tokens.match(TokenType.EOF)) {
            if (!properties.isEmpty() || restElement != null) {
                tokens.expect(TokenType.COMMA);
                if (tokens.match(TokenType.RBRACE)) {
                    break;
                }
            }
            if (tokens.match(TokenType.ELLIPSIS)) {
                SourceLocation restLoc = tokens.consumeLocation();
                if (tokens.match(TokenType.LBRACE) || tokens.match(TokenType.LBRACKET)) {
                    throw new JSSyntaxErrorException("`...` must be followed by an identifier in declaration contexts");
                }
                Pattern restArgument = parseNestedPattern();
                restElement = new RestElement(restArgument, restLoc);
                if (tokens.match(TokenType.COMMA)) {
                    throw new JSSyntaxErrorException("Rest element must be last element");
                }
                break;
            }
            boolean computed = tokens.match(TokenType.LBRACKET);
            Token propertyNameToken = tokens.current();
            Expression key = parseObjectKey();
            Pattern value;
            boolean shorthand = false;
            boolean shorthandPosition = tokens.match(TokenType.COMMA) || tokens.match(TokenType.RBRACE)
                    || tokens.match(TokenType.ASSIGN);
            if (tokens.consumeIf(TokenType.COLON)) {
                value = parseNestedPattern();
            } else if (shorthandPosition && !computed && key instanceof Identifier keyIdentifier) {
                validateObjectPatternShorthandIdentifier(keyIdentifier, propertyNameToken);
                value = keyIdentifier;
                shorthand = true;
            } else {
                // A string, number or computed key where a shorthand would stand: V8 names the key, not what follows.
                throw tokens.unexpectedToken(shorthandPosition ? propertyNameToken : tokens.current());
            }
            properties.add(new ObjectPatternProperty(key, parseBindingDefault(value), computed, shorthand));
        }
        parserContext.inOperatorAllowed = savedIn;
        tokens.expect(TokenType.RBRACE);
        return new ObjectPattern(properties, restElement, location);
    }

    Pattern parsePattern() {
        if (tokens.match(TokenType.LBRACE)) {
            return parseObjectPattern();
        } else if (tokens.match(TokenType.LBRACKET)) {
            return parseArrayPattern();
        } else {
            return parserContext.parseIdentifier();
        }
    }

    /** A literal may have a comma after a spread, but a pattern may not have one after its rest element. */
    private Expression parseSpreadArgument(Function<ExpressionParser, Expression> reader) {
        Expression argument = reader.apply(parserContext.expressions);
        if (tokens.match(TokenType.COMMA)) {
            parserContext.markSpreadBeforeComma(argument);
        }
        return argument;
    }

    private void validateObjectPatternShorthandIdentifier(Identifier identifier, Token propertyNameToken) {
        if (identifier == null || propertyNameToken == null) {
            return;
        }

        String identifierName = identifier.getName();
        if (parserContext.isAlwaysReservedIdentifier(identifierName)) {
            if (propertyNameToken.escaped()) {
                throw new JSSyntaxErrorException("Keyword must not contain escaped characters");
            }
            if (JSKeyword.ENUM.equals(identifierName)) {
                throw new JSSyntaxErrorException("Unexpected reserved word");
            }
            throw new JSSyntaxErrorException("Unexpected token '" + identifierName + "'");
        }
        if (parserContext.strictMode && parserContext.isStrictReservedIdentifier(identifierName)) {
            if (propertyNameToken.escaped()) {
                throw new JSSyntaxErrorException("Keyword must not contain escaped characters");
            }
            throw new JSSyntaxErrorException("Unexpected strict mode reserved word");
        }
        if (JSKeyword.AWAIT.equals(identifierName) && !parserContext.isAwaitIdentifierAllowed()) {
            if (propertyNameToken.escaped()) {
                throw new JSSyntaxErrorException("Keyword must not contain escaped characters");
            }
            throw new JSSyntaxErrorException("Unexpected reserved word");
        }
        if (JSKeyword.YIELD.equals(identifierName) && !parserContext.isYieldIdentifierAllowed()) {
            if (propertyNameToken.escaped()) {
                throw new JSSyntaxErrorException("Keyword must not contain escaped characters");
            }
            if (parserContext.strictMode) {
                throw new JSSyntaxErrorException("Unexpected strict mode reserved word");
            }
            throw new JSSyntaxErrorException("Unexpected identifier 'yield'");
        }
    }
}
