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
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import com.caoccao.qjs4j.compilation.lexer.Token;
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.*;

/**
 * Grammar state, lexical scopes and early errors shared across productions in one parse.
 */
final class ParserContext {
    private static final Set<String> ALWAYS_RESERVED_IDENTIFIER_NAMES = Set.of(JSKeyword.BREAK, JSKeyword.CASE,
            JSKeyword.CATCH, JSKeyword.CLASS, JSKeyword.CONST, JSKeyword.CONTINUE, JSKeyword.DEBUGGER,
            JSKeyword.DEFAULT, JSKeyword.DELETE, JSKeyword.DO, JSKeyword.ELSE, JSKeyword.ENUM, JSKeyword.EXPORT,
            JSKeyword.EXTENDS, JSKeyword.FALSE, JSKeyword.FINALLY, JSKeyword.FOR, JSKeyword.FUNCTION, JSKeyword.IF,
            JSKeyword.IMPORT, JSKeyword.IN, JSKeyword.INSTANCEOF, JSKeyword.NEW, JSKeyword.NULL, JSKeyword.RETURN,
            JSKeyword.SUPER, JSKeyword.SWITCH, JSKeyword.THIS, JSKeyword.THROW, JSKeyword.TRUE, JSKeyword.TRY,
            JSKeyword.TYPEOF, JSKeyword.VAR, JSKeyword.VOID, JSKeyword.WHILE, JSKeyword.WITH);
    final boolean allowNewTargetInEval;
    int asyncFunctionNesting;

    /**
     * Whether {@code await} has been read as an identifier in this function. It cannot be one in the parameters of an
     * async arrow function, which look like the arguments of a call until {@code =>} follows them.
     */
    boolean awaitIsIdentifier;
    int classBodyNesting;

    private ClassParser classes;
    final DeclarationEarlyErrors declarations;
    /** Whether the decorators proposal's syntax is accepted: {@code @decorator} and {@code accessor} fields. */
    boolean decoratorsEnabled;
    private int directEvalCallCount;
    /**
     * Offsets of the direct eval calls parsed so far, in parse order; see {@link Program#getDirectEvalCallOffsets()}.
     */
    private int[] directEvalCallOffsets = new int[0];
    private final Deque<FunctionContext> enclosingFunctions = new ArrayDeque<>();
    final Set<String> evalPrivateNames;
    final ExpressionParser expressions;
    int functionNesting;
    final FunctionParser functions;
    int generatorFunctionNesting;
    /** The hoisted declarations of the variable scopes being read. */
    final HoistedDeclarationCollector hoisting = new HoistedDeclarationCollector();
    /**
     * Whether the code being read is in a class field initializer or a static block, or in an arrow function in one.
     * {@code arguments} is an early error there, and {@code new.target} is undefined.
     */
    boolean inClassInitializer;
    /** Whether the code being read is directly in a static block, where {@code await} is reserved. */
    boolean inClassStaticInitializer;
    boolean inDerivedConstructor;
    boolean inFunctionBody;
    final boolean inheritedStrictMode;
    /**
     * Whether {@code in} is an operator: the grammar's parameter In. The head of a for loop does not have it, but what
     * is between brackets of any kind there, or in a function, does.
     */
    boolean inOperatorAllowed;
    final boolean isEval;
    Deque<Set<String>> labelStack = new ArrayDeque<>();
    final boolean moduleMode;
    private ModuleDeclarationParser modules;
    boolean needsArguments;
    int newTargetNesting;
    final ObjectAndArrayParser objectAndArray;
    /** Where the parameters of the next function end, or -1 when only its own text tells. */
    int parametersEnd = -1;
    private Set<Expression> parenthesizedExpressions;
    boolean parsingClassWithSuper;
    final ExpressionPrimaryParser primary;
    /**
     * The {@code =} of the first shorthand property with an initializer, {@code {a = 1}}, in the literal being read, or
     * null. Only a pattern can have one, and what comes after the literal decides whether it is a pattern.
     */
    SourceLocation shorthandInitializer;
    private Set<Expression> spreadsBeforeComma;
    int statementNesting;
    final StatementParser statements;
    boolean strictMode;
    boolean superPropertyAllowed;
    final TemplateLiteralParser templates;
    final TokenCursor tokens;
    ParserContext(Lexer lexer, boolean moduleMode, boolean isEval, boolean inheritedStrictMode, int functionNesting,
            int asyncFunctionNesting, int generatorFunctionNesting, int newTargetNesting,
            boolean initialSuperPropertyAllowed, boolean allowNewTargetInEval, Set<String> evalPrivateNames) {
        inFunctionBody = true;
        inOperatorAllowed = true;
        this.moduleMode = moduleMode;
        this.isEval = isEval;
        this.allowNewTargetInEval = allowNewTargetInEval;
        this.inheritedStrictMode = inheritedStrictMode;
        this.functionNesting = functionNesting;
        this.asyncFunctionNesting = asyncFunctionNesting;
        this.generatorFunctionNesting = generatorFunctionNesting;
        this.newTargetNesting = newTargetNesting;
        this.superPropertyAllowed = initialSuperPropertyAllowed;
        this.evalPrivateNames = evalPrivateNames != null ? Set.copyOf(evalPrivateNames) : Set.of();
        tokens = new TokenCursor(lexer, moduleMode, this::describeUnexpectedToken);
        declarations = new DeclarationEarlyErrors(this);
        statements = new StatementParser(this);
        objectAndArray = new ObjectAndArrayParser(this);
        functions = new FunctionParser(this);
        expressions = new ExpressionParser(this);
        primary = new ExpressionPrimaryParser(this);
        templates = new TemplateLiteralParser(this);
    }

