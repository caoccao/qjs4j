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

package com.caoccao.qjs4j.compilation.lexer;

/**
 * Represents a lexical token.
 *
 * @param offset
 *            the offset of the token's first character in the script
 * @param endOffset
 *            the offset just past its last character: its value omits a string's quotes, a template's backticks and a
 *            BigInt's suffix, and decodes escapes, so the value's length is not the source text's
 */
public record Token(TokenType type, String value, int line, int column, int offset, int endOffset, boolean escaped,
        boolean hasOctalEscape) {
    /** A token whose source text is its value, such as a punctuator. */
    public Token(TokenType type, String value, int line, int column, int offset) {
        this(type, value, line, column, offset, offset + value.length(), false, false);
    }

    /** A token whose source text is its value, with its escape flags. */
    public Token(TokenType type, String value, int line, int column, int offset, boolean escaped,
            boolean hasOctalEscape) {
        this(type, value, line, column, offset, offset + value.length(), escaped, hasOctalEscape);
    }

    /** A token whose source text is its value, with its escape flag. */
    public Token(TokenType type, String value, int line, int column, int offset, boolean escaped) {
        this(type, value, line, column, offset, offset + value.length(), escaped, false);
    }

    /** A token whose value is not its source text, ending at {@code endOffset}. */
    public Token(TokenType type, String value, int line, int column, int offset, int endOffset) {
        this(type, value, line, column, offset, endOffset, false, false);
    }
}
