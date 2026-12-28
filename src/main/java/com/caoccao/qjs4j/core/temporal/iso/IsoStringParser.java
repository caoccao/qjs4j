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

package com.caoccao.qjs4j.core.temporal.iso;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.utils.Ascii;

import java.util.function.Consumer;
import java.util.function.Function;

import static com.caoccao.qjs4j.core.temporal.TemporalConstants.*;

/**
 * Reads the strings of ISO 8601 and RFC 9557 that Temporal has a grammar for: dates, times, months, days, durations,
 * offsets, time zones and calendars. The first character that no format allows decides which error a script gets, as in
 * V8, so the productions are read from left to right, each by one method.
 */
public final class IsoStringParser {
    private static final String CALENDAR_KEY = "u-ca";
    private static final int END = -1;
    private static final int[] FRACTION_SCALE = {100_000_000, 10_000_000, 1_000_000, 100_000, 10_000, 1000, 100, 10, 1};
    private static final int FRACTION_TOO_LONG = -1;
    /** The largest number that a {@code long} without a sign has. */
    private static final long MAX_UNSIGNED = -1;
    private String calendar;
    private boolean criticalCalendars;
    private IsoDate date;
    private boolean firstCalendarCritical;
    private final String input;
    private IsoOffset offset;
    private int position;
    private IsoTime time;
    private boolean timeFractionTooLong;
    private String timeZoneId;

    private IsoStringParser(String input) {
        this.input = input;
    }

    private void annotation() {
        next();
        boolean critical = take('!');
        String key = annotationKey();
        if (next() != '=') {
            throw new Failure(IsoParseError.ANNOTATION_KEY_VALUE_SEPARATOR);
        }
        String value = annotationValue();
        if (next() != ']') {
            throw new Failure(IsoParseError.ANNOTATION_CLOSE);
        }
        if (!CALENDAR_KEY.equals(key)) {
            if (critical) {
                throw new Failure(IsoParseError.UNKNOWN_CRITICAL_ANNOTATION);
            }
        } else if (calendar == null) {
            calendar = value;
            firstCalendarCritical = critical;
        } else {
            criticalCalendars |= critical || firstCalendarCritical;
        }
    }

    /** AnnotationKey: a lowercase letter or an underscore, then also digits and hyphens. */
    private String annotationKey() {
        int start = position;
        if (!isAnnotationKeyStart(next())) {
            throw new Failure(IsoParseError.ANNOTATION_KEY_START);
        }
        while (peek() != END && peek() != '=') {
            int character = next();
            if (!isAnnotationKeyStart(character) && !isDigit(character) && character != '-') {
                throw new Failure(IsoParseError.ANNOTATION_KEY);
            }
        }
        return input.substring(start, position);
    }

    /** The time zone and the other annotations in brackets, up to the end of the string. */
    private void annotations() {
        if (at('[')) {
            if (startsWithTimeZone()) {
                next();
                take('!');
                timeZoneId = timeZone();
                if (next() != ']') {
                    throw new Failure(IsoParseError.ANNOTATION_CLOSE);
                }
            }
            while (at('[')) {
                annotation();
            }
        }
        end();
    }

    /** AnnotationValue: letters and digits, in one or more groups with a hyphen between them. */
    private String annotationValue() {
        int start = position;
        if (!isLetterOrDigit(next())) {
            throw new Failure(IsoParseError.ANNOTATION_VALUE);
        }
        while (peek() != END && peek() != ']') {
            int character = next();
            if (character == '-') {
                if (!isLetterOrDigit(next())) {
                    throw new Failure(IsoParseError.ANNOTATION_VALUE_AFTER_HYPHEN);
                }
            } else if (!isLetterOrDigit(character)) {
                throw new Failure(IsoParseError.ANNOTATION_VALUE);
            }
        }
        return input.substring(start, position);
    }

    private boolean at(char character) {
        return peek() == character;
    }

    private boolean atDigit() {
        return isDigit(peek());
    }

    private boolean atSign() {
        return at('+') || at('-');
    }