    ClassParser classes() {
        if (classes == null) {
            classes = new ClassParser(this);
        }
        return classes;
    }

    PrivateIdentifier consumePrivateName() {
        SourceLocation location = tokens.getLocation();
        String fieldName = tokens.current().value().substring(1);
        if (!isPrivateNameAccessible(fieldName)) {
            throw undeclaredPrivateName(fieldName);
        }
        tokens.advance();
        return new PrivateIdentifier(fieldName, location);
    }

    void consumeSemicolon() {
        if (tokens.consumeIf(TokenType.SEMICOLON)) {
            return;
        }
        if (tokens.hasNewlineBefore() || tokens.match(TokenType.RBRACE) || tokens.match(TokenType.EOF)) {
            return;
        }
        // Outside async code `await` is an identifier, which an operand cannot follow.
        throw new JSSyntaxErrorException(tokens.previousIs(TokenType.AWAIT) && !isAwaitExpressionAllowed()
                ? "await is only valid in async functions and the top level bodies of modules"
                : describeUnexpectedToken());
    }

    /**
     * Name the current token the way a diagnostic should, when it is the token that cannot follow.
     * <p>
     * Quoting the raw text for everything is wrong for whole categories: a number, a string or a template has no name
     * worth quoting, and a word that is reserved is reserved rather than unexpected-as-written —
     * {@code export {} let x = 1;} is rejected because {@code let} is a reserved word in module code, not because a
     * token called "let" turned up. The categories below are the ones ECMAScript itself distinguishes, and they are
     * what V8 reports too, so differential tests can compare the message rather than only the error type.
     *
     * @return the diagnostic message
     */
    String describeUnexpectedToken() {
        return describeUnexpectedToken(tokens.current());
    }

    /**
     * Name a token the way {@link #describeUnexpectedToken()} names the current one.
     *
     * @param token
     *            the token that cannot be where it is
     * @return the diagnostic message
     */
    String describeUnexpectedToken(Token token) {
        String value = token.value();
        // Only an identifier is ever escaped: the lexer keeps an escaped reserved word one.
        if (token.escaped() && isAlwaysReservedIdentifierName(value)) {
            // `0 \u0069n {}`: a keyword spelled with an escape is no word at all, so wherever it turns up — in an
            // operator's place, a clause keyword's, a statement's — the escape is what is wrong. `enum` and the
            // strict-mode reserved words keep their own messages, as in V8.
            return "Keyword must not contain escaped characters";
        }
        return switch (token.type()) {
            case EOF -> "Unexpected end of input";
            case NUMBER, BIGINT -> "Unexpected number";
            case STRING -> "Unexpected string";
            case TEMPLATE_SPAN, TEMPLATE_TAIL -> "Unexpected template string";
            case AWAIT -> "Unexpected reserved word";
            case AT -> "Invalid or unexpected token";
            // `as` and `from` carry their own token types here only because module declarations
            // need to spot them; everywhere else they are ordinary identifiers, and this is
            // everywhere else. `let` and `yield` are routed through the same check so that whether
            // they are reserved is decided by the language mode rather than by the token type.
            case IDENTIFIER, PRIVATE_NAME, AS, FROM, LET, YIELD -> describeUnexpectedWord(value);
            default -> "Unexpected token '" + value + "'";
        };
    }

