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

import java.util.*;

/** Class declarations and expressions, including heritage, fields, accessors, and static blocks. */
final class ClassParser extends GrammarProduction {
    ClassParser(ParserContext parserContext) {
        super(parserContext);
    }

    private <T extends ASTNode> T parseClass(ClassFactory<T> factory) {
        SourceLocation startLocation = tokens.getLocation();
        tokens.expect(TokenType.CLASS);

        boolean savedStrictMode = parserContext.strictMode;
        parserContext.setStrictMode(true);
        try {
            // Parse optional class name
            // Per ES spec 14.6: class definitions (including heritage and body) are strict mode code.
            Identifier id = null;
            if (tokens.hasFunctionName()) {
                id = parserContext.parseIdentifier();
                validateClassBindingName(id);
            }

            // Parse optional extends clause
            // ES2024 ClassHeritage: extends LeftHandSideExpression[?Yield, ?Await]
            Expression superClass = null;
            if (tokens.consumeIf(TokenType.EXTENDS)) {
                superClass = parserContext.primary.parseCallExpression();
            }

            // Parse class body
            tokens.expect(TokenType.LBRACE);
            List<ClassElement> body = new ArrayList<>();
            boolean savedParsingClassWithSuper = parserContext.parsingClassWithSuper;
            parserContext.parsingClassWithSuper = superClass != null;
            parserContext.classBodyNesting++;
            try {
                while (!tokens.match(TokenType.RBRACE) && !tokens.match(TokenType.EOF)) {
                    // Skip empty semicolons
                    if (tokens.consumeIf(TokenType.SEMICOLON)) {
                        continue;
                    }

                    ClassElement element = parseClassElement();
                    if (element != null) {
                        body.add(element);
                    }
                }
                validateClassElements(body);
            } finally {
                parserContext.classBodyNesting--;
                parserContext.parsingClassWithSuper = savedParsingClassWithSuper;
            }

            tokens.expect(TokenType.RBRACE);

            SourceLocation location = startLocation.withEndOffset(tokens.previousEnd());

            return factory.create(id, superClass, body, location);
        } finally {
            parserContext.setStrictMode(savedStrictMode);
        }
    }

    /**
     * Parse a class declaration or expression. Syntax: class Name extends Super { body }
     */
    ClassDeclaration parseClassDeclaration() {
        return parseClass(ClassDeclaration::new);
    }

