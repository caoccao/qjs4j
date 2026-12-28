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

package com.caoccao.qjs4j.builtins.temporal.zoned;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundingMode;

import java.math.BigInteger;

/** The two instants bounding a local calendar day in a time zone. */
record TemporalZonedDay(BigInteger start, BigInteger end) {

    static TemporalZonedDay containing(JSContext context, JSTemporalZonedDateTime dateTime) {
        IsoDate date = dateTime.toLocalDateTime().date();
        String zone = dateTime.getTimeZoneId();
        BigInteger start = TemporalTimeZone.startOfDayToEpochNanoseconds(date, zone);
        BigInteger end = TemporalTimeZone.startOfDayToEpochNanoseconds(date.addDays(1), zone);
        return TemporalOffsetInterpretation.requireInstant(context, start, zone)
                && TemporalOffsetInterpretation.requireInstant(context, end, zone)
                        ? new TemporalZonedDay(start, end)
                        : null;
    }

    BigInteger length() {
        return end.subtract(start);
    }

    /**
     * Round an instant of the day to its start or its end.
     *
     * @param context
     *            the context
     * @param epochNanoseconds
     *            the instant
     * @param roundingMode
     *            how to round
     * @return the start or the end, or null after an error
     */
    BigInteger round(JSContext context, BigInteger epochNanoseconds, TemporalRoundingMode roundingMode) {
        // If the clocks go back over midnight, the last hour of a day comes after the first start of the next day.
        if (epochNanoseconds.compareTo(start) < 0 || epochNanoseconds.compareTo(end) >= 0) {
            return TemporalError.DAY_BOUNDS.reject(context);
        }
        BigInteger elapsed = epochNanoseconds.subtract(start);
        return start.add(roundingMode.roundBigIntegerToIncrementAsIfPositive(elapsed, length()));
    }
}
