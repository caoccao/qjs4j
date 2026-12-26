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

import com.caoccao.qjs4j.core.JSIntlNumberFormat;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.intl.NumberPattern.Sign;
import com.caoccao.qjs4j.core.intl.NumberRounding.Priority;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/**
 * Formats numbers and ranges for {@code Intl.NumberFormat}, as ICU does.
 * <p>
 * A number is written from the inside to the outside: its digits, the exponent of scientific notation, the pattern with
 * the sign, the symbol of a currency and what compact notation adds, and the name of a currency or unit. Each of these
 * is a {@link NumberLayer}. A range writes a layer only once when both of its numbers have the same.
 */
public final class NumberFormatter {
    private static final int GROUP_SIZE = 3;
    private static final Map<String, String> MINIMUM_GROUP_DIGITS = LocaleInheritance
            .table(NumberFormatData.MINIMUM_GROUP_DIGITS);
    /** The place of the number in the pattern of a name. */
    private static final String NUMBER = "{0}";
    private static final Map<String, String> PATTERNS = LocaleInheritance.table(NumberFormatData.NUMBER_PATTERNS);
    private static final String PERCENT = "percent";
    private static final String PLURAL_OTHER = "other";
    private static final Map<String, String> RANGE_PATTERNS = LocaleInheritance.table(NumberFormatData.RANGE_PATTERNS);
    private final CompactPatterns compactPatterns;
    /** The code of the currency in upper case, or null. */
    private final String currency;
    private final boolean currencyName;
    /** The symbol or the code of the currency. */
    private final String currencyText;
    private final String decimalSeparator;
    /** The number of digits before each further group separator. */
    private final int furtherGroupSize;
    private final String groupSeparator;
    /** The number of digits after the last group separator, or 0 without groups. */
    private final int groupSize;
    private final Locale locale;
    /** The least number of digits before the last group separator. */
    private final int minimumGroupDigits;
    /** The names of the currency or unit by plural category, for the categories that numbers had. */
    private final Map<String, NumberLayer> nameLayers = new HashMap<>();
    /** What a currency name, a unit or a compact percentage is in {@code formatToParts}, or null without any. */
    private final String nameType;
    private final String numberingSystem;
    private final JSIntlNumberFormat options;
    private final NumberPattern pattern;
    private final boolean percent;
    private final NumberRounding rounding;
    private final NumberSymbols symbols;
    /** The pattern without a sign, which most numbers have. */
    private final NumberLayer unsignedLayer;

    /**
     * Prepare to format numbers.
     *
     * @param options
     *            the options of the format
     */
    public NumberFormatter(JSIntlNumberFormat options) {
        this.options = options;
        locale = options.getLocale();
        numberingSystem = options.getNumberingSystem() == null
                ? IntlFormatOptions.NumberingLocale.resolve(locale, null).numberingSystem()
                : options.getNumberingSystem();
        symbols = NumberSymbols.of(locale, numberingSystem);
        boolean compact = "compact".equals(options.getNotation());
        percent = PERCENT.equals(options.getStyle());
        currency = "currency".equals(options.getStyle()) && options.getCurrency() != null
                ? options.getCurrency().toUpperCase(Locale.ROOT)
                : null;
        currencyName = currency != null && "name".equals(options.getCurrencyDisplay());
        currencyText = currency == null ? null : currencyText();
        String unit = "unit".equals(options.getStyle()) ? options.getUnit() : null;
        // As in ICU, a percentage has the pattern with the sign. Its unit is for long names and for compact notation,
        // which has its own text in the place of the pattern.
        boolean percentPattern = percent && !compact
                || PERCENT.equals(unit) && !compact && !"long".equals(options.getUnitDisplay());
        nameType = currencyName
                ? NumberPart.CURRENCY
                : percent && compact
                        ? NumberPart.PERCENT_SIGN
                        : unit != null && !percentPattern ? NumberPart.UNIT : null;
        rounding = rounding();
        compactPatterns = compact
                ? new CompactPatterns(locale, numberingSystem, "long".equals(options.getCompactDisplay()),
                        currency != null && !currencyName)
                : null;

        String[] patterns = LocaleInheritance.find(PATTERNS, locale, numberingSystem).split("\t");
        String[] currencyPattern = currency == null ? null : CurrencyData.pattern(locale, currency);
        if (currency == null) {
            NumberPattern numberPattern = NumberPattern.of(patterns[percentPattern ? 1 : 0]);
            pattern = percentPattern && !percent ? numberPattern.withPercentUnit() : numberPattern;
            decimalSeparator = symbols.decimalSeparator();
            groupSeparator = symbols.groupSeparator();
        } else if (currencyPattern == null) {
            // The accounting pattern is one for negative numbers, so V8 ignores it for numbers without a sign.
            boolean accounting = "accounting".equals(options.getCurrencySign())
                    && !"never".equals(options.getSignDisplay());
            pattern = NumberPattern.of(patterns[currencyName ? 0 : accounting ? 3 : 2]);
            decimalSeparator = symbols.currencyDecimalSeparator();
            groupSeparator = symbols.currencyGroupSeparator();
        } else {
            pattern = NumberPattern.of(currencyPattern[0]);
            decimalSeparator = currencyPattern[1];
            groupSeparator = currencyPattern[2];
        }
        unsignedLayer = pattern.layer(Sign.NONE, false, this::symbol, NumberPart.LITERAL);

        String grouping = options.getUseGroupingMode();
        boolean always = "always".equals(grouping);
        int size = pattern.groupSize();
        groupSize = "false".equals(grouping) ? 0 : size == 0 && always ? GROUP_SIZE : size;
        furtherGroupSize = size == 0 ? groupSize : pattern.furtherGroupSize();
        int minimum = always ? 1 : Integer.parseInt(LocaleInheritance.find(MINIMUM_GROUP_DIGITS, locale));
        minimumGroupDigits = "min2".equals(grouping) || compact && "auto".equals(grouping)
                ? Math.max(2, minimum)
                : minimum;
    }

