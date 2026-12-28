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

package com.caoccao.qjs4j.utils.regexp;

import com.caoccao.qjs4j.utils.AsciiHex;

import static com.caoccao.qjs4j.utils.regexp.RegExpCompiler.*;

/** Escape decoding shared by atoms, capture names and character classes. */
final class RegExpEscapes {

    private RegExpEscapes() {
    }

    private static int combineTrailingLowSurrogateEscapeIfPresent(RegExpCompilation context, int codePoint) {
        if (!context.isUnicodeMode()) {
            return codePoint;
        }
        if (!Character.isHighSurrogate((char) codePoint)) {
            return codePoint;
        }
        // Per QuickJS: only combine with 4-digit \\uHHHH trailing escapes,
        // NOT braced \\u{XXXX} escapes.
        EscapedCodePoint unicodeEscapeParseResult = tryParseUnicodeEscapeAt(context.codePoints, context.position,
                false);
        if (unicodeEscapeParseResult == null) {
            return codePoint;
        }
        int trailingCodePoint = unicodeEscapeParseResult.codePoint();
        if (!Character.isLowSurrogate((char) trailingCodePoint)) {
            return codePoint;
        }
        context.position = unicodeEscapeParseResult.nextPosition();
        return Character.toCodePoint((char) codePoint, (char) trailingCodePoint);
    }

    private static int fixedHexValue(int[] codePoints, int start, int digits) {
        if (start > codePoints.length - digits) {
            return -1;
        }
        int value = 0;
        for (int i = 0; i < digits; i++) {
            int digit = AsciiHex.value(codePoints[start + i]);
            if (digit < 0) {
                return -1;
            }
            value = (value << 4) | digit;
        }
        return value;
    }

    /**
     * Returns true if the character is a RegExp syntax character per ES2024 11.8.5. These are: ^ $ \ . * + ? ( ) [ ] {
     * } | /
     */
    static boolean isSyntaxCharacter(int character) {
        return character == '^' || character == '$' || character == '\\' || character == '.' || character == '*'
                || character == '+' || character == '?' || character == '(' || character == ')' || character == '['
                || character == ']' || character == '{' || character == '}' || character == '|' || character == '/';
    }

    private static int parseBracedUnicodeEscape(RegExpCompilation context) {
        int firstDigit = ++context.position;
        int value = 0;
        while (context.hasMore() && context.peek() != '}') {
            int digit = AsciiHex.value(context.peek());
            if (digit < 0) {
                throw new RegExpSyntaxException("Invalid Unicode escape");
            }
            context.position++;
            value = (value << 4) | digit;
            if (value > MAX_UNICODE_CODE_POINT) {
                throw new RegExpSyntaxException("Invalid Unicode escape");
            }
        }
        if (context.position == firstDigit) {
            throw new RegExpSyntaxException("Invalid Unicode escape");
        }
        if (context.position == context.codePoints.length) {
            throw new RegExpSyntaxException("Invalid Unicode escape");
        }
        context.position++;
        // Only four-digit escapes combine with a trailing escaped surrogate.
        return value;
    }

    static int parseLegacyOctalEscape(RegExpCompilation context, int firstDigit) {
        int value = firstDigit;
        if (context.hasMore()) {
            int next = context.peek();
            if (next >= '0' && next <= '7') {
                value = (value << 3) | (next - '0');
                context.position++;
                if (value < 32 && context.hasMore()) {
                    int third = context.peek();
                    if (third >= '0' && third <= '7') {
                        value = (value << 3) | (third - '0');
                        context.position++;
                    }
                }
            }
        }
        return value;
    }

    static int parseUnicodeEscape(RegExpCompilation context) {
        if (context.isUnicodeMode() && context.at('{')) {
            return parseBracedUnicodeEscape(context);
        }
        int value = readFixedHexEscape(context, 'u', 4);
        return combineTrailingLowSurrogateEscapeIfPresent(context, value);
    }

    static int readCharacterEscape(RegExpCompilation context, int escape) {
        return switch (escape) {
            case 'f' -> '\f';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case 'v' -> 0x0B;
            case 'x' -> readFixedHexEscape(context, 'x', 2);
            case 'u' -> parseUnicodeEscape(context);
            case '0' -> {
                if (!context.isUnicodeMode()) {
                    yield parseLegacyOctalEscape(context, 0);
                }
                if (context.hasMore() && context.peek() >= '0' && context.peek() <= '9') {
                    throw new RegExpSyntaxException("Invalid decimal escape");
                }
                yield 0;
            }
            default -> throw new AssertionError(escape);
        };
    }

    static int readControlLetter(RegExpCompilation context, boolean inClass) {
        if (context.hasMore()) {
            int next = context.peek();
            boolean annexB = inClass && !context.isUnicodeMode() && ((next >= '0' && next <= '9') || next == '_');
            if ((next >= 'a' && next <= 'z') || (next >= 'A' && next <= 'Z') || annexB) {
                context.position++;
                return next % 32;
            }
        }
        if (context.isUnicodeMode()) {
            throw new RegExpSyntaxException("Invalid Unicode escape");
        }
        return -1;
    }

    /** Leave the cursor on the first following character for an Annex B identity escape. */
    static int readFixedHexEscape(RegExpCompilation context, int escape, int digits) {
        int value = fixedHexValue(context.codePoints, context.position, digits);
        if (value >= 0) {
            context.position += digits;
            return value;
        }
        if (context.isUnicodeMode()) {
            throw new RegExpSyntaxException(escape == 'x' ? "Invalid escape" : "Invalid Unicode escape");
        }
        return escape;
    }

    static EscapedCodePoint tryParseUnicodeEscapeAt(int[] codePoints, int startPosition, boolean allowBraced) {
        if (startPosition + 1 >= codePoints.length || codePoints[startPosition] != '\\'
                || codePoints[startPosition + 1] != 'u') {
            return null;
        }
        int currentPosition = startPosition + 2;
        if (currentPosition < codePoints.length && codePoints[currentPosition] == '{') {
            if (!allowBraced) {
                return null;
            }
            currentPosition++;
            int value = 0;
            int digitCount = 0;
            while (currentPosition < codePoints.length && codePoints[currentPosition] != '}') {
                int hexValue = AsciiHex.value(codePoints[currentPosition]);
                if (hexValue < 0) {
                    return null;
                }
                value = (value << 4) | hexValue;
                digitCount++;
                if (digitCount > 6 || value > MAX_UNICODE_CODE_POINT) {
                    return null;
                }
                currentPosition++;
            }
            if (digitCount == 0 || currentPosition >= codePoints.length || codePoints[currentPosition] != '}') {
                return null;
            }
            return new EscapedCodePoint(value, currentPosition + 1);
        }
        int value = fixedHexValue(codePoints, currentPosition, 4);
        if (value < 0) {
            return null;
        }
        return new EscapedCodePoint(value, currentPosition + 4);
    }

    record EscapedCodePoint(int codePoint, int nextPosition) {
    }
}
