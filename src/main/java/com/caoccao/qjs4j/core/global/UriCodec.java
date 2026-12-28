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

package com.caoccao.qjs4j.core.global;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.utils.AsciiHex;

/** Encoding and decoding algorithms used by the URI and legacy escape global functions. */
public final class UriCodec {
    private static final char[] HEX_CHARS = "0123456789ABCDEF".toCharArray();

    private static final boolean[] URI_RESERVED_TABLE = new boolean[128];
    private static final boolean[] URI_UNESCAPED_COMPONENT_TABLE = new boolean[128];
    private static final boolean[] URI_UNESCAPED_TABLE = new boolean[128];
    static {
        for (char character = 'a'; character <= 'z'; character++) {
            URI_UNESCAPED_COMPONENT_TABLE[character] = true;
        }
        for (char character = 'A'; character <= 'Z'; character++) {
            URI_UNESCAPED_COMPONENT_TABLE[character] = true;
        }
        for (char character = '0'; character <= '9'; character++) {
            URI_UNESCAPED_COMPONENT_TABLE[character] = true;
        }
        for (char character : "-_.!~*'()".toCharArray()) {
            URI_UNESCAPED_COMPONENT_TABLE[character] = true;
        }
        for (char character : ";/?:@&=+$,#".toCharArray()) {
            URI_RESERVED_TABLE[character] = true;
        }
        for (int i = 0; i < URI_UNESCAPED_TABLE.length; i++) {
            URI_UNESCAPED_TABLE[i] = URI_UNESCAPED_COMPONENT_TABLE[i] || URI_RESERVED_TABLE[i];
        }
    }

    private UriCodec() {
    }

    private static void appendPercentHex(StringBuilder result, int value) {
        result.append('%');
        result.append(HEX_CHARS[(value >> 4) & 0xF]);
        result.append(HEX_CHARS[value & 0xF]);
    }

    public static JSValue decode(JSContext context, String encodedString, boolean isComponent) {
        if (encodedString.indexOf('%') < 0) {
            return new JSString(encodedString);
        }

        int length = encodedString.length();
        StringBuilder result = new StringBuilder(length);
        int index = 0;
        while (index < length) {
            int character = encodedString.charAt(index);
            if (character != '%') {
                result.append((char) character);
                index++;
                continue;
            }

            if (index + 2 >= length) {
                return context.throwURIError("URI malformed");
            }
            int decodedByte = hexByte(encodedString, index);
            if (decodedByte < 0) {
                return context.throwURIError("URI malformed");
            }
            int percentIndex = index;
            index += 3;

            if (decodedByte < 0x80) {
                if (!isComponent && isURIReserved(decodedByte)) {
                    result.append('%').append(encodedString.charAt(percentIndex + 1))
                            .append(encodedString.charAt(percentIndex + 2));
                } else {
                    result.append((char) decodedByte);
                }
                continue;
            }

            int continuationCount;
            int minCodePoint;
            int codePoint;
            if (decodedByte >= 0xC0 && decodedByte <= 0xDF) {
                continuationCount = 1;
                minCodePoint = 0x80;
                codePoint = decodedByte & 0x1F;
            } else if (decodedByte >= 0xE0 && decodedByte <= 0xEF) {
                continuationCount = 2;
                minCodePoint = 0x800;
                codePoint = decodedByte & 0x0F;
            } else if (decodedByte >= 0xF0 && decodedByte <= 0xF7) {
                continuationCount = 3;
                minCodePoint = 0x10000;
                codePoint = decodedByte & 0x07;
            } else {
                return context.throwURIError("URI malformed");
            }

            for (int i = 0; i < continuationCount; i++) {
                if (index + 2 >= length || encodedString.charAt(index) != '%') {
                    return context.throwURIError("URI malformed");
                }
                int continuationByte = hexByte(encodedString, index);
                if (continuationByte < 0) {
                    return context.throwURIError("URI malformed");
                }
                index += 3;
                if ((continuationByte & 0xC0) != 0x80) {
                    return context.throwURIError("URI malformed");
                }
                codePoint = (codePoint << 6) | (continuationByte & 0x3F);
            }

            if (codePoint < minCodePoint || codePoint > Character.MAX_CODE_POINT
                    || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
                return context.throwURIError("URI malformed");
            }
            result.appendCodePoint(codePoint);
        }
        return new JSString(result.toString());
    }

