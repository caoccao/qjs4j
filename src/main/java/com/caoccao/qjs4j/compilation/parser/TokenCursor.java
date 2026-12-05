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
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import com.caoccao.qjs4j.compilation.lexer.LexerState;
import com.caoccao.qjs4j.compilation.lexer.Token;
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.function.Function;

/**
 * Two-token lookahead and lexer checkpoints shared by all grammar productions in one parse.
 * <p>
 * The second token is read when a production first asks for it, not when the first one is reached. Whether a slash
 * divides or starts a regular expression is the parser's decision, made by rescanning a division token where an operand
 * belongs; reading the token after it first would lex the regular expression's text as code, and a quote or backtick in
 * it is then a syntax error the rescan never gets to undo, as in {@code if (x) /`/.test(y)}.
 */
final class TokenCursor {
    private Token currentToken;
    /** Names a token that cannot be where it is, the way V8's diagnostics do. */
    private final Function<Token, String> describeUnexpectedToken;
    /** The lexer being read: the script's, or a template substitution's while one is parsed. */
    private Lexer lexer;
    /** The token after {@link #currentToken}, or null when it has not been read yet. */
    private Token nextToken;
    private int previousTokenEndOffset;
    private int previousTokenLine;

    TokenCursor(Lexer lexer, boolean moduleMode, Function<Token, String> describeUnexpectedToken) {
        this.lexer = lexer;
        this.describeUnexpectedToken = describeUnexpectedToken;
        lexer.setModuleMode(moduleMode);
        this.currentToken = lexer.nextToken();
    }

    void advance() {
        previousTokenLine = currentToken.line();
        previousTokenEndOffset = currentToken.endOffset();
        currentToken = nextToken != null ? nextToken : lexer.nextToken();
        nextToken = null;
    }

    /**
     * Read a template substitution's tokens from its own lexer, so that the enclosing parse — its strict mode, its
     * class bodies and private names, its function's uses of {@code arguments} and direct eval — parses it. The
     * position to return to is what {@link #restoreTokenPosition(TokenPosition)} takes when the substitution has been
     * read.
     */
    TokenPosition beginSubstitution(Lexer substitutionLexer) {
        TokenPosition enclosing = saveTokenPosition();
        lexer = substitutionLexer;
        currentToken = substitutionLexer.nextToken();
        nextToken = null;
        return enclosing;
    }

    Identifier consumeIdentifierName() {
        SourceLocation location = getLocation();
        String name = currentToken.value();
        advance();
        return new Identifier(name, location);
    }

    boolean consumeIf(TokenType type) {
        if (!match(type)) {
            return false;
        }
        advance();
        return true;
    }

    SourceLocation consumeLocation() {
        SourceLocation location = getLocation();
        advance();
        return location;
    }

    String consumeValue() {
        String value = currentToken.value();
        advance();
        return value;
    }

    Token current() {
        return currentToken;
    }

    Token expect(TokenType type) {
        if (!match(type)) {
            // Name the token that is there, as V8 does, not the one the parser wanted: `for x` is an unexpected
            // identifier, and source that simply stops early is the end of the input.
            throw unexpectedToken();
        }
        Token token = currentToken;
        advance();
        return token;
    }

    SourceLocation getLocation() {
        return new SourceLocation(currentToken.line(), currentToken.column(), currentToken.offset());
    }

    boolean hasFunctionName() {
        return switch (currentToken.type()) {
            case IDENTIFIER, AWAIT, YIELD, LET -> true;
            default -> false;
        };
    }

    boolean hasNewlineBefore() {
        return currentToken.line() > previousTokenLine;
    }

    boolean identifier(String name) {
        return match(TokenType.IDENTIFIER) && name.equals(currentToken.value());
    }

    boolean isAwaitUsingDeclarationStart() {
        boolean awaitToken = match(TokenType.AWAIT) || (identifier(JSKeyword.AWAIT));
        if (!awaitToken || !isUsingIdentifierToken(next())) {
            return false;
        }
        // [no LineTerminator here] between 'await' and 'using'
        if (nextToken.line() != currentToken.line()) {
            return false;
        }
        // [no LineTerminator here] between 'using' and BindingIdentifier
        // Also verify the next token is a valid BindingIdentifier start.
        Token afterUsing = lexer.peekToken();
        return isBindingIdentifierStartToken(afterUsing) && afterUsing.line() == nextToken.line();
    }