    /**
     * Name a word-shaped token: reserved, reserved in strict mode only, or an identifier.
     *
     * @param name
     *            the word
     * @return the diagnostic message
     */
    private String describeUnexpectedWord(String name) {
        if (JSKeyword.ENUM.equals(name)) {
            return "Unexpected reserved word";
        }
        if (isAlwaysReservedIdentifierName(name)) {
            // The lexer has no types of their own for some reserved words.
            return "Unexpected token '" + name + "'";
        }
        if (strictMode && isStrictReservedIdentifierName(name)) {
            return "Unexpected strict mode reserved word";
        }
        if (JSKeyword.GET.equals(name) || JSKeyword.SET.equals(name) || JSKeyword.USING.equals(name)) {
            // Scanned as identifiers here, but they are contextual keywords of the grammar and are
            // named as tokens, like `of` and `async` which do have their own token types.
            return "Unexpected token '" + name + "'";
        }
        return "Unexpected identifier '" + name + "'";
    }

    /**
     * Start the body of an arrow function. It is not part of a generator or an async function around it, nor of the
     * parameters of one: {@code yield} is an identifier in it, and {@code await} is one unless it is async itself. End
     * it with {@link #exitArrowFunction(ArrowContext)}.
     */
    ArrowContext enterArrowFunction(boolean asyncFunction) {
        ArrowContext enclosing = new ArrowContext(generatorFunctionNesting, asyncFunctionNesting, inFunctionBody,
                inClassStaticInitializer, awaitIsIdentifier);
        functionNesting++;
        generatorFunctionNesting = 0;
        asyncFunctionNesting = asyncFunction ? 1 : 0;
        inFunctionBody = true;
        inClassStaticInitializer = false;
        return enclosing;
    }

    /**
     * Start a class field initializer or a static block. Each is a function of its own, and neither a generator nor
     * async, whatever function contains the class: {@code yield} in it is a strict mode reserved word. End it with
     * {@link #exitFunctionContext()}.
     */
    void enterClassInitializer(boolean staticBlock) {
        enterFunctionContext(false, false);
        inClassInitializer = true;
        inClassStaticInitializer = staticBlock;
        superPropertyAllowed = true;
    }

    void enterFunctionContext(boolean asyncFunction, boolean generatorFunction) {
        enclosingFunctions.push(new FunctionContext(generatorFunctionNesting, asyncFunctionNesting, newTargetNesting,
                inClassInitializer, inClassStaticInitializer, needsArguments, inOperatorAllowed, awaitIsIdentifier,
                superPropertyAllowed, inDerivedConstructor));
        functionNesting++;
        generatorFunctionNesting = generatorFunction ? 1 : 0;
        asyncFunctionNesting = asyncFunction ? 1 : 0;
        newTargetNesting = 1;
        inClassInitializer = false;
        inClassStaticInitializer = false;
        needsArguments = false;
        inOperatorAllowed = true;
        awaitIsIdentifier = false;
        superPropertyAllowed = false;
        inDerivedConstructor = false;
    }

    /**
     * Start a function body with no labels in scope. Labels are per function (ES2024 14.13.1 ContainsDuplicateLabels
     * does not look into nested functions), so {@code foo: { function f() { foo: {} } }} is legal.
     *
     * @return the enclosing labels, to restore with {@link #exitFunctionLabelScope(Deque)}
     */
    Deque<Set<String>> enterFunctionLabelScope() {
        Deque<Set<String>> enclosingLabels = labelStack;
        labelStack = new ArrayDeque<>();
        return enclosingLabels;
    }

    void exitArrowFunction(ArrowContext enclosing) {
        generatorFunctionNesting = enclosing.generatorFunctionNesting();
        asyncFunctionNesting = enclosing.asyncFunctionNesting();
        inFunctionBody = enclosing.inFunctionBody();
        inClassStaticInitializer = enclosing.inClassStaticInitializer();
        awaitIsIdentifier = enclosing.awaitIsIdentifier();
        functionNesting--;
    }