    /** What the grammar cannot say about the annotations: calendars that a string must not have. */
    private IsoStringParser checked(boolean isoCalendarOnly) {
        if (isoCalendarOnly && calendar != null
                && TemporalCalendarId.fromIdentifier(calendar) != TemporalCalendarId.ISO8601) {
            throw new Failure(IsoParseError.ISO_CALENDAR_ONLY);
        }
        if (criticalCalendars) {
            throw new Failure(IsoParseError.CRITICAL_CALENDARS);
        }
        return this;
    }

    private void dateSpec() {
        int year = year();
        if (peek() == END) {
            throw new Failure(IsoParseError.ABRUPT_END);
        }
        boolean separated = take('-');
        int month = month();
        if (take('-') != separated) {
            throw new Failure(IsoParseError.DATE_SEPARATOR);
        }
        int day = twoDigits(IsoParseError.DAY);
        if (day < 1 || day > IsoDate.daysInMonth(year, month)) {
            throw new Failure(IsoParseError.DAY_RANGE);
        }
        date = new IsoDate(year, month, day);
    }

    private void dateTime() {
        dateSpec();
        if (at('T') || at('t') || at(' ')) {
            next();
            time();
            timeOffset();
        }
        annotations();
    }

    private int digit(IsoParseError error) {
        int character = next();
        if (character == END) {
            throw new Failure(IsoParseError.ABRUPT_END);
        }
        if (!isDigit(character)) {
            throw new Failure(error);
        }
        return character - '0';
    }

    private TemporalDuration duration() {
        if (peek() == END) {
            throw new Failure(IsoParseError.ABRUPT_END);
        }
        int sign = atSign() && next() == '-' ? -1 : 1;
        int designator = next();
        if (designator == END) {
            throw new Failure(IsoParseError.ABRUPT_END);
        }
        if (designator != 'P' && designator != 'p') {
            throw new Failure(IsoParseError.DURATION_DESIGNATOR);
        }
        if (peek() == END) {
            throw new Failure(IsoParseError.ABRUPT_END);
        }
        // Years, months, weeks and days, then hours, minutes and seconds, then the parts of a second.
        double[] components = new double[10];
        durationPart("YyMmWwDd", IsoParseError.DATE_DURATION_ORDER, components, 0);
        if (take('T') || take('t')) {
            if (!atDigit()) {
                throw new Failure(IsoParseError.TIME_DURATION_DESIGNATOR);
            }
            durationPart("HhMmSs", IsoParseError.TIME_DURATION_ORDER, components, 4);
        }
        end();
        for (int i = 0; i < components.length; i++) {
            components[i] *= sign;
        }
        return TemporalDuration.fromComponents(components);
    }

    /**
     * The components of a date or of a time, each a number with its designator, in order.
     *
     * @param designators
     *            the designators of the components, each as an uppercase and a lowercase letter
     * @param orderError
     *            the error for a component that is not after the one before it
     * @param components
     *            the array for the values
     * @param first
     *            the index of the first component there
     */
    private void durationPart(String designators, IsoParseError orderError, double[] components, int first) {
        boolean time = first > 0;
        int previous = -1;
        while (atDigit()) {
            // The grammar has no limit, but the texts of the errors tell a number of more than 64 bits from others.
            long value = 0;
            while (atDigit()) {
                int digit = next() - '0';
                if (Long.compareUnsigned(value, Long.divideUnsigned(MAX_UNSIGNED - digit, 10)) > 0) {
                    throw new Failure(IsoParseError.DURATION_VALUE);
                }
                value = value * 10 + digit;
            }
            boolean fractional = time && (at('.') || at(','));
            int fraction = fractional ? fraction() : 0;
            int character = next();
            int designator = designators.indexOf(character);
            if (designator < 0) {
                throw new Failure(IsoParseError.ABRUPT_END);
            }
            int component = designator / 2;
            if (component <= previous) {
                throw new Failure(orderError);
            }
            if (!time && component < 3 && Long.compareUnsigned(value, 0xFFFF_FFFFL) > 0) {
                throw new Failure(IsoParseError.DURATION_VALUE);
            }
            previous = component;
            // No duration can be as long as 2^63 of any unit, so the exact number does not matter from there on.
            components[first + component] = value < 0 ? 0x1p63 : value;
            if (fractional) {
                if (atDigit()) {
                    throw new Failure(IsoParseError.INVALID_END);
                }
                if (fraction == FRACTION_TOO_LONG) {
                    end();
                    throw new Failure(IsoParseError.FRACTION_TOO_LONG);
                }
                spreadFraction(components, component, fraction);
                return;
            }
        }
    }

