/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.builtins.temporal.duration;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.duration.TemporalDurationDateWeek;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalDifferenceSettings;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundingMode;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalSign;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalUnsignedRoundingMode;

import java.math.BigInteger;
import java.time.DateTimeException;

/**
 * Durations that begin at a certain time, which decides how long their years, months, weeks and days are.
 * <p>
 * The start is a time in a calendar, with or without a time zone. The methods follow the operations of the
 * specification that their comments name. After an error they return null, and the context has the exception.
 */
final class TemporalRelativeDuration {
    private static final BigInteger DAY_NANOSECONDS = TemporalConstants.BI_DAY_NANOSECONDS;
    /** The first time without a time zone that is out of range, a day after the last instant. */
    private static final BigInteger LIMIT_NANOSECONDS = TemporalConstants.MAX_INSTANT_NANOSECONDS.add(DAY_NANOSECONDS);
    private final TemporalCalendarId calendar;
    private final JSContext context;
    private final IsoDateTime start;
    /** The start as an instant, in UTC without a time zone. */
    private final BigInteger startNanoseconds;
    private final String timeZoneId;

    private TemporalRelativeDuration(JSContext context, IsoDateTime start, BigInteger startNanoseconds,
            String timeZoneId, TemporalCalendarId calendar) {
        this.calendar = calendar;
        this.context = context;
        this.start = start;
        this.startNanoseconds = startNanoseconds;
        this.timeZoneId = timeZoneId;
    }

    /** The time of the start on the day that is a number of years, months, weeks and days later. */
    private IsoDateTime add(TemporalDurationDateWeek duration) {
        IsoDate date = start.date().calendarDateAddConstrain(context, calendar, duration);
        return date == null || context.hasPendingException() ? null : start.withDate(date);
    }

    /** BubbleRelativeDuration: let a duration that was rounded up to a whole larger unit become that unit. */
    private Rounded bubble(int sign, Rounded rounded, TemporalUnit largestUnit, TemporalUnit smallestUnit) {
        TemporalDurationDateWeek date = rounded.date();
        BigInteger time = rounded.time();
        for (TemporalUnit unit : new TemporalUnit[]{TemporalUnit.WEEK, TemporalUnit.MONTH, TemporalUnit.YEAR}) {
            if (!unit.isLargerThan(smallestUnit) || unit.isLargerThan(largestUnit)
                    || unit == TemporalUnit.WEEK && largestUnit != TemporalUnit.WEEK) {
                continue;
            }
            TemporalDurationDateWeek end = switch (unit) {
                case YEAR -> new TemporalDurationDateWeek(date.years() + sign, 0, 0, 0);
                case MONTH -> date.adjust(0, 0L, date.months() + sign);
                default -> date.adjust(0, date.weeks() + sign, null);
            };
            BigInteger endNanoseconds = nanosecondsAfter(end);
            if (endNanoseconds == null) {
                return null;
            }
            if (rounded.nanoseconds().compareTo(endNanoseconds) == -sign) {
                break;
            }
            date = end;
            time = BigInteger.ZERO;
        }
        return new Rounded(date, time, rounded.nanoseconds(), rounded.expanded());
    }

    /**
     * Compare two durations that begin at the start.
     *
     * @param first
     *            the first duration
     * @param second
     *            the second duration
     * @return the sign of the difference, or null after an error
     */
    Integer compare(TemporalDuration first, TemporalDuration second) {
        boolean instants = timeZoneId != null && (first.hasAnyDateUnits() || second.hasAnyDateUnits());
        BigInteger firstEnd = instants ? end(first) : length(first);
        BigInteger secondEnd = firstEnd == null ? null : instants ? end(second) : length(second);
        return secondEnd == null ? null : firstEnd.compareTo(secondEnd);
    }