    void exitFunctionContext() {
        FunctionContext saved = enclosingFunctions.pop();
        generatorFunctionNesting = saved.generatorFunctionNesting();
        asyncFunctionNesting = saved.asyncFunctionNesting();
        newTargetNesting = saved.newTargetNesting();
        inClassInitializer = saved.inClassInitializer();
        inClassStaticInitializer = saved.inClassStaticInitializer();
        needsArguments = saved.needsArguments();
        inOperatorAllowed = saved.inOperatorAllowed();
        awaitIsIdentifier = saved.awaitIsIdentifier();
        superPropertyAllowed = saved.superPropertyAllowed();
        inDerivedConstructor = saved.inDerivedConstructor();
        functionNesting--;
    }

    void exitFunctionLabelScope(Deque<Set<String>> enclosingLabels) {
        labelStack = enclosingLabels;
    }

    /** The offsets recorded by {@link #recordDirectEvalCall(int)}, sorted. */
    int[] getDirectEvalCallOffsets() {
        int[] offsets = Arrays.copyOf(directEvalCallOffsets, directEvalCallCount);
        Arrays.sort(offsets);
        return offsets;
    }

    boolean isAlwaysReservedIdentifier(String name) {
        return isAlwaysReservedIdentifierName(name);
    }

    boolean isAwaitExpressionAllowed() {
        return asyncFunctionNesting > 0 || (moduleMode && functionNesting == 0);
    }

    boolean isAwaitIdentifierAllowed() {
        if (moduleMode) {
            return false;
        } else if (inClassStaticInitializer) {
            return false;
        } else {
            return asyncFunctionNesting == 0;
        }
    }

    boolean isParenthesizedExpression(Expression expression) {
        return parenthesizedExpressions != null && parenthesizedExpressions.contains(expression);
    }

    boolean isPrivateNameAccessible(String privateName) {
        if (classBodyNesting > 0) {
            return true;
        }
        return isEval && evalPrivateNames.contains(privateName);
    }

    /** Whether a comma follows the spread of {@code argument}, so that it cannot become a rest element. */
    boolean isSpreadBeforeComma(Expression argument) {
        return spreadsBeforeComma != null && spreadsBeforeComma.contains(argument);
    }

    boolean isStrictReservedIdentifier(String name) {
        return isStrictReservedIdentifierName(name);
    }

    boolean isValidForInOfTarget(Expression expression) {
        if (expression instanceof Identifier) {
            return isIdentifierReference(expression);
        }
        if (expression instanceof MemberExpression) {
            return true;
        }
        if (expression instanceof ArrayExpression || expression instanceof ObjectExpression) {
            return true;
        }
        return !strictMode && expression instanceof CallExpression;
    }

    boolean isYieldIdentifierAllowed() {
        return !strictMode && generatorFunctionNesting == 0;
    }

    void markParenthesizedExpression(Expression expression) {
        if (expression != null) {
            if (parenthesizedExpressions == null) {
                parenthesizedExpressions = Collections.newSetFromMap(new IdentityHashMap<>());
            }
            parenthesizedExpressions.add(expression);
        }
    }

    void markSpreadBeforeComma(Expression argument) {
        if (spreadsBeforeComma == null) {
            spreadsBeforeComma = Collections.newSetFromMap(new IdentityHashMap<>());
        }
        spreadsBeforeComma.add(argument);
    }

    ModuleDeclarationParser modules() {
        if (modules == null) {
            modules = new ModuleDeclarationParser(this);
        }
        return modules;
    }

    String parseBindingIdentifierName() {
        String name = tokens.current().value();
        switch (tokens.current().type()) {
            case IDENTIFIER -> validateIdentifierName(name);
            case ASYNC, FROM, OF, AS -> {
                // Contextual keywords can bind a name here.
            }
            case AWAIT -> {
                if (!isAwaitIdentifierAllowed()) {
                    throw new JSSyntaxErrorException("Unexpected reserved word");
                }
                awaitIsIdentifier = true;
            }
            case YIELD -> {
                if (!isYieldIdentifierAllowed()) {
                    throw new JSSyntaxErrorException(
                            strictMode ? "Unexpected strict mode reserved word" : "Unexpected identifier 'yield'");
                }
            }
            case LET -> {
                if (strictMode && isStrictReservedIdentifierName(name)) {
                    throw new JSSyntaxErrorException("Unexpected strict mode reserved word");
                }
            }
            default -> throw tokens.unexpectedToken();
        }
        tokens.advance();
        return name;
    }

