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
package com.caoccao.qjs4j.core.temporal.format;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.TemporalUnitOption;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundingMode;

/** How precise the time in a string is. */
public record TemporalPlainTimeToStringSettings(TemporalUnit smallestUnit, TemporalRoundingMode roundingMode,
        boolean autoFractionalSecondDigits, int fractionalSecondDigits,
        long roundingIncrementNanoseconds) implements TemporalTimePrecision {
    /** The settings without options. */
    public static final TemporalPlainTimeToStringSettings DEFAULT = new TemporalPlainTimeToStringSettings(null,
            TemporalRoundingMode.TRUNC, true, -1, 1L);

    /**
     * Read the options of {@code Temporal.PlainTime.prototype.toString}.
     *
     * @param context
     *            the context
     * @param value
     *            the options argument
     * @return the settings, or null after an error
     */
    public static TemporalPlainTimeToStringSettings read(JSContext context, JSValue value) {
        TemporalOptions options = TemporalOptions.require(context, value, "Temporal.PlainTime.prototype.toString");
        return options == null ? null : read(options);
    }

    /** Read the options for the time of a plain time or date. */
    static TemporalPlainTimeToStringSettings read(TemporalOptions options) {
        TemporalFractionalSecondDigitsOption digits = options.fractionalSecondDigits();
        TemporalRoundingMode mode = options.roundingMode(TemporalRoundingMode.TRUNC);
        return resolve(options.context(), digits, mode, options.smallestUnit(false),
                TemporalError.SMALLEST_UNIT_NOT_TIME);
    }

    /**
     * Combine the options, once all of them have been read.
     *
     * @param context
     *            the context, which has an exception pending when an option could not be read
     * @param digits
     *            the digits of the second's fraction
     * @param mode
     *            the rounding mode
     * @param unit
     *            the smallest unit, which has precedence over the digits
     * @param hourError
     *            the error for an hour
     * @return the settings, or null after an error
     */
    static TemporalPlainTimeToStringSettings resolve(JSContext context, TemporalFractionalSecondDigitsOption digits,
            TemporalRoundingMode mode, TemporalUnitOption unit, TemporalError hourError) {
        if (context.hasPendingException() || !unit.requireTimeUnit(context, false)) {
            return null;
        }
        TemporalUnit smallestUnit = unit.unit();
        if (smallestUnit == TemporalUnit.HOUR) {
            return hourError.reject(context);
        }
        if (smallestUnit != null) {
            return new TemporalPlainTimeToStringSettings(smallestUnit, mode, false,
                    smallestUnit.getStringFractionalSecondDigits(),
                    smallestUnit.getStringRoundingIncrementNanoseconds());
        }
        return new TemporalPlainTimeToStringSettings(null, mode, digits.auto(), digits.digits(),
                digits.roundingIncrementNanoseconds());
    }
}
