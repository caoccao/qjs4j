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
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * What a number pattern of CLDR, such as {@code ¤#,##,##0.00;(¤#,##,##0.00)}, says about a number: the text around the
 * digits, and how to group them.
 *
 * @param positive
 *            the first part of the pattern
 * @param negative
 *            the part for negative numbers, or null when these only have a minus sign before the first part
 * @param groupSize
 *            the number of digits after the last group separator, or 0 without groups
 * @param furtherGroupSize
 *            the number of digits before each further group separator
 */
record NumberPattern(NumberLayer positive, NumberLayer negative, int groupSize, int furtherGroupSize) {
    /** The type of the sign that says that a number is approximate. */
    static final String APPROXIMATELY_SIGN = "approximatelySign";
    private static final LocaleDataCache<String, NumberPattern> CACHE = new LocaleDataCache<>();

    /**
     * The layer around a number.
     *
     * @param sign
     *            the sign that the number has to show
     * @param approximately
     *            whether the number has to show that it is approximate
     * @param symbols
     *            the text for the type of a symbol
     * @param literalType
     *            the type of the remaining text
     * @return the layer
     */
    NumberLayer layer(Sign sign, boolean approximately, UnaryOperator<String> symbols, String literalType) {
        // Other signs take the place of the minus sign, if the part for negative numbers has one and no parentheses.
        boolean signed = sign != Sign.NONE || approximately;
        boolean useNegative = negative != null && signed && (sign == Sign.MINUS || hasMinusSign(negative));
        List<String> signs = new ArrayList<>();
        if (approximately) {
            signs.add(APPROXIMATELY_SIGN);
        }
        if (sign != Sign.NONE) {
            signs.add(sign == Sign.PLUS ? NumberPart.PLUS_SIGN : NumberPart.MINUS_SIGN);
        }
        NumberLayer source = useNegative ? negative : positive;
        List<NumberPart> prefix = new ArrayList<>();
        if (!useNegative) {
            for (String type : signs) {
                prefix.add(new NumberPart(type, symbols.apply(type)));
            }
        }
        for (NumberPart part : source.prefix()) {
            resolve(part, signs, symbols, literalType, prefix);
        }
        List<NumberPart> suffix = new ArrayList<>();
        for (NumberPart part : source.suffix()) {
            resolve(part, signs, symbols, literalType, suffix);
        }
        return new NumberLayer(prefix, suffix, source.replacesNumber());
    }

    /** The same pattern with a percent sign that is a unit, as in {@code formatToParts}. */
    NumberPattern withPercentUnit() {
        return new NumberPattern(withPercentUnit(positive), negative == null ? null : withPercentUnit(negative),
                groupSize, furtherGroupSize);
    }

    private static boolean hasMinusSign(NumberLayer layer) {
        return Stream.concat(layer.prefix().stream(), layer.suffix().stream())
                .anyMatch(part -> part.type().equals(NumberPart.MINUS_SIGN));
    }

    /**
     * Read a pattern.
     *
     * @param pattern
     *            the pattern as CLDR has it
     * @return the pattern
     */
    static NumberPattern of(String pattern) {
        return CACHE.get(pattern, NumberPattern::parse);
    }

    private static NumberPattern parse(String pattern) {
        // Only the first part says how to group digits. Texts in the pattern have no commas.
        int digitsEnd = pattern.indexOf('0');
        while (digitsEnd >= 0 && digitsEnd < pattern.length() && pattern.charAt(digitsEnd) == '0') {
            digitsEnd++;
        }
        int last = pattern.lastIndexOf(',', digitsEnd);
        int previous = last < 0 ? -1 : pattern.lastIndexOf(',', last - 1);
        int groupSize = last < 0 ? 0 : digitsEnd - last - 1;
        List<NumberLayer> layers = new ArrayList<>();
        List<NumberPart> prefix = new ArrayList<>();
        List<NumberPart> suffix = new ArrayList<>();
        StringBuilder literal = new StringBuilder();
        boolean digits = false;
        boolean quoted = false;
        for (int index = 0; index <= pattern.length(); index++) {
            char character = index < pattern.length() ? pattern.charAt(index) : ';';
            boolean end = index == pattern.length();
            List<NumberPart> affix = digits ? suffix : prefix;
            if (!end && character == '\'') {
                quoted = !quoted;
                continue;
            }
            String symbol = quoted && !end ? null : symbolType(character);
            boolean digit = !quoted && !end && "#0,.".indexOf(character) >= 0;
            if (symbol == null && !digit && !end && (quoted || character != ';')) {
                literal.append(character);
                continue;
            }
            if (literal.length() != 0) {
                affix.add(new NumberPart(NumberPart.LITERAL, literal.toString()));
                literal.setLength(0);
            }
            if (digit) {
                digits = true;
            } else if (symbol != null) {
                affix.add(new NumberPart(symbol, ""));
            } else {
                layers.add(new NumberLayer(List.copyOf(prefix), List.copyOf(suffix), !digits));
                prefix.clear();
                suffix.clear();
                digits = false;
            }
        }
        return new NumberPattern(layers.get(0), layers.size() > 1 ? layers.get(1) : null, groupSize,
                previous < 0 ? groupSize : last - previous - 1);
    }

    private static void resolve(NumberPart part, List<String> signs, UnaryOperator<String> symbols, String literalType,
            List<NumberPart> result) {
        if (part.type().equals(NumberPart.LITERAL)) {
            result.add(new NumberPart(literalType, part.text()));
        } else if (part.type().equals(NumberPart.MINUS_SIGN)) {
            // Without a sign to show, it is a hyphen in a word.
            for (String type : signs.isEmpty() ? List.of(NumberPart.MINUS_SIGN) : signs) {
                result.add(new NumberPart(type, symbols.apply(type)));
            }
        } else {
            result.add(new NumberPart(part.type(), symbols.apply(part.type())));
        }
    }

    private static String symbolType(char character) {
        return switch (character) {
            case '-' -> NumberPart.MINUS_SIGN;
            case '%' -> NumberPart.PERCENT_SIGN;
            case '\u00A4' -> NumberPart.CURRENCY;
            default -> null;
        };
    }

    private static NumberLayer withPercentUnit(NumberLayer layer) {
        UnaryOperator<NumberPart> rename = part -> part.type().equals(NumberPart.PERCENT_SIGN)
                ? new NumberPart(NumberPart.UNIT, part.text())
                : part;
        return new NumberLayer(layer.prefix().stream().map(rename).toList(),
                layer.suffix().stream().map(rename).toList(), layer.replacesNumber());
    }

    /** The sign that a number has to show, which depends on the number and {@code signDisplay}. */
    enum Sign {
        MINUS,
        NONE,
        PLUS
    }
}
