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
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Delegate parser responsible for parsing JavaScript statements. Handles control flow (if, while, for, switch, try),
 * declarations (var, let, const, using), and statement-level constructs (block, labeled, return, break, continue,
 * throw).
 */
final class StatementParser extends GrammarProduction {
    StatementParser(ParserContext parserContext) {
        super(parserContext);
    }

    private boolean isDebuggerKeyword() {
        return tokens.identifier(JSKeyword.DEBUGGER) && !tokens.current().escaped();
    }

    private boolean isLabelStart() {
        // The current token first: reading the next one is only safe once this one is known not to be a slash, whose
        // lexical goal the expression parser has yet to settle.
        return tokens.current().type().isIdentifierCandidate() && tokens.nextIs(TokenType.COLON);
    }

    /**
     * Whether {@code let} begins a declaration. Otherwise it is a variable, which strict mode does not allow. The body
     * of another statement cannot be a declaration, so an identifier or a brace on the next line begins the next
     * statement there.
     */
    private boolean isLetDeclarationStart(boolean listItem) {
        if (tokens.nextIs(TokenType.LBRACKET)) {
            return true;
        }
        Token next = tokens.next();
        // The lexer has no types of their own for some reserved words.
        boolean binding = next.type() == TokenType.LBRACE
                || next.type().isIdentifierCandidate() && !ParserContext.isAlwaysReservedIdentifierName(next.value());
        return binding && (listItem || tokens.nextOnSameLine());
    }

    private boolean isWithKeyword() {
        // An escaped `with` is no keyword; the expression parser rejects it as the reserved word it spells.
        return tokens.identifier(JSKeyword.WITH) && !tokens.current().escaped();
    }

    Statement parseAsyncDeclaration() {
        // ES2024: [no LineTerminator here] between `async` and `function`.
        // If there's a line terminator, `async` is an identifier expression statement.
        if (tokens.nextOnSameLine(TokenType.FUNCTION)) {
            SourceLocation asyncLocation = tokens.consumeLocation(); // consume async
            return parserContext.functions.parseFunctionDeclaration(true, false, asyncLocation);
        } else {
            return parseExpressionStatement();
        }
    }

    BlockStatement parseBlockStatement() {
        return parseBlockStatement(false);
    }

    /**
     * Parse a block.
     *
     * @param functionBody
     *            true for a class static block, whose declarations follow function-body rules rather than block rules
     * @return the block
     */
    BlockStatement parseBlockStatement(boolean functionBody) {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.LBRACE);

        if (tokens.match(TokenType.RBRACE)) {
            tokens.expect(TokenType.RBRACE);
            return new BlockStatement(List.of(), location, HoistedDeclarations.EMPTY);
        }

