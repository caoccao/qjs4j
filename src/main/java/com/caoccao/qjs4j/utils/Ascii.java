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

/**
 * The digits and letters that ECMAScript, JSON, ISO 8601 and BCP 47 have in their grammars. {@link Character} also
 * accepts those of all other scripts, such as the full-width digit three, U+FF13.
 */
public final class Ascii {
    private Ascii() {
    }

    /** The value of a digit in a radix of up to 36, or -1 for anything else. */
    public static int digit(char character, int radix) {
        return character < 128 ? Character.digit(character, radix) : -1;
    }

    public static boolean isDigit(int character) {
        return character >= '0' && character <= '9';
    }

    public static boolean isLetter(int character) {
        return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z';
    }

    public static boolean isLetterOrDigit(int character) {
        return isLetter(character) || isDigit(character);
    }

    /**
     * Lower case for names that are compared without regard to the case of ASCII letters only. The lower case of the
     * Kelvin sign, U+212A, would otherwise be a k.
     */
    public static String toLowerCase(String text) {
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            if (chars[i] >= 'A' && chars[i] <= 'Z') {
                chars[i] += 'a' - 'A';
            }
        }
        return new String(chars);
    }
}
