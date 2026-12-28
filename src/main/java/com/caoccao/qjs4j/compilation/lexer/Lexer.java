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

package com.caoccao.qjs4j.compilation.lexer;

import com.caoccao.qjs4j.utils.Ascii;
import com.caoccao.qjs4j.utils.AsciiHex;
import com.caoccao.qjs4j.utils.StringEscapes;
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.utils.unicode.UnicodeData;

/**
 * Lexical analyzer for JavaScript source code. Converts source text into a stream of tokens.
 * <p>
 * Implements ECMAScript lexical grammar including: - Number literals (decimal, hex, binary, octal, scientific) - String
 * literals with escape sequences - Identifiers and keywords - Operators and punctuation - Comments (single-line,
 * multi-line) - Template literals, whose text the parser continues after each substitution
 */
public final class Lexer {
    private static final String EIGHT_OR_NINE_ESCAPE_ERROR = "\\8 and \\9 are not allowed in strict mode.";
    private static final String OCTAL_ESCAPE_ERROR = "Octal escape sequences are not allowed in strict mode.";
    int column;
    int line;
    private Token lookahead;
    private boolean moduleMode;
    int position;
    final String source;
    private boolean strictMode;

    public Lexer(String source) {
        this.source = source;
        this.position = 0;
        this.line = 1;
        this.column = 1;
        this.lookahead = null;
        this.moduleMode = false;
        this.strictMode = false;
    }

    char advance() {
        char character = source.charAt(position);
        position++;
        column++;
        return character;
    }

    private JSSyntaxErrorException atCurrentPosition(JSSyntaxErrorException error) {
        return error.withSourceLocation(new SourceLocation(line, column, position));
    }

    private boolean atIdentifierStart() {
        char character = peek();
        return isIdentifierStart(character) || (Character.isHighSurrogate(character)
                && UnicodeData.isIdentifierStart(source.codePointAt(position)));
    }

    /**
     * End a number literal. Neither a digit nor the start of an identifier can follow it, but anything else can: the
     * dot in {@code 0xff.toString()} belongs to the property.
     *
     * @param integer
     *            whether the literal can have the suffix of a BigInt
     */
    private Token finishNumber(int startPosition, int startLine, int startColumn, boolean integer) {
        String value = source.substring(startPosition, position);
        boolean bigInt = integer && match('n');
        if (Ascii.isDigit(peek()) || isIdentifierStart(peek())) {
            throw new JSSyntaxErrorException("Invalid or unexpected token");
        }
        return new Token(bigInt ? TokenType.BIGINT : TokenType.NUMBER, value, startLine, startColumn, startPosition,
                position);
    }

    public String getSource() {
        return source;
    }

    boolean isAtEnd() {
        return position >= source.length();
    }

    private Token makeToken(TokenType type, String value) {
        return new Token(type, value, line, column, position);
    }

    private boolean match(char expected) {
        if (isAtEnd()) {
            return false;
        }
        if (source.charAt(position) != expected) {
            return false;
        }
        advance();
        return true;
    }

    /**
     * Get the next token from the source.
     */
    public Token nextToken() {
        if (lookahead != null) {
            Token token = lookahead;
            lookahead = null;
            return token;
        }
        return scanTokenWithLocation();
    }

    private char parseLegacyOctalEscape(char firstDigit) {
        int value = firstDigit - '0';
        int maxDigits = firstDigit <= '3' ? 3 : 2;
        int digits = 1;
        while (digits < maxDigits && !isAtEnd() && peek() >= '0' && peek() <= '7') {
            value = (value << 3) + (advance() - '0');
            digits++;
        }
        return (char) value;
    }

    private int parseUnicodeEscapeSequence() {
        if (isAtEnd() || peek() != 'u') {
            return -1;
        }
        advance(); // consume 'u'
        return parseUnicodeEscapeSequenceAfterU();
    }

    private int parseUnicodeEscapeSequenceAfterU() {
        var escape = StringEscapes.unicode(source, position);
        if (escape == null) {
            return -1;
        }
        column += escape.end() - position;
        position = escape.end();
        return escape.value();
    }

    char peek() {
        if (isAtEnd()) {
            return '\0';
        }
        return source.charAt(position);
    }

    /**
     * Peek at the next token without consuming it.
     */
    public Token peekToken() {
        if (lookahead == null) {
            lookahead = scanTokenWithLocation();
        }
        return lookahead;
    }

    /**
     * Reject an escape that strict mode code cannot have.
     *
     * @return the message, for a directive after the string can make the code strict
     */
    private String rejectInStrictMode(String message) {
        if (strictMode) {
            throw new JSSyntaxErrorException(message);
        }
        return message;
    }