    /**
     * Parse a single class element (method, field, or static block).
     */
    private ClassElement parseClassElement() {
        boolean isStatic = false;
        SourceLocation location = tokens.getLocation();
        SourceLocation methodStartLocation = location;

        if (tokens.match(TokenType.AT)) {
            parseDecoratorList();
            location = tokens.getLocation();
            methodStartLocation = location;
        }

        // Check for 'static' keyword. An escaped `static` is never the modifier, only an element named static.
        if (tokens.identifier(JSKeyword.STATIC)) {
            TokenType nextType = tokens.next().type();
            boolean treatAsStaticModifier = !tokens.current().escaped() && nextType != TokenType.SEMICOLON
                    && nextType != TokenType.RBRACE && nextType != TokenType.LPAREN && nextType != TokenType.ASSIGN;
            if (treatAsStaticModifier) {
                tokens.advance();
                isStatic = true;
                methodStartLocation = tokens.getLocation();

                // Check for static block: static { }
                if (tokens.match(TokenType.LBRACE)) {
                    return parseStaticBlock();
                }
            } else {
                Expression key = new Identifier(JSKeyword.STATIC, location);
                tokens.advance();
                return parseMethodOrField(key, false, false, false, location);
            }
        }

        // Check for private identifier (#name)
        if (tokens.match(TokenType.PRIVATE_NAME)) {
            return parseMethodOrField(parseClassElementName(), isStatic, true, true, methodStartLocation);
        }

        if (parserContext.decoratorsEnabled && tokens.identifier("accessor")) {
            TokenType nextType = tokens.next().type();
            boolean hasNoLineTerminatorAfterAccessor = tokens.next().line() == tokens.current().line();
            if (hasNoLineTerminatorAfterAccessor && nextType != TokenType.LPAREN && nextType != TokenType.ASSIGN
                    && nextType != TokenType.SEMICOLON && nextType != TokenType.COMMA && nextType != TokenType.RBRACE) {
                tokens.advance(); // consume "accessor"
                boolean computed = tokens.match(TokenType.LBRACKET);
                boolean isPrivate = tokens.match(TokenType.PRIVATE_NAME);
                Expression key = parseClassElementName();
                validateClassFieldName(key, computed, isPrivate);
                Expression value = parseClassFieldInitializer();
                parserContext.consumeSemicolon();
                return new PropertyDefinition(key, value, computed, isStatic, isPrivate, true);
            }
        }

        // Check for async method: async name() {} or async *name() {}
        if (tokens.match(TokenType.ASYNC)) {
            // Disambiguate: async as method modifier vs async as property name. `async` is a modifier only when
            // the element name follows on the same line: `async() {}` is a method named async, and `async` before
            // a line break is a field named async.
            TokenType nextType = tokens.next().type();
            boolean hasLineTerminatorAfterAsync = !tokens.nextOnSameLine();
            if (!hasLineTerminatorAfterAsync && (nextType == TokenType.COLON || nextType == TokenType.COMMA)) {
                // An object-literal member in a class body: V8 reports it at `async`.
                throw new JSSyntaxErrorException("Unexpected token 'async'");
            }
            if (hasLineTerminatorAfterAsync || nextType == TokenType.ASSIGN || nextType == TokenType.SEMICOLON
                    || nextType == TokenType.LPAREN || nextType == TokenType.RBRACE) {
                // async = value; async; async() {}; or async at the end of a line — element named "async"
                Expression key = new Identifier(JSKeyword.ASYNC, methodStartLocation);
                tokens.advance();
                return parseMethodOrField(key, isStatic, false, false, methodStartLocation);
            }
            if (tokens.current().escaped() && tokens.nextOnSameLine()) {
                throw new JSSyntaxErrorException("Unexpected token IDENTIFIER");
            }

            tokens.advance(); // consume 'async'

            boolean generator = tokens.consumeIf(TokenType.MUL);
            return parseNamedClassMethod("method", methodStartLocation, true, generator, isStatic);
        }

        // Check for generator method: *name() {}
        if (tokens.consumeIf(TokenType.MUL)) {
            return parseNamedClassMethod("method", methodStartLocation, false, true, isStatic);
        }

        // Check for getter/setter: `get` or `set` before an element name, on the same line or not (the grammar has no
        // [no LineTerminator here] there). Before anything else (`get;`, `get = 1`, `get() {}`, `get }`, and `*` after
        // a line break) it is an element named get or set, and so is an escaped one.
        if (tokens.match(TokenType.IDENTIFIER) && !tokens.current().escaped()) {
            String name = tokens.current().value();
            if ((JSKeyword.GET.equals(name) || JSKeyword.SET.equals(name))
                    && startsClassElementName(tokens.next().type())) {
                String kind = name;
                tokens.advance(); // consume 'get' or 'set'

                return parseNamedClassMethod(kind, methodStartLocation, false, false, isStatic);
            }
        }

        // Regular property name (identifier, string, number, or reserved keyword)
        boolean computed = tokens.match(TokenType.LBRACKET);
        Expression key = parserContext.primary.parsePropertyName();

        return parseMethodOrField(key, isStatic, false, computed, methodStartLocation);
    }

    private Expression parseClassElementName() {
        if (tokens.match(TokenType.PRIVATE_NAME)) {
            SourceLocation location = tokens.getLocation();
            String name = tokens.current().value().substring(1);
            tokens.advance();
            return new PrivateIdentifier(name, location);
        }
        return parserContext.primary.parsePropertyName();
    }

    /**
     * Parse a class expression (class used as an expression). Syntax: class [Name] [extends Super] { body }
     */
    ClassExpression parseClassExpression() {
        return parseClass(ClassExpression::new);
    }

    private Expression parseClassFieldInitializer() {
        Expression value = null;
        if (tokens.consumeIf(TokenType.ASSIGN)) {
            boolean savedInClassFieldInitializer = parserContext.inClassFieldInitializer;
            boolean savedSuperPropertyAllowed = parserContext.superPropertyAllowed;
            parserContext.inClassFieldInitializer = true;
            parserContext.superPropertyAllowed = true;
            // A field initializer is parsed [~Yield, ~Await] whatever function contains the class: `yield` in it is a
            // strict mode reserved word, not a yield expression of an enclosing generator.
            int savedGeneratorFunctionNesting = parserContext.generatorFunctionNesting;
            int savedAsyncFunctionNesting = parserContext.asyncFunctionNesting;
            parserContext.generatorFunctionNesting = 0;
            parserContext.asyncFunctionNesting = 0;
            parserContext.enterLexicalFunction(false);
            try {
                value = parserContext.expressions.parseAssignmentExpression();
            } finally {
                parserContext.exitLexicalFunction(false);
                parserContext.asyncFunctionNesting = savedAsyncFunctionNesting;
                parserContext.generatorFunctionNesting = savedGeneratorFunctionNesting;
                parserContext.superPropertyAllowed = savedSuperPropertyAllowed;
                parserContext.inClassFieldInitializer = savedInClassFieldInitializer;
            }
        }
        return value;
    }

