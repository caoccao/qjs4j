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
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Recursive descent parser for JavaScript. Converts tokens into an Abstract Syntax Tree (AST).
 * <p>
 * This is the public facade that delegates to specialized parser classes: {@link ExpressionParser},
 * {@link StatementParser}, {@link FunctionParser}, {@link ObjectAndArrayParser}, and {@link TemplateLiteralParser}. All
 * shared mutable state is held in {@link ParserContext}.
 */
public final class Parser {
    private final ParserContext parserContext;

    public Parser(Lexer lexer) {
        this(lexer, false);
    }

    public Parser(Lexer lexer, boolean moduleMode) {
        this(lexer, moduleMode, false);
    }

    public Parser(Lexer lexer, boolean moduleMode, boolean isEval) {
        this(lexer, moduleMode, isEval, false, 0, 0, 0, 0, false, false, false, Set.of());
    }

    public Parser(Lexer lexer, boolean moduleMode, boolean isEval, boolean inheritedStrictMode) {
        this(lexer, moduleMode, isEval, inheritedStrictMode, 0, 0, 0, 0, false, false, false, Set.of());
    }

    public Parser(Lexer lexer, boolean moduleMode, boolean isEval, boolean inheritedStrictMode,
            boolean initialSuperPropertyAllowed, boolean allowNewTargetInEval) {
        this(lexer, moduleMode, isEval, inheritedStrictMode, 0, 0, 0, 0, initialSuperPropertyAllowed,
                allowNewTargetInEval, false, Set.of());
    }

    public Parser(Lexer lexer, boolean moduleMode, boolean isEval, boolean inheritedStrictMode,
            boolean initialSuperPropertyAllowed, boolean allowNewTargetInEval, boolean allowSuperCallInEval,
            Set<String> evalPrivateNames) {
        this(lexer, moduleMode, isEval, inheritedStrictMode, 0, 0, 0, 0, initialSuperPropertyAllowed,
                allowNewTargetInEval, allowSuperCallInEval, evalPrivateNames);
    }

    public Parser(Lexer lexer, boolean moduleMode, boolean isEval, boolean inheritedStrictMode,
            boolean initialSuperPropertyAllowed, boolean allowNewTargetInEval, Set<String> evalPrivateNames) {
        this(lexer, moduleMode, isEval, inheritedStrictMode, 0, 0, 0, 0, initialSuperPropertyAllowed,
                allowNewTargetInEval, false, evalPrivateNames);
    }

    // Package-private: the constructor the public ones delegate to.
    Parser(Lexer lexer, boolean moduleMode, boolean isEval, boolean inheritedStrictMode, int functionNesting,
            int asyncFunctionNesting, int generatorFunctionNesting, int newTargetNesting,
            boolean initialSuperPropertyAllowed, boolean allowNewTargetInEval, boolean allowSuperCallInEval,
            Set<String> evalPrivateNames) {
        this.parserContext = new ParserContext(lexer, moduleMode, isEval, inheritedStrictMode, functionNesting,
                asyncFunctionNesting, generatorFunctionNesting, newTargetNesting, initialSuperPropertyAllowed,
                allowNewTargetInEval, evalPrivateNames);
        if (allowSuperCallInEval) {
            this.parserContext.inDerivedConstructor = true;
        }
    }

    /**
     * Parse the entire program.
     */
    public Program parse() {
        try {
            return parseProgram();
        } catch (JSSyntaxErrorException e) {
            throw e.withSourceLocation(parserContext.tokens.getLocation());
        }
    }

    private Program parseProgram() {
        TokenCursor tokens = parserContext.tokens;
        List<Statement> body = new ArrayList<>();
        SourceLocation location = tokens.getLocation();

        parserContext.setStrictMode(parserContext.moduleMode || parserContext.inheritedStrictMode);
        parserContext.parseDirectives(body);
        boolean strict = parserContext.strictMode;

        HoistedDeclarationCollector hoisting = parserContext.hoisting;
        hoisting.enterVarScope(strict);
        // How many var declarators the statements up to each one declare, for the program's early errors; null while
        // there are none.
        int[] statementVarEnds = null;
        while (!tokens.match(TokenType.EOF)) {
            Statement statement = parserContext.statements.parseStatementListItem();
            if (statement != null) {
                int varCount = hoisting.varCount();
                if (varCount > 0) {
                    if (statementVarEnds == null) {
                        statementVarEnds = new int[body.size() + 16];
                    } else if (body.size() == statementVarEnds.length) {
                        statementVarEnds = Arrays.copyOf(statementVarEnds, statementVarEnds.length * 2);
                    }
                    statementVarEnds[body.size()] = varCount;
                }
                body.add(statement);
                hoisting.declareListItem(statement);
            }
        }

        if (parserContext.moduleMode) {
            parserContext.modules().validateModuleEarlyErrors(body, statementVarEnds);
        } else {
            parserContext.declarations.validateProgramEarlyErrors(body, statementVarEnds);
        }

        return new Program(body, parserContext.moduleMode, strict, location, parserContext.getDirectEvalCallOffsets(),
                hoisting.exitVarScope(body),
                parserContext.moduleMode ? parserContext.modules().getEntries() : ModuleEntries.NONE);
    }

    public void setClassFieldEval(boolean classFieldEval) {
        if (classFieldEval) {
            parserContext.inClassInitializer = true;
        }
    }

    /**
     * Accept the decorators proposal's syntax, {@code @decorator} and {@code accessor} class fields, which V8 rejects.
     *
     * @param decoratorsEnabled
     *            true to accept it
     */
    public void setDecoratorsEnabled(boolean decoratorsEnabled) {
        parserContext.decoratorsEnabled = decoratorsEnabled;
    }

    /**
     * Set where the parameters of the source's outermost function end, for a function whose parameters and body are
     * texts of their own: neither text may close or continue what belongs to the other.
     *
     * @param parametersEnd
     *            the offset of the closing parenthesis
     */
    public void setParametersEnd(int parametersEnd) {
        parserContext.parametersEnd = parametersEnd;
    }

}