    /**
     * Read a DIV or DIV_ASSIGN token as a regex literal. The lexer returns every slash as division, and the parser asks
     * for the literal where an operand belongs: only the parser knows that, as {@code x.return / 2} and
     * {@code if (x) /2/} show.
     */
    public Token rescanAsRegex(Token divToken) {
        int startPosition = divToken.offset();
        int startLine = divToken.line();
        int startColumn = divToken.column();
        // Back up to the '/' character — for DIV_ASSIGN the token is '/=' (2 chars)
        position = startPosition;
        line = startLine;
        column = startColumn;
        lookahead = null;
        try {
            return scanRegex(startPosition, startLine, startColumn);
        } catch (JSSyntaxErrorException e) {
            throw atCurrentPosition(e);
        }
    }

    /**
     * Reset the lexer to the beginning of the source.
     */
    public void reset() {
        position = 0;
        line = 1;
        column = 1;
        lookahead = null;
    }

    private void scanDigitsWithNumericSeparators(int radix, boolean firstDigitAlreadyConsumed,
            boolean firstDigitIsZero) {
        if (!firstDigitAlreadyConsumed) {
            if (isAtEnd() || Ascii.digit(peek(), radix) < 0) {
                throw new JSSyntaxErrorException("Invalid or unexpected token");
            }
            advance();
        }

        int digitCount = 1;
        boolean lastWasSeparator = false;

        while (!isAtEnd()) {
            char character = peek();
            if (Ascii.digit(character, radix) >= 0) {
                advance();
                digitCount++;
                lastWasSeparator = false;
            } else if (character == '_') {
                if (lastWasSeparator || (radix == 10 && firstDigitIsZero && digitCount == 1)
                        || position + 1 >= source.length() || Ascii.digit(source.charAt(position + 1), radix) < 0) {
                    throw new JSSyntaxErrorException("Invalid or unexpected token");
                }
                advance();
                lastWasSeparator = true;
            } else {
                break;
            }
        }

        if (lastWasSeparator) {
            throw new JSSyntaxErrorException("Invalid or unexpected token");
        }
    }

    private boolean scanExponent() {
        if (!isAtEnd() && (peek() == 'e' || peek() == 'E')) {
            advance(); // consume e/E
            if (!isAtEnd() && (peek() == '+' || peek() == '-')) {
                advance();
            }
            if (isAtEnd() || !Ascii.isDigit(peek())) {
                throw new JSSyntaxErrorException("Invalid or unexpected token");
            }
            scanDigitsWithNumericSeparators(10, false, false);
            return true;
        }
        return false;
    }

    private Token scanIdentifier(int startPosition, int startLine, int startColumn, boolean privateName) {
        StringBuilder decoded = null;
        boolean hasEscape = false;
        int segmentStart = startPosition;
        int first = privateName ? startPosition + 1 : startPosition;
        while (!isAtEnd()) {
            char character = peek();
            if (character == '\\') {
                hasEscape = true;
                int escapeStart = position;
                int escapeColumn = column;
                advance();
                int codePoint = parseUnicodeEscapeSequence();
                if (codePoint < 0 && escapeStart != first) {
                    position = escapeStart;
                    column = escapeColumn;
                    break;
                }
                if (codePoint < 0 && position > escapeStart + 1) {
                    throw new JSSyntaxErrorException(StringEscapes.describeInvalidUnicode(source, position));
                }
                if (codePoint < 0 || !(escapeStart == first
                        ? UnicodeData.isIdentifierStart(codePoint)
                        : UnicodeData.isIdentifierPart(codePoint))) {
                    throw new JSSyntaxErrorException("Invalid or unexpected token");
                }
                if (decoded == null) {
                    decoded = new StringBuilder();
                }
                decoded.append(source, segmentStart, escapeStart).appendCodePoint(codePoint);
                segmentStart = position;
            } else if (isIdentifierPart(character)) {
                advance();
            } else {
                int codePoint = source.codePointAt(position);
                if (codePoint == character || !UnicodeData.isIdentifierPart(codePoint)) {
                    break;
                }
                position += 2;
                column += 2;
            }
        }
        String value = decoded == null
                ? source.substring(startPosition, position)
                : decoded.append(source, segmentStart, position).toString();
        if (privateName) {
            return new Token(TokenType.PRIVATE_NAME, value, startLine, startColumn, startPosition, position);
        }
        // Escaped reserved words stay identifiers until the parser checks their context.
        TokenType type = hasEscape ? TokenType.IDENTIFIER : TokenType.keywordOrIdentifier(value);
        return new Token(type, value, startLine, startColumn, startPosition, position, startLine, hasEscape, null);
    }

