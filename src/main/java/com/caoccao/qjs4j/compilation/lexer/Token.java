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

/**
 * Represents a lexical token.
 *
 * @param offset
 *            the offset of the token's first character in the script
 * @param endOffset
 *            the offset just past its last character: its value omits a string's quotes, a template's backticks and a
 *            BigInt's suffix, and decodes escapes, so the value's length is not the source text's
 * @param endLine
 *            the line of its last character: a string with a line continuation or a template can span several lines
 * @param strictModeError
 *            the message of the SyntaxError that the token is in strict mode code because of its octal escapes, or null
 */
public record Token(TokenType type, String value, int line, int column, int offset, int endOffset, int endLine,
        boolean escaped, String strictModeError) {
    /** A token whose source text is its value, such as a punctuator. */
    public Token(TokenType type, String value, int line, int column, int offset) {
        this(type, value, line, column, offset, offset + value.length(), line, false, null);
    }

    /** A token whose source text is its value, with its escape flag. */
    public Token(TokenType type, String value, int line, int column, int offset, boolean escaped) {
        this(type, value, line, column, offset, offset + value.length(), line, escaped, null);
    }

    /** A token on one line whose value is not its source text, ending at {@code endOffset}. */
    public Token(TokenType type, String value, int line, int column, int offset, int endOffset) {
        this(type, value, line, column, offset, endOffset, line, false, null);
    }
}