    /** DifferenceISODateTime and DifferenceZonedDateTime: the time from the start to an end. */
    private Difference difference(BigInteger endNanoseconds, TemporalUnit largestUnit) {
        IsoDateTime end = toDateTime(endNanoseconds);
        TemporalUnit dateUnit = largestUnit.isDateUnit() ? largestUnit : TemporalUnit.DAY;
        BigInteger time = BigInteger.valueOf(end.time().totalNanoseconds() - start.time().totalNanoseconds());
        IsoDate endDate = end.date();
        if (timeZoneId == null) {
            int timeSign = time.signum();
            if (timeSign == Integer.signum(start.date().compareTo(endDate))) {
                endDate = endDate.addDays(timeSign);
                time = time.subtract(DAY_NANOSECONDS.multiply(BigInteger.valueOf(timeSign)));
            }
        } else {
            int sign = endNanoseconds.compareTo(startNanoseconds) < 0 ? -1 : 1;
            if (start.date().equals(endDate)) {
                return new Difference(TemporalDurationDateWeek.ZERO, endNanoseconds.subtract(startNanoseconds));
            }
            // The last day can be cut short by the time of day, and by a change of the offset.
            int correction = time.signum() == -sign ? 1 : 0;
            while (true) {
                endDate = end.date().addDays(-correction * sign);
                BigInteger dayNanoseconds = toNanoseconds(start.withDate(endDate));
                if (dayNanoseconds == null) {
                    return null;
                }
                time = endNanoseconds.subtract(dayNanoseconds);
                if (time.signum() != -sign) {
                    break;
                }
                correction++;
            }
        }
        TemporalDurationDateWeek date = TemporalDurationDateWeek.calendarDateUntil(start.date(), endDate, calendar,
                dateUnit);
        if (!largestUnit.isDateUnit()) {
            time = time.add(DAY_NANOSECONDS.multiply(BigInteger.valueOf(date.days())));
            date = TemporalDurationDateWeek.ZERO;
        }
        return new Difference(date, time);
    }

    /** The end of a duration: AddZonedDateTime, or the same without a time zone, where each day has 24 hours. */
    private BigInteger end(TemporalDuration duration) {
        BigInteger end = startNanoseconds;
        if (timeZoneId != null) {
            if (duration.hasAnyDateUnits()) {
                end = nanosecondsAfter(new TemporalDurationDateWeek(duration.years(), duration.months(),
                        duration.weeks(), duration.days()));
                if (end == null) {
                    return null;
                }
            }
            end = end.add(duration.timeNanoseconds());
            return TemporalUtils.isValidEpochNanoseconds(end) ? end : outOfRange();
        }
        BigInteger[] days = duration.dayTimeNanoseconds().divideAndRemainder(DAY_NANOSECONDS);
        IsoDateTime date = add(new TemporalDurationDateWeek(duration.years(), duration.months(), duration.weeks(),
                days[0].longValue()));
        return date == null ? null : toNanoseconds(date).add(days[1]);
    }

    private boolean isOutOfRange(BigInteger nanoseconds) {
        return nanoseconds.abs().compareTo(LIMIT_NANOSECONDS) >= 0;
    }

    /** The length of a duration where each day has 24 hours; DateDurationDays for its other units. */
    private BigInteger length(TemporalDuration duration) {
        long days = duration.days();
        if (duration.hasCalendarUnits()) {
            IsoDateTime later = add(
                    new TemporalDurationDateWeek(duration.years(), duration.months(), duration.weeks(), 0));
            if (later == null) {
                return null;
            }
            days += later.date().toEpochDay() - start.date().toEpochDay();
        }
        BigInteger length = DAY_NANOSECONDS.multiply(BigInteger.valueOf(days)).add(duration.timeNanoseconds());
        return length.abs().compareTo(TemporalConstants.MAX_ABSOLUTE_TIME_NANOSECONDS) > 0
                ? TemporalError.INVALID_DURATION.reject(context)
                : length;
    }

    private BigInteger nanosecondsAfter(TemporalDurationDateWeek duration) {
        IsoDateTime date = add(duration);
        return date == null ? null : toNanoseconds(date);
    }

