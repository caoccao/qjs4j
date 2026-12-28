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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

import com.caoccao.qjs4j.core.*;

import java.util.Set;

/** Digit ranges and rounding options shared by Intl.NumberFormat and Intl.PluralRules. */
public final class IntlNumberOptions {
    private static final JSPropertyKey MAXIMUM_FRACTION_DIGITS = JSPropertyKey.fromString("maximumFractionDigits");
    private static final JSPropertyKey MAXIMUM_SIGNIFICANT_DIGITS = JSPropertyKey
            .fromString("maximumSignificantDigits");
    private static final JSPropertyKey MINIMUM_FRACTION_DIGITS = JSPropertyKey.fromString("minimumFractionDigits");
    private static final JSPropertyKey MINIMUM_SIGNIFICANT_DIGITS = JSPropertyKey
            .fromString("minimumSignificantDigits");
    private static final String[] NOTATION_VALUES = {"standard", "scientific", "engineering", "compact"};

    private static final String[] ROUNDING_MODE_VALUES = {"ceil", "floor", "expand", "trunc", "halfCeil", "halfFloor",
            "halfExpand", "halfTrunc", "halfEven"};

    private static final String[] ROUNDING_PRIORITY_VALUES = {"auto", "morePrecision", "lessPrecision"};

    private static final String[] TRAILING_ZERO_DISPLAY_VALUES = {"auto", "stripIfInteger"};

    private static final Set<Integer> VALID_ROUNDING_INCREMENTS = Set.of(1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500,
            1000, 2000, 2500, 5000);

    private IntlNumberOptions() {
    }

    public static void defineDigitRange(JSObject options, boolean significant, int minimum, int maximum) {
        options.createDataProperty(
                JSPropertyKey.fromString(significant ? "minimumSignificantDigits" : "minimumFractionDigits"),
                JSNumber.of(minimum));
        options.createDataProperty(
                JSPropertyKey.fromString(significant ? "maximumSignificantDigits" : "maximumFractionDigits"),
                JSNumber.of(maximum));
    }

    /** Define the options that tell how numbers are rounded, which {@code resolvedOptions} has at the end. */
    public static void defineRounding(JSObject options, int increment, String mode, String priority,
            String trailingZeroDisplay) {
        options.createDataProperty(JSPropertyKey.ROUNDING_INCREMENT, JSNumber.of(increment));
        options.createDataProperty(JSPropertyKey.ROUNDING_MODE, new JSString(mode));
        options.createDataProperty(JSPropertyKey.ROUNDING_PRIORITY, new JSString(priority));
        options.createDataProperty(JSPropertyKey.TRAILING_ZERO_DISPLAY, new JSString(trailingZeroDisplay));
    }

