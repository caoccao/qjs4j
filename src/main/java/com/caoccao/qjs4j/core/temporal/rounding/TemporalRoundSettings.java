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

package com.caoccao.qjs4j.core.temporal.rounding;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.TemporalUnitOption;

/**
 * Parsed and validated settings for Temporal round() operations.
 * <p>
 * The {@link #parse} factory method consolidates the duplicated round-option parsing logic from PlainTime,
 * PlainDateTime, and ZonedDateTime prototypes.
 */
public record TemporalRoundSettings(TemporalUnit smallestUnit, long roundingIncrement,
        TemporalRoundingMode roundingMode) {

    /**
     * Read the argument of a method {@code round}.
     *
     * @param context
     *            the context
     * @param args
     *            the arguments: the smallest unit as a string, or an object with options
     * @param method
     *            the name of the method that V8 has in its errors
     * @param dayAllowed
     *            whether the smallest unit can be a day
     * @return the settings, or null after an error
     */
    public static TemporalRoundSettings read(JSContext context, JSValue[] args, String method, boolean dayAllowed) {
        TemporalOptions options = TemporalOptions.roundTo(context, JSValue.argumentOrUndefined(args, 0), method,
                TemporalError.ROUND_TO_NOT_OBJECT);
        TemporalRoundSettings settings = read(context, options, dayAllowed);
        if (settings == null) {
            return null;
        }
        boolean day = settings.smallestUnit == TemporalUnit.DAY;
        return TemporalOptions.validateIncrement(context, settings.roundingIncrement,
                day ? 1 : settings.smallestUnit.getMaximumSubDayIncrement(), day) ? settings : null;
    }

    /**
     * Read the argument of {@code Temporal.Instant.prototype.round}, whose increment can be up to a day.
     *
     * @param context
     *            the context
     * @param args
     *            the arguments
     * @return the settings, or null after an error
     */
    public static TemporalRoundSettings readForInstant(JSContext context, JSValue[] args) {
        TemporalOptions options = TemporalOptions.roundTo(context, JSValue.argumentOrUndefined(args, 0),
                "Temporal.Instant.prototype.round", null);
        TemporalRoundSettings settings = read(context, options, false);
        return settings != null && TemporalOptions.validateIncrement(context, settings.roundingIncrement,
                settings.smallestUnit.getSolarDayDivisor(), true) ? settings : null;
    }

    private static TemporalRoundSettings read(JSContext context, TemporalOptions options, boolean dayAllowed) {
        if (options == null) {
            return null;
        }
        long roundingIncrement = options.roundingIncrement();
        TemporalRoundingMode roundingMode = options.roundingMode(TemporalRoundingMode.HALF_EXPAND);
        TemporalUnitOption smallestUnit = options.smallestUnit(true);
        return smallestUnit != null && smallestUnit.requireTimeUnit(context, dayAllowed)
                ? new TemporalRoundSettings(smallestUnit.unit(), roundingIncrement, roundingMode)
                : null;
    }

    public long roundedNanoseconds(IsoTime time) {
        return roundingMode.roundLongToIncrementAsIfPositive(time.totalNanoseconds(),
                smallestUnit.getNanosecondFactor() * roundingIncrement);
    }

    public IsoDateTime roundDateTime(IsoDateTime value) {
        long nanos = roundedNanoseconds(value.time());
        IsoDate date = nanos == TemporalConstants.DAY_NANOSECONDS ? value.date().addDays(1) : value.date();
        return date.atTime(IsoTime.createFromNanoseconds(nanos));
    }
}
