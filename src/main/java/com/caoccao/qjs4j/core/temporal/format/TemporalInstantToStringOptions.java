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
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.TemporalUnitOption;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundingMode;

/** What {@code Temporal.Instant.prototype.toString} gets as its options. */
public record TemporalInstantToStringOptions(TemporalUnit smallestUnit, TemporalRoundingMode roundingMode,
        boolean autoFractionalSecondDigits, int fractionalSecondDigits, long roundingIncrementNanoseconds,
        String timeZoneId) implements TemporalTimePrecision {
    /** The settings without options. */
    public static final TemporalInstantToStringOptions DEFAULT = new TemporalInstantToStringOptions(null,
            TemporalRoundingMode.TRUNC, true, -1, 1L, null);

    /**
     * Read the options.
     *
     * @param context
     *            the context
     * @param value
     *            the options argument
     * @return the settings, or null after an error
     */
    public static TemporalInstantToStringOptions read(JSContext context, JSValue value) {
        TemporalOptions options = TemporalOptions.require(context, value, "Temporal.Instant.prototype.toString");
        if (options == null) {
            return null;
        }
        TemporalFractionalSecondDigitsOption digits = options.fractionalSecondDigits();
        TemporalRoundingMode mode = options.roundingMode(TemporalRoundingMode.TRUNC);
        TemporalUnitOption unit = options.smallestUnit(false);
        JSValue timeZone = options.timeZone();
        if (!context.hasPendingException() && unit.unit() == TemporalUnit.HOUR) {
            return options.rejectSmallestUnit();
        }
        TemporalPlainTimeToStringSettings time = TemporalPlainTimeToStringSettings.resolve(context, digits, mode, unit,
                null);
        if (time == null) {
            return null;
        }
        String timeZoneId = timeZone instanceof JSUndefined
                ? null
                : TemporalTimeZone.toTimeZoneIdentifier(context, timeZone);
        return context.hasPendingException()
                ? null
                : new TemporalInstantToStringOptions(time.smallestUnit(), time.roundingMode(),
                        time.autoFractionalSecondDigits(), time.fractionalSecondDigits(),
                        time.roundingIncrementNanoseconds(), timeZoneId);
    }
}