        List<Statement> body = new ArrayList<>();
        HoistedDeclarationCollector hoisting = parserContext.hoisting;
        if (functionBody) {
            hoisting.enterVarScope(parserContext.strictMode);
            parseBlockStatements(body);
            parserContext.declarations.validateFunctionBodyEarlyErrors(body);
            HoistedDeclarations hoistedDeclarations = hoisting.exitVarScope(body);
            tokens.expect(TokenType.RBRACE);
            return new BlockStatement(body, location, hoistedDeclarations);
        }
        int mark = hoisting.enterBlock();
        int varStart = hoisting.varCount();
        parseBlockStatements(body);
        parserContext.declarations.validateBlockEarlyErrors(body, varStart);
        hoisting.exitBlock(mark, body);
        tokens.expect(TokenType.RBRACE);
        return new BlockStatement(body, location);
    }

    BlockStatement parseBlockStatementAsBody() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.LBRACE);

        List<Statement> body = new ArrayList<>();
        // A directive makes the body strict mode code, functions nested in it included.
        boolean savedStrictMode = parserContext.strictMode;
        boolean hasUseStrict = parserContext.parseDirectives(body);
        parserContext.hoisting.enterVarScope(parserContext.strictMode);
        parseFunctionStatements(body);
        HoistedDeclarations hoistedDeclarations = parserContext.hoisting.exitVarScope(body);
        parserContext.setStrictMode(savedStrictMode);
        tokens.expect(TokenType.RBRACE);
        BlockStatement block = new BlockStatement(body, location, hoistedDeclarations);
        block.setHasUseStrictDirective(hasUseStrict);
        return block;
    }

    private void parseBlockStatements(List<Statement> body) {
        while (!tokens.match(TokenType.RBRACE) && !tokens.match(TokenType.EOF)) {
            Statement stmt = parseStatementListItem();
            if (stmt != null) {
                body.add(stmt);
                parserContext.hoisting.declareListItem(stmt);
            }
        }
    }

    Statement parseBreakStatement() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.BREAK);
        return new BreakStatement(parseJumpLabel(), location);
    }

    Statement parseContinueStatement() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.CONTINUE);
        return new ContinueStatement(parseJumpLabel(), location);
    }

    private Statement parseDebuggerStatement() {
        SourceLocation location = tokens.consumeLocation();
        parserContext.consumeSemicolon();
        return new DebuggerStatement(location);
    }

    Statement parseDoWhileStatement() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.DO);
        Statement body = parseIterationBody("do-while", null);
        tokens.expect(TokenType.WHILE);
        Expression test = parseParenthesizedExpression();
        tokens.consumeIf(TokenType.SEMICOLON);
        return new DoWhileStatement(body, test, location);
    }

    Statement parseExpressionStatement() {
        SourceLocation location = tokens.getLocation();
        Expression expression = parserContext.expressions.parseExpression();
        if (expression instanceof Identifier identifier && JSKeyword.AWAIT.equals(identifier.getName())
                && !tokens.hasNewlineBefore() && !tokens.match(TokenType.SEMICOLON) && !tokens.match(TokenType.RBRACE)
                && !tokens.match(TokenType.EOF)) {
            // `await` followed by an operand where it is an identifier: an await expression outside async code.
            throw new JSSyntaxErrorException(
                    "await is only valid in async functions and the top level bodies of modules");
        }
        parserContext.consumeSemicolon();
        return new ExpressionStatement(expression, location);
    }

    private VariableDeclaration parseForDeclaration(VariableKind kind) {
        boolean savedIn = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = false;
        try {
            return parseVariableDeclarations(kind, true);
        } finally {
            parserContext.inOperatorAllowed = savedIn;
        }
    }

    private Statement parseForEach(ASTNode left, boolean isAwait, SourceLocation location) {
        boolean of = tokens.match(TokenType.OF);
        String kind = of ? "for-of" : "for-in";
        if (!of) {
            requireSynchronousFor(isAwait);
        }
        if (left instanceof VariableDeclaration declaration) {
            if (!of && declaration.getKind().isUsing()) {
                throw new JSSyntaxErrorException("The left-hand side of a for-in loop may not be a using declaration");
            }
            if (declaration.getDeclarations().size() != 1) {
                throw new JSSyntaxErrorException(
                        "Invalid left-hand side in " + kind + " loop: Must have a single binding.");
            }
            if (of) {
                VariableDeclarator declarator = declaration.getDeclarations().get(0);
                if (declarator != null && declarator.getInit() != null) {
                    throw new JSSyntaxErrorException("for-of loop variable declaration may not have an initializer.");
                }
            } else {
                validateForInDeclarationInitializers(declaration);
            }
        } else {
            validateForTarget((Expression) left);
        }
        tokens.advance();
        Expression right = of
                ? parserContext.expressions.parseAssignmentExpression()
                : parserContext.expressions.parseExpression();
        tokens.expect(TokenType.RPAREN);
        int varStart = parserContext.hoisting.varCount();
        Statement body = parseIterationBody(kind, left);
        if (left instanceof VariableDeclaration declaration) {
            parserContext.declarations.validateForInOfDeclarationBodyEarlyErrors(declaration, varStart);
        }
        return of
                ? new ForOfStatement(left, right, body, isAwait, location)
                : new ForInStatement(left, right, body, location);
    }

    Statement parseForStatement() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.FOR);

        // Check for 'await' keyword (for await...of)
        boolean isAwait = false;
        if (tokens.identifier(JSKeyword.AWAIT)) {
            // An IDENTIFIER `await` is an escaped one (the word itself is the AWAIT token); V8 reads it after `for` as
            // the keyword it spells.
            throw new JSSyntaxErrorException(parserContext.isAwaitExpressionAllowed()
                    ? "Keyword must not contain escaped characters"
                    : "Unexpected reserved word");
        }
        if (tokens.match(TokenType.AWAIT)) {
            if (!parserContext.isAwaitExpressionAllowed()) {
                throw new JSSyntaxErrorException("Unexpected reserved word");
            }
            isAwait = true;
            tokens.advance();
        }

        tokens.expect(TokenType.LPAREN);

        Statement init = null;
        VariableKind declarationKind = peekForDeclarationKind();
        if (declarationKind != null) {
            VariableDeclaration declaration = parseForDeclaration(declarationKind);
            if (tokens.match(TokenType.OF) || tokens.match(TokenType.IN)) {
                return parseForEach(declaration, isAwait, location);
            }
            init = declaration;
        } else if (!tokens.match(TokenType.SEMICOLON)) {
            TokenType first = tokens.current().type();
            boolean savedIn = parserContext.inOperatorAllowed;
            parserContext.inOperatorAllowed = false;
            Expression expr = parserContext.expressions.parseForHeadExpression();
            while (tokens.consumeIf(TokenType.COMMA)) {
                Expression right = parserContext.expressions.parseAssignmentExpression();
                expr = new SequenceExpression(List.of(expr, right), expr.getLocation());
            }
            parserContext.inOperatorAllowed = savedIn;
            if (tokens.match(TokenType.IN) || tokens.match(TokenType.OF)) {
                if (tokens.match(TokenType.OF)) {
                    validateFirstTokenBeforeOf(first, expr, isAwait);
                }
                return parseForEach(expr, isAwait, location);
            }
            init = new ExpressionStatement(expr, expr.getLocation());
        }
        requireSynchronousFor(isAwait);
        // A line break does not stand for the semicolons of a head.
        tokens.expect(TokenType.SEMICOLON);

        // Test
        Expression test = null;
        if (!tokens.match(TokenType.SEMICOLON)) {
            test = parserContext.expressions.parseExpression();
        }
        tokens.expect(TokenType.SEMICOLON);

        // Update
        Expression update = null;
        if (!tokens.match(TokenType.RPAREN)) {
            update = parserContext.expressions.parseExpression();
        }
        tokens.expect(TokenType.RPAREN);

        int varStart = parserContext.hoisting.varCount();
        Statement body = parseIterationBody("for", init);
        if (init instanceof VariableDeclaration varDecl && varDecl.getKind() != VariableKind.VAR) {
            parserContext.declarations.validateForInOfDeclarationBodyEarlyErrors(varDecl, varStart);
        }

        return new ForStatement(init, test, update, body, location);
    }

    Set<String> parseFunctionStatements(List<Statement> body) {
        Deque<Set<String>> enclosingLabels = parserContext.enterFunctionLabelScope();
        try {
            parseBlockStatements(body);
        } finally {
            parserContext.exitFunctionLabelScope(enclosingLabels);
        }
        return parserContext.declarations.validateFunctionBodyEarlyErrors(body);
    }

    private Statement parseIfBranch() {
        Statement branch = parseStatement();
        validateNoLexicalDeclarationInStatementPosition(branch);
        validateNoUsingDeclarationWithInitializerInStatementPosition(branch);
        validateNoLabelledFunction(branch);
        validateFunctionInStatementPosition(branch, "if");
        parserContext.hoisting.declareBranch(branch);
        return branch;
    }

    Statement parseIfStatement() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.IF);
        Expression test = parseParenthesizedExpression();

        Statement consequent = parseIfBranch();
        Statement alternate = tokens.consumeIf(TokenType.ELSE) ? parseIfBranch() : null;
        return new IfStatement(test, consequent, alternate, location);
    }

    /**
     * Parse a loop body.
     *
     * @param kind
     *            the loop, for diagnostics
     * @param head
     *            the declaration or target before {@code in}, {@code of} or the first {@code ;}, or null
     * @return the body
     */
    private Statement parseIterationBody(String kind, ASTNode head) {
        int mark = parserContext.hoisting.mark();
        Statement body = parseStatement();
        validateNoLabelledFunction(body);
        validateNoFunctionDeclaration(body, kind);
        validateNoLexicalDeclarationInStatementPosition(body);
        validateNoUsingDeclarationWithInitializerInStatementPosition(body);
        parserContext.hoisting.exitLoop(mark, head);
        return body;
    }

    private Identifier parseJumpLabel() {
        Identifier label = null;
        if (tokens.current().type().isIdentifierCandidate() && !tokens.hasNewlineBefore()) {
            label = parserContext.parseIdentifier();
        }
        parserContext.consumeSemicolon();
        return label;
    }

    /**
     * Parse a labeled statement: label: statement Following QuickJS js_parse_statement_or_decl label handling. In
     * non-strict mode, labeled function declarations are allowed (Annex B).
     */
    Statement parseLabeledStatement() {
        SourceLocation location = tokens.getLocation();
        Identifier label = parserContext.parseIdentifier();
        // ES2024 14.13.1: It is a Syntax Error if any source text is matched by
        // this production that also matches the LabelIdentifier of an enclosing LabelledStatement.
        for (Set<String> labels : parserContext.labelStack) {
            if (labels.contains(label.getName())) {
                throw new JSSyntaxErrorException("Label '" + label.getName() + "' has already been declared");
            }
        }
        tokens.expect(TokenType.COLON);
        Set<String> currentLabels = new HashSet<>();
        currentLabels.add(label.getName());
        parserContext.labelStack.push(currentLabels);
        try {
            Statement body = parseStatement();
            validateNoLexicalDeclarationInStatementPosition(body);
            validateNoUsingDeclarationWithInitializerInStatementPosition(body);
            validateFunctionInStatementPosition(body, "labelled");
            return new LabeledStatement(label, body, location);
        } finally {
            parserContext.labelStack.pop();
        }
    }

    private Expression parseParenthesizedExpression() {
        tokens.expect(TokenType.LPAREN);
        Expression expression = parserContext.expressions.parseExpression();
        tokens.expect(TokenType.RPAREN);
        return expression;
    }

    Statement parseReturnStatement() {
        SourceLocation location = tokens.getLocation();
        // Return is only valid inside function bodies.
        if (parserContext.inClassStaticInit || parserContext.functionNesting == 0) {
            throw new JSSyntaxErrorException("Illegal return statement");
        }
        tokens.expect(TokenType.RETURN);

        Expression argument = null;
        if (!tokens.hasNewlineBefore() && !tokens.match(TokenType.SEMICOLON) && !tokens.match(TokenType.RBRACE)
                && !tokens.match(TokenType.EOF)) {
            argument = parserContext.expressions.parseExpression();
        }

        parserContext.consumeSemicolon();
        return new ReturnStatement(argument, location);
    }

    /** Parse the only statement that another has as its body, where a declaration is not allowed. */
    private Statement parseStatement() {
        return parseStatement(false);
    }

    private Statement parseStatement(boolean listItem) {
        parserContext.statementNesting++;
        try {
            VariableKind usingKind = peekUsingDeclarationKind();
            if (usingKind != null) {
                return parseVariableDeclaration(usingKind);
            }
            if (isDebuggerKeyword()) {
                return parseDebuggerStatement();
            }
            if (isWithKeyword()) {
                return parseWithStatement();
            }
            // Check for labeled statement: identifier followed by ':'
            // Following QuickJS is_label() check
            if (isLabelStart()) {
                return parseLabeledStatement();
            }
            return switch (tokens.current().type()) {
                case IF -> parseIfStatement();
                case DO -> parseDoWhileStatement();
                case WHILE -> parseWhileStatement();
                case FOR -> parseForStatement();
                case RETURN -> parseReturnStatement();
                case BREAK -> parseBreakStatement();
                case CONTINUE -> parseContinueStatement();
                case THROW -> parseThrowStatement();
                case TRY -> parseTryStatement();
                case SWITCH -> parseSwitchStatement();
                case LBRACE -> parseBlockStatement();
                case LET -> {
                    if (!isLetDeclarationStart(listItem)) {
                        yield parseExpressionStatement();
                    }
                    if (!listItem) {
                        throw new JSSyntaxErrorException(
                                "Lexical declaration cannot appear in a single-statement context");
                    }
                    yield parseVariableDeclaration();
                }
                case VAR, CONST -> parseVariableDeclaration();
                case ASYNC -> // Async function declaration: async function f() {}
                    parseAsyncDeclaration();
                case FUNCTION -> // Function declarations are treated as statements in JavaScript
                    parserContext.functions.parseFunctionDeclaration(false, false);
                case CLASS -> // Class declarations are treated as statements in JavaScript
                    parserContext.classes().parseClassDeclaration();
                case EXPORT -> {
                    if (!parserContext.moduleMode || parserContext.statementNesting > 1) {
                        throw new JSSyntaxErrorException("Unexpected token 'export'");
                    }
                    yield parserContext.modules().parseExportDeclaration();
                }
                case IMPORT -> {
                    Token nextToken = tokens.next();
                    boolean isDynamicImportExpression = nextToken != null
                            && (nextToken.type() == TokenType.LPAREN || nextToken.type() == TokenType.DOT);
                    if (!isDynamicImportExpression) {
                        if (parserContext.moduleMode && parserContext.functionNesting == 0
                                && parserContext.statementNesting <= 1) {
                            yield parserContext.modules().parseImportDeclarationStatement();
                        }
                        throw new JSSyntaxErrorException("Cannot use import statement outside a module");
                    }
                    yield parseExpressionStatement();
                }
                case SEMICOLON -> {
                    tokens.advance(); // consume semicolon
                    yield null; // empty statement
                }
                default -> parseExpressionStatement();
            };
        } finally {
            parserContext.statementNesting--;
        }
    }

    /** Parse a statement or a declaration. */
    Statement parseStatementListItem() {
        return parseStatement(true);
    }

    Statement parseSwitchStatement() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.SWITCH);
        Expression discriminant = parseParenthesizedExpression();
        tokens.expect(TokenType.LBRACE);

        HoistedDeclarationCollector hoisting = parserContext.hoisting;
        int mark = hoisting.enterSwitch();
        int varStart = hoisting.varCount();
        List<SwitchStatement.SwitchCase> cases = new ArrayList<>();
        boolean defaultClauseFound = false;

        while (!tokens.match(TokenType.RBRACE) && !tokens.match(TokenType.EOF)) {
            Expression test = null;
            if (tokens.consumeIf(TokenType.CASE)) {
                test = parserContext.expressions.parseExpression();
            } else if (tokens.consumeIf(TokenType.DEFAULT)) {
                if (defaultClauseFound) {
                    throw new JSSyntaxErrorException("More than one default clause in switch statement");
                }
                defaultClauseFound = true;
            } else {
                throw tokens.unexpectedToken();
            }
            tokens.expect(TokenType.COLON);
            List<Statement> consequent = new ArrayList<>();
            while (!tokens.match(TokenType.CASE) && !tokens.match(TokenType.DEFAULT) && !tokens.match(TokenType.RBRACE)
                    && !tokens.match(TokenType.EOF)) {
                Statement stmt = parseStatementListItem();
                if (stmt != null) {
                    consequent.add(stmt);
                    hoisting.declareListItem(stmt);
                }
            }
            cases.add(new SwitchStatement.SwitchCase(test, consequent));
        }

        tokens.expect(TokenType.RBRACE);
        parserContext.declarations.validateSwitchCaseBlockEarlyErrors(cases, varStart);
        hoisting.exitSwitch(mark, cases);
        return new SwitchStatement(discriminant, cases, location);
    }

    Statement parseThrowStatement() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.THROW);
        if (tokens.hasNewlineBefore()) {
            throw new JSSyntaxErrorException("Illegal newline after throw");
        }
        Expression argument = parserContext.expressions.parseExpression();
        parserContext.consumeSemicolon();
        return new ThrowStatement(argument, location);
    }

    Statement parseTryStatement() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.TRY);
        HoistedDeclarationCollector hoisting = parserContext.hoisting;
        BlockStatement block = parseBlockStatement();

        TryStatement.CatchClause handler = null;
        if (tokens.consumeIf(TokenType.CATCH)) {
            Pattern param = null;
            if (tokens.consumeIf(TokenType.LPAREN)) {
                param = parserContext.objectAndArray.parsePattern();
                Set<String> boundNames = new HashSet<>();
                parserContext.declarations.collectPatternBoundNamesAndCheckDuplicates(param, boundNames);
                if (parserContext.strictMode) {
                    for (String boundName : boundNames) {
                        if (JSKeyword.EVAL.equals(boundName) || JSKeyword.ARGUMENTS.equals(boundName)) {
                            throw new JSSyntaxErrorException("Unexpected eval or arguments in strict mode");
                        }
                    }
                }
                tokens.expect(TokenType.RPAREN);
            }
            int catchMark = hoisting.mark();
            int varStart = hoisting.varCount();
            BlockStatement catchBody = parseBlockStatement();
            parserContext.declarations.validateCatchClauseEarlyErrors(param, catchBody, varStart);
            hoisting.exitCatch(catchMark, param);
            handler = new TryStatement.CatchClause(param, catchBody);
        }

        BlockStatement finalizer = null;
        if (tokens.consumeIf(TokenType.FINALLY)) {
            finalizer = parseBlockStatement();
        }

        if (handler == null && finalizer == null) {
            throw new JSSyntaxErrorException("Missing catch or finally after try");
        }

        return new TryStatement(block, handler, finalizer, location);
    }

    /** Parse a declaration that begins with {@code var}, {@code let} or {@code const}. */
    Statement parseVariableDeclaration() {
        return parseVariableDeclaration(VariableKind.fromKeyword(tokens.current().value()));
    }

    private Statement parseVariableDeclaration(VariableKind kind) {
        VariableDeclaration declaration = parseVariableDeclarations(kind, false);
        parserContext.consumeSemicolon();
        return declaration;
    }

    /** Parse the keyword of a declaration, which the caller has recognized, and its list. */
    private VariableDeclaration parseVariableDeclarations(VariableKind kind, boolean inForHead) {
        SourceLocation location = tokens.getLocation();
        if (kind == VariableKind.AWAIT_USING) {
            tokens.advance();
        }
        tokens.advance();
        List<VariableDeclarator> declarations = new ArrayList<>();
        Set<String> lexicalNames = new HashSet<>();

        do {
            Pattern id = parserContext.objectAndArray.parsePattern();
            parserContext.declarations.validateBoundNames(kind, id, lexicalNames);
            if (kind.isUsing() && !(id instanceof Identifier)) {
                throw new JSSyntaxErrorException("Invalid using declaration");
            }
            Expression init = null;
            SourceLocation initLocation = null;

            if (tokens.consumeIf(TokenType.ASSIGN)) {
                initLocation = tokens.getLocation();
                init = parserContext.expressions.parseAssignmentExpression();
            } else if ((kind.isImmutable() || !(id instanceof Identifier))
                    && !(inForHead && (tokens.match(TokenType.IN) || tokens.match(TokenType.OF)))) {
                throw new JSSyntaxErrorException("Missing initializer in "
                        + (id instanceof Identifier ? kind : "destructuring") + " declaration");
            }

            declarations.add(new VariableDeclarator(id, init, initLocation));
        } while (tokens.consumeIf(TokenType.COMMA));

        VariableDeclaration declaration = new VariableDeclaration(declarations, kind, location);
        parserContext.hoisting.declareVariables(declaration);
        return declaration;
    }

    Statement parseWhileStatement() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.WHILE);
        Expression test = parseParenthesizedExpression();
        Statement body = parseIterationBody("while", null);

        return new WhileStatement(test, body, location);
    }

    Statement parseWithStatement() {
        SourceLocation location = tokens.getLocation();
        if (parserContext.strictMode) {
            throw new JSSyntaxErrorException("Strict mode code may not include a with statement");
        }
        if (!isWithKeyword()) {
            throw new JSSyntaxErrorException("Unexpected token");
        }
        tokens.advance(); // consume 'with'
        Expression object = parseParenthesizedExpression();
        Statement body = parseStatement();
        validateNoFunctionDeclaration(body, "with");
        validateNoLabelledFunction(body);
        validateNoLexicalDeclarationInStatementPosition(body);
        return new WithStatement(object, body, location);
    }

    /** The kind of the declaration that the head of a for loop begins with, or null when it begins with none. */
    private VariableKind peekForDeclarationKind() {
        return switch (tokens.current().type()) {
            case VAR -> VariableKind.VAR;
            case CONST -> VariableKind.CONST;
            case LET -> isLetDeclarationStart(true) ? VariableKind.LET : null;
            default -> {
                VariableKind kind = peekUsingDeclarationKind();
                // In `for (using of of) {}`, `using` is the target. Only an initializer makes the first `of` a name.
                boolean target = kind == VariableKind.USING && tokens.nextIs(TokenType.OF)
                        && tokens.lookAheadAfterNext().type() != TokenType.ASSIGN;
                yield target ? null : kind;
            }
        };
    }

    /** The kind of the {@code using} declaration that starts here, or null when none does. */
    private VariableKind peekUsingDeclarationKind() {
        if (tokens.isUsingDeclarationStart()) {
            return VariableKind.USING;
        }
        // Where `await` is not an operator, it is a name or a reserved word, and never begins a declaration.
        return parserContext.isAwaitExpressionAllowed() && tokens.isAwaitUsingDeclarationStart()
                ? VariableKind.AWAIT_USING
                : null;
    }

    /** Only {@code of} can follow the target in the head of a {@code for await} loop. */
    private void requireSynchronousFor(boolean isAwait) {
        if (isAwait) {
            throw tokens.unexpectedToken();
        }
    }

    private void validateForInDeclarationInitializers(VariableDeclaration variableDeclaration) {
        if (variableDeclaration == null || variableDeclaration.getDeclarations().isEmpty()) {
            return;
        }
        VariableDeclarator variableDeclarator = variableDeclaration.getDeclarations().get(0);
        if (variableDeclarator == null || variableDeclarator.getInit() == null) {
            return;
        }
        if (variableDeclaration.getKind() != VariableKind.VAR || parserContext.strictMode
                || !(variableDeclarator.getId() instanceof Identifier)) {
            throw new JSSyntaxErrorException("for-in loop variable declaration may not have an initializer.");
        }
    }

    private void validateForTarget(Expression left) {
        if (!parserContext.isValidForInOfTarget(left)) {
            throw new JSSyntaxErrorException("Invalid left-hand side in for-loop");
        }
        parserContext.expressions.validateForInOfAssignmentTarget(left);
    }

    private void validateFunctionInStatementPosition(Statement statement, String position) {
        if (statement instanceof FunctionDeclaration functionDeclaration) {
            if (parserContext.strictMode && functionDeclaration.isAnnexBSimpleDeclaration()) {
                throw new JSSyntaxErrorException(
                        "In strict mode code, functions can only be declared at top level or inside a block.");
            }
            if (!functionDeclaration.isAnnexBSimpleDeclaration()) {
                throw new JSSyntaxErrorException(
                        "Function declarations are not allowed in " + position + " statement position");
            }
        }
    }

    static boolean hasUsingInitializer(VariableDeclaration variableDeclaration) {
        if (variableDeclaration == null) {
            return false;
        }
        VariableKind kind = variableDeclaration.getKind();
        if (kind != VariableKind.USING && kind != VariableKind.AWAIT_USING) {
            return false;
        }
        for (VariableDeclarator declarator : variableDeclaration.getDeclarations()) {
            if (declarator != null && declarator.getInit() != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLabelledFunction(Statement statement) {
        if (!(statement instanceof LabeledStatement labeledStatement)) {
            return false;
        }
        if (labeledStatement.getBody() instanceof FunctionDeclaration) {
            return true;
        }
        return labeledStatement.getBody() != null && isLabelledFunction(labeledStatement.getBody());
    }

    /** The early errors of a target before {@code of} that begins with {@code let} or is {@code async}. */
    private static void validateFirstTokenBeforeOf(TokenType first, Expression target, boolean isAwait) {
        if (first == TokenType.LET) {
            throw new JSSyntaxErrorException("The left-hand side of a for-of loop may not start with 'let'.");
        }
        // `for await` cannot begin an async arrow function, so `async` is a target there.
        if (!isAwait && first == TokenType.ASYNC && target instanceof Identifier id
                && JSKeyword.ASYNC.equals(id.getName())) {
            throw new JSSyntaxErrorException("The left-hand side of a for-of loop may not be 'async'.");
        }
    }

    private static void validateNoFunctionDeclaration(Statement statement, String statementKind) {
        if (statement instanceof FunctionDeclaration) {
            throw new JSSyntaxErrorException(
                    "Function declarations are not allowed in " + statementKind + " statement position");
        }
    }

    private static void validateNoLabelledFunction(Statement statement) {
        if (isLabelledFunction(statement)) {
            throw new JSSyntaxErrorException("Labelled functions are only allowed at body level");
        }
    }

    private static void validateNoLexicalDeclarationInStatementPosition(Statement statement) {
        if (statement instanceof VariableDeclaration variableDeclaration
                && variableDeclaration.getKind() != VariableKind.VAR) {
            throw new JSSyntaxErrorException("Lexical declaration cannot appear in a single-statement context");
        }
        if (statement instanceof ClassDeclaration) {
            throw new JSSyntaxErrorException("Lexical declaration cannot appear in a single-statement context");
        }
    }

    private static void validateNoUsingDeclarationWithInitializerInStatementPosition(Statement statement) {
        if (statement instanceof VariableDeclaration variableDeclaration && hasUsingInitializer(variableDeclaration)) {
            throw new JSSyntaxErrorException("using declarations are not allowed in this statement position");
        }
    }

}