    /** Read the name of a function or a class. It is no use of the variable {@code arguments}. */
    Identifier parseDefinitionName() {
        if (inClassInitializer && JSKeyword.ARGUMENTS.equals(tokens.current().value())) {
            throw new JSSyntaxErrorException("Unexpected eval or arguments in strict mode");
        }
        return parseIdentifier();
    }

    /**
     * Read the directives at the start of a program or function body, and switch to strict mode at a
     * {@code "use strict"} directive.
     * <p>
     * A directive is a statement that consists of a string literal. As in V8, the whole statement is read to find that
     * out: after a line break, {@code !} and <code>{</code> start the next statement, while {@code +} and {@code (}
     * continue this one.
     *
     * @param body
     *            the list for the statements that are read, the last of which can be one that only starts with a string
     * @return whether there is a {@code "use strict"} directive
     */
    boolean parseDirectives(List<Statement> body) {
        boolean hasUseStrict = false;
        Token invalidInStrictMode = null;
        while (tokens.match(TokenType.STRING)) {
            Token string = tokens.current();
            if (string.strictModeError() != null) {
                invalidInStrictMode = string;
            }
            Statement statement = statements.parseStatementListItem();
            body.add(statement);
            if (!(statement instanceof ExpressionStatement expression)
                    || !(expression.getExpression() instanceof Literal)) {
                break;
            }
            if (tokens.isRawUseStrictDirective(string)) {
                hasUseStrict = true;
                setStrictMode(true);
            }
        }
        // The lexer accepts a string that it reads before it knows that the code is strict.
        if (strictMode && invalidInStrictMode != null) {
            throw new JSSyntaxErrorException(invalidInStrictMode.strictModeError(), new SourceLocation(
                    invalidInStrictMode.line(), invalidInStrictMode.column(), invalidInStrictMode.offset()));
        }
        return hasUseStrict;
    }

    Identifier parseIdentifier() {
        SourceLocation location = tokens.getLocation();
        return new Identifier(parseBindingIdentifierName(), location);
    }

    /**
     * Record that the function being read names {@code arguments}, or {@code eval}, which can: it then needs the
     * binding. A class field initializer or static block has none (ES2024 ContainsArguments).
     */
    void recordArgumentsUse(String name) {
        boolean namesArguments = JSKeyword.ARGUMENTS.equals(name);
        if (namesArguments && inClassInitializer) {
            throw new JSSyntaxErrorException(
                    "'arguments' is not allowed in class field initializer or static initialization block");
        }
        needsArguments |= namesArguments || JSKeyword.EVAL.equals(name);
    }

    /**
     * Record the offset of a direct eval call: a call, not optional, whose callee is the identifier {@code eval}. The
     * compiler asks whether a function's range contains one instead of searching the function's source text.
     */
    void recordDirectEvalCall(int offset) {
        if (directEvalCallCount == directEvalCallOffsets.length) {
            directEvalCallOffsets = Arrays.copyOf(directEvalCallOffsets, Math.max(4, directEvalCallCount * 2));
        }
        directEvalCallOffsets[directEvalCallCount++] = offset;
    }

    /** Reject the shorthand initializer in the literal that has just been read, as the literal is no pattern. */
    void rejectShorthandInitializer() {
        if (shorthandInitializer != null) {
            throw new JSSyntaxErrorException("Invalid shorthand property initializer", shorthandInitializer);
        }
    }

    void setStrictMode(boolean strict) {
        strictMode = strict;
        tokens.setStrictMode(strict);
    }

    void validateBindingIdentifier(String name) {
        validateBindingIdentifier(name, false);
    }

    void validateBindingIdentifier(String name, boolean isAsyncContext) {
        if (inClassStaticInitializer && JSKeyword.AWAIT.equals(name)) {
            throw new JSSyntaxErrorException("Unexpected reserved word");
        }
        if (isAsyncContext && JSKeyword.AWAIT.equals(name)) {
            throw new JSSyntaxErrorException("'await' is not a valid identifier name in an async function");
        }
        if (ParserContext.isAlwaysReservedIdentifierName(name)) {
            throw new JSSyntaxErrorException("Unexpected reserved word");
        }
        if (strictMode && ParserContext.isStrictReservedIdentifierName(name)) {
            throw new JSSyntaxErrorException("Unexpected strict mode reserved word");
        }
    }