    public static JSValue encode(JSContext context, String inputString, boolean isComponent) {
        int length = inputString.length();
        StringBuilder result = null;
        int index = 0;
        while (index < length) {
            char character = inputString.charAt(index);
            int codePoint = character;
            if (isURIUnescaped(codePoint, isComponent)) {
                if (result != null) {
                    result.append(character);
                }
                index++;
                continue;
            }
            if (result == null) {
                result = new StringBuilder(length + 16);
                result.append(inputString, 0, index);
            }
            if (character >= Character.MIN_LOW_SURROGATE && character <= Character.MAX_LOW_SURROGATE) {
                return context.throwURIError("URI malformed");
            }
            index++;
            if (character >= Character.MIN_HIGH_SURROGATE && character <= Character.MAX_HIGH_SURROGATE) {
                if (index >= length) {
                    return context.throwURIError("URI malformed");
                }
                char lowSurrogate = inputString.charAt(index++);
                if (lowSurrogate < Character.MIN_LOW_SURROGATE || lowSurrogate > Character.MAX_LOW_SURROGATE) {
                    return context.throwURIError("URI malformed");
                }
                codePoint = Character.toCodePoint(character, lowSurrogate);
            }

            if (codePoint < 0x80) {
                appendPercentHex(result, codePoint);
            } else if (codePoint < 0x800) {
                appendPercentHex(result, (codePoint >> 6) | 0xC0);
                appendPercentHex(result, (codePoint & 0x3F) | 0x80);
            } else if (codePoint < 0x10000) {
                appendPercentHex(result, (codePoint >> 12) | 0xE0);
                appendPercentHex(result, ((codePoint >> 6) & 0x3F) | 0x80);
                appendPercentHex(result, (codePoint & 0x3F) | 0x80);
            } else {
                appendPercentHex(result, (codePoint >> 18) | 0xF0);
                appendPercentHex(result, ((codePoint >> 12) & 0x3F) | 0x80);
                appendPercentHex(result, ((codePoint >> 6) & 0x3F) | 0x80);
                appendPercentHex(result, (codePoint & 0x3F) | 0x80);
            }
        }
        if (result == null) {
            return new JSString(inputString);
        }
        return new JSString(result.toString());
    }

    public static JSString escape(String string) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < string.length(); i++) {
            char character = string.charAt(i);

            // Check if character should not be escaped
            if (isUnescaped(character)) {
                result.append(character);
            } else {
                // Escape the character
                if (character < 256) {
                    // Use %XX format for characters < 256
                    appendPercentHex(result, character);
                } else {
                    // Use %uXXXX format for characters >= 256
                    result.append('%').append('u');
                    result.append(HEX_CHARS[(character >> 12) & 0xF]);
                    result.append(HEX_CHARS[(character >> 8) & 0xF]);
                    result.append(HEX_CHARS[(character >> 4) & 0xF]);
                    result.append(HEX_CHARS[character & 0xF]);
                }
            }
        }

        return new JSString(result.toString());
    }

    private static int hexByte(String input, int percent) {
        int high = AsciiHex.value(input.charAt(percent + 1));
        int low = AsciiHex.value(input.charAt(percent + 2));
        return low < 0 ? -1 : (high << 4) | low;
    }

    private static boolean isUnescaped(char character) {
        return (character >= 'A' && character <= 'Z') || (character >= 'a' && character <= 'z')
                || (character >= '0' && character <= '9') || character == '@' || character == '*' || character == '_'
                || character == '+' || character == '-' || character == '.' || character == '/';
    }

    private static boolean isURIReserved(int character) {
        return character < URI_RESERVED_TABLE.length && URI_RESERVED_TABLE[character];
    }

    private static boolean isURIUnescaped(int character, boolean isComponent) {
        if (character >= URI_UNESCAPED_TABLE.length) {
            return false;
        }
        return isComponent ? URI_UNESCAPED_COMPONENT_TABLE[character] : URI_UNESCAPED_TABLE[character];
    }

    public static JSString unescape(String string) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < string.length(); i++) {
            char character = string.charAt(i);

            if (character == '%') {
                // Try to parse %uXXXX format
                if (i + 6 <= string.length() && string.charAt(i + 1) == 'u') {
                    int codePoint = AsciiHex.read(string, i + 2, 4);
                    if (codePoint >= 0) {
                        result.append((char) codePoint);
                        i += 5; // Skip the next 5 characters (uXXXX)
                        continue;
                    }
                }

                // Try to parse %XX format
                if (i + 3 <= string.length()) {
                    int codePoint = AsciiHex.read(string, i + 1, 2);
                    if (codePoint >= 0) {
                        result.append((char) codePoint);
                        i += 2; // Skip the next 2 characters (XX)
                        continue;
                    }
                }
            }

            // Not an escape sequence, append as is
            result.append(character);
        }

        return new JSString(result.toString());
    }
}