    private boolean isBindingIdentifierStartToken(Token token) {
        return switch (token.type()) {
            case IDENTIFIER, ASYNC, AWAIT, YIELD, FROM, OF, AS, LET -> true;
            default -> false;
        };
    }

    boolean isRawUseStrictDirective(Token directiveToken) {
        if (directiveToken.type() != TokenType.STRING || !JSKeyword.USE_STRICT.equals(directiveToken.value())) {
            return false;
        }

        int offset = directiveToken.offset() - lexer.getSourceOffset();
        String source = lexer.getSource();
        if (offset < 0 || offset >= source.length()) {
            return false;
        }

        char quote = source.charAt(offset);
        if (quote != '\'' && quote != '"') {
            return false;
        }

        int end = offset + 1 + JSKeyword.USE_STRICT.length();
        return source.startsWith(JSKeyword.USE_STRICT, offset + 1) && end < source.length()
                && source.charAt(end) == quote;
    }

    boolean isUsingDeclarationStart() {
        return isUsingIdentifierToken(currentToken) && isBindingIdentifierStartToken(next()) && nextOnSameLine();
    }

    boolean isUsingIdentifierToken(Token token) {
        return token.type() == TokenType.IDENTIFIER && JSKeyword.USING.equals(token.value());
    }

    Token lookAheadAfterNext() {
        next();
        return lexer.peekToken();
    }

    boolean match(TokenType type) {
        return currentToken.type() == type;
    }

    Token next() {
        if (nextToken == null) {
            nextToken = lexer.nextToken();
        }
        return nextToken;
    }

    boolean nextIs(TokenType type) {
        return next().type() == type;
    }

    boolean nextOnSameLine() {
        return next().line() == currentToken.line();
    }

    boolean nextOnSameLine(TokenType type) {
        return nextIs(type) && nextOnSameLine();
    }

    int previousEnd() {
        return previousTokenEndOffset;
    }

    void requireUnescapedToken(String message) {
        if (currentToken.escaped()) {
            throw new JSSyntaxErrorException(message);
        }
    }

    Token rescanAsRegex() {
        currentToken = lexer.rescanAsRegex(currentToken);
        nextToken = null;
        return currentToken;
    }

    void restoreTokenPosition(TokenPosition position) {
        lexer = position.lexer();
        currentToken = position.current();
        nextToken = position.next();
        previousTokenLine = position.previousLine();
        previousTokenEndOffset = position.previousEnd();
        lexer.restoreState(position.lexerState());
    }

    TokenPosition saveTokenPosition() {
        return new TokenPosition(currentToken, nextToken, previousTokenLine, previousTokenEndOffset, lexer,
                lexer.saveState());
    }

    void setStrictMode(boolean strict) {
        lexer.setStrictMode(strict);
    }

    String source() {
        return lexer.getSource();
    }

    /** Where {@link #source()} starts in the script; subtract it from a location offset to index {@link #source()}. */
    int sourceOffset() {
        return lexer.getSourceOffset();
    }

    JSSyntaxErrorException unexpectedToken() {
        return unexpectedToken(currentToken);
    }

    /** The SyntaxError V8 raises for {@code token}, which need not be the current one. */
    JSSyntaxErrorException unexpectedToken(Token token) {
        return new JSSyntaxErrorException(describeUnexpectedToken.apply(token));
    }

    static boolean isASIToken(TokenType type) {
        return switch (type) {
            case NUMBER, STRING, IDENTIFIER, INC, DEC, NULL, FALSE, TRUE, IF, RETURN, VAR, THIS, DELETE, TYPEOF, NEW,
                    DO, WHILE, FOR, SWITCH, THROW, TRY, FUNCTION, CLASS, CONST, LET ->
                true;
            default -> false;
        };
    }
    record TokenPosition(Token current, Token next, int previousLine, int previousEnd, Lexer lexer,
            LexerState lexerState) {
    }
}