    private Token scanNumber(int startPosition, int startLine, int startColumn) {
        boolean leadingZero = source.charAt(startPosition) == '0';
        int radix = !leadingZero ? 10 : switch (peek()) {
            case 'x', 'X' -> 16;
            case 'o', 'O' -> 8;
            case 'b', 'B' -> 2;
            default -> 10;
        };
        if (radix != 10) {
            advance();
            scanDigitsWithNumericSeparators(radix, false, false);
            return finishNumber(startPosition, startLine, startColumn, true);
        }

        scanDigitsWithNumericSeparators(10, true, leadingZero);
        boolean integer = true;
        boolean octal = false;
        if (leadingZero && position > startPosition + 1) {
            // 010 is octal and 08 is decimal. Neither can have separators or be a BigInt.
            String digits = source.substring(startPosition, position);
            if (digits.indexOf('_') >= 0) {
                throw new JSSyntaxErrorException("Invalid or unexpected token");
            }
            integer = false;
            octal = digits.chars().allMatch(digit -> digit < '8');
        }
        // An octal number has neither a fraction nor an exponent: the dot in 010.x belongs to the property.
        if (!octal) {
            if (match('.')) {
                integer = false;
                if (Ascii.isDigit(peek())) {
                    scanDigitsWithNumericSeparators(10, false, false);
                }
            }
            if (scanExponent()) {
                integer = false;
            }
        }
        return finishNumber(startPosition, startLine, startColumn, integer);
    }

    private Token scanNumberStartingWithDot(int startPosition, int startLine, int startColumn) {
        // At least one decimal digit is required after '.'
        scanDigitsWithNumericSeparators(10, false, false);
        scanExponent();
        return finishNumber(startPosition, startLine, startColumn, false);
    }

    private Token scanOperatorOrPunctuation(char character, int startPosition, int startLine, int startColumn) {
        if (character == '.' && !isAtEnd() && Ascii.isDigit(peek())) {
            return scanNumberStartingWithDot(startPosition, startLine, startColumn);
        }

        // Only three dots form one token; ".." is two DOT tokens, so a..b is a syntax error, not a.b.
        if (character == '.' && position + 1 < source.length() && source.charAt(position) == '.'
                && source.charAt(position + 1) == '.') {
            advance();
            advance();
            return new Token(TokenType.ELLIPSIS, TokenType.ELLIPSIS.fixedText(), startLine, startColumn, startPosition);
        }
        TokenType type = TokenType.punctuator(source, startPosition);
        if (type == null) {
            throw new JSSyntaxErrorException("Invalid or unexpected token");
        }
        int width = type.fixedText().length();
        position = startPosition + width;
        column = startColumn + width;
        return new Token(type, type.fixedText(), startLine, startColumn, startPosition);
    }

    private Token scanRegex(int startPosition, int startLine, int startColumn) {
        advance(); // consume opening /

        StringBuilder pattern = new StringBuilder();
        boolean inCharClass = false;
        boolean terminated = false;

        while (!isAtEnd()) {
            char character = peek();

            // End of regex
            if (character == '/' && !inCharClass) {
                advance(); // consume closing /
                terminated = true;
                break;
            }

            // Track character classes [...]
            if (character == '[' && !inCharClass) {
                inCharClass = true;
            } else if (character == ']' && inCharClass) {
                inCharClass = false;
            }

            // Handle escape sequences
            if (character == '\\') {
                pattern.append(advance()); // append backslash
                if (isAtEnd()) {
                    throw new JSSyntaxErrorException("Invalid or unexpected token");
                }
                // RegularExpressionBackslashSequence requires a RegularExpressionNonTerminator
                // after the backslash — line terminators are not allowed.
                if (isLineTerminator(peek())) {
                    break;
                }
                pattern.append(advance()); // append escaped character
                continue;
            }

            // Newlines and Unicode line terminators (LS \u2028, PS \u2029) terminate regex
            if (isLineTerminator(character)) {
                break;
            }

            pattern.append(advance());
        }

        if (!terminated) {
            throw new JSSyntaxErrorException("Invalid regular expression: missing /");
        }

        // Scan flags (g, i, m, s, u, y)
        StringBuilder flags = new StringBuilder();
        while (!isAtEnd() && isIdentifierPart(peek())) {
            flags.append(advance());
        }

        // Combine pattern and flags in the value
        String value = "/" + pattern + "/" + flags;
        return new Token(TokenType.REGEX, value, startLine, startColumn, startPosition, position);
    }

