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
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.TemporalUnitOption;

import java.math.BigInteger;

/**
 * Parsed and validated settings for Temporal since()/until() operations.
 * <p>
 * The {@link #parse} factory method holds the option-parsing logic that every Temporal prototype's since()/until()
 * shares.
 */
public record TemporalDifferenceSettings(TemporalUnit largestUnit, TemporalUnit smallestUnit, long roundingIncrement,
        TemporalRoundingMode roundingMode) {

    /**
     * Read the options of a method {@code since} or {@code until}.
     *
     * @param context
     *            the context
     * @param since
     *            whether the method is {@code since}, which rounds in the other direction
     * @param value
     *            the options argument
     * @param method
     *            the name of the method that V8 has in its errors
     * @param largest
     *            the largest unit that the difference can have
     * @param smallest
     *            the smallest unit that the difference can have, which is the default for the smallest one
     * @param defaultLargest
     *            the largest unit without the option, unless the smallest one is larger
     * @return the settings, or null after an error
     */
    public static TemporalDifferenceSettings read(JSContext context, boolean since, JSValue value, String method,
            TemporalUnit largest, TemporalUnit smallest, TemporalUnit defaultLargest) {
        TemporalOptions options = TemporalOptions.require(context, value, method);
        if (options == null) {
            return null;
        }
        TemporalUnitOption largestOption = options.largestUnit();
        long increment = options.roundingIncrement();
        TemporalRoundingMode mode = options.roundingMode(TemporalRoundingMode.TRUNC);
        TemporalUnitOption smallestOption = options.smallestUnit(false);
        if (context.hasPendingException()) {
            return null;
        }
        if (smallest == TemporalUnit.MONTH && (isWeekOrDay(largestOption) || isWeekOrDay(smallestOption))) {
            return TemporalError.WEEKS_OR_DAYS_IN_YEAR_MONTH.reject(context);
        }
        TemporalError wrongUnit = smallest == TemporalUnit.NANOSECOND
                ? TemporalError.UNIT_NOT_TIME
                : TemporalError.UNIT_NOT_DATE;
        if (!isBetween(largestOption, largest, smallest) || !isBetween(smallestOption, largest, smallest)) {
            return wrongUnit.reject(context);
        }
        if (smallestOption.auto()) {
            return (largest == TemporalUnit.YEAR && smallest == TemporalUnit.NANOSECOND
                    ? TemporalError.AUTO_IN_COMPARISON
                    : wrongUnit).reject(context);
        }
        TemporalUnit smallestUnit = smallestOption.orElse(smallest);
        TemporalUnit largestUnit = largestOption.orElse(defaultLargest.coarserDurationUnit(smallestUnit));
        if (smallestUnit.isLargerThan(largestUnit)) {
            return TemporalError.UNIT_ORDER_DIFFERENCE.reject(context);
        }
        if (smallestUnit.isTimeUnit() && !TemporalOptions.validateIncrement(context, increment,
                smallestUnit.getMaximumSubDayIncrement(), false)) {
            return null;
        }
        return new TemporalDifferenceSettings(largestUnit, smallestUnit, increment, since ? mode.negate() : mode);
    }

    private static boolean isBetween(TemporalUnitOption option, TemporalUnit largest, TemporalUnit smallest) {
        TemporalUnit unit = option.unit();
        return unit == null || !unit.isLargerThan(largest) && !smallest.isLargerThan(unit);
    }

    private static boolean isWeekOrDay(TemporalUnitOption option) {
        return option.unit() == TemporalUnit.WEEK || option.unit() == TemporalUnit.DAY;
    }

    public TemporalDuration roundTimeDifference(BigInteger nanoseconds) {
        BigInteger increment = BigInteger.valueOf(smallestUnit.getNanosecondFactor())
                .multiply(BigInteger.valueOf(roundingIncrement));
        BigInteger rounded = roundingMode.roundBigIntegerToIncrementSigned(nanoseconds, increment);
        return TemporalDuration.createBalance(rounded, largestUnit).normalizeFloat64RepresentableFields();
    }
}
