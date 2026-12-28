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

package com.caoccao.qjs4j.utils;

/** Escape grammar shared by JavaScript string literals and template segments. */
public final class StringEscapes {
    /** V8's message for {@code \\x} without two hexadecimal digits. */
    public static final String INVALID_HEXADECIMAL_ESCAPE = "Invalid hexadecimal escape sequence";

    private StringEscapes() {
    }

    /** Single-character escapes and identity escapes. */
    public static char character(char character) {
        return switch (character) {
            case 'b' -> '\b';
            case 'f' -> '\f';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case 'v' -> '\u000b';
            default -> character;
        };
    }

    /**
     * The syntax error of an escape that {@link #template(String)} cannot cook.
     *
     * @param text
     *            a template segment with an invalid escape
     * @return V8's message about the first one
     */
    public static String describeInvalidEscape(String text) {
        int next = 0;
        while (true) {
            next = text.indexOf('\\', next) + 1;
            char character = next < text.length() ? text.charAt(next) : '0';
            next++;
            if (character == 'x' && AsciiHex.read(text, next, 2) < 0) {
                return INVALID_HEXADECIMAL_ESCAPE;
            } else if (character == 'u' && unicode(text, next) == null) {
                return describeInvalidUnicode(text, next);
            } else if (character == '8' || character == '9') {
                return "\\8 and \\9 are not allowed in template strings.";
            } else if (character >= '1' && character <= '7'
                    || character == '0' && (next >= text.length() || Ascii.isDigit(text.charAt(next)))) {
                return "Octal escape sequences are not allowed in template strings.";
            }
        }
    }

    /**
     * The syntax error of an escape that {@link #unicode(String, int)} cannot read.
     *
     * @param text
     *            the text
     * @param start
     *            the position after the letter u
     * @return V8's message
     */
    public static String describeInvalidUnicode(String text, int start) {
        if (start < text.length() && text.charAt(start) == '{') {
            int value = 0;
            for (int i = start + 1; i < text.length() && AsciiHex.value(text.charAt(i)) >= 0; i++) {
                value = value << 4 | AsciiHex.value(text.charAt(i));
                if (value > Character.MAX_CODE_POINT) {
                    return "Undefined Unicode code-point";
                }
            }
        }
        return "Invalid Unicode escape sequence";
    }

    /** Cook a template segment. An invalid escape gives a tagged template an undefined cooked value. */
    public static String template(String text) {
        int slash = text == null ? -1 : text.indexOf('\\');
        if (slash < 0) {
            return text;
        }
        StringBuilder result = new StringBuilder(text.length());
        int start = 0;
        while (slash >= 0) {
            result.append(text, start, slash);
            int next = slash + 1;
            if (next == text.length()) {
                return null;
            }
            char character = text.charAt(next++);
            switch (character) {
                case 'x' -> {
                    int value = AsciiHex.read(text, next, 2);
                    if (value < 0) {
                        return null;
                    }
                    result.append((char) value);
                    next += 2;
                }
                case 'u' -> {
                    UnicodeEscape escape = unicode(text, next);
                    if (escape == null) {
                        return null;
                    }
                    result.appendCodePoint(escape.value());
                    next = escape.end();
                }
                case '0' -> {
                    if (next < text.length() && text.charAt(next) >= '0' && text.charAt(next) <= '9') {
                        return null;
                    }
                    result.append('\0');
                }
                case '\r' -> {
                    if (next < text.length() && text.charAt(next) == '\n') {
                        next++;
                    }
                }
                case '\n', '\u2028', '\u2029' -> {
                    // Line continuations contribute no character.
                }
                default -> {
                    if (character >= '1' && character <= '9') {
                        return null;
                    }
                    result.append(character(character));
                }
            }
            start = next;
            slash = text.indexOf('\\', start);
        }
        return result.append(text, start, text.length()).toString();
    }

    /** Read the four-digit or braced form starting immediately after the letter u. */
    public static UnicodeEscape unicode(String text, int start) {
        if (start >= text.length() || text.charAt(start) != '{') {
            int value = AsciiHex.read(text, start, 4);
            return value < 0 ? null : new UnicodeEscape(value, start + 4);
        }
        int value = 0;
        for (int i = start + 1; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character == '}') {
                return i == start + 1 ? null : new UnicodeEscape(value, i + 1);
            }
            int digit = AsciiHex.value(character);
            if (digit < 0) {
                return null;
            }
            value = (value << 4) | digit;
            if (value > Character.MAX_CODE_POINT) {
                return null;
            }
        }
        return null;
    }

    public record UnicodeEscape(int value, int end) {
    }
}
