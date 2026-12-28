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
import com.caoccao.qjs4j.core.temporal.timezone.TemporalDisambiguation;

import java.math.BigInteger;
import java.time.*;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.List;

/**
 * Represents an ISO 8601 date-time combining IsoDate and IsoTime.
 */
public record IsoDateTime(IsoDate date, IsoTime time) implements Comparable<IsoDateTime> {
    public static final IsoDateTime MAX_SUPPORTED = new IsoDateTime(IsoDate.MAX_SUPPORTED,
            new IsoTime(23, 59, 59, 999, 999, 999));
    public static final IsoDateTime MIN_SUPPORTED = new IsoDateTime(IsoDate.MIN_SUPPORTED_INSTANT_DATE,
            IsoTime.MIDNIGHT);

    public static IsoDateTime createByEpochNanoseconds(BigInteger epochNanoseconds) {
        Instant instant = TemporalTimeZone.toJavaInstant(epochNanoseconds);
        LocalDateTime localDateTime = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        return createFromLocalDateTime(localDateTime);
    }

    public static IsoDateTime createFromEpochNanosecondsAndTimeZoneId(BigInteger epochNanoseconds, String timeZoneId) {
        return createFromEpochNanosecondsAndOffset(epochNanoseconds,
                TemporalTimeZone.getOffsetSecondsFor(epochNanoseconds, timeZoneId));
    }

    public static IsoDateTime createFromLocalDateTime(LocalDateTime localDateTime) {
        int nanosecondOfSecond = localDateTime.getNano();
        int millisecond = nanosecondOfSecond / 1_000_000;
        int microsecond = (nanosecondOfSecond / 1_000) % 1_000;
        int nanosecond = nanosecondOfSecond % 1_000;
        IsoDate isoDate = new IsoDate(localDateTime.getYear(), localDateTime.getMonthValue(),
                localDateTime.getDayOfMonth());
        IsoTime isoTime = new IsoTime(localDateTime.getHour(), localDateTime.getMinute(), localDateTime.getSecond(),
                millisecond, microsecond, nanosecond);
        return new IsoDateTime(isoDate, isoTime);
    }

    public LocalDateTime addCalendarUnitsToLocalDateTime(TemporalUnit calendarUnit, long amount) {
        LocalDateTime localDateTime = toLocalDateTime();
        if (calendarUnit == TemporalUnit.YEAR) {
            return localDateTime.plusYears(amount);
        } else if (calendarUnit == TemporalUnit.MONTH) {
            return localDateTime.plusMonths(amount);
        } else if (calendarUnit == TemporalUnit.WEEK) {
            return localDateTime.plusWeeks(amount);
        } else {
            return localDateTime.plusDays(amount);
        }
    }

    public LocalDateTime addCalendarUnitsToLocalDateTime(String calendarUnit, long amount) {
        TemporalUnit parsedCalendarUnit = TemporalUnit.fromString(calendarUnit).orElse(TemporalUnit.DAY);
        return addCalendarUnitsToLocalDateTime(parsedCalendarUnit, amount);
    }

    public LocalDateTime addFixedUnitsToLocalDateTime(TemporalUnit unit, long amount) {
        LocalDateTime localDateTime = toLocalDateTime();
        if (unit == TemporalUnit.WEEK) {
            return localDateTime.plusWeeks(amount);
        } else {
            return localDateTime.plusDays(amount);
        }
    }

    public LocalDateTime addFixedUnitsToLocalDateTime(String unit, long amount) {
        TemporalUnit parsedUnit = TemporalUnit.fromString(unit).orElse(TemporalUnit.DAY);
        return addFixedUnitsToLocalDateTime(parsedUnit, amount);
    }

    @Override
    public int compareTo(IsoDateTime otherIsoDateTime) {
        int dateCompare = date.compareTo(otherIsoDateTime.date);
        if (dateCompare != 0) {
            return dateCompare;
        }
        return time.compareTo(otherIsoDateTime.time);
    }

    public boolean isWithinSupportedRange() {
        return compareTo(MIN_SUPPORTED) >= 0 && compareTo(MAX_SUPPORTED) <= 0;
    }

    public BigInteger toEpochNanoseconds(String timeZoneId, String disambiguation) {
        return toEpochNanoseconds(timeZoneId, disambiguation, null);
    }

