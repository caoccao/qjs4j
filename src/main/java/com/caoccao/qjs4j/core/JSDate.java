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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.date.JSDateParser;
import com.caoccao.qjs4j.core.intl.date.DateZoneNames;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.Locale;

/**
 * Represents a JavaScript Date object. Stores the clipped epoch milliseconds like QuickJS.
 */
public final class JSDate extends JSObject {
    public static final int FIELD_DATE = 2;
    public static final int FIELD_DAY = 7;
    public static final int FIELD_HOURS = 3;
    public static final int FIELD_MILLISECONDS = 6;
    public static final int FIELD_MINUTES = 4;
    public static final int FIELD_MONTH = 1;
    public static final int FIELD_SECONDS = 5;
    public static final int FIELD_TIMEZONE_OFFSET = 8;
    public static final int FIELD_YEAR = 0;
    private static volatile JSNumber lastDateNow;
    public static final double MAX_TIME_VALUE = 8.64e15;
    private static final long MILLIS_PER_DAY = 86_400_000L;
    private static final int[] MONTH_DAYS = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    public static final String NAME = "Date";
    /** An entry of {@link #OFFSET_RANGES} is for 25 days, and the next ones follow. */
    private static final int OFFSET_RANGE_BITS = 31;
    /**
     * Times with the same offset of the local time zone, each at the place that its months have; see
     * {@link #offsetSecondsAt}. An entry never changes, so threads can share the array without synchronization.
     */
    private static final OffsetRange[] OFFSET_RANGES = new OffsetRange[256];
    private static final ZoneRules SYSTEM_ZONE_RULES = ZoneId.systemDefault().getRules();
    /**
     * The short zone name, such as "CET".
     */
    private static final DateTimeFormatter ZONE_NAME_SHORT_FORMATTER = DateTimeFormatter.ofPattern("z", Locale.ENGLISH);
    private double timeValue;

    public JSDate(JSContext context) {
        this(context, System.currentTimeMillis());
    }

    public JSDate(JSContext context, double timeValue) {
        super(context);
        this.timeValue = timeValue;
    }

    public JSDate(JSContext context, long timeValue) {
        this(context, (double) timeValue);
    }

    /**
     * Read a single component without materializing the nine fields used by formatters and setters. The weekday needs
     * only the epoch day, and the clock fields depend only on the time within that day. As in {@link #getDateFields},
     * the offset field is the local adjustment in whole minutes.
     */
    public double getDateField(int field, boolean isLocal) {
        if (Double.isNaN(timeValue)) {
            return Double.NaN;
        }
        long millis = (long) timeValue;
        int offsetSeconds = isLocal ? offsetSecondsAt(millis) : 0;
        millis += offsetSeconds * 1000L;
        return switch (field) {
            case FIELD_YEAR -> calendarDate(Math.floorDiv(millis, MILLIS_PER_DAY)).year;
            case FIELD_MONTH -> calendarDate(Math.floorDiv(millis, MILLIS_PER_DAY)).month;
            case FIELD_DATE -> calendarDate(Math.floorDiv(millis, MILLIS_PER_DAY)).day;
            case FIELD_DAY -> weekday(Math.floorDiv(millis, MILLIS_PER_DAY));
            case FIELD_HOURS -> mathMod(millis, MILLIS_PER_DAY) / 3_600_000;
            case FIELD_MINUTES -> mathMod(millis, 3_600_000) / 60_000;
            case FIELD_SECONDS -> mathMod(millis, 60_000) / 1000;
            case FIELD_MILLISECONDS -> mathMod(millis, 1000);
            case FIELD_TIMEZONE_OFFSET -> offsetSeconds / 60;
            default -> throw new IllegalArgumentException("Invalid date field " + field);
        };
    }

    public ZonedDateTime getLocalZonedDateTime() {
        if (!Double.isFinite(timeValue)) {
            return null;
        }
        return ZonedDateTime.ofInstant(Instant.ofEpochMilli((long) timeValue), ZoneId.systemDefault());
    }

    public double getTimeValue() {
        return timeValue;
    }

