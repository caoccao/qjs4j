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

package com.caoccao.qjs4j.core.intl;

import java.util.ArrayList;
import java.util.List;

/**
 * What a number format puts around a number for one purpose, such as the sign with the currency, or the name of a unit.
 * A number has several layers, one around the other. Two numbers of a range share a layer that is the same for both.
 *
 * @param prefix
 *            the pieces before the number
 * @param suffix
 *            the pieces after the number
 * @param replacesNumber
 *            whether the layer stands for the number, as the French "mille" for 1000 does
 */
record NumberLayer(List<NumberPart> prefix, List<NumberPart> suffix, boolean replacesNumber) {
    static final NumberLayer EMPTY = new NumberLayer(List.of(), List.of());
    private static final String NO_BREAK_SPACE = "\u00A0";

    NumberLayer(List<NumberPart> prefix, List<NumberPart> suffix) {
        this(prefix, suffix, false);
    }

    /**
     * Put the layer around a number.
     *
     * @param number
     *            the pieces of the number or range, including its inner layers
     * @param source
     *            the source of the pieces of this layer, or null
     * @param spaced
     *            whether to keep a currency and digits apart
     * @return the pieces of both
     */
    List<NumberPart> around(List<NumberPart> number, String source, boolean spaced) {
        if (isEmpty() && !replacesNumber) {
            return number;
        }
        List<NumberPart> result = new ArrayList<>(NumberPart.withSource(prefix, source));
        if (!replacesNumber) {
            if (spaced && isSeparated(prefix, number)) {
                result.add(new NumberPart(NumberPart.LITERAL, NO_BREAK_SPACE, source));
            }
            result.addAll(number);
            if (spaced && isSeparated(number, suffix)) {
                result.add(new NumberPart(NumberPart.LITERAL, NO_BREAK_SPACE, source));
            }
        }
        result.addAll(NumberPart.withSource(suffix, source));
        return result;
    }

    boolean isEmpty() {
        return prefix.isEmpty() && suffix.isEmpty();
    }

    /** The length of the layer in code points. */
    int length() {
        int length = 0;
        for (List<NumberPart> parts : List.of(prefix, suffix)) {
            for (NumberPart part : parts) {
                length += part.text().codePointCount(0, part.text().length());
            }
        }
        return length;
    }

    /** Whether the last or the first character of a currency has to be kept apart from a digit next to it. */
    private static boolean isLetterLike(int character) {
        return switch (Character.getType(character)) {
            case Character.CURRENCY_SYMBOL, Character.MATH_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL,
                    Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR ->
                false;
            default -> true;
        };
    }

    /**
     * Whether a space belongs between two pieces that follow each other: between a currency and a digit, unless the
     * currency has a symbol there, as in {@code SEK 1.00} and {@code CA$1.00}. This is the currency spacing of CLDR. A
     * minus sign, an infinity and a Chinese numeral are no digits.
     */
    private static boolean isSeparated(List<NumberPart> before, List<NumberPart> after) {
        if (before.isEmpty() || after.isEmpty()) {
            return false;
        }
        NumberPart left = before.get(before.size() - 1);
        NumberPart right = after.get(0);
        if (left.text().isEmpty() || right.text().isEmpty()) {
            return false;
        }
        int last = left.text().codePointBefore(left.text().length());
        int first = right.text().codePointAt(0);
        return left.type().equals(NumberPart.CURRENCY) && isLetterLike(last) && IntlNumberingSystem.isDigit(first)
                || right.type().equals(NumberPart.CURRENCY) && isLetterLike(first) && IntlNumberingSystem.isDigit(last);
    }
}