    private void end() {
        if (position < input.length()) {
            throw new Failure(IsoParseError.INVALID_END);
        }
    }

    /**
     * The digits after a decimal separator.
     *
     * @return the nanoseconds of a second that they stand for, or {@link #FRACTION_TOO_LONG} for more than nine digits
     */
    private int fraction() {
        next();
        int value = 0;
        int digits = 0;
        while (atDigit()) {
            int digit = next() - '0';
            if (digits++ < 9) {
                value = value * 10 + digit;
            }
        }
        if (digits == 0) {
            throw new Failure(IsoParseError.FRACTION);
        }
        return digits > 9 ? FRACTION_TOO_LONG : value * FRACTION_SCALE[digits - 1];
    }

    private int hour() {
        int hour = twoDigits(IsoParseError.HOUR);
        if (hour > 23) {
            throw new Failure(IsoParseError.HOUR);
        }
        return hour;
    }

    private int minute() {
        int minute = twoDigits(IsoParseError.MINUTE);
        if (minute > 59) {
            throw new Failure(IsoParseError.MINUTE);
        }
        return minute;
    }

    private int month() {
        int month = twoDigits(IsoParseError.MONTH);
        if (month < 1 || month > 12) {
            throw new Failure(IsoParseError.MONTH_RANGE);
        }
        return month;
    }

    private void monthDay() {
        monthDaySpec();
        annotations();
        if (date.day() < 1) {
            throw new Failure(IsoParseError.DATE);
        }
    }

    private void monthDaySpec() {
        if (peek() == END) {
            throw new Failure(IsoParseError.ABRUPT_END);
        }
        if (take('-')) {
            if (peek() == END) {
                throw new Failure(IsoParseError.ABRUPT_END);
            }
            if (!take('-')) {
                throw new Failure(IsoParseError.MONTH_DAY_HYPHEN);
            }
        }
        int month = month();
        take('-');
        int day = twoDigits(IsoParseError.DAY);
        if (day > IsoDate.daysInMonth(IsoDate.REFERENCE_ISO_YEAR, month)) {
            throw new Failure(IsoParseError.MONTH_DAY);
        }
        date = new IsoDate(IsoDate.REFERENCE_ISO_YEAR, month, day);
    }

    private int next() {
        int character = peek();
        position++;
        return character;
    }

    /** UTCOffset with an optional second and fraction. */
    private IsoOffset offset() {
        int start = position;
        long minutes = offsetMinutes();
        boolean separated = start + 3 < input.length() && input.charAt(start + 3) == ':';
        if (!atDigit() && !at(':')) {
            return new IsoOffset(minutes * MINUTE_NANOSECONDS, true);
        }
        if (take(':') != separated) {
            throw new Failure(IsoParseError.OFFSET_SEPARATOR);
        }
        long nanoseconds = minute() * SECOND_NANOSECONDS;
        if (at('.') || at(',')) {
            int fraction = fraction();
            if (fraction == FRACTION_TOO_LONG) {
                return null;
            }
            nanoseconds += fraction;
        }
        // The sign of an offset with a zero hour and minute is only in the text.
        nanoseconds = Math.abs(minutes) * MINUTE_NANOSECONDS + nanoseconds;
        return new IsoOffset(input.charAt(start) == '-' ? -nanoseconds : nanoseconds, false);
    }

    private long offsetMinutes() {
        int sign = next();
        if (sign == END) {
            throw new Failure(IsoParseError.ABRUPT_END);
        }
        if (sign != '+' && sign != '-') {
            throw new Failure(IsoParseError.OFFSET_SIGN);
        }
        int minutes = hour() * 60;
        if (atDigit() || at(':')) {
            take(':');
            minutes += minute();
        }
        return sign == '-' ? -minutes : minutes;
    }

    private int peek() {
        return peek(0);
    }

    private int peek(int distance) {
        int index = position + distance;
        return index < input.length() ? input.charAt(index) : END;
    }

