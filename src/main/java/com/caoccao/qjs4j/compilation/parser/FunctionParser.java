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
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.*;

/** Function declarations, expressions, and methods share parameter and body parsing. */
final class FunctionParser extends GrammarProduction {
    /** The kind of a method that is the constructor of a class with a base class. */
    static final String DERIVED_CONSTRUCTOR = "derived constructor";

    FunctionParser(ParserContext parserContext) {
        super(parserContext);
    }

    /**
     * Parse export default function declaration with optional name. Per ES spec, export default HoistableDeclaration
     * allows anonymous functions.
     */
    FunctionDeclaration parseExportDefaultFunctionDeclaration(boolean isAsync) {
        SourceLocation location = tokens.getLocation();
        if (isAsync) {
            tokens.expect(TokenType.ASYNC);
        }
        tokens.expect(TokenType.FUNCTION);

        boolean isGenerator = tokens.consumeIf(TokenType.MUL);

        Identifier id;
        if (tokens.hasFunctionName()) {
            id = parserContext.parseIdentifier();
            // Named function in export default creates a lexical binding for the name
            parserContext.modules().addModuleLexicalName(id.getName());
        } else {
            // Located where its name would be.
            id = new Identifier(JSKeyword.DEFAULT,
                    new SourceLocation(location.line(), location.column(), tokens.previousEnd()));
        }
        return parseFunctionDefinition(id, location, isAsync, isGenerator, null, FunctionDeclaration::new);
    }

    /**
     * Parse a function body with "use strict" directive detection and parameter validation. Following QuickJS: after
     * parsing '{', check for directives, then validate parameters if strict mode was detected
     * (js_parse_function_check_names).
     *
     * @param functionParameters
     *            The already-parsed function parameters
     * @param functionName
     *            The function name (or null for anonymous)
     * @return The parsed BlockStatement
     */
    BlockStatement parseFunctionBody(FunctionParameters functionParameters, Identifier functionName) {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.LBRACE);

        List<Statement> body = new ArrayList<>();

        // Save outer strict mode so we can restore it after parsing the function body
        boolean savedStrictMode = parserContext.strictMode;

        // Parse directives (like "use strict") at the beginning of the function body
        boolean hasUseStrict = parserContext.parseDirectives(body);

        // Validate parameters when in strict mode (either from outer context or "use strict" directive)
        if (hasUseStrict || savedStrictMode) {
            ParameterEarlyErrors.validateStrict(parserContext, functionParameters, functionName);
        } else if (functionParameters.hasNonSimpleParameters()) {
            // Per ES2024 15.2.1: It is a Syntax Error if IsSimpleParameterList is false
            // and BoundNames contains any duplicate elements.
            // Following QuickJS js_parse_function_check_names: duplicates are always
            // rejected for non-simple parameter lists regardless of strict mode.
            ParameterEarlyErrors.rejectDuplicates(functionParameters);
        }

        // Non-simple parameter list with "use strict" directive is always an error (spec 15.2.1)
        if (hasUseStrict && functionParameters.hasNonSimpleParameters()) {
            throw new JSSyntaxErrorException(
                    "Illegal 'use strict' directive in function with non-simple parameter list");
        }

        // Parse remaining body statements, with no enclosing labels in scope
        parserContext.hoisting.enterVarScope(parserContext.strictMode);
        Set<String> lexicalNames = parserContext.statements.parseFunctionStatements(body);
        HoistedDeclarations hoistedDeclarations = parserContext.hoisting.exitVarScope(body);
        // Check that parameter names don't conflict with lexical declarations in body
        // Per spec: "It is a Syntax Error if BoundNames of FormalParameters also occurs
        // in the LexicallyDeclaredNames of FunctionBody"
        ParameterEarlyErrors.validateFormalsBodyDuplicate(functionParameters, lexicalNames);

        // Restore outer strict mode
        parserContext.setStrictMode(savedStrictMode);

