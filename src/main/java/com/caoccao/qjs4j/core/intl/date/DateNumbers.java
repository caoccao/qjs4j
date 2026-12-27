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

import java.util.Map;

/**
 * Numbers that are not written with digits. Some patterns ask for them, such as those for the Hebrew and the Chinese
 * calendar in the languages that these calendars are from.
 */
final class DateNumbers {
    /** The numbers whose letters have another order, because the usual one is a word with a bad meaning. */
    private static final Map<Integer, String> HEBREW_EXCEPTIONS = Map.of(298, "\u05E8\u05D7\u05F4\u05E6", 304,
            "\u05D3\u05F4\u05E9", 344, "\u05E9\u05D3\u05F4\u05DE", 698, "\u05EA\u05E8\u05D7\u05F4\u05E6", 744,
            "\u05EA\u05E9\u05D3\u05F4\u05DE");
    private static final String HEBREW_HUNDREDS = "\u05E7\u05E8\u05E9\u05EA";
    private static final String HEBREW_TENS = "\u05D9\u05DB\u05DC\u05DE\u05E0\u05E1\u05E2\u05E4\u05E6";
    private static final String HEBREW_THOUSAND = "\u05D0\u05DC\u05E3";
    private static final String HEBREW_THOUSANDS = "\u05D0\u05DC\u05E4\u05D9\u05DD";
    private static final String HEBREW_TWO_THOUSAND = "\u05D0\u05DC\u05E4\u05D9\u05D9\u05DD";
    private static final String HEBREW_UNITS = "\u05D0\u05D1\u05D2\u05D3\u05D4\u05D5\u05D6\u05D7\u05D8";
    private static final char MARK = '\u05F4';
    private static final String[] ROMAN = {"x", "ix", "v", "iv", "i"};
    private static final int[] ROMAN_VALUES = {10, 9, 5, 4, 1};
    private static final char SINGLE_MARK = '\u05F3';
    private static final String SPELLED_DIGITS = "\u3007\u4E00\u4E8C\u4E09\u56DB\u4E94\u516D\u4E03\u516B\u4E5D";

    private DateNumbers() {
    }

    /**
     * Write a number.
     *
     * @param value
     *            the number
     * @param kind
     *            the kind of the number as CLDR names it
     * @return the text, or null if the number has digits
     */
    static String format(int value, String kind) {
        return switch (kind) {
            case "hanidays" -> value >= 1 && value <= 31 ? hanDay(value) : null;
            case "hebr" -> value >= 0 && value < 10000 ? hebrew(value) : null;
            // The first year of a Japanese era has a name of its own.
            case "jpanyear" -> value == 1 ? "\u5143" : null;
            case "romanlow" -> value >= 1 && value < 40 ? roman(value) : null;
            default -> null;
        };
    }

    private static String hanDay(int value) {
        char unit = SPELLED_DIGITS.charAt(value % 10);
        char ten = '\u5341';
        if (value <= 10) {
            return "\u521D" + (value == 10 ? ten : unit);
        }
        if (value < 20) {
            return "" + ten + unit;
        }
        if (value % 10 == 0) {
            return "" + SPELLED_DIGITS.charAt(value / 10) + ten;
        }
        return "" + (value < 30 ? '\u5EFF' : '\u4E17') + unit;
    }

    private static String hebrew(int value) {
        if (value >= 1000) {
            int thousands = value / 1000;
            if (value % 1000 > 0) {
                return hebrew(thousands) + hebrew(value % 1000);
            }
            return thousands == 1
                    ? HEBREW_THOUSAND
                    : thousands == 2 ? HEBREW_TWO_THOUSAND : hebrew(thousands) + ' ' + HEBREW_THOUSANDS;
        }
        String exception = HEBREW_EXCEPTIONS.get(value);
        if (exception != null) {
            return exception;
        }
        StringBuilder letters = new StringBuilder();
        for (int rest = value / 100; rest > 0; rest -= 4) {
            letters.append(HEBREW_HUNDREDS.charAt(Math.min(rest, 4) - 1));
        }
        int rest = value % 100;
        if (rest == 15 || rest == 16) {
            // The usual letters would be a part of the name of God.
            letters.append('\u05D8').append(rest == 15 ? '\u05D5' : '\u05D6');
        } else {
            if (rest >= 10) {
                letters.append(HEBREW_TENS.charAt(rest / 10 - 1));
            }
            if (rest % 10 > 0) {
                letters.append(HEBREW_UNITS.charAt(rest % 10 - 1));
            }
        }
        if (letters.length() < 2) {
            return letters.append(SINGLE_MARK).toString();
        }
        if (value > 100 && rest == 80) {
            letters.setCharAt(letters.length() - 1, '\u05E3');
        }
        return letters.insert(letters.length() - 1, MARK).toString();
    }

    private static String roman(int value) {
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < ROMAN.length; index++) {
            for (; value >= ROMAN_VALUES[index]; value -= ROMAN_VALUES[index]) {
                text.append(ROMAN[index]);
            }
        }
        return text.toString();
    }
}