    /**
     * Read a string in one of the formats for a time, a month or a day, or else as a date with everything that can
     * follow it.
     *
     * @param format
     *            the format, whose error the string has when it has none of the two
     * @param isoCalendarOnly
     *            whether the format only has a meaning in the ISO calendar
     * @return this parser
     */
    private IsoStringParser readOrDateTime(Consumer<IsoStringParser> format, boolean isoCalendarOnly) {
        try {
            format.accept(this);
            return checked(isoCalendarOnly);
        } catch (Failure failure) {
            try {
                reset();
                dateTime();
                checked(false).withoutUtc(IsoParseError.UTC_IN_DATE_TIME);
            } catch (Failure ignored) {
                throw failure;
            }
            return this;
        }
    }

    /** Whether the characters up to the end of the time have another format as well. */
    private boolean reads(Consumer<IsoStringParser> format, int end) {
        position = 0;
        try {
            format.accept(this);
            return position == end;
        } catch (Failure failure) {
            return false;
        }
    }

    private void reset() {
        calendar = null;
        criticalCalendars = false;
        date = null;
        offset = null;
        position = 0;
        time = null;
        timeFractionTooLong = false;
        timeZoneId = null;
    }

    /** The values, once the calendar is known to exist. */
    private IsoString result() {
        TemporalCalendarId calendarId = calendar == null
                ? TemporalCalendarId.ISO8601
                : TemporalCalendarId.fromIdentifier(calendar);
        if (calendarId == null) {
            throw new Failure(IsoParseError.UNKNOWN_CALENDAR);
        }
        return resultFor(calendarId);
    }

    private IsoString resultFor(TemporalCalendarId calendarId) {
        if (timeFractionTooLong) {
            throw new Failure(IsoParseError.FRACTION_TOO_LONG);
        }
        return new IsoString(date, time, offset, timeZoneId, calendarId);
    }

    /** Whether the first brackets have a time zone, not a key and a value. */
    private boolean startsWithTimeZone() {
        int distance = peek(1) == '!' ? 2 : 1;
        int character = peek(distance);
        if (character == END) {
            throw new Failure(IsoParseError.ABRUPT_END);
        }
        if (!isAnnotationKeyStart(character)) {
            return true;
        }
        while (character != '=' && character != ']') {
            character = peek(++distance);
            if (character == END) {
                throw new Failure(IsoParseError.ABRUPT_END);
            }
        }
        return character == ']';
    }

    private boolean take(char character) {
        if (at(character)) {
            position++;
            return true;
        }
        return false;
    }

    private void time() {
        int hour = hour();
        int minute = 0;
        int second = 0;
        int fraction = 0;
        if (atDigit() || at(':')) {
            boolean separated = take(':');
            minute = minute();
            if (atDigit() || at(':')) {
                if (take(':') != separated) {
                    throw new Failure(IsoParseError.TIME_SEPARATOR);
                }
                second = twoDigits(IsoParseError.SECOND);
                if (second > 60) {
                    throw new Failure(IsoParseError.SECOND);
                }
                if (at('.') || at(',')) {
                    fraction = fraction();
                    if (fraction == FRACTION_TOO_LONG) {
                        // V8 only looks at the length after the calendar.
                        timeFractionTooLong = true;
                        fraction = 0;
                    }
                }
            }
        }
        // A leap second is the last second of its minute.
        time = new IsoTime(hour, minute, Math.min(second, 59), fraction / 1_000_000, fraction / 1000 % 1000,
                fraction % 1000);
    }

    private void timeOffset() {
        if (take('Z') || take('z')) {
            offset = IsoOffset.ZULU;
        } else if (atSign()) {
            offset = offset();
            if (offset == null) {
                annotations();
                throw new Failure(IsoParseError.FRACTION_TOO_LONG);
            }
        }
    }

    private void timeString() {
        boolean designated = take('T') || take('t');
        time();
        timeOffset();
        if (!at('[')) {
            end();
        }
        if (!designated) {
            int timeEnd = position;
            if (reads(IsoStringParser::monthDaySpec, timeEnd)) {
                throw new Failure(IsoParseError.AMBIGUOUS_WITH_MONTH_DAY);
            }
            if (reads(IsoStringParser::yearMonthSpec, timeEnd)) {
                throw new Failure(IsoParseError.AMBIGUOUS_WITH_YEAR_MONTH);
            }
            date = null;
            position = timeEnd;
        }
        annotations();
    }

