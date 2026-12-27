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

/** What {@code Temporal.Duration.prototype.toString} gets as its options. */
public record TemporalDurationToStringOptions(TemporalUnit smallestUnit, TemporalRoundingMode roundingMode,
        long roundingIncrementNanoseconds, boolean precisionAuto, int fractionalSecondDigits) {
    /**
     * Read the options.
     *
     * @param context
     *            the context
     * @param value
     *            the options argument
     * @return the settings, or null after an error
     */
    public static TemporalDurationToStringOptions read(JSContext context, JSValue value) {
        TemporalOptions options = TemporalOptions.require(context, value, "Temporal.Duration.prototype.toString");
        if (options == null) {
            return null;
        }
        TemporalFractionalSecondDigitsOption digits = options.fractionalSecondDigits();
        TemporalRoundingMode mode = options.roundingMode(TemporalRoundingMode.TRUNC);
        TemporalUnitOption unitOption = options.smallestUnit(false);
        TemporalPlainTimeToStringSettings time = TemporalPlainTimeToStringSettings.resolve(context, digits, mode,
                unitOption, TemporalError.DURATION_STRING_UNIT);
        if (time == null) {
            return null;
        }
        TemporalUnit unit = time.smallestUnit();
        if (unit == TemporalUnit.MINUTE) {
            return TemporalError.DURATION_STRING_UNIT.reject(context);
        }
        if (unit == null) {
            unit = time.autoFractionalSecondDigits()
                    ? TemporalUnit.NANOSECOND
                    : smallestUnitFromFractionalSecondDigits(time.fractionalSecondDigits());
        }
        return new TemporalDurationToStringOptions(unit, time.roundingMode(), time.roundingIncrementNanoseconds(),
                time.autoFractionalSecondDigits(), time.fractionalSecondDigits());
    }

    private static TemporalUnit smallestUnitFromFractionalSecondDigits(int fractionalSecondDigits) {
        if (fractionalSecondDigits == 0) {
            return TemporalUnit.SECOND;
        } else if (fractionalSecondDigits <= 3) {
            return TemporalUnit.MILLISECOND;
        } else if (fractionalSecondDigits <= 6) {
            return TemporalUnit.MICROSECOND;
        } else {
            return TemporalUnit.NANOSECOND;
        }
    }
}