    private FunctionExpression parseClassMethod(String kind, SourceLocation methodStartLocation, boolean isAsync,
            boolean isGenerator, boolean isStatic, boolean isComputed, Expression key) {
        // Per ES2024 spec, only non-computed "constructor" is treated as the class constructor.
        // Computed ["constructor"]() is a regular method, not the constructor.
        String keyName = isComputed ? null : getSimpleClassElementName(key);
        boolean isConstructorMethod = !isStatic && "method".equals(kind) && JSKeyword.CONSTRUCTOR.equals(keyName);
        boolean savedInDerivedConstructor = parserContext.inDerivedConstructor;
        boolean savedSuperPropertyAllowed = parserContext.superPropertyAllowed;
        if (isConstructorMethod && parserContext.parsingClassWithSuper) {
            parserContext.inDerivedConstructor = true;
        }
        parserContext.superPropertyAllowed = true;
        try {
            return parserContext.functions.parseMethod(kind, methodStartLocation, isAsync, isGenerator);
        } finally {
            parserContext.inDerivedConstructor = savedInDerivedConstructor;
            parserContext.superPropertyAllowed = savedSuperPropertyAllowed;
        }
    }

    void parseDecoratorList() {
        if (!parserContext.decoratorsEnabled) {
            // V8 has no decorators: `@` is no token there at all.
            throw new JSSyntaxErrorException("Invalid or unexpected token");
        }
        while (tokens.consumeIf(TokenType.AT)) {
            if (tokens.consumeIf(TokenType.LPAREN)) {
                boolean savedInOperatorAllowed = parserContext.inOperatorAllowed;
                parserContext.inOperatorAllowed = true;
                try {
                    parserContext.expressions.parseExpression();
                } finally {
                    parserContext.inOperatorAllowed = savedInOperatorAllowed;
                }
                tokens.expect(TokenType.RPAREN);
                continue;
            }
            parserContext.parseIdentifier();
            while (tokens.consumeIf(TokenType.DOT)) {
                if (!tokens.consumeIf(TokenType.PRIVATE_NAME)) {
                    parserContext.primary.parsePropertyName();
                }
            }
            if (tokens.consumeIf(TokenType.LPAREN)) {
                if (!tokens.match(TokenType.RPAREN)) {
                    parserContext.expressions.parseAssignmentExpression();
                    while (tokens.consumeIf(TokenType.COMMA)) {
                        parserContext.expressions.parseAssignmentExpression();
                    }
                }
                tokens.expect(TokenType.RPAREN);
            }
        }
    }

    /**
     * Parse method or field after the property name.
     */
    private ClassElement parseMethodOrField(Expression key, boolean isStatic, boolean isPrivate, boolean computed,
            SourceLocation location) {
        // If next token is LPAREN, it's a method; otherwise it's a field
        if (!tokens.match(TokenType.LPAREN)) {
            validateClassFieldName(key, computed, isPrivate);
            Expression value = parseClassFieldInitializer();
            parserContext.consumeSemicolon();
            return new PropertyDefinition(key, value, computed, isStatic, isPrivate);
        }

        // It's a method
        FunctionExpression method = parseClassMethod("method", location, false, false, isStatic, computed, key);
        return new MethodDefinition(key, method, "method", computed, isStatic, isPrivate);
    }

    private MethodDefinition parseNamedClassMethod(String kind, SourceLocation location, boolean async,
            boolean generator, boolean isStatic) {
        boolean computed = tokens.match(TokenType.LBRACKET);
        boolean isPrivate = tokens.match(TokenType.PRIVATE_NAME);
        Expression key = parseClassElementName();
        FunctionExpression method = parseClassMethod(kind, location, async, generator, isStatic, computed, key);
        return new MethodDefinition(key, method, kind, computed, isStatic, isPrivate);
    }

    /**
     * Parse a static initialization block: static { statements }
     */
    private StaticBlock parseStaticBlock() {
        boolean savedInClassStaticInit = parserContext.inClassStaticInit;
        boolean savedSuperPropertyAllowed = parserContext.superPropertyAllowed;
        int savedAsyncFunctionNesting = parserContext.asyncFunctionNesting;
        int savedGeneratorFunctionNesting = parserContext.generatorFunctionNesting;
        parserContext.inClassStaticInit = true;
        parserContext.superPropertyAllowed = true;
        parserContext.asyncFunctionNesting = 0;
        parserContext.generatorFunctionNesting = 0;
        Deque<Set<String>> enclosingLabels = parserContext.enterFunctionLabelScope();
        try {
            BlockStatement blockStatement = parserContext.statements.parseBlockStatement(true);
            return new StaticBlock(blockStatement.getBody(), blockStatement.getHoistedDeclarations());
        } finally {
            parserContext.exitFunctionLabelScope(enclosingLabels);
            parserContext.generatorFunctionNesting = savedGeneratorFunctionNesting;
            parserContext.asyncFunctionNesting = savedAsyncFunctionNesting;
            parserContext.superPropertyAllowed = savedSuperPropertyAllowed;
            parserContext.inClassStaticInit = savedInClassStaticInit;
        }
    }