    private Token scanString(char quote, int startPosition, int startLine, int startColumn) {
        StringBuilder value = new StringBuilder();
        String strictModeError = null;

        while (!isAtEnd() && peek() != quote) {
            if (peek() == '\n' || peek() == '\r') {
                throw new JSSyntaxErrorException("Invalid or unexpected token");
            }

            if (peek() == '\\') {
                advance(); // consume backslash
                if (isAtEnd()) {
                    throw new JSSyntaxErrorException("Invalid or unexpected token");
                }
                char escaped = advance();
                switch (escaped) {
                    case '0' -> {
                        if (!isAtEnd() && peek() >= '0' && peek() <= '9') {
                            strictModeError = rejectInStrictMode(OCTAL_ESCAPE_ERROR);
                            if (peek() <= '7') {
                                value.append(parseLegacyOctalEscape(escaped));
                            } else {
                                // \08, \09 in non-strict: \0 = null char, 8/9 is next literal
                                value.append('\0');
                            }
                        } else {
                            value.append('\0');
                        }
                    }
                    case 'x' -> {
                        int digitPair = AsciiHex.read(source, position, 2);
                        if (digitPair < 0) {
                            throw new JSSyntaxErrorException(StringEscapes.INVALID_HEXADECIMAL_ESCAPE);
                        }
                        value.append((char) digitPair);
                        position += 2;
                        column += 2;
                    }
                    case 'u' -> {
                        int codePoint = parseUnicodeEscapeSequenceAfterU();
                        if (codePoint < 0) {
                            throw new JSSyntaxErrorException(StringEscapes.describeInvalidUnicode(source, position));
                        }
                        value.appendCodePoint(codePoint);
                    }
                    case '\n', '\r', '\u2028', '\u2029' -> startNewLine(escaped);
                    default -> {
                        if (escaped >= '1' && escaped <= '7') {
                            strictModeError = rejectInStrictMode(OCTAL_ESCAPE_ERROR);
                            value.append(parseLegacyOctalEscape(escaped));
                        } else if (escaped == '8' || escaped == '9') {
                            strictModeError = rejectInStrictMode(EIGHT_OR_NINE_ESCAPE_ERROR);
                            value.append(escaped);
                        } else {
                            value.append(StringEscapes.character(escaped));
                        }
                    }
                }
            } else {
                char character = advance();
                value.append(character);
                if (isLineTerminator(character)) {
                    // Only U+2028 and U+2029, which a string can contain as they are.
                    startNewLine(character);
                }
            }
        }

        if (isAtEnd()) {
            throw new JSSyntaxErrorException("Invalid or unexpected token");
        }
        advance(); // consume closing quote

        return new Token(TokenType.STRING, value.toString(), startLine, startColumn, startPosition, position, line,
                false, strictModeError);
    }

    /**
     * Read a template's text after the substitution that {@code brace} ends. The parser asks for it, as only the parser
     * knows that the expression in the substitution is complete.
     */
    public Token scanTemplateContinuation(Token brace) {
        position = brace.offset() + 1;
        line = brace.line();
        column = brace.column() + 1;
        lookahead = null;
        try {
            return scanTemplateText(brace.offset(), brace.line(), brace.column());
        } catch (JSSyntaxErrorException e) {
            throw atCurrentPosition(e);
        }
    }

    /** Read a template's text up to its end or its next substitution, whose tokens are ordinary ones. */
    private Token scanTemplateText(int startPosition, int startLine, int startColumn) {
        int textStart = position;
        while (!isAtEnd()) {
            char character = advance();
            boolean tail = character == '`';
            if (tail || character == '$' && match('{')) {
                String text = source.substring(textStart, position - (tail ? 1 : 2));
                return new Token(tail ? TokenType.TEMPLATE_TAIL : TokenType.TEMPLATE_SPAN, text, startLine, startColumn,
                        startPosition, position, line, false, null);
            }
            if (character == '\\' && !isAtEnd()) {
                character = advance();
            }
            if (isLineTerminator(character)) {
                startNewLine(character);
            }
        }
        throw new JSSyntaxErrorException("Unexpected end of input");
    }

    private Token scanToken() {
        skipWhitespaceAndComments();
        if (isAtEnd()) {
            return makeToken(TokenType.EOF, "");
        }
        int startPosition = position;
        int startLine = line;
        int startColumn = column;
        char character = peek();
        if (atIdentifierStart() || character == '\\') {
            return scanIdentifier(startPosition, startLine, startColumn, false);
        }
        advance();
        if (Ascii.isDigit(character)) {
            return scanNumber(startPosition, startLine, startColumn);
        }
        return switch (character) {
            case '"', '\'' -> scanString(character, startPosition, startLine, startColumn);
            case '`' -> scanTemplateText(startPosition, startLine, startColumn);
            case '@' -> new Token(TokenType.AT, "@", startLine, startColumn, startPosition);
            case '#' -> atIdentifierStart() || peek() == '\\'
                    ? scanIdentifier(startPosition, startLine, startColumn, true)
                    : makeToken(TokenType.HASH, "#");
            default -> scanOperatorOrPunctuation(character, startPosition, startLine, startColumn);
        };
    }