    private String currencyText() {
        return switch (options.getCurrencyDisplay()) {
            case "code" -> currency;
            case "narrowSymbol" -> CurrencyData.narrowSymbol(locale, currency);
            default -> CurrencyData.symbol(locale, currency);
        };
    }

    /**
     * The digits of a number with their separators.
     *
     * @param number
     *            the number without its sign, whose scale is the number of decimals to show
     * @return the pieces
     */
    private List<NumberPart> digits(BigDecimal number) {
        int integerDigits = Math.max(options.getMinimumIntegerDigits(), NumberRounding.magnitude(number) + 1);
        if ((long) integerDigits + number.scale() > JSString.MAX_LENGTH) {
            throw new JSRangeErrorException("Invalid string length");
        }
        String text = number.toPlainString();
        int point = text.indexOf('.');
        String integer = point < 0 ? text : text.substring(0, point);
        integer = "0".repeat(Math.max(0, integerDigits - integer.length())) + integer;

        List<NumberPart> parts = new ArrayList<>();
        int start = 0;
        if (groupSize > 0 && integer.length() - groupSize >= minimumGroupDigits) {
            int lastSeparator = integer.length() - groupSize;
            int separator = lastSeparator % furtherGroupSize == 0 ? furtherGroupSize : lastSeparator % furtherGroupSize;
            while (separator <= lastSeparator) {
                parts.add(new NumberPart("integer", localize(integer.substring(start, separator))));
                parts.add(new NumberPart(NumberPart.GROUP, groupSeparator));
                start = separator;
                separator += furtherGroupSize;
            }
        }
        parts.add(new NumberPart("integer", localize(integer.substring(start))));
        if (point >= 0) {
            parts.add(new NumberPart("decimal", decimalSeparator));
            parts.add(new NumberPart("fraction", localize(text.substring(point + 1))));
        }
        return parts;
    }

    private NumberLayer exponentLayer(int exponent) {
        List<NumberPart> suffix = new ArrayList<>();
        suffix.add(new NumberPart("exponentSeparator", symbols.exponentSeparator()));
        if (exponent < 0) {
            suffix.add(new NumberPart("exponentMinusSign", symbols.minusSign()));
        }
        suffix.add(new NumberPart("exponentInteger", localize(String.valueOf(Math.abs(exponent)))));
        return new NumberLayer(List.of(), suffix);
    }

    /**
     * Format a number.
     *
     * @param value
     *            the number
     * @return the text
     */
    public String format(NumberValue value) {
        return NumberPart.text(layout(value, false).parts(null));
    }

