/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.intl.date;

import java.util.ArrayList;
import java.util.List;

/** A pattern of a date: fields, whose letters have the meanings of UTS #35, and texts. */
public final class DatePattern {
    /** Between a pattern and the kind of its numbers. */
    private static final char OVERRIDE = '\u0001';
    final boolean hasMinute;
    final boolean hasSecond;
    final List<Item> items = new ArrayList<>();
    private final String text;

    /**
     * Read a pattern.
     *
     * @param text
     *            the pattern
     */
    DatePattern(String text) {
        this.text = text;
        boolean minute = false;
        boolean second = false;
        for (String token : DateSkeleton.tokens(text)) {
            char character = token.charAt(0);
            if (isLetter(character)) {
                items.add(new Item(character, token));
                minute |= character == 'm';
                second |= character == 's';
            } else {
                String literal = DateFormatter.withoutNarrowSpaces(character == '\'' ? unquote(token) : token);
                int last = items.size() - 1;
                if (last >= 0 && items.get(last).field == '\0') {
                    literal = items.remove(last).text + literal;
                }
                items.add(new Item('\0', literal));
            }
        }
        hasMinute = minute;
        hasSecond = second;
    }

    /** The pattern. */
    @Override
    public String toString() {
        return text;
    }

    static boolean isLetter(char character) {
        return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z';
    }

    /**
     * Put texts into a pattern.
     *
     * @param pattern
     *            the pattern, with {0} for the first text; it may have quotes
     * @param values
     *            the texts
     * @return the pattern with the texts
     */
    static String join(String pattern, String... values) {
        StringBuilder result = new StringBuilder();
        for (int index = 0; index < pattern.length(); index++) {
            char character = pattern.charAt(index);
            if (character == '{' && index + 2 < pattern.length() && pattern.charAt(index + 2) == '}') {
                result.append(values[pattern.charAt(index + 1) - '0']);
                index += 2;
            } else {
                result.append(character);
                if (pattern.startsWith("''", index)) {
                    index++;
                }
            }
        }
        return result.toString();
    }

    /** The kind of the numbers of a pattern in the data, or null if they are the usual ones. */
    static String override(String pattern) {
        int separator = pattern.indexOf(OVERRIDE);
        return separator < 0 ? null : pattern.substring(separator + 1);
    }

    private static String unquote(String token) {
        if (token.equals("''")) {
            return "'";
        }
        int end = token.length() > 1 && token.endsWith("'") ? token.length() - 1 : token.length();
        return token.substring(1, end).replace("''", "'");
    }

    /** The text of a pattern in the data. */
    static String withoutOverride(String pattern) {
        int separator = pattern.indexOf(OVERRIDE);
        return separator < 0 ? pattern : pattern.substring(0, separator);
    }

    /**
     * A part of a pattern.
     *
     * @param field
     *            the letter of a field, or 0 for a text
     * @param text
     *            the letters of the field, or the text
     */
    record Item(char field, String text) {
    }
}
