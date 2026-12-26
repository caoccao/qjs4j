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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.intl.IntlBoundFunctionObject;
import com.caoccao.qjs4j.core.intl.IntlNumberOptions;
import com.caoccao.qjs4j.core.intl.NumberFormatter;
import com.caoccao.qjs4j.core.intl.NumberPart;
import com.caoccao.qjs4j.core.intl.NumberValue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Intl.NumberFormat instance object.
 */
public final class JSIntlNumberFormat extends IntlBoundFunctionObject {
    /**
     * A decimal literal: an optional sign, digits with an optional fraction, and an optional exponent of at most nine
     * digits, which {@link BigDecimal} reads exactly. A longer exponent is left to {@code StringToNumber}, which gives
     * an infinity or zero where {@link BigDecimal} would overflow its scale.
     */
    private static final Pattern DECIMAL_LITERAL = Pattern
            .compile("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d{1,9})?");

    public static final String NAME = "Intl.NumberFormat";
    private final String compactDisplay;
    private final String currency;
    private final String currencyDisplay;
    private final String currencySign;
    /** Created with the first number, from the options above. */
    private NumberFormatter formatter;
    private final int maximumFractionDigits;
    private final int maximumSignificantDigits;
    private final int minimumFractionDigits;
    private final int minimumIntegerDigits;
    private final int minimumSignificantDigits;
    private final String notation;
    private final String numberingSystem;
    private final int roundingIncrement;
    private final String roundingMode;
    private final String roundingPriority;
    private final String signDisplay;

    private final String style;

    private final String trailingZeroDisplay;

    private final String unit;

    private final String unitDisplay;

    private final String useGroupingMode;

    private final boolean useSignificantDigits;

    public JSIntlNumberFormat(JSContext context, Locale locale, String style, String currency) {
        this(context, locale, style, currency, "auto", 1, -1, -1, false, 0, null, null, "auto", "halfExpand", null);
    }

    public JSIntlNumberFormat(JSContext context, Locale locale, String style, String currency, boolean useGrouping,
            int minimumIntegerDigits, int minimumFractionDigits, int maximumFractionDigits,
            boolean useSignificantDigits, int maximumSignificantDigits) {
        this(context, locale, style, currency, useGrouping ? "always" : "false", minimumIntegerDigits,
                minimumFractionDigits, maximumFractionDigits, useSignificantDigits, maximumSignificantDigits, null,
                null, "auto", "halfExpand", null);
    }

    public JSIntlNumberFormat(JSContext context, Locale locale, String style, String currency, String useGroupingMode,
            int minimumIntegerDigits, int minimumFractionDigits, int maximumFractionDigits,
            boolean useSignificantDigits, int minimumSignificantDigits, int maximumSignificantDigits, String unit,
            String unitDisplay, String signDisplay, String roundingMode, String numberingSystem, String notation,
            String compactDisplay, String currencyDisplay, String currencySign, int roundingIncrement,
            String roundingPriority, String trailingZeroDisplay) {
        super(context, locale);
        this.style = style;
        this.currency = currency;
        this.useGroupingMode = useGroupingMode != null ? useGroupingMode : "auto";
        this.minimumIntegerDigits = minimumIntegerDigits;
        this.minimumFractionDigits = minimumFractionDigits;
        this.maximumFractionDigits = maximumFractionDigits;
        this.useSignificantDigits = useSignificantDigits;
        this.minimumSignificantDigits = minimumSignificantDigits;
        this.maximumSignificantDigits = maximumSignificantDigits;
        this.unit = unit;
        this.unitDisplay = unitDisplay;
        this.signDisplay = signDisplay != null ? signDisplay : "auto";
        this.roundingMode = roundingMode != null ? roundingMode : "halfExpand";
        this.numberingSystem = numberingSystem;
        this.notation = notation != null ? notation : "standard";
        this.compactDisplay = compactDisplay;
        this.currencyDisplay = currencyDisplay != null ? currencyDisplay : "symbol";
        this.currencySign = currencySign != null ? currencySign : "standard";
        this.roundingIncrement = roundingIncrement;
        this.roundingPriority = roundingPriority != null ? roundingPriority : "auto";
        this.trailingZeroDisplay = trailingZeroDisplay != null ? trailingZeroDisplay : "auto";
    }