    /** NudgeToCalendarUnit: round to years, months, weeks or days that begin at the start. */
    private Rounded nudgeToCalendarUnit(int sign, Difference difference, BigInteger endNanoseconds, TemporalUnit unit,
            long increment, TemporalRoundingMode mode) {
        Window window = window(sign, difference, unit, increment, false);
        boolean shifted = window != null && !window.contains(endNanoseconds);
        if (shifted) {
            window = window(sign, difference, unit, increment, true);
        }
        if (window == null) {
            return null;
        }
        BigInteger progress = endNanoseconds.subtract(window.startNanoseconds());
        BigInteger length = window.endNanoseconds().subtract(window.startNanoseconds());
        // An exact duration stays, even if the next one ends at the same time because its last day was skipped.
        boolean roundsUp = progress.signum() != 0 && progress.equals(length);
        if (!roundsUp && progress.signum() != 0) {
            int comparison = progress.abs().shiftLeft(1).compareTo(length.abs());
            boolean even = Math.abs(window.start()) / increment % 2 == 0;
            TemporalUnsignedRoundingMode unsignedMode = mode.toUnsigned(TemporalSign.fromSignum(sign));
            roundsUp = unsignedMode.getRoundedUnit(0, 1, comparison, even) == 1;
        }
        return roundsUp
                ? new Rounded(window.endDuration(), BigInteger.ZERO, window.endNanoseconds(), true)
                : new Rounded(window.startDuration(), BigInteger.ZERO, window.startNanoseconds(), shifted);
    }

    /** NudgeToDayOrTime: round to units of a fixed length, where each day has 24 hours. */
    private Rounded nudgeToDayOrTime(Difference difference, BigInteger endNanoseconds, TemporalUnit largestUnit,
            TemporalUnit unit, long increment, TemporalRoundingMode mode) {
        BigInteger time = difference.time().add(DAY_NANOSECONDS.multiply(BigInteger.valueOf(difference.date().days())));
        BigInteger rounded = roundTime(time, unit, increment, mode);
        long roundedDays = rounded.divide(DAY_NANOSECONDS).longValue();
        long dayDelta = roundedDays - time.divide(DAY_NANOSECONDS).longValue();
        boolean expanded = Long.signum(dayDelta) == time.signum();
        BigInteger nanoseconds = endNanoseconds.add(rounded.subtract(time));
        if (!largestUnit.isDateUnit()) {
            return new Rounded(difference.date().adjust(0, null, null), rounded, nanoseconds, expanded);
        }
        return new Rounded(difference.date().adjust(roundedDays, null, null),
                rounded.subtract(DAY_NANOSECONDS.multiply(BigInteger.valueOf(roundedDays))), nanoseconds, expanded);
    }

    /** NudgeToZonedTime: round the time of the last day, which does not have to have 24 hours. */
    private Rounded nudgeToZonedTime(int sign, Difference difference, TemporalUnit unit, long increment,
            TemporalRoundingMode mode) {
        IsoDateTime day = add(difference.date());
        BigInteger dayStart = day == null ? null : toNanoseconds(day);
        BigInteger dayEnd = dayStart == null ? null : toNanoseconds(day.withDate(day.date().addDays(sign)));
        if (dayEnd == null) {
            return null;
        }
        BigInteger rounded = roundTime(difference.time(), unit, increment, mode);
        BigInteger beyondDay = rounded.subtract(dayEnd.subtract(dayStart));
        if (beyondDay.signum() == -sign) {
            return new Rounded(difference.date(), rounded, dayStart.add(rounded), false);
        }
        rounded = roundTime(beyondDay, unit, increment, mode);
        return new Rounded(difference.date().adjust(difference.date().days() + sign, null, null), rounded,
                dayEnd.add(rounded), true);
    }

    private <T> T outOfRange() {
        return TemporalError.INSTANT_OUT_OF_RANGE.reject(context);
    }

    /** RoundRelativeDuration: round the time from the start to an end. */
    private TemporalDuration round(Difference difference, BigInteger end, TemporalUnit largestUnit,
            TemporalUnit smallestUnit, long increment, TemporalRoundingMode mode) {
        int sign = difference.sign() < 0 ? -1 : 1;
        Rounded rounded;
        if (smallestUnit.requiresRelativeTo() || smallestUnit == TemporalUnit.DAY && timeZoneId != null) {
            rounded = nudgeToCalendarUnit(sign, difference, end, smallestUnit, increment, mode);
        } else if (timeZoneId != null) {
            rounded = nudgeToZonedTime(sign, difference, smallestUnit, increment, mode);
        } else {
            rounded = nudgeToDayOrTime(difference, end, largestUnit, smallestUnit, increment, mode);
        }
        if (rounded != null && rounded.expanded() && smallestUnit != TemporalUnit.WEEK) {
            rounded = bubble(sign, rounded, largestUnit, smallestUnit.isDateUnit() ? smallestUnit : TemporalUnit.DAY);
        }
        return rounded == null ? null : toDuration(rounded.date(), rounded.time(), largestUnit);
    }