    private Token scanTokenWithLocation() {
        try {
            return scanToken();
        } catch (JSSyntaxErrorException e) {
            throw atCurrentPosition(e);
        }
    }

    public void setModuleMode(boolean moduleMode) {
        this.moduleMode = moduleMode;
    }

    public void setStrictMode(boolean strictMode) {
        this.strictMode = strictMode;
    }

    private void skipLineComment() {
        while (!isAtEnd() && !isLineTerminator(peek())) {
            advance();
        }
    }

    private void skipWhitespaceAndComments() {
        // The start of the source counts as the start of a line for an HTML-like close comment.
        boolean seenLineTerminator = position == 0;
        while (!isAtEnd()) {
            char character = peek();

            // Hashbang comment (#!...) is only valid at the very start of source text.
            if (position == 0 && character == '#' && position + 1 < source.length()
                    && source.charAt(position + 1) == '!') {
                skipLineComment();
                continue;
            }

            // Line terminators (must be checked BEFORE isWhiteSpace)
            if (isLineTerminator(character)) {
                startNewLine(advance());
                seenLineTerminator = true;
                continue;
            }

            // Whitespace
            if (UnicodeData.isWhiteSpace(character)) {
                advance();
                continue;
            }

            // Comments
            if (character == '/' && position + 1 < source.length()) {
                char next = source.charAt(position + 1);

                // Single-line comment
                if (next == '/') {
                    skipLineComment();
                    continue;
                }

                // Multi-line comment
                if (next == '*') {
                    advance(); // consume /
                    advance(); // consume *
                    boolean closed = false;
                    while (!isAtEnd()) {
                        if (peek() == '*' && position + 1 < source.length() && source.charAt(position + 1) == '/') {
                            advance(); // consume *
                            advance(); // consume /
                            closed = true;
                            break;
                        }
                        char inComment = advance();
                        if (isLineTerminator(inComment)) {
                            startNewLine(inComment);
                            seenLineTerminator = true;
                        }
                    }
                    if (!closed) {
                        throw new JSSyntaxErrorException("Invalid or unexpected token");
                    }
                    continue;
                }
            }

            // Annex B: HTML-like comment <!-- (treated as single-line comment)
            // Not allowed in module code per ES spec B.1.1
            if (character == '<' && position + 3 < source.length() && source.charAt(position + 1) == '!'
                    && source.charAt(position + 2) == '-' && source.charAt(position + 3) == '-') {
                if (moduleMode) {
                    throw new JSSyntaxErrorException("HTML comments are not allowed in modules");
                }
                skipLineComment();
                continue;
            }

            // Annex B: HTML-like close comment --> (treated as single-line comment
            // only at the start of a line per ES spec)
            // Not allowed in module code per ES spec B.1.1
            if (seenLineTerminator && character == '-' && position + 2 < source.length()
                    && source.charAt(position + 1) == '-' && source.charAt(position + 2) == '>') {
                if (moduleMode) {
                    throw new JSSyntaxErrorException("HTML comments are not allowed in modules");
                }
                skipLineComment();
                continue;
            }

            break;
        }
    }

    /** Start a new line after {@code terminator}, which has just been read. A CR LF pair is one line break. */
    private void startNewLine(char terminator) {
        if (terminator == '\r' && !isAtEnd() && peek() == '\n') {
            position++;
        }
        line++;
        column = 1;
    }

    static boolean isIdentifierPart(char character) {
        if (character < 128) {
            return (character >= 'a' && character <= 'z') || (character >= 'A' && character <= 'Z')
                    || (character >= '0' && character <= '9') || character == '_' || character == '$';
        }
        return UnicodeData.isIdentifierPart(character);
    }

    static boolean isIdentifierStart(char character) {
        if (character < 128) {
            return (character >= 'a' && character <= 'z') || (character >= 'A' && character <= 'Z') || character == '_'
                    || character == '$';
        }
        return UnicodeData.isIdentifierStart(character);
    }

    private static boolean isLineTerminator(char character) {
        return character == '\n' || character == '\r' || character == '\u2028' || character == '\u2029';
    }
}