    public JSIntlNumberFormat(JSContext context, Locale locale, String style, String currency, String useGroupingMode,
            int minimumIntegerDigits, int minimumFractionDigits, int maximumFractionDigits,
            boolean useSignificantDigits, int maximumSignificantDigits, String unit, String unitDisplay,
            String signDisplay, String roundingMode, String numberingSystem) {
        this(context, locale, style, currency, useGroupingMode, minimumIntegerDigits, minimumFractionDigits,
                maximumFractionDigits, useSignificantDigits, useSignificantDigits ? 1 : 0, maximumSignificantDigits,
                unit, unitDisplay, signDisplay, roundingMode, numberingSystem, "standard", null, "symbol", "standard",
                1, "auto", "auto");
    }

    @Override
    protected void defineResolvedOptions(JSObject options) {
        options.createDataProperty(JSPropertyKey.NUMBERING_SYSTEM, new JSString(getNumberingSystem()));
        options.createDataProperty(JSPropertyKey.STYLE, new JSString(getStyle()));
        if ("currency".equals(getStyle()) && getCurrency() != null) {
            options.createDataProperty(JSPropertyKey.CURRENCY, new JSString(getCurrency()));
            options.createDataProperty(JSPropertyKey.CURRENCY_DISPLAY, new JSString(getCurrencyDisplay()));
            options.createDataProperty(JSPropertyKey.CURRENCY_SIGN, new JSString(getCurrencySign()));
        }
        if ("unit".equals(getStyle()) && getUnit() != null) {
            options.createDataProperty(JSPropertyKey.UNIT, new JSString(getUnit()));
            options.createDataProperty(JSPropertyKey.UNIT_DISPLAY, new JSString(getUnitDisplay()));
        }
        options.createDataProperty(JSPropertyKey.MINIMUM_INTEGER_DIGITS, JSNumber.of(getMinimumIntegerDigits()));
        if (!getUseSignificantDigits() || !"auto".equals(getRoundingPriority())) {
            IntlNumberOptions.defineDigitRange(options, false, getMinimumFractionDigits(), getMaximumFractionDigits());
        }
        if (getUseSignificantDigits()) {
            IntlNumberOptions.defineDigitRange(options, true, getMinimumSignificantDigits(),
                    getMaximumSignificantDigits());
        }
        if ("false".equals(getUseGroupingMode())) {
            options.createDataProperty(JSPropertyKey.USE_GROUPING, JSBoolean.FALSE);
        } else {
            options.createDataProperty(JSPropertyKey.USE_GROUPING, new JSString(getUseGroupingMode()));
        }
        options.createDataProperty(JSPropertyKey.NOTATION, new JSString(getNotation()));
        if ("compact".equals(getNotation()) && getCompactDisplay() != null) {
            options.createDataProperty(JSPropertyKey.COMPACT_DISPLAY, new JSString(getCompactDisplay()));
        }
        options.createDataProperty(JSPropertyKey.SIGN_DISPLAY, new JSString(getSignDisplay()));
        options.createDataProperty(JSPropertyKey.ROUNDING_INCREMENT, JSNumber.of(getRoundingIncrement()));
        options.createDataProperty(JSPropertyKey.ROUNDING_MODE, new JSString(getRoundingMode()));
        options.createDataProperty(JSPropertyKey.ROUNDING_PRIORITY, new JSString(getRoundingPriority()));
        options.createDataProperty(JSPropertyKey.TRAILING_ZERO_DISPLAY, new JSString(getTrailingZeroDisplay()));
    }

    public String format(BigInteger value) {
        return format(NumberValue.of(value));
    }

    public String format(double value) {
        return format(NumberValue.of(value));
    }

    public String format(NumberValue value) {
        return formatter().format(value);
    }

    /**
     * Format a string as ToIntlMathematicalValue reads it: a decimal literal exactly, beyond a double's precision, and
     * anything else as {@code StringToNumber} does, so {@code ""} is 0 and {@code "1d"} is NaN.
     *
     * @param stringValue
     *            the string, or null for NaN
     * @return the formatted number
     */
    public String format(String stringValue) {
        return format(toNumberValue(stringValue));
    }

    /**
     * Format a range of numbers.
     *
     * @param start
     *            the first number
     * @param end
     *            the last number
     * @return the text
     */
    public String formatRange(NumberValue start, NumberValue end) {
        return NumberPart.text(formatter().formatRange(start, end));
    }

    /**
     * Format a range of numbers.
     *
     * @param context
     *            the context
     * @param start
     *            the first number
     * @param end
     *            the last number
     * @return an array with the pieces of the text, which name the number that they belong to
     */
    public JSArray formatRangeToParts(JSContext context, NumberValue start, NumberValue end) {
        return toArray(context, formatter().formatRange(start, end));
    }