    /**
     * The epoch nanoseconds of this wall-clock time in a time zone. In a repeated hour the preferred offset, when it is
     * one of the two, picks the instant; otherwise the disambiguation does.
     */
    public BigInteger toEpochNanoseconds(String timeZoneId, String disambiguation, Integer preferredOffsetSeconds) {
        Integer fixedOffsetSeconds = TemporalTimeZone.parseFixedOffsetSeconds(timeZoneId);
        if (fixedOffsetSeconds != null) {
            return TemporalTimeZone.utcDateTimeToEpochNanoseconds(date, time, fixedOffsetSeconds);
        }

        LocalDateTime localDateTime = toLocalDateTime();
        ZoneId zoneId = TemporalTimeZone.resolveTimeZone(timeZoneId);
        ZoneRules zoneRules = zoneId.getRules();
        List<ZoneOffset> validOffsets = zoneRules.getValidOffsets(localDateTime);

        Instant instant;
        if (validOffsets.size() == 1) {
            instant = localDateTime.atOffset(validOffsets.get(0)).toInstant();
        } else if (validOffsets.size() == 2) {
            ZoneOffset firstOffset = validOffsets.get(0);
            ZoneOffset secondOffset = validOffsets.get(1);
            if (preferredOffsetSeconds != null) {
                if (firstOffset.getTotalSeconds() == preferredOffsetSeconds.intValue()) {
                    instant = localDateTime.atOffset(firstOffset).toInstant();
                    return BigInteger.valueOf(instant.getEpochSecond())
                            .multiply(TemporalConstants.BI_SECOND_NANOSECONDS)
                            .add(BigInteger.valueOf(instant.getNano()));
                } else if (secondOffset.getTotalSeconds() == preferredOffsetSeconds.intValue()) {
                    instant = localDateTime.atOffset(secondOffset).toInstant();
                    return BigInteger.valueOf(instant.getEpochSecond())
                            .multiply(TemporalConstants.BI_SECOND_NANOSECONDS)
                            .add(BigInteger.valueOf(instant.getNano()));
                }
            }
            Instant firstInstant = localDateTime.atOffset(firstOffset).toInstant();
            Instant secondInstant = localDateTime.atOffset(secondOffset).toInstant();
            Instant earlierInstant;
            if (firstInstant.isBefore(secondInstant)) {
                earlierInstant = firstInstant;
            } else {
                earlierInstant = secondInstant;
            }
            Instant laterInstant;
            if (firstInstant.isAfter(secondInstant)) {
                laterInstant = firstInstant;
            } else {
                laterInstant = secondInstant;
            }

            if (TemporalDisambiguation.REJECT.matches(disambiguation)) {
                throw new DateTimeException("Ambiguous local time for time zone: " + timeZoneId);
            } else if (TemporalDisambiguation.LATER.matches(disambiguation)) {
                instant = laterInstant;
            } else {
                instant = earlierInstant;
            }
        } else {
            ZoneOffsetTransition transition = zoneRules.getTransition(localDateTime);
            if (transition == null) {
                throw new DateTimeException("Invalid local time for time zone: " + timeZoneId);
            }
            if (TemporalDisambiguation.REJECT.matches(disambiguation)) {
                throw new DateTimeException("Invalid local time for time zone: " + timeZoneId);
            }

            Duration gapDuration = transition.getDuration().abs();
            if (TemporalDisambiguation.EARLIER.matches(disambiguation)) {
                LocalDateTime shiftedLocalDateTime = localDateTime.minusSeconds(gapDuration.getSeconds());
                instant = shiftedLocalDateTime.atOffset(transition.getOffsetBefore()).toInstant();
            } else {
                LocalDateTime shiftedLocalDateTime = localDateTime.plusSeconds(gapDuration.getSeconds());
                instant = shiftedLocalDateTime.atOffset(transition.getOffsetAfter()).toInstant();
            }
        }

        return BigInteger.valueOf(instant.getEpochSecond()).multiply(TemporalConstants.BI_SECOND_NANOSECONDS)
                .add(BigInteger.valueOf(instant.getNano()));
    }

    public BigInteger toEpochNanoseconds(String timeZoneId) {
        return toEpochNanoseconds(timeZoneId, "compatible");
    }

    public LocalDateTime toLocalDateTime() {
        return LocalDateTime.of(date.year(), date.month(), date.day(), time.hour(), time.minute(), time.second(),
                time.totalNanosecondsWithinSecond());
    }

    @Override
    public String toString() {
        return date.toString() + "T" + time.toString();
    }

    public IsoDateTime withDate(IsoDate isoDate) {
        return new IsoDateTime(isoDate, time);
    }

    public IsoDateTime withTime(IsoTime isoTime) {
        return new IsoDateTime(date, isoTime);
    }

    public static IsoDateTime createFromEpochNanosecondsAndOffset(BigInteger epochNanoseconds, int offsetSeconds) {
        if (offsetSeconds == 0) {
            return createByEpochNanoseconds(epochNanoseconds);
        }
        BigInteger offsetNanoseconds = BigInteger.valueOf(offsetSeconds)
                .multiply(TemporalConstants.BI_SECOND_NANOSECONDS);
        return createByEpochNanoseconds(epochNanoseconds.add(offsetNanoseconds));
    }

    /**
     * Whether the date and the time are in the range of Temporal.
     *
     * @param context
     *            the context, which gets a RangeError otherwise
     * @return whether they are
     */
    public boolean requireInRange(JSContext context) {
        if (!date.isWithinSupportedRange()) {
            TemporalError.DATE_OUT_OF_RANGE.raise(context);
        } else if (!date.isWithinPlainDateTimeRange(time)) {
            TemporalError.DATE_TIME_OUT_OF_RANGE.raise(context);
        } else {
            return true;
        }
        return false;
    }
}