    /**
     * Format a range of numbers.
     *
     * @param start
     *            the first number
     * @param end
     *            the last number
     * @return the pieces of the text with their sources
     */
    public List<NumberPart> formatRange(NumberValue start, NumberValue end) {
        Layout first = layout(start, false);
        Layout last = layout(end, false);
        // Numbers with different signs are not about the same, even if the format hides the signs.
        boolean sameSign = start.negative() == end.negative() || start.isZero() && end.isZero();
        if (sameSign && first.looksLike(last)) {
            return NumberPart.separateLiterals(layout(start, true).parts(NumberPart.SHARED));
        }
        // The heuristics of ICU: a name is written once, and so is a pattern with more than one character.
        boolean patternShared = first.pattern().equals(last.pattern()) && first.pattern().length() > 1;
        List<NumberPart> firstParts = first.innerParts("startRange", !patternShared);
        List<NumberPart> lastParts = last.innerParts("endRange", !patternShared);
        String[] texts = LocaleInheritance.find(RANGE_PATTERNS, locale).split("\\{[01]\\}", -1);
        String separator = texts[1];
        if (!first.exponent().isEmpty() || !patternShared && !first.pattern().isEmpty()) {
            separator = (isPatternSpace(separator.charAt(0)) ? "" : " ") + separator
                    + (isPatternSpace(separator.charAt(separator.length() - 1)) ? "" : " ");
        }
        List<NumberPart> parts = new ArrayList<>(firstParts);
        parts.add(new NumberPart(NumberPart.LITERAL, separator, NumberPart.SHARED));
        parts.addAll(lastParts);
        if (patternShared) {
            parts = first.pattern().around(parts, NumberPart.SHARED, true);
        }
        NumberLayer name = nameType == null
                ? NumberLayer.EMPTY
                : nameLayer(PluralRulesData.range(locale, first.plural(), last.plural()));
        return NumberPart.separateLiterals(name.around(parts, NumberPart.SHARED, false));
    }

    /**
     * Format a number.
     *
     * @param value
     *            the number
     * @return the pieces of the text
     */
    public List<NumberPart> formatToParts(NumberValue value) {
        return NumberPart.separateLiterals(layout(value, false).parts(null));
    }

    private Layout layout(NumberValue value, boolean approximately) {
        BigDecimal number = value.magnitude();
        NumberLayer exponent = NumberLayer.EMPTY;
        NumberPattern numberPattern = pattern;
        String literalType = NumberPart.LITERAL;
        String plural = PLURAL_OTHER;
        boolean zero = value.isNaN();
        List<NumberPart> digits;
        if (number == null) {
            digits = List.of(value.infinite()
                    ? new NumberPart("infinity", symbols.infinity())
                    : new NumberPart("nan", symbols.nan()));
        } else {
            if (percent) {
                number = number.movePointRight(2);
            }
            int power = 0;
            switch (options.getNotation()) {
                case "compact" -> {
                    // As in ICU, the name of a currency goes with the number that is written in full.
                    plural = plural(rounding.round(number, value.negative()), 0);
                    Scaled scaled = scale(number, value.negative(), compactPatterns::power);
                    number = scaled.number();
                    power = scaled.power();
                    NumberPattern compact = compactPatterns.pattern(NumberRounding.magnitude(number) + power, number,
                            value.negative());
                    if (compact != null) {
                        numberPattern = compact;
                        literalType = NumberPart.COMPACT;
                    }
                }
                case "engineering", "scientific" -> {
                    int interval = "engineering".equals(options.getNotation()) ? 3 : 1;
                    Scaled scaled = scale(number, value.negative(),
                            magnitude -> Math.floorDiv(magnitude, interval) * interval);
                    number = scaled.number();
                    power = scaled.power();
                    exponent = exponentLayer(power);
                    plural = plural(number.movePointRight(power), power);
                }
                default -> {
                    number = rounding.round(number, value.negative());
                    plural = plural(number, 0);
                }
            }
            zero = number.signum() == 0;
            digits = digits(number);
        }
        Sign sign = sign(value.negative(), zero);
        NumberLayer patternLayer = numberPattern == pattern && sign == Sign.NONE && !approximately
                ? unsignedLayer
                : numberPattern.layer(sign, approximately, this::symbol, literalType);
        return new Layout(digits, exponent, patternLayer, nameLayer(plural), plural);
    }

    /** Write digits in the numbering system of the format. */
    private String localize(String digits) {
        return IntlNumberingSystem.localize(digits, numberingSystem, false);
    }

    /** The name of the currency or unit, for numbers of a plural category. */
    private NumberLayer nameLayer(String plural) {
        return nameType == null ? NumberLayer.EMPTY : nameLayers.computeIfAbsent(plural, category -> {
            String text = currencyName
                    ? CurrencyData.namePattern(locale, currency, category)
                    : percent
                            ? NumberUnits.pattern(locale, PERCENT, null, category)
                            : NumberUnits.pattern(locale, options.getUnit(), options.getUnitDisplay(), category);
            int number = text.indexOf(NUMBER);
            return number < 0
                    ? new NumberLayer(List.of(new NumberPart(nameType, text)), List.of(), true)
                    : new NumberLayer(nameParts(text.substring(0, number)),
                            nameParts(text.substring(number + NUMBER.length())));
        });
    }