    private NumberFormatter formatter() {
        if (formatter == null) {
            formatter = new NumberFormatter(this);
        }
        return formatter;
    }

    public JSArray formatToParts(JSContext context, double value) {
        return formatToParts(context, NumberValue.of(value));
    }

    public JSArray formatToParts(JSContext context, NumberValue value) {
        return toArray(context, formatter().formatToParts(value));
    }

    public JSArray formatToParts(JSContext context, String stringValue) {
        return formatToParts(context, toNumberValue(stringValue));
    }

    public JSFunction getBoundFormatFunction() {
        return boundFunction;
    }

    public String getCompactDisplay() {
        return compactDisplay;
    }

    public String getCurrency() {
        return currency;
    }

    public String getCurrencyDisplay() {
        return currencyDisplay;
    }

    public String getCurrencySign() {
        return currencySign;
    }

    public int getMaximumFractionDigits() {
        return maximumFractionDigits;
    }

    public int getMaximumSignificantDigits() {
        return maximumSignificantDigits;
    }

    public int getMinimumFractionDigits() {
        return minimumFractionDigits;
    }

    public int getMinimumIntegerDigits() {
        return minimumIntegerDigits;
    }

    public int getMinimumSignificantDigits() {
        return minimumSignificantDigits;
    }

    public String getNotation() {
        return notation;
    }

    public String getNumberingSystem() {
        return numberingSystem;
    }

    public int getRoundingIncrement() {
        return roundingIncrement;
    }

    public String getRoundingMode() {
        return roundingMode;
    }

    public String getRoundingPriority() {
        return roundingPriority;
    }

    public String getSignDisplay() {
        return signDisplay;
    }

    public String getStyle() {
        return style;
    }

    public String getTrailingZeroDisplay() {
        return trailingZeroDisplay;
    }

    public String getUnit() {
        return unit;
    }

    public String getUnitDisplay() {
        return unitDisplay;
    }

    public String getUseGroupingMode() {
        return useGroupingMode;
    }

    public boolean getUseSignificantDigits() {
        return useSignificantDigits;
    }

    /** Format a number for another built-in object. */
    List<NumberPart> parts(NumberValue value) {
        return formatter().formatToParts(value);
    }

    public void setBoundFormatFunction(JSFunction boundFormatFunction) {
        boundFunction = boundFormatFunction;
    }

    /**
     * The number that a string stands for when it is formatted, as ToIntlMathematicalValue reads it.
     *
     * @param stringValue
     *            the string, or null for NaN
     * @return the number
     */
    public NumberValue toNumberValue(String stringValue) {
        if (stringValue == null) {
            return NumberValue.of(Double.NaN);
        }
        String text = trimEcmaWhitespace(stringValue);
        double number = JSTypeConversions.toDouble(context, new JSString(text));
        // A literal beyond the range of numbers is an infinity, and not a text with thousands of digits.
        BigDecimal exact = Double.isFinite(number) ? parseDecimalLiteral(text) : null;
        return exact == null ? NumberValue.of(number) : NumberValue.of(exact, text.startsWith("-"));
    }

    /**
     * The exact value of a string that is a decimal literal (StrUnsignedDecimalLiteral without {@code Infinity}, with
     * an optional sign), as ToIntlMathematicalValue reads it.
     *
     * @param text
     *            the string, without surrounding white space
     * @return the value, or null when the string is not a decimal literal, for {@code StringToNumber} to read
     */
    public static BigDecimal parseDecimalLiteral(String text) {
        return DECIMAL_LITERAL.matcher(text).matches() ? new BigDecimal(text) : null;
    }

    private static JSArray toArray(JSContext context, List<NumberPart> parts) {
        JSArray result = context.createJSArray();
        for (NumberPart part : parts) {
            JSObject object = context.createJSObject();
            object.set(JSPropertyKey.TYPE, new JSString(part.type()));
            object.set(JSPropertyKey.VALUE, new JSString(part.text()));
            if (part.source() != null) {
                object.set("source", new JSString(part.source()));
            }
            result.push(object);
        }
        return result;
    }

    /**
     * The string without the ECMAScript white space and line terminators around it, which {@code StringToNumber}
     * ignores and {@link String#trim()} does not all recognize.
     *
     * @param text
     *            the string
     * @return the trimmed string
     */
    public static String trimEcmaWhitespace(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && JSTypeConversions.isEcmaWhitespace(text.charAt(start))) {
            start++;
        }
        while (end > start && JSTypeConversions.isEcmaWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }
}