    /**
     * Balance and round a duration that begins at the start.
     *
     * @param duration
     *            the duration
     * @param largestUnit
     *            the largest unit of the result
     * @param smallestUnit
     *            the unit to round to
     * @param increment
     *            the number of these units to round to
     * @param mode
     *            the rounding mode
     * @return the result
     */
    TemporalDuration round(TemporalDuration duration, TemporalUnit largestUnit, TemporalUnit smallestUnit,
            long increment, TemporalRoundingMode mode) {
        BigInteger end = end(duration);
        return end == null ? null : until(end, largestUnit, smallestUnit, increment, mode);
    }

    private IsoDateTime toDateTime(BigInteger nanoseconds) {
        return timeZoneId == null
                ? IsoDateTime.createByEpochNanoseconds(nanoseconds)
                : IsoDateTime.createFromEpochNanosecondsAndTimeZoneId(nanoseconds, timeZoneId);
    }

    /** TemporalDurationFromInternal: write the time in units up to the largest one. */
    private TemporalDuration toDuration(TemporalDurationDateWeek date, BigInteger time, TemporalUnit largestUnit) {
        if (!largestUnit.isDateUnit()) {
            return TemporalDuration.createBalance(time, largestUnit);
        }
        TemporalDuration balanced = TemporalDuration.createBalance(time,
                timeZoneId == null ? TemporalUnit.DAY : TemporalUnit.HOUR);
        return new TemporalDuration(date.years(), date.months(), date.weeks(), date.days() + balanced.days(),
                balanced.hours(), balanced.minutes(), balanced.seconds(), balanced.milliseconds(),
                balanced.microseconds(), balanced.nanoseconds());
    }

    /** GetEpochNanosecondsFor, or GetUTCEpochNanoseconds without a time zone. */
    private BigInteger toNanoseconds(IsoDateTime dateTime) {
        if (timeZoneId == null) {
            return toUtcNanoseconds(dateTime);
        }
        try {
            BigInteger nanoseconds = dateTime.toEpochNanoseconds(timeZoneId);
            return TemporalUtils.isValidEpochNanoseconds(nanoseconds) ? nanoseconds : outOfRange();
        } catch (DateTimeException ignored) {
            // The offset of a time that Java cannot represent.
            return outOfRange();
        }
    }

    /**
     * The length of a duration that begins at the start, in a unit.
     *
     * @param duration
     *            the duration
     * @param unit
     *            the unit
     * @return the length with its fraction, or null after an error
     */
    Double total(TemporalDuration duration, TemporalUnit unit) {
        BigInteger end = end(duration);
        if (end == null) {
            return null;
        }
        if (timeZoneId == null) {
            if (end.equals(startNanoseconds)) {
                return 0D;
            }
            if (isOutOfRange(startNanoseconds) || isOutOfRange(end)) {
                return TemporalError.DATE_TIME_LIMITS.reject(context);
            }
        } else if (!unit.isDateUnit()) {
            return TemporalDurationArithmetic.divide(end.subtract(startNanoseconds), unit.fixedNanoseconds());
        }
        Difference difference = difference(end, unit);
        if (difference == null) {
            return null;
        }
        if (unit.isTimeUnit() || unit == TemporalUnit.DAY && timeZoneId == null) {
            BigInteger time = difference.time()
                    .add(DAY_NANOSECONDS.multiply(BigInteger.valueOf(difference.date().days())));
            return TemporalDurationArithmetic.divide(time, unit.fixedNanoseconds());
        }
        int sign = difference.sign() < 0 ? -1 : 1;
        Window window = window(sign, difference, unit, 1, false);
        if (window != null && !window.contains(end)) {
            window = window(sign, difference, unit, 1, true);
        }
        if (window == null) {
            return null;
        }
        BigInteger progress = end.subtract(window.startNanoseconds()).multiply(BigInteger.valueOf(sign));
        if (progress.signum() == 0) {
            return (double) window.start();
        }
        BigInteger length = window.endNanoseconds().subtract(window.startNanoseconds());
        return TemporalDurationArithmetic.divide(length.multiply(BigInteger.valueOf(window.start())).add(progress),
                length);
    }