    /** TimeZoneIdentifier: an offset without seconds, or names with a slash between them. */
    private String timeZone() {
        int start = position;
        int character = peek();
        if (character == END) {
            throw new Failure(IsoParseError.ABRUPT_END);
        }
        if (character == '+' || character == '-') {
            offsetMinutes();
            if (atDigit() || at(':')) {
                throw new Failure(IsoParseError.OFFSET_PRECISION);
            }
            return input.substring(start, position);
        }
        if (!isTimeZoneStart(character)) {
            throw new Failure(IsoParseError.TIME_ZONE_START);
        }
        next();
        while (peek() != END && peek() != ']') {
            character = next();
            if (character == '/') {
                if (!isTimeZoneStart(next())) {
                    throw new Failure(IsoParseError.TIME_ZONE_AFTER_SLASH);
                }
            } else if (!isTimeZoneCharacter(character)) {
                throw new Failure(IsoParseError.TIME_ZONE);
            }
        }
        return input.substring(start, position);
    }

    private int twoDigits(IsoParseError error) {
        int tens = digit(error);
        return tens * 10 + digit(error);
    }

    private IsoStringParser withoutUtc(IsoParseError error) {
        if (offset == IsoOffset.ZULU) {
            throw new Failure(error);
        }
        return this;
    }

    private int year() {
        boolean negative = at('-');
        if (!negative && !at('+')) {
            return twoDigits(IsoParseError.YEAR) * 100 + twoDigits(IsoParseError.YEAR);
        }
        next();
        int year = 0;
        for (int i = 0; i < 6; i++) {
            year = year * 10 + digit(IsoParseError.EXTENDED_YEAR);
        }
        if (negative && year == 0) {
            throw new Failure(IsoParseError.EXTENDED_YEAR);
        }
        return negative ? -year : year;
    }

    private void yearMonth() {
        yearMonthSpec();
        annotations();
    }

    private void yearMonthSpec() {
        int year = year();
        take('-');
        date = new IsoDate(year, month(), 1);
    }

    private static boolean isAnnotationKeyStart(int character) {
        return character >= 'a' && character <= 'z' || character == '_';
    }

    private static boolean isDigit(int character) {
        return character >= '0' && character <= '9';
    }

    private static boolean isLetterOrDigit(int character) {
        return Ascii.isLetterOrDigit(character);
    }

    private static boolean isTimeZoneCharacter(int character) {
        return isTimeZoneStart(character) || isDigit(character) || character == '-' || character == '+';
    }

    /**
     * Whether a string has the format of a time zone's identifier: an offset without seconds, or a name.
     *
     * @param input
     *            the string
     * @return whether it has the format, which does not mean that the time zone exists
     */
    public static boolean isTimeZoneIdentifier(String input) {
        return tryRead(input, parser -> {
            parser.timeZone();
            parser.end();
        }) != null;
    }

    private static boolean isTimeZoneStart(int character) {
        return Ascii.isLetter(character) || character == '_' || character == '.';
    }