    private void validateIdentifierName(String name) {
        if (isAlwaysReservedIdentifierName(name)) {
            // ES2024 12.7.1: Escaped keywords are tokenized as IDENTIFIER but
            // their StringValue still matches a reserved word — use V8's message.
            tokens.requireUnescapedToken("Keyword must not contain escaped characters");
            // V8 reports "Unexpected reserved word" for enum (a future reserved word)
            // but "Unexpected token 'X'" for regular keywords (with, debugger, etc.)
            if (JSKeyword.ENUM.equals(name)) {
                throw new JSSyntaxErrorException("Unexpected reserved word");
            }
            throw new JSSyntaxErrorException("Unexpected token '" + name + "'");
        }
        if (strictMode && isStrictReservedIdentifierName(name)) {
            tokens.requireUnescapedToken("Keyword must not contain escaped characters");
            throw new JSSyntaxErrorException("Unexpected strict mode reserved word");
        }
        // Contextual keywords via unicode escapes: use V8's escaped keyword message.
        if (JSKeyword.AWAIT.equals(name)) {
            if (!isAwaitIdentifierAllowed()) {
                tokens.requireUnescapedToken("Keyword must not contain escaped characters");
                throw new JSSyntaxErrorException("Unexpected reserved word");
            }
            awaitIsIdentifier = true;
        }
        if (JSKeyword.YIELD.equals(name) && !isYieldIdentifierAllowed()) {
            tokens.requireUnescapedToken("Keyword must not contain escaped characters");
            if (strictMode) {
                throw new JSSyntaxErrorException("Unexpected strict mode reserved word");
            }
            throw new JSSyntaxErrorException("Unexpected token 'yield'");
        }
        recordArgumentsUse(name);
    }

    static boolean isAlwaysReservedIdentifierName(String name) {
        return ALWAYS_RESERVED_IDENTIFIER_NAMES.contains(name);
    }

    /**
     * Whether an expression is an {@code IdentifierReference}.
     * <p>
     * {@code this}, {@code new.target} and {@code import.meta} are parsed into {@link Identifier} nodes because they
     * resolve like one, but grammatically they are a {@code PrimaryExpression} and a {@code MetaProperty}, not an
     * {@code IdentifierReference}. Rules that are stated over {@code IdentifierReference} — the strict-mode
     * {@code delete} early error, the {@code for}-{@code in}/{@code of} assignment target — must not catch them.
     *
     * @param expression
     *            the expression to classify
     * @return true when the expression is a real identifier reference
     */
    static boolean isIdentifierReference(Expression expression) {
        if (!(expression instanceof Identifier identifier)) {
            return false;
        }
        String name = identifier.getName();
        return !"import.meta".equals(name) && !"new.target".equals(name) && !JSKeyword.THIS.equals(name);
    }

    static boolean isStrictReservedIdentifierName(String name) {
        return switch (name) {
            case JSKeyword.IMPLEMENTS, JSKeyword.INTERFACE, JSKeyword.LET, JSKeyword.PACKAGE, JSKeyword.PRIVATE,
                    JSKeyword.PROTECTED, JSKeyword.PUBLIC, JSKeyword.STATIC, JSKeyword.YIELD ->
                true;
            default -> false;
        };
    }

    /** V8's early error for a private name that no enclosing class declares. */
    static JSSyntaxErrorException undeclaredPrivateName(String fieldName) {
        return new JSSyntaxErrorException("Private field '#" + fieldName + "' must be declared in an enclosing class");
    }

    /** What the parser knows of the code around an arrow function. */
    record ArrowContext(int generatorFunctionNesting, int asyncFunctionNesting, boolean inFunctionBody,
            boolean inClassStaticInitializer, boolean awaitIsIdentifier) {
    }

    /** What the parser knows of the function that contains the current one. */
    private record FunctionContext(int generatorFunctionNesting, int asyncFunctionNesting, int newTargetNesting,
            boolean inClassInitializer, boolean inClassStaticInitializer, boolean needsArguments,
            boolean inOperatorAllowed, boolean awaitIsIdentifier, boolean superPropertyAllowed,
            boolean inDerivedConstructor) {
    }
}