    /**
     * The duration from the start to an end: DifferencePlainDateTimeWithRounding and
     * DifferenceZonedDateTimeWithRounding.
     *
     * @param end
     *            the end as an instant, in UTC without a time zone
     * @param largestUnit
     *            the largest unit of the result
     * @param smallestUnit
     *            the unit to round to
     * @param increment
     *            the number of these units to round to
     * @param mode
     *            the rounding mode
     * @return the duration
     */
    private TemporalDuration until(BigInteger end, TemporalUnit largestUnit, TemporalUnit smallestUnit, long increment,
            TemporalRoundingMode mode) {
        if (timeZoneId == null) {
            if (end.equals(startNanoseconds)) {
                return TemporalDuration.ZERO;
            }
            if (isOutOfRange(startNanoseconds) || isOutOfRange(end)) {
                return TemporalError.DATE_TIME_OUT_OF_RANGE.reject(context);
            }
        } else if (!largestUnit.isDateUnit()) {
            return TemporalDuration.createBalance(
                    roundTime(end.subtract(startNanoseconds), smallestUnit, increment, mode), largestUnit);
        }
        Difference difference = difference(end, largestUnit);
        if (difference == null) {
            return null;
        }
        if (smallestUnit == TemporalUnit.NANOSECOND && increment == 1) {
            return toDuration(difference.date(), difference.time(), largestUnit);
        }
        return round(difference, end, largestUnit, smallestUnit, increment, mode);
    }

    /**
     * The rounded duration from the start, which is the midnight of a day without a time zone, to another day.
     *
     * @param end
     *            the other day
     * @param settings
     *            the units and how to round
     * @return the duration
     */
    TemporalDuration untilDate(IsoDate end, TemporalDifferenceSettings settings) {
        TemporalUnit largestUnit = settings.largestUnit();
        return round(
                new Difference(TemporalDurationDateWeek.calendarDateUntil(start.date(), end, calendar, largestUnit),
                        BigInteger.ZERO),
                toUtcNanoseconds(end.atMidnight()), largestUnit, settings.smallestUnit(), settings.roundingIncrement(),
                settings.roundingMode());
    }

    /** The duration from the start, which is the midnight of a day without a time zone, to another day. */
    TemporalDuration untilDate(IsoDate end, TemporalUnit largestUnit) {
        return toDuration(TemporalDurationDateWeek.calendarDateUntil(start.date(), end, calendar, largestUnit),
                BigInteger.ZERO, largestUnit);
    }

    /**
     * The duration from the start to a time without a time zone.
     *
     * @param end
     *            the end
     * @param largestUnit
     *            the largest unit of the result
     * @param smallestUnit
     *            the unit to round to
     * @param increment
     *            the number of these units to round to
     * @param mode
     *            the rounding mode
     * @return the duration
     */
    TemporalDuration untilDateTime(IsoDateTime end, TemporalUnit largestUnit, TemporalUnit smallestUnit, long increment,
            TemporalRoundingMode mode) {
        return untilInstant(toUtcNanoseconds(end), largestUnit, smallestUnit, increment, mode);
    }

    /**
     * The duration from the start to an instant.
     *
     * @param end
     *            the end
     * @param largestUnit
     *            the largest unit of the result
     * @param smallestUnit
     *            the unit to round to
     * @param increment
     *            the number of these units to round to
     * @param mode
     *            the rounding mode
     * @return the duration
     */
    TemporalDuration untilInstant(BigInteger end, TemporalUnit largestUnit, TemporalUnit smallestUnit, long increment,
            TemporalRoundingMode mode) {
        if (end.equals(startNanoseconds)) {
            return TemporalDuration.ZERO;
        }
        return until(end, largestUnit, smallestUnit, increment, mode);
    }

