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

package com.caoccao.qjs4j.core.temporal;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.intl.IntlOptions;
import com.caoccao.qjs4j.core.temporal.format.TemporalFractionalSecondDigitsOption;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundingMode;

/**
 * The options argument of a Temporal method, read one option at a time in the order of the specification.
 * <p>
 * A read that fails leaves its error pending, and every read after it returns null without running script. A caller can
 * therefore read several options and check once, before it uses any of them.
 *
 * @param context
 *            the context of the running code
 * @param options
 *            the options, with the name of the method for the errors
 */
public record TemporalOptions(JSContext context, IntlOptions options) {
    private static final JSPropertyKey CALENDAR_NAME = JSPropertyKey.fromString("calendarName");
    private static final JSPropertyKey DISAMBIGUATION = JSPropertyKey.fromString("disambiguation");
    private static final JSPropertyKey LARGEST_UNIT = JSPropertyKey.fromString("largestUnit");
    private static final double MAXIMUM_INCREMENT = 1e9;
    private static final JSPropertyKey OVERFLOW = JSPropertyKey.fromString("overflow");
    private static final JSPropertyKey RELATIVE_TO = JSPropertyKey.fromString("relativeTo");
    private static final JSPropertyKey SMALLEST_UNIT = JSPropertyKey.fromString("smallestUnit");

    /** How a string shows the calendar: auto, always, never or critical. */
    public String calendarName() {
        return options.choice(CALENDAR_NAME, "auto", "auto", "always", "never", "critical");
    }

    /** The direction of a time zone transition: next or previous. */
    public String direction() {
        String direction = options.string(JSPropertyKey.DIRECTION);
        if (direction == null) {
            return context.hasPendingException() ? null : options.rejectValue(JSPropertyKey.DIRECTION, "undefined");
        }
        return "next".equals(direction) || "previous".equals(direction)
                ? direction
                : options.rejectValue(JSPropertyKey.DIRECTION, direction);
    }

    /** How many digits of the second's fraction a string has. */
    public TemporalFractionalSecondDigitsOption fractionalSecondDigits() {
        JSValue value = options.read(JSPropertyKey.FRACTIONAL_SECOND_DIGITS);
        if (context.hasPendingException()) {
            return null;
        }
        if (value instanceof JSUndefined) {
            return TemporalFractionalSecondDigitsOption.AUTO;
        }
        if (value instanceof JSNumber number) {
            double digits = Math.floor(number.value());
            return digits >= 0 && digits <= 9
                    ? TemporalFractionalSecondDigitsOption.ofDigits((int) digits)
                    : options.rejectNumber(JSPropertyKey.FRACTIONAL_SECOND_DIGITS);
        }
        String text = JSTypeConversions.toJavaString(context, value);
        if (context.hasPendingException()) {
            return null;
        }
        return "auto".equals(text)
                ? TemporalFractionalSecondDigitsOption.AUTO
                : options.rejectNumber(JSPropertyKey.FRACTIONAL_SECOND_DIGITS);
    }

    /** The largest unit of a duration; it can be {@code auto}. */
    public TemporalUnitOption largestUnit() {
        return unit(LARGEST_UNIT, false);
    }

    /** Signal that the smallest unit is none for this method. */
    public <T> T rejectSmallestUnit() {
        return options.rejectNumber(SMALLEST_UNIT);
    }

    /** The value of {@code relativeTo} as it is, or undefined. */
    public JSValue relativeTo() {
        return options.read(RELATIVE_TO);
    }

    /**
     * How many of the smallest unit a value is rounded to.
     *
     * @return the increment, or 0 with an exception pending
     */
    public long roundingIncrement() {
        JSValue value = options.read(JSPropertyKey.ROUNDING_INCREMENT);
        if (context.hasPendingException()) {
            return 0;
        }
        if (value instanceof JSUndefined) {
            return 1;
        }
        double increment = JSTypeConversions.toDouble(context, value);
        if (context.hasPendingException()) {
            return 0;
        }
        if (!Double.isFinite(increment)) {
            TemporalError.EXPECTED_FINITE_INTEGER.raise(context);
            return 0;
        }
        if (increment < 1 || Math.floor(increment) > MAXIMUM_INCREMENT) {
            TemporalError.INTEGER_OUT_OF_RANGE.raise(context);
            return 0;
        }
        return (long) increment;
    }

    /** The rounding mode. */
    public TemporalRoundingMode roundingMode(TemporalRoundingMode fallback) {
        String mode = options.string(JSPropertyKey.ROUNDING_MODE);
        if (mode == null) {
            return context.hasPendingException() ? null : fallback;
        }
        TemporalRoundingMode roundingMode = TemporalRoundingMode.fromString(mode);
        return roundingMode == null ? options.rejectValue(JSPropertyKey.ROUNDING_MODE, mode) : roundingMode;
    }