    /**
     * SetNumberFormatDigitOptions (ECMA-402 16.1.3): how a number is rounded and which digits are shown. The digit
     * options are read together, and converted only when they are used.
     *
     * @param options
     *            the options
     * @param minimumFractionDefault
     *            the fraction digits to show at least when nothing is said of them
     * @param maximumFractionDefault
     *            the fraction digits to show at most when nothing is said of them
     * @param compact
     *            whether the notation is compact
     * @return the settings; null with an exception pending
     */
    static NumberDigits readDigits(IntlOptions options, int minimumFractionDefault, int maximumFractionDefault,
            boolean compact) {
        JSContext context = options.context();
        Integer integerDigits = options.integer(JSPropertyKey.MINIMUM_INTEGER_DIGITS, 1, 21);
        JSValue minimumFraction = options.read(MINIMUM_FRACTION_DIGITS);
        JSValue maximumFraction = options.read(MAXIMUM_FRACTION_DIGITS);
        JSValue minimumSignificant = options.read(MINIMUM_SIGNIFICANT_DIGITS);
        JSValue maximumSignificant = options.read(MAXIMUM_SIGNIFICANT_DIGITS);
        Integer increment = options.integer(JSPropertyKey.ROUNDING_INCREMENT, 1, 5000);
        int roundingIncrement = increment == null ? 1 : increment;
        if (!context.hasPendingException() && !VALID_ROUNDING_INCREMENTS.contains(roundingIncrement)) {
            return options.rejectNumber(JSPropertyKey.ROUNDING_INCREMENT);
        }
        String mode = options.choice(JSPropertyKey.ROUNDING_MODE, "halfExpand", ROUNDING_MODE_VALUES);
        String priority = options.choice(JSPropertyKey.ROUNDING_PRIORITY, "auto", ROUNDING_PRIORITY_VALUES);
        String trailingZero = options.choice(JSPropertyKey.TRAILING_ZERO_DISPLAY, "auto", TRAILING_ZERO_DISPLAY_VALUES);
        if (context.hasPendingException()) {
            return null;
        }

        boolean automatic = "auto".equals(priority);
        boolean hasSignificant = !(minimumSignificant instanceof JSUndefined)
                || !(maximumSignificant instanceof JSUndefined);
        boolean hasFraction = !(minimumFraction instanceof JSUndefined) || !(maximumFraction instanceof JSUndefined);
        boolean usesSignificant = !automatic || hasSignificant;
        boolean usesFraction = !automatic || !hasSignificant && (hasFraction || !compact);
        DigitRange significant = new DigitRange(null, null);
        if (usesSignificant) {
            Integer minimum = options.integer(MINIMUM_SIGNIFICANT_DIGITS, minimumSignificant, 1, 21);
            int low = minimum == null ? 1 : minimum;
            Integer maximum = options.integer(MAXIMUM_SIGNIFICANT_DIGITS, maximumSignificant, low, 21);
            significant = new DigitRange(low, maximum == null ? 21 : maximum);
        }
        DigitRange fraction = new DigitRange(0, 0);
        if (usesFraction) {
            Integer minimum = options.integer(MINIMUM_FRACTION_DIGITS, minimumFraction, 0, 100);
            Integer maximum = options.integer(MAXIMUM_FRACTION_DIGITS, maximumFraction, 0, 100);
            if (minimum != null && maximum != null && minimum > maximum) {
                return options.rejectNumber(MAXIMUM_FRACTION_DIGITS);
            }
            int low = minimum != null
                    ? minimum
                    : maximum != null ? Math.min(minimumFractionDefault, maximum) : minimumFractionDefault;
            fraction = new DigitRange(low, maximum != null ? maximum : Math.max(maximumFractionDefault, low));
        }
        if (context.hasPendingException()) {
            return null;
        }
        if (!usesSignificant && !usesFraction) {
            // Compact notation shows integers, but at least two digits.
            usesSignificant = true;
            significant = new DigitRange(1, 2);
            priority = "morePrecision";
        }
        if (roundingIncrement != 1) {
            // An increment is of the last fraction digit.
            if (usesSignificant) {
                return context.rejectTypeError("RoundingType is not fractionDigits");
            }
            if (!fraction.minimum().equals(fraction.maximum())) {
                return options.rejectNumber(MAXIMUM_FRACTION_DIGITS);
            }
        }
        return new NumberDigits(integerDigits == null ? 1 : integerDigits, fraction, usesSignificant, significant,
                new RoundingOptions(roundingIncrement, mode, priority, trailingZero));
    }

    static String readNotation(IntlOptions options) {
        return options.choice(JSPropertyKey.NOTATION, "standard", NOTATION_VALUES);
    }

    /** The least and the greatest number of digits; null when the other kind of digits is used. */
    public record DigitRange(Integer minimum, Integer maximum) {
    }

    /** All settings for the digits of numbers. */
    public record NumberDigits(int minimumIntegerDigits, DigitRange fraction, boolean usesSignificant,
            DigitRange significant, RoundingOptions rounding) {
    }

    /** The options for rounding, as {@code resolvedOptions} has them. */
    public record RoundingOptions(int roundingIncrement, String roundingMode, String roundingPriority,
            String trailingZeroDisplay) {
    }
}