    /** ComputeNudgeWindow: the two durations that a duration is between, of which rounding picks one. */
    private Window window(int sign, Difference difference, TemporalUnit unit, long increment, boolean shift) {
        TemporalDurationDateWeek date = difference.date();
        long value = switch (unit) {
            case YEAR -> date.years();
            case MONTH -> date.months();
            case WEEK -> date.weeks() + date.days() / 7;
            default -> date.days();
        };
        long first = TemporalRoundingMode.TRUNC.roundNumberToIncrement(value, increment)
                + (shift ? increment * sign : 0);
        long last = first + increment * sign;
        TemporalDurationDateWeek[] durations = new TemporalDurationDateWeek[2];
        for (int index = 0; index < 2; index++) {
            long count = index == 0 ? first : last;
            durations[index] = switch (unit) {
                case YEAR -> new TemporalDurationDateWeek(count, 0, 0, 0);
                case MONTH -> date.adjust(0, 0L, count);
                case WEEK -> date.adjust(0, count, null);
                default -> date.adjust(count, null, null);
            };
        }
        // The start can be the second of two instants with the same local time.
        BigInteger firstNanoseconds = durations[0].sign() == 0 ? startNanoseconds : nanosecondsAfter(durations[0]);
        BigInteger lastNanoseconds = firstNanoseconds == null ? null : nanosecondsAfter(durations[1]);
        return lastNanoseconds == null
                ? null
                : new Window(first, durations[0], durations[1], firstNanoseconds, lastNanoseconds);
    }

    /**
     * The start is an instant in a time zone.
     *
     * @param context
     *            the context
     * @param nanoseconds
     *            the instant
     * @param timeZoneId
     *            the time zone
     * @param calendar
     *            the calendar
     * @return the durations from the start
     */
    static TemporalRelativeDuration from(JSContext context, BigInteger nanoseconds, String timeZoneId,
            TemporalCalendarId calendar) {
        return new TemporalRelativeDuration(context,
                IsoDateTime.createFromEpochNanosecondsAndTimeZoneId(nanoseconds, timeZoneId), nanoseconds, timeZoneId,
                calendar);
    }

    /**
     * The start is a time without a time zone.
     *
     * @param context
     *            the context
     * @param start
     *            the start
     * @param calendar
     *            the calendar
     * @return the durations from the start
     */
    static TemporalRelativeDuration from(JSContext context, IsoDateTime start, TemporalCalendarId calendar) {
        return new TemporalRelativeDuration(context, start, toUtcNanoseconds(start), null, calendar);
    }

    private static BigInteger roundTime(BigInteger time, TemporalUnit unit, long increment, TemporalRoundingMode mode) {
        return mode.roundBigIntegerToIncrementSigned(time,
                unit.fixedNanoseconds().multiply(BigInteger.valueOf(increment)));
    }

    private static BigInteger toUtcNanoseconds(IsoDateTime dateTime) {
        return TemporalTimeZone.utcDateTimeToEpochNanoseconds(dateTime.date(), dateTime.time(), 0);
    }

    /** A duration in years, months, weeks and days with the rest in nanoseconds. */
    private record Difference(TemporalDurationDateWeek date, BigInteger time) {
        int sign() {
            return date.sign() == 0 ? time.signum() : date.sign();
        }
    }

    /**
     * A rounded duration.
     *
     * @param nanoseconds
     *            its end
     * @param expanded
     *            whether it was rounded up, so that a larger unit can be complete
     */
    private record Rounded(TemporalDurationDateWeek date, BigInteger time, BigInteger nanoseconds, boolean expanded) {
    }

    /** Two durations with their ends, and the number of units of the first one. */
    private record Window(long start, TemporalDurationDateWeek startDuration, TemporalDurationDateWeek endDuration,
            BigInteger startNanoseconds, BigInteger endNanoseconds) {
        boolean contains(BigInteger nanoseconds) {
            return nanoseconds.compareTo(startNanoseconds.min(endNanoseconds)) >= 0
                    && nanoseconds.compareTo(startNanoseconds.max(endNanoseconds)) <= 0;
        }
    }
}