    /** Whether a string shows the offset: auto or never. */
    public String showOffset() {
        return options.choice(JSPropertyKey.OFFSET, "auto", "auto", "never");
    }

    /** The smallest unit. */
    public TemporalUnitOption smallestUnit(boolean required) {
        return unit(SMALLEST_UNIT, required);
    }

    /** The value of {@code timeZone} as it is, or undefined. */
    public JSValue timeZone() {
        return options.read(JSPropertyKey.TIME_ZONE);
    }

    /** How a string shows the time zone: auto, never or critical. */
    public String timeZoneName() {
        return options.choice(JSPropertyKey.TIME_ZONE_NAME, "auto", "auto", "never", "critical");
    }

    /** The unit of a total. */
    public TemporalUnitOption totalUnit() {
        return unit(JSPropertyKey.UNIT, true);
    }

    private TemporalUnitOption unit(JSPropertyKey key, boolean required) {
        String name = options.string(key);
        if (name == null) {
            if (context.hasPendingException()) {
                return null;
            }
            return required ? options.rejectValue(key, "undefined") : TemporalUnitOption.UNSET;
        }
        TemporalUnitOption unit = TemporalUnitOption.of(name);
        return unit == null ? options.rejectValue(key, name) : unit;
    }

    private static String choice(JSContext context, JSValue value, String method, JSPropertyKey key, String fallback,
            String... allowed) {
        if (value instanceof JSUndefined) {
            return fallback;
        }
        if (!(value instanceof JSObject object)) {
            return context.rejectTypeError("Temporal error: Option must be object: " + key.toPropertyString() + ".");
        }
        return new IntlOptions(context, object, method).choice(key, fallback, allowed);
    }

    /**
     * How a time that a time zone skips or repeats is resolved.
     *
     * @return the option, or null after an error
     */
    public static String disambiguation(JSContext context, JSValue options, String method) {
        return choice(context, options, method, DISAMBIGUATION, "compatible", "compatible", "earlier", "later",
                "reject");
    }

    /**
     * What an offset means that the time zone does not have.
     *
     * @return the option, or null after an error
     */
    public static String offset(JSContext context, JSValue options, String fallback, String method) {
        return choice(context, options, method, JSPropertyKey.OFFSET, fallback, "prefer", "use", "ignore", "reject");
    }

    /**
     * What happens to fields that are out of range: constrain or reject.
     *
     * @return the option, or null after an error
     */
    public static String overflow(JSContext context, JSValue options, String method) {
        return choice(context, options, method, OVERFLOW, "constrain", "constrain", "reject");
    }

    /**
     * The options of a method that does not need any.
     *
     * @return the options, or null after an error
     */
    public static TemporalOptions require(JSContext context, JSValue value, String method) {
        IntlOptions options = IntlOptions.require(context, value, method);
        return options == null ? null : new TemporalOptions(context, options);
    }

    /**
     * The options of a method that needs one, which can be a string as well.
     *
     * @param key
     *            the option that the string stands for
     * @param missing
     *            the error for undefined
     * @param invalid
     *            the error for something else that is no object, or null for the one of {@link #require}
     * @return the options, or null after an error
     */
    public static TemporalOptions requireOrString(JSContext context, JSValue value, JSPropertyKey key, String method,
            TemporalError missing, TemporalError invalid) {
        if (value instanceof JSUndefined) {
            return missing.reject(context);
        }
        if (value instanceof JSString) {
            JSObject object = context.createJSObject();
            object.setPrototype(null);
            object.createDataProperty(key, value);
            return new TemporalOptions(context, new IntlOptions(context, object, method));
        }
        return value instanceof JSObject || invalid == null ? require(context, value, method) : invalid.reject(context);
    }

    /** The options of a method {@code round}, which can be the smallest unit as a string. */
    public static TemporalOptions roundTo(JSContext context, JSValue value, String method, TemporalError invalid) {
        return requireOrString(context, value, SMALLEST_UNIT, method, TemporalError.ROUND_TO_REQUIRED, invalid);
    }

    /**
     * Whether a unit can be divided by a rounding increment (ValidateTemporalRoundingIncrement).
     *
     * @param increment
     *            the increment
     * @param dividend
     *            how many of the smallest unit the next one has
     * @param inclusive
     *            whether the increment can be the next unit
     * @return whether it can; otherwise a RangeError is pending
     */
    public static boolean validateIncrement(JSContext context, long increment, long dividend, boolean inclusive) {
        if (increment > (inclusive ? dividend : dividend - 1)) {
            TemporalError.INCREMENT_TOO_LARGE.raise(context);
            return false;
        }
        if (dividend % increment != 0) {
            TemporalError.INCREMENT_NOT_A_DIVISOR.raise(context);
            return false;
        }
        return true;
    }
}
