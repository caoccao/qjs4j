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

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.iso.IsoOffset;
import com.caoccao.qjs4j.core.temporal.timezone.TemporalZonedDateTimeOptions;

import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** Resolves a wall time and its explicit offset against the offsets that a time zone allows. */
public final class TemporalOffsetInterpretation {
    private static final BigInteger DAY_LIMIT = BigInteger.valueOf(100_000_000);

    private TemporalOffsetInterpretation() {
    }

    private static BigInteger exact(IsoDateTime dateTime, IsoOffset offset) {
        return TemporalTimeZone.utcDateTimeToEpochNanoseconds(dateTime.date(), dateTime.time(),
                BigInteger.valueOf(offset.nanoseconds()));
    }

    /**
     * The instant of a wall time (InterpretISODateTimeOffset).
     *
     * @param context
     *            the context
     * @param date
     *            the date
     * @param time
     *            the time, or null for the start of the day
     * @param offset
     *            the explicit offset, or null without one
     * @param minutes
     *            whether an offset without seconds also matches one of the time zone that is rounded to minutes
     * @param timeZoneId
     *            the time zone
     * @param options
     *            what an offset means that the time zone does not have, and how to choose without one
     * @return the instant in nanoseconds, or null after an error
     */
    static BigInteger interpret(JSContext context, IsoDate date, IsoTime time, IsoOffset offset, boolean minutes,
            String timeZoneId, TemporalZonedDateTimeOptions options) {
        if (time == null) {
            BigInteger start = TemporalTimeZone.startOfDayToEpochNanoseconds(date, timeZoneId);
            return requireInstant(context, start, timeZoneId) ? start : null;
        }
        IsoDateTime dateTime = date.atTime(time);
        if (offset == IsoOffset.ZULU || offset != null && "use".equals(options.offset())) {
            BigInteger instant = exact(dateTime, offset);
            return requireInstant(context, instant, "+00:00") ? instant : null;
        }
        if (offset == null || "ignore".equals(options.offset())) {
            return toInstant(context, dateTime, timeZoneId, options.disambiguation());
        }
        if (Math.abs(date.toEpochDay()) > DAY_LIMIT.intValue()) {
            return TemporalError.NOT_IN_DAY_RANGE.reject(context);
        }
        BigInteger instant = matchingInstant(dateTime, offset, minutes && offset.minutePrecision(), timeZoneId);
        if (instant != null) {
            return requireInstant(context, instant, timeZoneId) ? instant : null;
        }
        return "reject".equals(options.offset())
                ? TemporalError.OFFSET_MISMATCH.reject(context)
                : toInstant(context, dateTime, timeZoneId, options.disambiguation());
    }

    public static boolean matches(int actualSeconds, int parsedSeconds, boolean minutePrecision) {
        return (minutePrecision
                ? TemporalUtils.roundOffsetSecondsToMinute(actualSeconds)
                : actualSeconds) == parsedSeconds;
    }

    private static BigInteger matchingInstant(IsoDateTime dateTime, IsoOffset offset, boolean minutePrecision,
            String timeZoneId) {
        if (offset.nanoseconds() % TemporalConstants.SECOND_NANOSECONDS != 0) {
            return null;
        }
        int seconds = (int) (offset.nanoseconds() / TemporalConstants.SECOND_NANOSECONDS);
        if (TemporalUtils.isOffsetTimeZoneIdentifier(timeZoneId)) {
            return TemporalTimeZone.parseOffsetSeconds(timeZoneId) == seconds ? exact(dateTime, offset) : null;
        }
        ZoneOffset zoneOffset = matchingOffset(dateTime.toLocalDateTime(), timeZoneId, seconds, minutePrecision);
        return zoneOffset == null
                ? null
                : TemporalTimeZone.utcDateTimeToEpochNanoseconds(dateTime.date(), dateTime.time(),
                        zoneOffset.getTotalSeconds());
    }

    /** Pick the earliest matching instant when the local time occurs twice. */
    public static ZoneOffset matchingOffset(LocalDateTime local, String timeZoneId, int parsedSeconds,
            boolean minutePrecision) {
        ZoneOffset selected = null;
        for (ZoneOffset offset : TemporalTimeZone.resolveTimeZone(timeZoneId).getRules().getValidOffsets(local)) {
            if (matches(offset.getTotalSeconds(), parsedSeconds, minutePrecision)
                    && (selected == null || offset.getTotalSeconds() > selected.getTotalSeconds())) {
                selected = offset;
            }
        }
        return selected;
    }

    /**
     * Whether nanoseconds are in the range of an instant.
     *
     * @param context
     *            the context, which gets a RangeError otherwise
     * @param nanoseconds
     *            the nanoseconds
     * @param timeZoneId
     *            the time zone they have been calculated for, because V8 looks at the day first when it is an offset
     * @return whether they are
     */
    public static boolean requireInstant(JSContext context, BigInteger nanoseconds, String timeZoneId) {
        if (TemporalUtils.isValidEpochNanoseconds(nanoseconds)) {
            return true;
        }
        BigInteger[] days = nanoseconds.divideAndRemainder(TemporalConstants.BI_DAY_NANOSECONDS);
        BigInteger day = days[1].signum() < 0 ? days[0].subtract(BigInteger.ONE) : days[0];
        boolean dayInRange = day.abs().compareTo(DAY_LIMIT) <= 0;
        (TemporalUtils.isOffsetTimeZoneIdentifier(timeZoneId) && !dayInRange
                ? TemporalError.NOT_IN_DAY_RANGE
                : TemporalError.INSTANT_OUT_OF_RANGE).raise(context);
        return false;
    }

    /**
     * The instant of a wall time without an explicit offset.
     *
     * @param context
     *            the context
     * @param dateTime
     *            the wall time
     * @param timeZoneId
     *            the time zone
     * @param disambiguation
     *            how to resolve a time that the time zone skips or repeats
     * @return the instant in nanoseconds, or null after an error
     */
    public static BigInteger toInstant(JSContext context, IsoDateTime dateTime, String timeZoneId,
            String disambiguation) {
        BigInteger instant;
        try {
            instant = dateTime.toEpochNanoseconds(timeZoneId, disambiguation);
        } catch (DateTimeException ambiguous) {
            return TemporalError.AMBIGUOUS_TIME.reject(context);
        }
        return requireInstant(context, instant, timeZoneId) ? instant : null;
    }
}
