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

import com.caoccao.qjs4j.core.temporal.duration.TemporalTimeAddResult;
import com.caoccao.qjs4j.core.temporal.format.TemporalDurationToStringOptions;
import com.caoccao.qjs4j.core.temporal.iso.IsoDateTimeFormat;

import java.math.BigInteger;

/**
 * Internal data type representing a Temporal.Duration's component fields. All are integers. A duration can have more
 * microseconds and nanoseconds than fit into 64 bits, but like all fields only as many as a number can represent.
 */
public record TemporalDuration(long years, long months, long weeks, long days, long hours, long minutes, long seconds,
        long milliseconds, double microseconds, double nanoseconds) {
    public static final TemporalDuration ZERO = new TemporalDuration(0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    private static final long FLOAT64_SAFE_INTEGER_MAX = 9_007_199_254_740_991L;

    /** A duration has no negative zeros. */
    public TemporalDuration {
        microseconds += 0.0;
        nanoseconds += 0.0;
    }

    public static TemporalDuration createBalance(BigInteger totalNanoseconds, TemporalUnit largestUnit) {
        long factor = largestUnit.getNanosecondFactor();
        if (factor <= 1) {
            return new TemporalDuration(0, 0, 0, 0, 0, 0, 0, 0, 0, totalNanoseconds.doubleValue());
        }
        if (largestUnit == TemporalUnit.MICROSECOND) {
            BigInteger[] parts = totalNanoseconds.divideAndRemainder(TemporalConstants.BI_MICROSECOND_NANOSECONDS);
            return new TemporalDuration(0, 0, 0, 0, 0, 0, 0, 0, parts[0].doubleValue(), parts[1].doubleValue());
        }
        long whole;
        long remainder;
        if (totalNanoseconds.bitLength() <= 63) {
            long total = totalNanoseconds.longValue();
            whole = total / factor;
            remainder = total % factor;
        } else {
            BigInteger[] parts = totalNanoseconds.divideAndRemainder(BigInteger.valueOf(factor));
            whole = parts[0].longValue();
            remainder = parts[1].longValue();
        }

        // The signed remainder is smaller than a day, even when the largest component exceeds a long.
        long days = largestUnit == TemporalUnit.DAY ? whole : 0;
        long hours = largestUnit == TemporalUnit.HOUR ? whole : remainder / TemporalConstants.HOUR_NANOSECONDS;
        long minutes = largestUnit == TemporalUnit.MINUTE
                ? whole
                : remainder / TemporalConstants.MINUTE_NANOSECONDS % 60;
        long seconds = largestUnit == TemporalUnit.SECOND
                ? whole
                : remainder / TemporalConstants.SECOND_NANOSECONDS % 60;
        long milliseconds = largestUnit == TemporalUnit.MILLISECOND
                ? whole
                : remainder / TemporalConstants.MILLISECOND_NANOSECONDS % 1000;
        long microseconds = remainder / TemporalConstants.MICROSECOND_NANOSECONDS % 1000;
        long nanoseconds = remainder % 1000;
        return new TemporalDuration(0, 0, 0, days, hours, minutes, seconds, milliseconds, microseconds, nanoseconds);
    }

    private static boolean isCalendarUnitInRange(long value) {
        return value >= -TemporalConstants.CALENDAR_UNIT_MAX && value <= TemporalConstants.CALENDAR_UNIT_MAX;
    }

    public static boolean isDurationRecordTimeRangeValid(TemporalDuration durationRecord) {
        BigInteger totalNanoseconds = durationRecord.dayTimeNanoseconds();
        return totalNanoseconds.abs().compareTo(TemporalConstants.MAX_ABSOLUTE_TIME_NANOSECONDS) <= 0;
    }

    private static boolean isFloat64RepresentableLong(long value) {
        if (value >= -FLOAT64_SAFE_INTEGER_MAX && value <= FLOAT64_SAFE_INTEGER_MAX) {
            return true;
        } else {
            return (long) ((double) value) == value;
        }
    }

    public TemporalDuration abs() {
        return new TemporalDuration(Math.abs(years), Math.abs(months), Math.abs(weeks), Math.abs(days), Math.abs(hours),
                Math.abs(minutes), Math.abs(seconds), Math.abs(milliseconds), Math.abs(microseconds),
                Math.abs(nanoseconds));
    }

    /**
     * Adds this duration's time components to the given IsoTime, returning the new time and day carry. Mirrors Rust's
     * TimeDuration.addToTime().
     * <p>
     * Fast path: pure {@code long} arithmetic via {@link Math#addExact}; falls back to BigInteger on overflow.
     *
     * @return result with normalized time and day overflow, or null on overflow
     */
    public TemporalTimeAddResult addToTime(IsoTime time) {
        // Fast path: long arithmetic (covers virtually all real-world durations).
        try {
            long durationNanoseconds = timeNanosecondsLong();
            long totalNanoseconds = Math.addExact(time.totalNanoseconds(), durationNanoseconds);
            long dayCarry = Math.floorDiv(totalNanoseconds, TemporalConstants.DAY_NANOSECONDS);
            long remainder = Math.floorMod(totalNanoseconds, TemporalConstants.DAY_NANOSECONDS);
            return new TemporalTimeAddResult(IsoTime.createFromNanoseconds(remainder), dayCarry);
        } catch (ArithmeticException overflow) {
            // Fallback: BigInteger path for extreme durations that exceed long range.
        }

        BigInteger durationTimeNanoseconds = timeNanoseconds();
        BigInteger totalNanoseconds = BigInteger.valueOf(time.totalNanoseconds()).add(durationTimeNanoseconds);
        BigInteger[] dayAndRemainder = totalNanoseconds.divideAndRemainder(TemporalConstants.BI_DAY_NANOSECONDS);
        BigInteger dayCarryBig = dayAndRemainder[0];
        BigInteger remainder = dayAndRemainder[1];
        if (remainder.signum() < 0) {
            remainder = remainder.add(TemporalConstants.BI_DAY_NANOSECONDS);
            dayCarryBig = dayCarryBig.subtract(BigInteger.ONE);
        }
        try {
            long dayCarry = TemporalUtils.longValueExact(dayCarryBig);
            IsoTime normalizedTime = IsoTime.createFromNanoseconds(remainder.longValue());
            return new TemporalTimeAddResult(normalizedTime, dayCarry);
        } catch (ArithmeticException e) {
            return null;
        }
    }

    /**
     * Returns total nanoseconds for days through nanoseconds. Fast path uses {@code long} arithmetic; falls back to
     * BigInteger on overflow.
     */
    public BigInteger dayTimeNanoseconds() {
        try {
            long dayTimeLong = Math.addExact(Math.multiplyExact(days, TemporalConstants.DAY_NANOSECONDS),
                    timeNanosecondsLong());
            return BigInteger.valueOf(dayTimeLong);
        } catch (ArithmeticException overflow) {
            return BigInteger.valueOf(days).multiply(TemporalConstants.BI_DAY_NANOSECONDS).add(timeNanosecondsSlow());
        }
    }

    public String formatWithPrecision(TemporalDurationToStringOptions options) {
        return options.precisionAuto() ? toString() : formatDuration(options.fractionalSecondDigits(), sign() < 0);
    }

    public boolean hasAnyDateUnits() {
        return years != 0 || months != 0 || weeks != 0 || days != 0;
    }

    public boolean hasCalendarUnits() {
        return years != 0 || months != 0 || weeks != 0;
    }

    public boolean hasTimeUnits() {
        return hours != 0 || minutes != 0 || seconds != 0 || milliseconds != 0 || microseconds != 0 || nanoseconds != 0;
    }

    public boolean isBlank() {
        return years == 0 && months == 0 && weeks == 0 && days == 0 && hours == 0 && minutes == 0 && seconds == 0
                && milliseconds == 0 && microseconds == 0 && nanoseconds == 0;
    }

    /** Whether a duration can have this many years, months and weeks, and this much time (IsValidDuration). */
    public boolean isInRange() {
        return isCalendarUnitInRange(years) && isCalendarUnitInRange(months) && isCalendarUnitInRange(weeks)
                && isDurationRecordTimeRangeValid(this);
    }

    public boolean isValid() {
        // All non-zero fields must have the same sign
        boolean hasPositive = years > 0 || months > 0 || weeks > 0 || days > 0 || hours > 0 || minutes > 0
                || seconds > 0 || milliseconds > 0 || microseconds > 0 || nanoseconds > 0;
        boolean hasNegative = years < 0 || months < 0 || weeks < 0 || days < 0 || hours < 0 || minutes < 0
                || seconds < 0 || milliseconds < 0 || microseconds < 0 || nanoseconds < 0;
        return !hasPositive || !hasNegative;
    }

    public TemporalUnit largestDayTimeUnit() {
        return largestDayTimeUnit(TemporalUnit.SECOND);
    }

    public TemporalUnit largestUnitOfDuration() {
        if (years != 0L) {
            return TemporalUnit.YEAR;
        } else if (months != 0L) {
            return TemporalUnit.MONTH;
        } else if (weeks != 0L) {
            return TemporalUnit.WEEK;
        }
        return largestDayTimeUnit(TemporalUnit.NANOSECOND);
    }

    public TemporalDuration negated() {
        return new TemporalDuration(-years, -months, -weeks, -days, -hours, -minutes, -seconds, -milliseconds,
                -microseconds, -nanoseconds);
    }

    public TemporalDuration normalizeFloat64RepresentableFields() {
        boolean allFieldsAlreadyRepresentable = isFloat64RepresentableLong(years) && isFloat64RepresentableLong(months)
                && isFloat64RepresentableLong(weeks) && isFloat64RepresentableLong(days)
                && isFloat64RepresentableLong(hours) && isFloat64RepresentableLong(minutes)
                && isFloat64RepresentableLong(seconds) && isFloat64RepresentableLong(milliseconds);
        if (allFieldsAlreadyRepresentable) {
            return this;
        }

        return new TemporalDuration((long) ((double) years), (long) ((double) months), (long) ((double) weeks),
                (long) ((double) days), (long) ((double) hours), (long) ((double) minutes), (long) ((double) seconds),
                (long) ((double) milliseconds), microseconds, nanoseconds);
    }

    public int sign() {
        if (years > 0 || months > 0 || weeks > 0 || days > 0 || hours > 0 || minutes > 0 || seconds > 0
                || milliseconds > 0 || microseconds > 0 || nanoseconds > 0) {
            return 1;
        }
        if (years < 0 || months < 0 || weeks < 0 || days < 0 || hours < 0 || minutes < 0 || seconds < 0
                || milliseconds < 0 || microseconds < 0 || nanoseconds < 0) {
            return -1;
        }
        return 0;
    }

    /**
     * Returns total nanoseconds for hours through nanoseconds (excluding days). Fast path uses {@code long} arithmetic;
     * falls back to BigInteger on overflow.
     */
    public BigInteger timeNanoseconds() {
        try {
            return BigInteger.valueOf(timeNanosecondsLong());
        } catch (ArithmeticException overflow) {
            return timeNanosecondsSlow();
        }
    }

    /**
     * Fast-path time nanosecond computation using {@code long} arithmetic. Throws {@link ArithmeticException} if the
     * result exceeds long range.
     */
    private long timeNanosecondsLong() {
        long total = Math.multiplyExact(hours, TemporalConstants.HOUR_NANOSECONDS);
        total = Math.addExact(total, Math.multiplyExact(minutes, TemporalConstants.MINUTE_NANOSECONDS));
        total = Math.addExact(total, Math.multiplyExact(seconds, TemporalConstants.SECOND_NANOSECONDS));
        total = Math.addExact(total, Math.multiplyExact(milliseconds, TemporalConstants.MILLISECOND_NANOSECONDS));
        total = Math.addExact(total,
                Math.multiplyExact(toLongExact(microseconds), TemporalConstants.MICROSECOND_NANOSECONDS));
        total = Math.addExact(total, toLongExact(nanoseconds));
        return total;
    }

    /**
     * Slow-path time nanosecond computation using BigInteger arithmetic. Handles values that exceed long range.
     */
    private BigInteger timeNanosecondsSlow() {
        return BigInteger.valueOf(hours).multiply(TemporalConstants.BI_HOUR_NANOSECONDS)
                .add(BigInteger.valueOf(minutes).multiply(TemporalConstants.BI_MINUTE_NANOSECONDS))
                .add(BigInteger.valueOf(seconds).multiply(TemporalConstants.BI_SECOND_NANOSECONDS))
                .add(BigInteger.valueOf(milliseconds).multiply(TemporalConstants.BI_MILLISECOND_NANOSECONDS))
                .add(TemporalUtils.toBigIntegerFromIntegralDouble(microseconds)
                        .multiply(TemporalConstants.BI_MICROSECOND_NANOSECONDS))
                .add(TemporalUtils.toBigIntegerFromIntegralDouble(nanoseconds));
    }

    @Override
    public String toString() {
        return formatDuration(-1, years < 0 || months < 0 || weeks < 0 || days < 0 || hours < 0 || minutes < 0
                || seconds < 0 || milliseconds < 0 || microseconds < 0 || nanoseconds < 0);
    }

    /** Components in constructor argument order, from years through nanoseconds. */
    public double[] toComponents() {
        return new double[]{years, months, weeks, days, hours, minutes, seconds, milliseconds, microseconds,
                nanoseconds};
    }

    /**
     * The duration with these components in constructor argument order. All but the last two have to fit into 64 bits.
     */
    public static TemporalDuration fromComponents(double[] components) {
        return new TemporalDuration((long) components[0], (long) components[1], (long) components[2],
                (long) components[3], (long) components[4], (long) components[5], (long) components[6],
                (long) components[7], components[8], components[9]);
    }

    private String formatDuration(int fractionalDigits, boolean negative) {
        StringBuilder result = new StringBuilder();
        if (negative) {
            result.append('-');
        }
        result.append('P');
        appendMagnitude(result, years, 'Y');
        appendMagnitude(result, months, 'M');
        appendMagnitude(result, weeks, 'W');
        appendMagnitude(result, days, 'D');

        BigInteger secondsValue = BigInteger.valueOf(seconds).abs();
        BigInteger millisecondsValue = BigInteger.valueOf(milliseconds).abs();
        BigInteger microsecondsValue = TemporalUtils.toBigIntegerFromIntegralDouble(microseconds).abs();
        BigInteger nanosecondsValue = TemporalUtils.toBigIntegerFromIntegralDouble(nanoseconds).abs();

        BigInteger totalSubsecondNanoseconds = millisecondsValue.multiply(TemporalConstants.BI_MILLISECOND_NANOSECONDS)
                .add(microsecondsValue.multiply(TemporalConstants.BI_MICROSECOND_NANOSECONDS)).add(nanosecondsValue);
        BigInteger[] secondCarryAndRemainder = totalSubsecondNanoseconds
                .divideAndRemainder(TemporalConstants.BI_SECOND_NANOSECONDS);
        BigInteger secondsWithCarry = secondsValue.add(secondCarryAndRemainder[0]);
        BigInteger subsecondNanosecondsRemainder = secondCarryAndRemainder[1];

        int nanos = subsecondNanosecondsRemainder.intValue();
        boolean showSeconds = fractionalDigits >= 0 || secondsWithCarry.signum() != 0 || nanos != 0;
        if (hours != 0 || minutes != 0 || showSeconds) {
            result.append('T');
            appendMagnitude(result, hours, 'H');
            appendMagnitude(result, minutes, 'M');
            if (showSeconds) {
                result.append(secondsWithCarry);
                IsoDateTimeFormat.appendFraction(result, nanos, fractionalDigits);
                result.append('S');
            }
        } else if (years == 0 && months == 0 && weeks == 0 && days == 0) {
            result.append("T0S");
        }
        return result.toString();
    }

    private static long toLongExact(double value) {
        if (Math.abs(value) >= Long.MAX_VALUE) {
            throw new ArithmeticException();
        }
        return (long) value;
    }

    private static void appendMagnitude(StringBuilder result, long value, char unit) {
        if (value == Long.MIN_VALUE) {
            result.append(BigInteger.valueOf(value).abs()).append(unit);
        } else if (value != 0) {
            result.append(Math.abs(value)).append(unit);
        }
    }

    private TemporalUnit largestDayTimeUnit(TemporalUnit fallback) {
        if (days != 0L) {
            return TemporalUnit.DAY;
        } else if (hours != 0L) {
            return TemporalUnit.HOUR;
        } else if (minutes != 0L) {
            return TemporalUnit.MINUTE;
        } else if (seconds != 0L) {
            return TemporalUnit.SECOND;
        } else if (milliseconds != 0L) {
            return TemporalUnit.MILLISECOND;
        } else if (microseconds != 0) {
            return TemporalUnit.MICROSECOND;
        } else if (nanoseconds != 0) {
            return TemporalUnit.NANOSECOND;
        } else {
            return fallback;
        }
    }

    public long wholeTimeDays() {
        try {
            return timeNanosecondsLong() / TemporalConstants.DAY_NANOSECONDS;
        } catch (ArithmeticException overflow) {
            return TemporalUtils.longValueExact(timeNanosecondsSlow().divide(TemporalConstants.BI_DAY_NANOSECONDS));
        }
    }
}