    public ZonedDateTime getZonedDateTime() {
        if (!Double.isFinite(timeValue)) {
            return null;
        }
        return ZonedDateTime.ofInstant(Instant.ofEpochMilli((long) timeValue), ZoneOffset.UTC);
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    public void setTimeValue(double timeValue) {
        this.timeValue = timeValue;
    }

    @Override
    public String toString() {
        ZonedDateTime zonedDateTime = getZonedDateTime();
        return zonedDateTime == null ? "JSDate[NaN]" : "JSDate[" + zonedDateTime + "]";
    }

    /**
     * Sample the clock on every call. The immutable number has no realm, so callers can share its box. Always return
     * the local snapshot, even if another thread publishes a different millisecond in the meantime.
     */
    public static JSNumber boxedDateNow() {
        long millis = dateNow();
        JSNumber result = lastDateNow;
        if (result == null || result.value() != millis) {
            result = JSNumber.of(millis);
            lastDateNow = result;
        }
        return result;
    }

    private static CalendarDate calendarDate(long days) {
        // Estimate from the mean Gregorian year (365.2425 days), then correct at year boundaries.
        long year = Math.floorDiv(days * 10_000, 3_652_425) + 1970;
        long remaining = days - daysFromYear(year);
        while (remaining < 0) {
            remaining += daysInYear(--year);
        }
        int yearLength = daysInYear(year);
        while (remaining >= yearLength) {
            remaining -= yearLength;
            yearLength = daysInYear(++year);
        }

        int month;
        for (month = 0; month < 11; month++) {
            int monthDays = MONTH_DAYS[month];
            if (month == 1) {
                monthDays += yearLength - 365;
            }
            if (remaining < monthDays) {
                break;
            }
            remaining -= monthDays;
        }
        return new CalendarDate(year, month, (int) remaining + 1);
    }

    private static long clampToLong(double value) {
        if (value < Long.MIN_VALUE) {
            return Long.MIN_VALUE;
        }
        if (value >= 0x1p63) {
            return Long.MAX_VALUE;
        }
        return (long) value;
    }

    public static JSValue create(JSContext context, JSValue... args) {
        final double timeValue;
        if (args.length == 0) {
            timeValue = dateNow();
        } else if (args.length == 1) {
            JSValue arg = args[0];
            if (arg instanceof JSDate date) {
                timeValue = timeClip(date.timeValue);
            } else if (arg instanceof JSNumber number) {
                timeValue = timeClip(number.value());
            } else {
                JSValue primitive = JSTypeConversions.toPrimitive(context, arg,
                        JSTypeConversions.PreferredType.DEFAULT);
                if (context.hasPendingException()) {
                    // The thrown value may be a primitive: casting it to JSObject failed inside the engine.
                    return context.getPendingException();
                }
                if (primitive instanceof JSString string) {
                    timeValue = parseDateString(string.value());
                } else {
                    timeValue = timeClip(JSTypeConversions.toDouble(context, primitive));
                }
            }
        } else {
            double[] fields = {0, 0, 1, 0, 0, 0, 0};
            int count = Math.min(args.length, 7);
            for (int i = 0; i < count; i++) {
                fields[i] = JSTypeConversions.toDouble(context, args[i]);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
            }
            timeValue = setDateFieldsChecked(fields, true);
        }
        return context.createJSDate(timeValue);
    }

    public static long dateNow() {
        return System.currentTimeMillis();
    }

    private static long daysFromYear(long year) {
        return 365L * (year - 1970) + Math.floorDiv(year - 1969, 4) - Math.floorDiv(year - 1901, 100)
                + Math.floorDiv(year - 1601, 400);
    }

    private static int daysInYear(long year) {
        return 365 + (year % 4 == 0 ? 1 : 0) - (year % 100 == 0 ? 1 : 0) + (year % 400 == 0 ? 1 : 0);
    }

    public static int getDateFields(double timeValue, double[] fields, boolean isLocal, boolean force) {
        long localTime;
        int timezone = 0;

        if (Double.isNaN(timeValue)) {
            if (!force) {
                return 0;
            }
            localTime = 0;
        } else {
            localTime = (long) timeValue;
            if (isLocal) {
                int offsetSeconds = offsetSecondsAt(localTime);
                timezone = offsetSeconds / 60;
                localTime += offsetSeconds * 1000L;
            }
        }

        long days = Math.floorDiv(localTime, MILLIS_PER_DAY);
        long timeInDay = mathMod(localTime, MILLIS_PER_DAY);
        int milliseconds = (int) (timeInDay % 1000);
        timeInDay = (timeInDay - milliseconds) / 1000;
        int seconds = (int) (timeInDay % 60);
        timeInDay = (timeInDay - seconds) / 60;
        int minutes = (int) (timeInDay % 60);
        int hour = (int) ((timeInDay - minutes) / 60);
        CalendarDate date = calendarDate(days);
        fields[FIELD_YEAR] = date.year;
        fields[FIELD_MONTH] = date.month;
        fields[FIELD_DATE] = date.day;
        fields[FIELD_HOURS] = hour;
        fields[FIELD_MINUTES] = minutes;
        fields[FIELD_SECONDS] = seconds;
        fields[FIELD_MILLISECONDS] = milliseconds;
        fields[FIELD_DAY] = weekday(days);
        fields[FIELD_TIMEZONE_OFFSET] = timezone;
        return 1;
    }

    /**
     * LocalTZA(t, false): the offset of a local wall-clock time, in seconds.
     * <p>
     * Looking the offset up with the wall-clock value taken as a UTC instant would give a time in the spring-forward
     * gap the offset after the transition and resolve a time in the autumn overlap to its second occurrence. The
     * specification and V8 use the offset before the transition in both cases, which is what
     * {@link ZoneRules#getOffset(LocalDateTime)} returns.
     *
     * @param zoneRules
     *            the time zone's rules
     * @param localMillis
     *            milliseconds since the epoch of the local date and time, read as if they were UTC
     * @return the zone's offset from UTC in effect at that wall-clock time
     */
    static int getLocalOffsetSeconds(ZoneRules zoneRules, long localMillis) {
        LocalDateTime localDateTime = LocalDateTime.ofEpochSecond(Math.floorDiv(localMillis, 1000L), 0, ZoneOffset.UTC);
        return zoneRules.getOffset(localDateTime).getTotalSeconds();
    }

    public static String getTimezoneName(long epochMillis, boolean longFormat) {
        ZoneId zone = ZoneId.systemDefault();
        Instant instant = Instant.ofEpochMilli(epochMillis);
        return longFormat
                ? DateZoneNames.currentName(zone, instant)
                : ZonedDateTime.ofInstant(instant, zone).format(ZONE_NAME_SHORT_FORMATTER);
    }

    /**
     * The local time zone's offset in whole minutes, the fraction of an offset with seconds dropped.
     *
     * @param epochMillis
     *            the time value
     * @return the offset in whole minutes
     * @deprecated use {@link #getTimezoneOffsetMinutes(long)}, which keeps the fraction that
     *             {@code Date.prototype.getTimezoneOffset} returns
     */
    @Deprecated
    public static int getTimezoneOffset(long epochMillis) {
        return (int) getTimezoneOffsetMinutes(epochMillis);
    }

    /**
     * Date.prototype.getTimezoneOffset: (t - LocalTime(t)) / msPerMinute, in minutes. An offset with seconds, such as a
     * local mean time, gives a fraction (Berlin before 1893: -53.46666666666667), as in V8.
     *
     * @param epochMillis
     *            the time value
     * @return the offset in minutes
     */
    public static double getTimezoneOffsetMinutes(long epochMillis) {
        return -offsetSecondsAt(epochMillis) / 60.0;
    }

    /**
     * MakeDate(MakeDay(year, month, date), MakeTime(hour, min, sec, ms)) without TimeClip.
     *
     * @param fields
     *            year, month (0-based), date, hours, minutes, seconds, milliseconds
     * @return the time value before clipping, or {@code NaN} when the year is out of range
     */
    public static double makeDate(double[] fields) {
        double year = fields[0];
        double month = fields[1];
        double date = fields[2];

        double yearMonth = year + Math.floor(month / 12);
        double monthNormalized = month % 12;
        if (monthNormalized < 0) {
            monthNormalized += 12;
        }

        if (yearMonth < -271_821 || yearMonth > 275_760) {
            return Double.NaN;
        }

        int yearNumber = (int) yearMonth;
        int monthIndex = (int) monthNormalized;

        long days = daysFromYear(yearNumber);
        for (int i = 0; i < monthIndex; i++) {
            days += MONTH_DAYS[i];
            if (i == 1) {
                days += daysInYear(yearNumber) - 365;
            }
        }

        double day = days + date - 1;

        double hours = fields[3];
        double minutes = fields[4];
        double seconds = fields[5];
        double millis = fields[6];

        double time = hours * 3_600_000;
        time += minutes * 60_000;
        time += seconds * 1_000;
        time += millis;

        double timeValue = day * MILLIS_PER_DAY + time;
        if (!Double.isFinite(timeValue)) {
            return Double.NaN;
        }
        return timeValue;
    }

    private static long mathMod(long dividend, long divisor) {
        long remainder = dividend % divisor;
        return remainder + (remainder < 0 ? divisor : 0);
    }

    /** Local mean time can include seconds. Round down to the epoch second containing the instant. */
    private static int offsetSecondsAt(long epochMillis) {
        // The dates of a program usually are close to each other. V8 has a cache of the same kind.
        int place = (int) (epochMillis >> OFFSET_RANGE_BITS) & OFFSET_RANGES.length - 1;
        OffsetRange range = OFFSET_RANGES[place];
        if (range == null || epochMillis < range.start || epochMillis >= range.end) {
            range = OffsetRange.of(SYSTEM_ZONE_RULES, epochMillis);
            OFFSET_RANGES[place] = range;
        }
        return range.seconds;
    }

    /**
     * Date.parse: the date time string format, then the legacy formats V8 accepts.
     *
     * @param input
     *            the string, or null
     * @return the time value, or {@code NaN}
     * @see JSDateParser
     */
    public static double parseDateString(String input) {
        if (input == null) {
            return Double.NaN;
        }
        return JSDateParser.parse(input);
    }

    public static double setDateFields(double[] fields, boolean isLocal) {
        double timeValue = makeDate(fields);
        if (Double.isNaN(timeValue)) {
            return Double.NaN;
        }

        if (isLocal) {
            timeValue -= getLocalOffsetSeconds(SYSTEM_ZONE_RULES, clampToLong(timeValue)) * 1000D;
        }

        return timeClip(timeValue);
    }

    public static double setDateFieldsChecked(double[] fields, boolean isLocal) {
        for (int i = 0; i < 7; i++) {
            double field = fields[i];
            if (!Double.isFinite(field)) {
                return Double.NaN;
            }
            fields[i] = trunc(field);
            if (i == 0 && fields[0] >= 0 && fields[0] < 100) {
                fields[0] += 1900;
            }
        }
        return setDateFields(fields, isLocal);
    }

    public static double timeClip(double timeValue) {
        if (timeValue >= -MAX_TIME_VALUE && timeValue <= MAX_TIME_VALUE) {
            return trunc(timeValue) + 0.0;
        }
        return Double.NaN;
    }

    public static double trunc(double value) {
        return value < 0 ? Math.ceil(value) : Math.floor(value);
    }

    private static long weekday(long days) {
        // The epoch was a Thursday.
        return mathMod(days + 4, 7);
    }

    private record CalendarDate(long year, int month, int day) {
    }

    /** {@code new Date} of now, a time value, a string, another date, or a year and a month. */
    public enum Construction implements JSNativeCallback.Pure {
        DATE;

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return create(context, args);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
            return arity == 1
                    ? context.createJSDate(timeClip(first))
                    : evaluate(context, receiver, arity, JSNumber.of(first), JSNumber.of(second));
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (arity == 0) {
                // A repeated call reads a later time, as if the first one had never happened.
                return context.createJSDate((double) dateNow());
            }
            if (arity == 1) {
                return first instanceof JSNumber || first instanceof JSString || first instanceof JSDate
                        ? create(context, first)
                        : null;
            }
            return arity == 2 && first instanceof JSNumber && second instanceof JSNumber
                    ? create(context, first, second)
                    : null;
        }
    }

    /**
     * Times between two transitions of a time zone.
     *
     * @param start
     *            the first of them in milliseconds
     * @param end
     *            the first one after them
     */
    record OffsetRange(long start, long end, int seconds) {
        /** A Java caller can ask for a time that no script has, next to the ends of the range of a long. */
        private static long toMillis(ZoneOffsetTransition transition) {
            return Math.max(Long.MIN_VALUE / 1000, Math.min(transition.toEpochSecond(), Long.MAX_VALUE / 1000)) * 1000;
        }

        /** The range with a time. */
        static OffsetRange of(ZoneRules rules, long epochMillis) {
            // A transition takes place at a whole second. The previous one is before the time that is asked for.
            Instant instant = Instant.ofEpochSecond(Math.floorDiv(epochMillis, 1000L));
            ZoneOffsetTransition before = rules.previousTransition(instant.plusSeconds(1));
            ZoneOffsetTransition after = rules.nextTransition(instant);
            return new OffsetRange(before == null ? Long.MIN_VALUE : toMillis(before),
                    after == null ? Long.MAX_VALUE : toMillis(after), rules.getOffset(instant).getTotalSeconds());
        }
    }
}
