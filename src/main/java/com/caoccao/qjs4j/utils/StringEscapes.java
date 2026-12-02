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

package com.caoccao.qjs4j.utils;

/** Escape grammar shared by JavaScript string literals, module names and template segments. */
public final class StringEscapes {
    private StringEscapes() {
    }

    /** Single-character escapes and identity escapes. */
    public static char character(char ch) {
        return switch (ch) {
            case 'b' -> '\b';
            case 'f' -> '\f';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case 'v' -> '\u000b';
            default -> ch;
        };
    }

    private static String decode(String text, boolean template) {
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
                return template ? null : result.append('\\').toString();
            }
            char ch = text.charAt(next++);
            switch (ch) {
                case 'x' -> {
                    int value = AsciiHex.read(text, next, 2);
                    if (value >= 0) {
                        result.append((char) value);
                        next += 2;
                    } else if (template) {
                        return null;
                    } else {
                        result.append(ch);
                    }
                }
                case 'u' -> {
                    UnicodeEscape escape = unicode(text, next);
                    if (escape != null) {
                        result.appendCodePoint(escape.value());
                        next = escape.end();
                    } else if (template) {
                        return null;
                    } else {
                        result.append(ch);
                    }
                }
                case '0' -> {
                    if (next < text.length() && text.charAt(next) >= '0' && text.charAt(next) <= '9') {
                        if (template) {
                            return null;
                        }
                        result.append('\\').append(ch);
                    } else {
                        result.append('\0');
                    }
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
                    if (template && ch >= '1' && ch <= '9') {
                        return null;
                    }
                    result.append(character(ch));
                }
            }
            start = next;
            slash = text.indexOf('\\', start);
        }
        return result.append(text, start, text.length()).toString();
    }

    /** Decode a module string that the parser already validated, preserving legacy octal spelling. */
    public static String moduleString(String text) {
        return decode(text, false);
    }

    /** Cook a template segment. An invalid escape gives a tagged template an undefined cooked value. */
    public static String template(String text) {
        return decode(text, true);
    }

    /** Read the four-digit or braced form starting immediately after the letter u. */
    public static UnicodeEscape unicode(String text, int start) {
        if (start >= text.length() || text.charAt(start) != '{') {
            int value = AsciiHex.read(text, start, 4);
            return value < 0 ? null : new UnicodeEscape(value, start + 4);
        }
        int value = 0;
        for (int i = start + 1; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '}') {
                return i == start + 1 ? null : new UnicodeEscape(value, i + 1);
            }
            int digit = AsciiHex.value(ch);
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