    private static boolean isWellFormed(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isSurrogate(text.charAt(i))) {
                if (i + 1 == text.length() || !Character.isSurrogatePair(text.charAt(i), text.charAt(i + 1))) {
                    return false;
                }
                i++;
            }
        }
        return true;
    }

    /**
     * The calendar of a string in ISO 8601 format that a method gets as its calendar argument: a date, a time, a month
     * or a day (ParseTemporalCalendarString). Only the calendar matters, so the date can be outside the range of
     * Temporal.
     *
     * @param input
     *            the string
     * @return the calendar, ISO 8601 when the string names none, or null when the string has none of the formats or
     *         names an unknown calendar
     */
    public static TemporalCalendarId parseCalendar(String input) {
        IsoStringParser parser = readAny(input);
        if (parser == null) {
            return null;
        }
        return parser.calendar == null
                ? TemporalCalendarId.ISO8601
                : TemporalCalendarId.fromIdentifier(parser.calendar);
    }

    /**
     * Read a date, which can have a time and an offset, but no {@code Z}.
     *
     * @param context
     *            the context, which gets a RangeError when the string has another format
     * @param input
     *            the string
     * @return the date and what is with it, or null after an error
     */
    public static IsoString parseDateTime(JSContext context, String input) {
        return read(context, input, parser -> {
            parser.dateTime();
            return parser.checked(false).withoutUtc(IsoParseError.UTC_IN_DATE_TIME).result();
        });
    }

    /**
     * Read a duration such as {@code P1DT12H}.
     *
     * @param context
     *            the context, which gets a RangeError when the string has another format
     * @param input
     *            the string
     * @return the duration, whose values can be more than a duration can have, or null after an error
     */
    public static TemporalDuration parseDuration(JSContext context, String input) {
        return read(context, input, IsoStringParser::duration);
    }

    /**
     * Read a date and a time with an offset or a {@code Z}, which say an instant.
     *
     * @param context
     *            the context, which gets a RangeError when the string has another format
     * @param input
     *            the string, whose calendar and time zone do not matter
     * @return the date and the time, or null after an error
     */
    public static IsoString parseInstant(JSContext context, String input) {
        return read(context, input, parser -> {
            parser.dateTime();
            parser.checked(false);
            if (parser.time == null || parser.offset == null) {
                throw new Failure(IsoParseError.INSTANT_FIELDS);
            }
            return parser.resultFor(TemporalCalendarId.ISO8601);
        });
    }

    /**
     * Read a month and a day, or a date with them.
     *
     * @param context
     *            the context, which gets a RangeError when the string has another format
     * @param input
     *            the string
     * @return the date, with the reference year when the string has no year, or null after an error
     */
    public static IsoString parseMonthDay(JSContext context, String input) {
        return read(context, input, parser -> parser.readOrDateTime(IsoStringParser::monthDay, true)
                .withoutUtc(IsoParseError.UTC_IN_PLAIN).result());
    }

    /**
     * Read an offset such as {@code +01:30}.
     *
     * @param context
     *            the context, which gets a RangeError when the string has another format
     * @param input
     *            the string
     * @return the offset, or null after an error
     */
    public static IsoOffset parseOffset(JSContext context, String input) {
        return read(context, input, parser -> {
            IsoOffset offset = parser.offset();
            parser.end();
            if (offset == null) {
                throw new Failure(IsoParseError.FRACTION_TOO_LONG);
            }
            return offset;
        });
    }

    /**
     * Read a date that a duration is measured from, with or without a time zone. Only one with a time zone can have a
     * {@code Z}.
     *
     * @param context
     *            the context, which gets a RangeError when the string has another format
     * @param input
     *            the string
     * @param timeZones
     *            finds the identifier of the time zone, or returns null after an error
     * @return the date and what is with it, or null after an error
     */
    public static IsoString parseRelativeTo(JSContext context, String input, Function<String, String> timeZones) {
        return read(context, input, parser -> {
            parser.dateTime();
            parser.checked(false);
            if (parser.timeZoneId == null) {
                return parser.withoutUtc(IsoParseError.TIME_ZONE_REQUIRED).result();
            }
            parser.timeZoneId = timeZones.apply(parser.timeZoneId);
            return parser.timeZoneId == null ? null : parser.result();
        });
    }

    /**
     * Read a time, or a date with one.
     *
     * @param context
     *            the context, which gets a RangeError when the string has another format or could also be a month
     * @param input
     *            the string, whose calendar does not matter
     * @return the time, or null after an error
     */
    public static IsoTime parseTime(JSContext context, String input) {
        return read(context, input, parser -> {
            parser.readOrDateTime(IsoStringParser::timeString, false).withoutUtc(IsoParseError.UTC_IN_PLAIN);
            if (parser.time == null) {
                throw new Failure(IsoParseError.TIME_REQUIRED);
            }
            return parser.resultFor(TemporalCalendarId.ISO8601).time();
        });
    }

    /**
     * What a string in ISO 8601 format says about the time zone: the one in brackets, UTC for a {@code Z}, or its
     * offset (ParseTemporalTimeZoneString).
     *
     * @param input
     *            the string
     * @return the identifier as the string has it, which can be one of no time zone, or null when the string has none
     *         of the formats or says nothing about the time zone
     */
    public static String parseTimeZone(String input) {
        IsoStringParser parser = readAny(input);
        if (parser == null) {
            return null;
        }
        if (parser.timeZoneId != null) {
            return parser.timeZoneId;
        }
        if (parser.offset == null) {
            return null;
        }
        if (parser.offset == IsoOffset.ZULU) {
            return "UTC";
        }
        return parser.offset.minutePrecision()
                ? IsoDateTimeFormat.offset((int) (parser.offset.nanoseconds() / SECOND_NANOSECONDS))
                : null;
    }

    /**
     * Read a year and a month, or a date with them.
     *
     * @param context
     *            the context, which gets a RangeError when the string has another format
     * @param input
     *            the string
     * @return the date, whose day is 1 when the string has none, or null after an error
     */
    public static IsoString parseYearMonth(JSContext context, String input) {
        return read(context, input, parser -> parser.readOrDateTime(IsoStringParser::yearMonth, true)
                .withoutUtc(IsoParseError.UTC_IN_PLAIN).result());
    }

    /**
     * Read a date and a time in a time zone, which has to be there in brackets.
     *
     * @param context
     *            the context, which gets a RangeError when the string has another format
     * @param input
     *            the string
     * @param timeZones
     *            finds the identifier of the time zone, or returns null after an error
     * @return the date and what is with it, or null after an error
     */
    public static IsoString parseZonedDateTime(JSContext context, String input, Function<String, String> timeZones) {
        return read(context, input, parser -> {
            parser.dateTime();
            parser.checked(false);
            if (parser.timeZoneId == null) {
                throw new Failure(IsoParseError.TIME_ZONE_REQUIRED);
            }
            parser.timeZoneId = timeZones.apply(parser.timeZoneId);
            return parser.timeZoneId == null ? null : parser.result();
        });
    }

    private static <T> T read(JSContext context, String input, Function<IsoStringParser, T> format) {
        try {
            return format.apply(new IsoStringParser(input));
        } catch (Failure failure) {
            // V8 converts a string to UTF-8 first, which has nothing for half of a surrogate pair.
            IsoParseError error = isWellFormed(input) ? failure.error : IsoParseError.UNPAIRED_SURROGATE;
            return context.rejectRangeError(error.message());
        }
    }

    /**
     * Read a string that has any of the formats for a date, a time, a month or a day, for a method that only wants to
     * know the calendar or the time zone.
     *
     * @param input
     *            the string
     * @return the parser that has read it, or null when the string has none of the formats
     */
    private static IsoStringParser readAny(String input) {
        IsoStringParser parser = tryRead(input, state -> {
            state.dateTime();
            state.checked(false);
        });
        if (parser == null) {
            parser = tryRead(input, state -> {
                state.timeString();
                state.checked(false).withoutUtc(IsoParseError.UTC_IN_PLAIN);
            });
        }
        if (parser == null) {
            parser = tryRead(input, state -> {
                state.yearMonth();
                state.checked(true);
            });
        }
        return parser != null ? parser : tryRead(input, state -> {
            state.monthDay();
            state.checked(true);
        });
    }

    /** Move the fraction of an hour, a minute or a second to the smaller units. */
    private static void spreadFraction(double[] components, int component, int fraction) {
        long nanoseconds = component == 0 ? fraction * 3600L : component == 1 ? fraction * 60L : fraction;
        if (component == 0) {
            components[5] = nanoseconds / MINUTE_NANOSECONDS;
            nanoseconds %= MINUTE_NANOSECONDS;
        }
        if (component < 2) {
            components[6] = nanoseconds / SECOND_NANOSECONDS;
            nanoseconds %= SECOND_NANOSECONDS;
        }
        components[7] = nanoseconds / MILLISECOND_NANOSECONDS;
        components[8] = nanoseconds / MICROSECOND_NANOSECONDS % 1000;
        components[9] = nanoseconds % 1000;
    }

    private static IsoStringParser tryRead(String input, Consumer<IsoStringParser> format) {
        IsoStringParser parser = new IsoStringParser(input);
        try {
            format.accept(parser);
            return parser.timeFractionTooLong ? null : parser;
        } catch (Failure failure) {
            return null;
        }
    }

    /** The end of reading. It has no stack trace, because it only leaves the methods of the grammar. */
    private static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient IsoParseError error;

        private Failure(IsoParseError error) {
            super(null, null, false, false);
            this.error = error;
        }
    }
}
