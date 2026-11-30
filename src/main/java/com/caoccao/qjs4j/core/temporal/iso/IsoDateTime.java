/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.temporal.iso;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.duration.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.duration.TemporalRelativeToOption;
import com.caoccao.qjs4j.core.temporal.timezone.TemporalDisambiguation;
import com.caoccao.qjs4j.core.temporal.timezone.TemporalTimeZone;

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
    public static final IsoDateTime MIN_SUPPORTED = new IsoDateTime(new IsoDate(-271821, 4, 20), IsoTime.MIDNIGHT);
    private static final BigInteger NS_MAX_INSTANT = new BigInteger("8640000000000000000000");
    private static final BigInteger NS_MIN_INSTANT = new BigInteger("-8640000000000000000000");

    public static IsoDateTime createByEpochNs(BigInteger epochNanoseconds) {
        Instant instant = TemporalTimeZone.toJavaInstant(epochNanoseconds);
        LocalDateTime localDateTime = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        return createFromLocalDateTime(localDateTime);
    }

    public static IsoDateTime createFromEpochNsAndTimeZoneId(BigInteger epochNanoseconds, String timeZoneId) {
        return createFromEpochNsAndOffset(epochNanoseconds,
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

    public static IsoDateTime createFromZonedDateTime(ZonedDateTime zonedDateTime) {
        return createFromLocalDateTime(zonedDateTime.toLocalDateTime());
    }

    public static BigInteger zonedLocalDateTimeToEpochNanoseconds(JSContext context,
            TemporalRelativeToOption relativeToOption, LocalDateTime localDateTime) {
        IsoDateTime isoDateTime = IsoDateTime.createFromLocalDateTime(localDateTime);
        try {
            return isoDateTime.toEpochNs(relativeToOption.timeZoneId(), "compatible");
        } catch (DateTimeException dateTimeException) {
            return TemporalError.DURATION_FIELD_OUT_OF_RANGE.reject(context);
        }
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

    public LocalDateTime addDurationToLocalDateTime(JSContext context, TemporalDuration durationRecord) {
        LocalDateTime dateBalancedDateTime = toLocalDateTime().plusYears(durationRecord.years())
                .plusMonths(durationRecord.months()).plusWeeks(durationRecord.weeks()).plusDays(durationRecord.days());
        return addTimeNanoseconds(context, dateBalancedDateTime, durationRecord.timeNanoseconds());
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

    public LocalDateTime addNanosecondsToDateTime(JSContext context, BigInteger nanoseconds) {
        try {
            return addTimeNanoseconds(context, toLocalDateTime(), nanoseconds);
        } catch (DateTimeException exception) {
            return TemporalError.DURATION_FIELD_OUT_OF_RANGE.reject(context);
        }
    }

    public LocalDateTime addNanosecondsToDateTime(JSContext context, BigInteger nanoseconds,
            TemporalRelativeToOption relativeToOption) {
        if (relativeToOption == null || !relativeToOption.zoned()) {
            return addNanosecondsToDateTime(context, nanoseconds);
        }
        LocalDateTime localDateTime = toLocalDateTime();
        BigInteger startEpochNanoseconds;
        if (localDateTime.equals(relativeToOption.startDateTime())) {
            startEpochNanoseconds = relativeToOption.epochNanoseconds();
        } else {
            startEpochNanoseconds = zonedLocalDateTimeToEpochNanoseconds(context, relativeToOption, localDateTime);
        }
        if (context.hasPendingException() || startEpochNanoseconds == null) {
            return null;
        }
        BigInteger resultEpochNanoseconds = startEpochNanoseconds.add(nanoseconds);
        if (resultEpochNanoseconds.compareTo(NS_MIN_INSTANT) < 0
                || resultEpochNanoseconds.compareTo(NS_MAX_INSTANT) > 0) {
            return TemporalError.DURATION_FIELD_OUT_OF_RANGE.reject(context);
        }
        IsoDateTime isoDateTime = IsoDateTime.createFromEpochNsAndTimeZoneId(resultEpochNanoseconds,
                relativeToOption.timeZoneId());
        return isoDateTime.toLocalDateTime();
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

    public BigInteger toEpochNs(String timeZoneId, String disambiguation) {
        return toEpochNs(timeZoneId, disambiguation, null);
    }

    /**
     * The epoch nanoseconds of this wall-clock time in a time zone. In a repeated hour the preferred offset, when it is
     * one of the two, picks the instant; otherwise the disambiguation does.
     */
    public BigInteger toEpochNs(String timeZoneId, String disambiguation, Integer preferredOffsetSeconds) {
        Integer fixedOffsetSeconds = TemporalTimeZone.parseFixedOffsetSeconds(timeZoneId);
        if (fixedOffsetSeconds != null) {
            return TemporalTimeZone.utcDateTimeToEpochNs(date, time, fixedOffsetSeconds);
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

    public BigInteger toEpochNs(String timeZoneId) {
        return toEpochNs(timeZoneId, "compatible");
    }

    public LocalDateTime toLocalDateTime() {
        return LocalDateTime.of(date.year(), date.month(), date.day(), time.hour(), time.minute(), time.second(),
                time.totalNanosecondsWithinSecond());
    }

    public LocalDateTime toLocalDateTimeWithClampedSecond() {
        IsoTime clampedTime = time.clampSecondToValidRange();
        return LocalDateTime.of(date.year(), date.month(), date.day(), clampedTime.hour(), clampedTime.minute(),
                clampedTime.second(), clampedTime.totalNanosecondsWithinSecond());
    }

    @Override
    public String toString() {
        return date.toString() + "T" + time.toString();
    }

    public IsoDateTime withClampedSecondToValidRange() {
        IsoTime clampedTime = time.clampSecondToValidRange();
        if (clampedTime == time) {
            return this;
        } else {
            return new IsoDateTime(date, clampedTime);
        }
    }

    public IsoDateTime withDate(IsoDate isoDate) {
        return new IsoDateTime(isoDate, time);
    }

    public IsoDateTime withTime(IsoTime isoTime) {
        return new IsoDateTime(date, isoTime);
    }

    private static LocalDateTime addTimeNanoseconds(JSContext context, LocalDateTime dateTime, BigInteger nanoseconds) {
        BigInteger[] parts = nanoseconds.divideAndRemainder(TemporalConstants.BI_DAY_NANOSECONDS);
        try {
            long days = parts[0].longValueExact();
            long remainder = parts[1].longValueExact();
            if (remainder < 0) {
                days--;
                remainder += TemporalConstants.DAY_NANOSECONDS;
            }
            return dateTime.plusDays(days).plusNanos(remainder);
        } catch (ArithmeticException | DateTimeException exception) {
            return TemporalError.DURATION_FIELD_OUT_OF_RANGE.reject(context);
        }
    }

    public static IsoDateTime createFromEpochNsAndOffset(BigInteger epochNanoseconds, int offsetSeconds) {
        if (offsetSeconds == 0) {
            return createByEpochNs(epochNanoseconds);
        }
        BigInteger offsetNanoseconds = BigInteger.valueOf(offsetSeconds)
                .multiply(TemporalConstants.BI_SECOND_NANOSECONDS);
        return createByEpochNs(epochNanoseconds.add(offsetNanoseconds));
    }
}