    private static String getSimpleClassElementName(Expression key) {
        if (key instanceof Identifier identifier) {
            return identifier.getName();
        }
        if (key instanceof Literal literal && literal.getValue() instanceof String literalString) {
            return literalString;
        }
        return null;
    }

    private static boolean isPrivateConstructorName(Expression key, boolean isPrivate) {
        if (!isPrivate) {
            return false;
        }
        if (key instanceof PrivateIdentifier privateIdentifier) {
            return JSKeyword.CONSTRUCTOR.equals(privateIdentifier.getName());
        }
        return false;
    }

    /**
     * Whether a token can begin a ClassElementName: an identifier name, a private name, a literal or a computed key.
     */
    private static boolean startsClassElementName(TokenType type) {
        return type.isIdentifierName() || type == TokenType.PRIVATE_NAME || type == TokenType.STRING
                || type == TokenType.NUMBER || type == TokenType.BIGINT || type == TokenType.LBRACKET;
    }

    /**
     * A class's name binds in strict mode code, so it cannot be {@code eval} or {@code arguments}.
     */
    private static void validateClassBindingName(Identifier id) {
        if (JSKeyword.EVAL.equals(id.getName()) || JSKeyword.ARGUMENTS.equals(id.getName())) {
            throw new JSSyntaxErrorException("Unexpected eval or arguments in strict mode");
        }
    }

    private static void validateClassElements(List<ClassElement> classElements) {
        int constructorMethodCount = 0;
        Map<String, Boolean> privateGetterStaticByName = new HashMap<>();
        Map<String, Boolean> privateSetterStaticByName = new HashMap<>();
        for (ClassElement classElement : classElements) {
            if (classElement instanceof PropertyDefinition field) {
                validateClassFieldName(field.getKey(), field.isComputed(), field.isPrivate());
                continue;
            }
            if (classElement instanceof MethodDefinition method) {
                if (method.isPrivate() && method.getKey() instanceof PrivateIdentifier privateIdentifier
                        && (JSKeyword.GET.equals(method.getKind()) || JSKeyword.SET.equals(method.getKind()))) {
                    String privateName = privateIdentifier.getName();
                    boolean isStatic = method.isStatic();
                    boolean getter = JSKeyword.GET.equals(method.getKind());
                    Map<String, Boolean> opposite = getter ? privateSetterStaticByName : privateGetterStaticByName;
                    Boolean otherStatic = opposite.get(privateName);
                    if (otherStatic != null && otherStatic != isStatic) {
                        throw new JSSyntaxErrorException("Invalid private accessor pairing");
                    }
                    (getter ? privateGetterStaticByName : privateSetterStaticByName).putIfAbsent(privateName, isStatic);
                }
                if (isPrivateConstructorName(method.getKey(), method.isPrivate())) {
                    throw new JSSyntaxErrorException("invalid method name");
                }
                if (method.isComputed() || method.isPrivate()) {
                    continue;
                }
                String methodName = getSimpleClassElementName(method.getKey());
                if (methodName == null) {
                    continue;
                }
                if (method.isStatic() && JSKeyword.PROTOTYPE.equals(methodName)) {
                    throw new JSSyntaxErrorException("invalid method name");
                }
                if (!method.isStatic() && JSKeyword.CONSTRUCTOR.equals(methodName)) {
                    boolean isSpecialMethod = !"method".equals(method.getKind()) || method.getValue().isAsync()
                            || method.getValue().isGenerator();
                    if (isSpecialMethod) {
                        throw new JSSyntaxErrorException("invalid method name");
                    }
                    constructorMethodCount++;
                }
            }
        }
        if (constructorMethodCount > 1) {
            throw new JSSyntaxErrorException("A class may only have one constructor");
        }
    }

    private static void validateClassFieldName(Expression key, boolean computed, boolean isPrivate) {
        if (isPrivateConstructorName(key, isPrivate)) {
            throw new JSSyntaxErrorException("invalid method name");
        }
        if (computed || isPrivate) {
            return;
        }
        String fieldName = getSimpleClassElementName(key);
        if (JSKeyword.CONSTRUCTOR.equals(fieldName) || JSKeyword.PROTOTYPE.equals(fieldName)) {
            throw new JSSyntaxErrorException("invalid field name");
        }
    }

    @FunctionalInterface
    private interface ClassFactory<T extends ASTNode> {
        T create(Identifier id, Expression superClass, List<ClassElement> body, SourceLocation location);
    }
}