        tokens.expect(TokenType.RBRACE);
        BlockStatement block = new BlockStatement(body, location, hoistedDeclarations);
        block.setHasUseStrictDirective(hasUseStrict);
        return block;
    }

    FunctionDeclaration parseFunctionDeclaration(boolean isAsync, boolean isGenerator) {
        return parseFunctionDeclaration(isAsync, isGenerator, null);
    }

    FunctionDeclaration parseFunctionDeclaration(boolean isAsync, boolean isGenerator, SourceLocation startLocation) {
        // Use provided start location (for async functions) or get current location
        SourceLocation location = startLocation != null ? startLocation : tokens.getLocation();
        tokens.expect(TokenType.FUNCTION);

        // Check for generator function: function* or async function*
        // Following QuickJS implementation: check for '*' after 'function' keyword
        if (tokens.consumeIf(TokenType.MUL)) {
            isGenerator = true;
        }

        // Parse the function name in the ENCLOSING scope context, before entering
        // the function context. Per ES spec, the BindingIdentifier of a FunctionDeclaration
        // is bound in the enclosing scope, so contextual keyword checks (await/yield)
        // must use the enclosing scope's rules. This allows `async function await() {}`
        // at global scope while rejecting `function await() {}` inside async functions.
        if (tokens.match(TokenType.LPAREN)) {
            throw new JSSyntaxErrorException("Function statements require a function name", tokens.getLocation());
        }
        Identifier id = parserContext.parseDefinitionName();

        return parseFunctionDefinition(id, location, isAsync, isGenerator, null, FunctionDeclaration::new);
    }

    private <T extends ASTNode> T parseFunctionDefinition(Identifier id, SourceLocation location, boolean isAsync,
            boolean isGenerator, String methodKind, FunctionFactory<T> factory) {
        int parametersEnd = parserContext.parametersEnd;
        parserContext.parametersEnd = -1;
        parserContext.enterFunctionContext(isAsync, isGenerator);
        parserContext.superPropertyAllowed = methodKind != null;
        parserContext.inDerivedConstructor = DERIVED_CONSTRUCTOR.equals(methodKind);
        boolean savedInFunctionBody = parserContext.inFunctionBody;
        try {
            // A declaration's name was read in its enclosing scope. An expression binds its name here.
            if (methodKind == null && id == null && tokens.hasFunctionName()) {
                id = parserContext.parseIdentifier();
            }
            // Per QuickJS: in_function_body == FALSE prevents yield/await during
            // the parsing of the arguments in generator/async functions.
            if (isAsync || isGenerator) {
                parserContext.inFunctionBody = false;
            }

            tokens.expect(TokenType.LPAREN);
            FunctionParameters functionParameters = parseFunctionParameters(parametersEnd);
            if (methodKind != null) {
                validateMethodParameters(methodKind, functionParameters);
            }

            parserContext.inFunctionBody = true;

            // Parse body with "use strict" detection and parameter validation
            BlockStatement body = parseFunctionBody(functionParameters, id);
            boolean needsArguments = parserContext.needsArguments;

            // Use previousTokenEndOffset (position after closing '}') instead of
            // currentToken.offset() (position of NEXT token, which may include trailing comments)
            SourceLocation fullLocation = location.withEndOffset(tokens.previousEnd());

            return factory.create(id, functionParameters, body, isAsync, isGenerator, needsArguments, fullLocation);
        } finally {
            parserContext.inFunctionBody = savedInFunctionBody;
            parserContext.exitFunctionContext();
        }
    }

    Expression parseFunctionExpression() {
        return parseFunctionExpression(false, null);
    }

    Expression parseFunctionExpression(boolean isAsync, SourceLocation startLocation) {
        SourceLocation location = startLocation != null ? startLocation : tokens.getLocation();
        tokens.expect(TokenType.FUNCTION);

        // Check for generator function expression: function* () {}
        // Following QuickJS implementation: check for '*' after 'function' keyword
        boolean isGenerator = tokens.consumeIf(TokenType.MUL);

        return parseFunctionDefinition(null, location, isAsync, isGenerator, null, FunctionExpression::new);
    }

    /**
     * Parse function parameters, including optional rest parameter. Expects '(' to already be consumed. Consumes up to
     * and including ')'.
     *
     * @param end
     *            the offset the ')' must have, or -1 for any
     * @return FunctionParameters containing regular parameters and optional rest parameter
     */
    FunctionParameters parseFunctionParameters(int end) {
        List<Pattern> parameters = new ArrayList<>();
        List<Expression> defaults = new ArrayList<>();
        RestParameter restParameter = null;
        boolean savedIn = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;

        if (!tokens.match(TokenType.RPAREN)) {
            while (true) {
                // Check for rest parameter (...args)
                if (tokens.match(TokenType.ELLIPSIS)) {
                    SourceLocation location = tokens.consumeLocation(); // consume '...'
                    Pattern restArg = parserContext.objectAndArray.parsePattern();
                    restParameter = new RestParameter(restArg, location);

                    // Rest parameter must be last
                    if (tokens.match(TokenType.COMMA)) {
                        throw new JSSyntaxErrorException("Rest parameter must be last formal parameter");
                    }
                    break;
                }

                // Regular parameter or destructuring pattern
                // Following QuickJS js_parse_function_decl2: accept identifiers,
                // object patterns ({a, b}), and array patterns ([a, b])
                parameters.add(parserContext.objectAndArray.parsePattern());

                // Check for default value: parameter = defaultExpr
                // Following QuickJS js_parse_function_decl2 pattern
                if (tokens.consumeIf(TokenType.ASSIGN)) {
                    defaults.add(parserContext.expressions.parseAssignmentExpression());
                } else {
                    defaults.add(null);
                }

                if (!tokens.consumeIf(TokenType.COMMA) || tokens.match(TokenType.RPAREN)) {
                    break;
                }
            }
        }

        parserContext.inOperatorAllowed = savedIn;
        if (end >= 0 && tokens.getLocation().offset() != end) {
            throw new JSSyntaxErrorException(tokens.getLocation().offset() < end
                    ? "Arg string terminates parameters early"
                    : "Unexpected end of arg string");
        }
        tokens.expect(TokenType.RPAREN);
        return new FunctionParameters(parameters, defaults, restParameter);
    }

    FunctionExpression parseMethod(String kind, SourceLocation location, boolean async, boolean generator) {
        return parseFunctionDefinition(null, location, async, generator, kind, FunctionExpression::new);
    }

    private static void validateMethodParameters(String kind, FunctionParameters parameters) {
        boolean rest = parameters.restParameter() != null;
        int count = parameters.parameters().size() + (rest ? 1 : 0);
        if (JSKeyword.GET.equals(kind) && count != 0) {
            throw new JSSyntaxErrorException("Getter must not have any formal parameters.");
        }
        if (JSKeyword.SET.equals(kind) && rest && count == 1) {
            throw new JSSyntaxErrorException("Setter function argument must not be a rest parameter");
        }
        if (JSKeyword.SET.equals(kind) && count != 1) {
            throw new JSSyntaxErrorException("Setter must have exactly one formal parameter.");
        }
        ParameterEarlyErrors.rejectDuplicates(parameters);
    }

    @FunctionalInterface
    private interface FunctionFactory<T extends ASTNode> {
        T create(Identifier id, FunctionParameters parameters, BlockStatement body, boolean isAsync,
                boolean isGenerator, boolean needsArguments, SourceLocation location);
    }
}