    private List<NumberPart> nameParts(String text) {
        return text.isEmpty() ? List.of() : List.of(new NumberPart(nameType, text));
    }

    /** The plural category of a number, which only names need. */
    private String plural(BigDecimal number, int exponent) {
        return nameType != null ? PluralRulesData.select(locale, false, number, exponent) : PLURAL_OTHER;
    }

    private NumberRounding rounding() {
        Priority priority = !options.getUseSignificantDigits()
                ? Priority.FRACTION
                : switch (options.getRoundingPriority()) {
                    case "morePrecision" -> Priority.MORE_PRECISION;
                    case "lessPrecision" -> Priority.LESS_PRECISION;
                    default -> Priority.SIGNIFICANT;
                };
        return new NumberRounding(priority, Math.max(0, options.getMinimumFractionDigits()),
                Math.max(0, options.getMaximumFractionDigits()), Math.max(1, options.getMinimumSignificantDigits()),
                Math.max(1, options.getMaximumSignificantDigits()), options.getRoundingIncrement(),
                options.getRoundingMode(), "stripIfInteger".equals(options.getTrailingZeroDisplay()));
    }

    /**
     * Divide a number by a power of ten that depends on its own, and round it. Rounding can add a digit, which can need
     * another power: 999,999 is 1M rather than 1000K.
     */
    private Scaled scale(BigDecimal number, boolean negative, IntUnaryOperator powers) {
        if (number.signum() == 0) {
            return new Scaled(rounding.round(number, negative), 0);
        }
        int magnitude = NumberRounding.magnitude(number);
        int power = powers.applyAsInt(magnitude);
        BigDecimal scaled = rounding.round(number.movePointLeft(power), negative);
        if (scaled.signum() != 0 && NumberRounding.magnitude(scaled) != magnitude - power) {
            int next = powers.applyAsInt(magnitude + 1);
            if (next != power) {
                return new Scaled(rounding.round(scaled.movePointLeft(next - power), negative), next);
            }
        }
        return new Scaled(scaled, power);
    }

    private Sign sign(boolean negative, boolean zero) {
        return switch (options.getSignDisplay()) {
            case "always" -> negative ? Sign.MINUS : Sign.PLUS;
            case "exceptZero" -> zero ? Sign.NONE : negative ? Sign.MINUS : Sign.PLUS;
            case "negative" -> negative && !zero ? Sign.MINUS : Sign.NONE;
            case "never" -> Sign.NONE;
            default -> negative ? Sign.MINUS : Sign.NONE;
        };
    }

    private String symbol(String type) {
        return switch (type) {
            case NumberPart.CURRENCY -> currencyText;
            case NumberPart.MINUS_SIGN -> symbols.minusSign();
            case NumberPart.PERCENT_SIGN, NumberPart.UNIT -> symbols.percentSign();
            case NumberPart.PLUS_SIGN -> symbols.plusSign();
            case NumberPattern.APPROXIMATELY_SIGN -> symbols.approximatelySign();
            default -> throw new IllegalArgumentException(type);
        };
    }

    /** What the pattern syntax of ICU takes for a space. */
    private static boolean isPatternSpace(char character) {
        return character == ' ' || character >= '\t' && character <= '\r' || character == '\u0085'
                || character == '\u200E' || character == '\u200F' || character == '\u2028' || character == '\u2029';
    }

    /**
     * What separates hours, minutes and seconds.
     *
     * @param locale
     *            the locale
     * @param numberingSystem
     *            the numbering system
     * @return the separator, such as a colon
     */
    public static String timeSeparator(Locale locale, String numberingSystem) {
        return NumberSymbols.of(locale, numberingSystem).timeSeparator();
    }

    /** The digits of a number and its layers from the inside to the outside. */
    private record Layout(List<NumberPart> digits, NumberLayer exponent, NumberLayer pattern, NumberLayer name,
            String plural) {
        /** The pieces up to the pattern. */
        List<NumberPart> innerParts(String source, boolean withPattern) {
            List<NumberPart> parts = exponent.around(NumberPart.withSource(digits, source), source, false);
            return withPattern ? pattern.around(parts, source, true) : parts;
        }

        /** Whether two numbers have the same text, for which their names do not matter. */
        boolean looksLike(Layout other) {
            return digits.equals(other.digits) && exponent.equals(other.exponent) && pattern.equals(other.pattern);
        }

        List<NumberPart> parts(String source) {
            return name.around(innerParts(source, true), source, false);
        }
    }

    /** A rounded number and the power of ten that it was divided by. */
    private record Scaled(BigDecimal number, int power) {
    }
}
