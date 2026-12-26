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
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.utils.Ascii;

import java.math.BigInteger;
import java.util.function.Predicate;

import static com.caoccao.qjs4j.core.temporal.TemporalConstants.*;

/** ISO date and time productions shared by the Temporal string factories. */
public final class IsoDateTimeParser extends IsoParsingState {
    private static final String INVALID_DATE = TemporalError.INVALID_ISO_DATE.message();
    private static final String INVALID_INSTANT = "Temporal error: Instant argument must be Instant or string.";
    private static final String INVALID_TIME = TemporalError.INVALID_TIME.message();
    private static final String INVALID_TIME_ZONE = "Temporal error: Invalid time zone.";
    private static final String INVALID_YEAR = "Temporal error: Invalid character while parsing year value.";
    private static final int NO_SECOND = -2;
    /** Whether {@link #parseDate} has read a day, which only a date with a month and a year can leave out. */
    private boolean dayRead;
    /** Where the offset or the {@code Z} of a time is in the string; the start is negative without one. */
    private int offsetEnd;
    private int offsetStart;

    private IsoDateTimeParser(JSContext context, String input) {
        super(context, input);
    }

    /** Whether everything before the annotations has been read. */
    private boolean atAnnotations() {
        return position == input.length() || at('[');
    }

    private int clockFraction(boolean hasSeconds, String error) {
        if (position == input.length()) {
            return 0;
        }
        char next = input.charAt(position);
        if (next != '.' && next != ',') {
            return 0;
        }
        if (!hasSeconds) {
            context.throwRangeError(error);
            return -1;
        }
        position++;
        return readFraction(INVALID_INSTANT, INVALID_DATE);
    }

    private ParsedAnnotations endOfDateTime(boolean retainValues) {
        ParsedAnnotations annotations = readAnnotations(retainValues);
        return annotations == null ? context.rejectRangeError(INVALID_DATE) : annotations;
    }

    private int invalidDigits(String field) {
        context.throwRangeError("Temporal error: Invalid character while parsing " + field + " value.");
        return -1;
    }

    /** AnnotationKey: a lowercase letter or an underscore, then also digits and hyphens. */
    private boolean isAnnotationKey(int start, int end) {
        for (int index = start; index < end; index++) {
            char character = input.charAt(index);
            boolean leading = character >= 'a' && character <= 'z' || character == '_';
            if (!leading && (index == start || !Ascii.isDigit(character) && character != '-')) {
                return false;
            }
        }
        return start < end;
    }

    /** AnnotationValue: letters and digits, in one or more groups with a hyphen between them. */
    private boolean isAnnotationValue(int start, int end) {
        boolean groupStarted = false;
        for (int index = start; index < end; index++) {
            char character = input.charAt(index);
            if (Ascii.isLetterOrDigit(character)) {
                groupStarted = true;
            } else if (character == '-' && groupStarted) {
                groupStarted = false;
            } else {
                return false;
            }
        }
        return groupStarted;
    }

    private boolean isMinutePrecisionOffsetTimeZoneAnnotation(int start, int end) {
        if (end - start < 3 || !hasTwoDigits(input, start + 1) || parseFixedTwoDigits(input, start + 1) > 23) {
            return false;
        }
        if (end - start == 3) {
            return true;
        }
        int minutes = start + (input.charAt(start + 3) == ':' ? 4 : 3);
        return end == minutes + 2 && hasTwoDigits(input, minutes) && parseFixedTwoDigits(input, minutes) < 60;
    }

    /** TimeZoneIdentifier: an offset without seconds, or names with a slash between them. */
    private boolean isTimeZoneIdentifier(int start, int end) {
        if (start < end && (input.charAt(start) == '+' || input.charAt(start) == '-')) {
            return isMinutePrecisionOffsetTimeZoneAnnotation(start, end);
        }
        boolean nameStarted = false;
        for (int index = start; index < end; index++) {
            char character = input.charAt(index);
            if (Ascii.isLetter(character) || character == '.' || character == '_') {
                nameStarted = true;
            } else if (character == '/' && nameStarted) {
                nameStarted = false;
            } else if (!nameStarted || !Ascii.isDigit(character) && character != '-' && character != '+') {
                return false;
            }
        }
        return nameStarted;
    }

    private IsoOffset optionalOffset(boolean hasTime, boolean allowZulu) {
        boolean zulu = at('Z') || at('z');
        if (!zulu && !at('+') && !at('-')) {
            return IsoOffset.ZERO;
        }
        if (!hasTime || zulu && !allowZulu) {
            return context.rejectRangeError(INVALID_DATE);
        }
        offsetStart = position;
        IsoOffset offset = parseOffset();
        offsetEnd = position;
        return offset;
    }

    private IsoDate parseDate(boolean enforceRange, boolean yearMonth) {
        int year = parseYear();
        if (context.hasPendingException()) {
            return null;
        }
        boolean separated = take('-');
        int month = readTwoDigits("month");
        if (month < 0) {
            return null;
        }
        if (yearMonth && (month < 1 || month > 12)) {
            return context.rejectRangeError(INVALID_DATE);
        }
        int day = 1;
        dayRead = separated ? take('-') : atDigit();
        if (dayRead) {
            day = readTwoDigits("day");
            if (day < 0) {
                return null;
            }
        } else if (!yearMonth) {
            if (separated || at('-')) {
                context.throwRangeError(INVALID_DATE);
            } else {
                invalidDigits("day");
            }
            return null;
        }
        if (yearMonth && !separated && at('-')) {
            return context.rejectRangeError(INVALID_DATE);
        }
        IsoDate parsed = new IsoDate(year, month, day);
        boolean valid = yearMonth
                ? isValidIsoYearMonthDateForParsing(year, month, day)
                : month >= 1 && month <= 12 && day >= 1 && day <= IsoDate.daysInMonth(year, month)
                        && (!enforceRange || parsed.isWithinSupportedRange());
        if (!valid) {
            return context.rejectRangeError(INVALID_DATE);
        }
        return parsed;
    }

    private IsoOffset parseOffset() {
        if (position == input.length()) {
            return context.rejectRangeError(INVALID_INSTANT);
        }
        char sign = input.charAt(position++);
        if (sign == 'Z' || sign == 'z') {
            return IsoOffset.ZERO;
        }
        if (sign != '+' && sign != '-') {
            return context.rejectRangeError(INVALID_INSTANT);
        }
        int hour = readOffsetPair("offset hour", 23);
        if (hour < 0) {
            return null;
        }
        boolean extended = take(':');
        int minute = 0;
        int second = NO_SECOND;
        if (extended || atDigit()) {
            minute = readOffsetPair("offset minute", 59);
            if (minute < 0) {
                return null;
            }
            second = readClockSecond(extended, true);
        }
        if (second == -1) {
            return null;
        }
        int fraction = clockFraction(second != NO_SECOND, INVALID_INSTANT);
        if (fraction < 0) {
            return null;
        }
        int seconds = hour * 3600 + minute * 60 + Math.max(0, second);
        long nanos = seconds * SECOND_NANOSECONDS + fraction;
        return sign == '-'
                ? new IsoOffset(-seconds, BigInteger.valueOf(-nanos))
                : new IsoOffset(seconds, BigInteger.valueOf(nanos));
    }

    private IsoTime parseTime() {
        int hour = readTwoDigits("hour");
        if (hour < 0) {
            return null;
        }
        int minute = 0;
        int second = NO_SECOND;
        boolean extended = take(':');
        if (extended || atDigit()) {
            minute = twoDigits();
            if (minute < 0) {
                if (extended) {
                    context.throwRangeError(INVALID_TIME);
                } else {
                    invalidDigits("minute");
                }
                return null;
            }
            second = readClockSecond(extended, false);
        }
        if (second == -1) {
            return null;
        }
        int fraction = clockFraction(second != NO_SECOND, INVALID_TIME);
        if (fraction < 0) {
            return null;
        }
        if (hour > 23 || minute > 59 || second > 60) {
            return context.rejectRangeError(INVALID_TIME);
        }
        return new IsoTime(hour, minute, Math.min(59, Math.max(0, second)), fraction / 1_000_000,
                fraction / 1000 % 1000, fraction % 1000);
    }

    private int parseYear() {
        char first = input.charAt(position);
        boolean signed = first == '-' || first == '+';
        if (signed) {
            position++;
        }
        int high = twoDigits();
        int low = twoDigits();
        if (high < 0 || low < 0) {
            return invalidDigits("year");
        }
        int year = high * 100 + low;
        if (signed) {
            low = twoDigits();
            if (low < 0) {
                return invalidDigits("year");
            }
            year = year * 100 + low;
            if (first == '-') {
                if (year == 0) {
                    context.throwRangeError(INVALID_DATE);
                }
                return -year;
            }
        }
        return year;
    }

    /**
     * Read the time zone, if there is one, and the annotations after it, up to the end of the string.
     *
     * @return the annotations, or null when the rest of the string is something else, for the caller to report
     */
    private ParsedAnnotations readAnnotations(boolean retainValues) {
        int calendars = 0;
        boolean criticalCalendar = false;
        String zone = null;
        String calendar = null;
        boolean first = true;
        while (take('[')) {
            boolean critical = take('!');
            int start = position;
            int separator = -1;
            while (position < input.length() && !at(']')) {
                if (separator < 0 && at('=')) {
                    separator = position;
                }
                position++;
            }
            int end = position;
            if (!take(']')) {
                return null;
            }
            if (separator < 0) {
                if (!first || !isTimeZoneIdentifier(start, end)) {
                    return null;
                }
                if (retainValues) {
                    zone = input.substring(start, end);
                }
            } else {
                if (!isAnnotationKey(start, separator) || !isAnnotationValue(separator + 1, end)) {
                    return null;
                }
                if (separator - start == 4 && input.startsWith("u-ca", start)) {
                    calendars++;
                    criticalCalendar |= critical;
                    if (retainValues && calendars == 1) {
                        calendar = input.substring(separator + 1, end);
                    }
                } else if (critical) {
                    return null;
                }
            }
            first = false;
        }
        if (position != input.length() || criticalCalendar && calendars > 1) {
            return null;
        }
        return zone == null && calendar == null ? ParsedAnnotations.EMPTY : new ParsedAnnotations(calendar, zone);
    }

    private boolean readAnyDateTime() {
        if (parseDate(false, false) == null) {
            return false;
        }
        boolean hasTime = takeTimeSeparator();
        return (!hasTime || parseTime() != null) && optionalOffset(hasTime, true) != null && atAnnotations();
    }

    /**
     * Read a string with any of the formats that Temporal has for a date, a time, a month or a day, for a method that
     * only wants to know the calendar or the time zone. The date can be outside the range of Temporal.
     *
     * @return the annotations, or null when the string has none of the formats, for the caller to report
     */
    private ParsedAnnotations readAnyFormat() {
        boolean dateOrTime = reads(IsoDateTimeParser::readAnyDateTime) || reads(IsoDateTimeParser::readAnyTime);
        boolean matched = dateOrTime || reads(IsoDateTimeParser::readAnyMonthDay)
                || reads(IsoDateTimeParser::readAnyYearMonth);
        ParsedAnnotations annotations = matched ? readAnnotations(true) : null;
        if (annotations == null || dateOrTime || annotations.calendarAnnotation() == null) {
            return annotations;
        }
        // A month or a day without the rest of the date only has a meaning in the ISO calendar.
        return TemporalCalendarId.fromIdentifier(annotations.calendarAnnotation()) == TemporalCalendarId.ISO8601
                ? annotations
                : null;
    }

    private boolean readAnyMonthDay() {
        if (input.startsWith("--")) {
            position = 2;
        }
        int month = readTwoDigits("month");
        take('-');
        int day = month < 0 ? -1 : readTwoDigits("day");
        return day >= 0 && new IsoDate(IsoDate.REFERENCE_ISO_YEAR, month, day).isValid() && atAnnotations();
    }

    private boolean readAnyTime() {
        if (!take('T') && !take('t') && isAmbiguousTimeStringWithoutDesignator(input)) {
            return false;
        }
        return parseTime() != null && optionalOffset(true, false) != null && atAnnotations();
    }

    private boolean readAnyYearMonth() {
        parseYear();
        if (context.hasPendingException()) {
            return false;
        }
        take('-');
        int month = readTwoDigits("month");
        return month >= 1 && month <= 12 && atAnnotations();
    }

    /** Read an optional second, preserving the difference between an absent component and an explicit zero. */
    private int readClockSecond(boolean extended, boolean offset) {
        if (extended ? take(':') : atDigit()) {
            return offset ? readOffsetPair("offset second", 59) : readTwoDigits("second");
        }
        if (extended ? atDigit() : offset && at(':')) {
            context.throwRangeError(offset ? INVALID_INSTANT : INVALID_TIME);
            return -1;
        }
        return NO_SECOND;
    }

    private IsoDateTimeOffset readDateTime(boolean instant, boolean zoned) {
        IsoDate date = parseDate(true, false);
        if (date == null) {
            return null;
        }
        boolean hasTime = takeTimeSeparator();
        if (instant && !hasTime) {
            return context.rejectRangeError(INVALID_INSTANT);
        }
        IsoTime time = hasTime ? parseTime() : IsoTime.MIDNIGHT;
        if (time == null) {
            return null;
        }
        IsoOffset offset = instant ? parseOffset() : optionalOffset(hasTime, zoned);
        return offset == null ? null : new IsoDateTimeOffset(date, time, offset);
    }

    private int readOffsetPair(String field, int maximum) {
        int value = readTwoDigits(field);
        if (value > maximum) {
            context.throwRangeError(INVALID_INSTANT);
            return -1;
        }
        return value;
    }

    /** Read what follows a date. Only a complete date can have a time. */
    private boolean readPlainDateSuffix() {
        if (!dayRead) {
            return endOfDateTime(false) != null;
        }
        boolean hasTime = takeTimeSeparator();
        return (!hasTime || parseTime() != null) && optionalOffset(hasTime, false) != null
                && endOfDateTime(false) != null;
    }

    /** Whether the string has a format. An error of the attempt is no error of the string, which can have another. */
    private boolean reads(Predicate<IsoDateTimeParser> format) {
        position = 0;
        offsetStart = -1;
        boolean matched = format.test(this);
        context.clearPendingException();
        return matched;
    }

    private int readTwoDigits(String field) {
        int value = twoDigits();
        return value < 0 ? invalidDigits(field) : value;
    }

    private boolean takeTimeSeparator() {
        if (position < input.length()) {
            char next = input.charAt(position);
            if (next == 'T' || next == 't' || next == ' ') {
                position++;
                return true;
            }
        }
        return false;
    }

    private int twoDigits() {
        int start = position;
        if (start + 2 <= input.length()) {
            int tens = input.charAt(start) - '0';
            int ones = input.charAt(start + 1) - '0';
            if (tens >= 0 && tens < 10 && ones >= 0 && ones < 10) {
                position = start + 2;
                return tens * 10 + ones;
            }
        }
        return -1;
    }

    /**
     * Whether a string has a time zone in brackets, which can only be in the first ones.
     *
     * @param input
     *            the string
     * @return whether it has one
     */
    public static boolean hasTimeZoneAnnotation(String input) {
        int start = input.indexOf('[');
        int end = start < 0 ? -1 : input.indexOf(']', start);
        return end > start && input.lastIndexOf('=', end) < start;
    }

    private static boolean isAmbiguousTimeStringWithoutDesignator(String input) {
        int end = input.indexOf('[');
        if (end < 0) {
            end = input.length();
        }
        if ((end == 4 || end == 5 && input.charAt(2) == '-') && hasTwoDigits(input, 0)
                && hasTwoDigits(input, end - 2)) {
            return new IsoDate(IsoDate.REFERENCE_ISO_YEAR, parseFixedTwoDigits(input, 0),
                    parseFixedTwoDigits(input, end - 2)).isValid();
        }
        if ((end == 6 || end == 7 && input.charAt(4) == '-') && hasTwoDigits(input, 0) && hasTwoDigits(input, 2)
                && hasTwoDigits(input, end - 2)) {
            int month = parseFixedTwoDigits(input, end - 2);
            return month >= 1 && month <= 12;
        }
        return false;
    }

    static boolean isValidIsoYearMonthDateForParsing(int year, int month, int dayOfMonth) {
        return IsoDate.isValidYearMonth(year, month) && dayOfMonth >= 1
                && dayOfMonth <= IsoDate.daysInMonth(year, month);
    }

    /**
     * The calendar of a string in ISO 8601 format that a method gets as its calendar argument: a date, a time, a month
     * or a day (ParseTemporalCalendarString). Only the calendar matters, so the date can be outside the range of
     * Temporal.
     *
     * @param context
     *            the context, which gets a RangeError when the string has none of the formats, an invalid annotation or
     *            an unknown calendar
     * @param input
     *            the string
     * @return the calendar, ISO 8601 when the string names none, or null after an error
     */
    public static TemporalCalendarId parseCalendar(JSContext context, String input) {
        if (input.isEmpty()) {
            return TemporalError.INVALID_CALENDAR.reject(context);
        }
        ParsedAnnotations annotations = new IsoDateTimeParser(context, input).readAnyFormat();
        if (annotations == null) {
            return TemporalError.INVALID_CALENDAR.reject(context);
        }
        String annotation = annotations.calendarAnnotation();
        TemporalCalendarId calendar = annotation == null
                ? TemporalCalendarId.ISO8601
                : TemporalCalendarId.fromIdentifier(annotation);
        if (calendar == null) {
            return TemporalError.INVALID_CALENDAR.reject(context);
        }
        return calendar;
    }

    public static IsoDate parseDateString(JSContext context, String input) {
        return readPlainDate(context, input, true, false);
    }

    static IsoZonedDateTimeOffset parseDateTime(JSContext context, String input, boolean zoned) {
        IsoDateTimeParser state = start(context, input, INVALID_YEAR);
        IsoDateTimeOffset parsed = state == null ? null : state.readDateTime(false, zoned);
        if (parsed == null) {
            return null;
        }
        ParsedAnnotations annotations = state.endOfDateTime(true);
        if (annotations == null) {
            return null;
        }
        String timeZoneId = annotations.timeZoneAnnotation();
        if (zoned && timeZoneId == null) {
            return context.rejectRangeError("Temporal error: Must specify time zone.");
        }

        TemporalCalendarId calendarId = TemporalCalendarId.ISO8601;
        String calendarAnnotation = annotations.calendarAnnotation();
        if (calendarAnnotation != null) {
            calendarId = TemporalCalendarId.createFromCalendarString(context, new JSString(calendarAnnotation));
            if (context.hasPendingException()) {
                return null;
            }
        }

        return new IsoZonedDateTimeOffset(parsed.date(), parsed.time(), parsed.offset().totalSeconds(), timeZoneId,
                calendarId);
    }

    static IsoDateTimeOffset parseInstantString(JSContext context, String input) {
        IsoDateTimeParser state = start(context, input, INVALID_YEAR);
        IsoDateTimeOffset parsed = state == null ? null : state.readDateTime(true, false);
        return parsed != null && state.endOfDateTime(false) != null ? parsed : null;
    }

    public static IsoDate parseMonthDayString(JSContext context, String input) {
        if (input == null || input.isEmpty()) {
            return context.rejectRangeError("Temporal error: Invalid character while parsing month value.");
        }

        int start = input.startsWith("--") ? 2 : 0;
        boolean extended = input.length() > start + 2 && input.charAt(start + 2) == '-';
        int dayStart = start + (extended ? 3 : 2);
        if (hasTwoDigits(input, start) && hasTwoDigits(input, dayStart)
                && (start == 2 || extended || input.length() == 4 || input.charAt(4) == '[')) {
            IsoDate date = new IsoDate(IsoDate.REFERENCE_ISO_YEAR, parseFixedTwoDigits(input, start),
                    parseFixedTwoDigits(input, dayStart));
            if (!date.isValid() || input.indexOf('\u2212') >= 0) {
                return TemporalError.INVALID_ISO_DATE.reject(context);
            }
            IsoDateTimeParser state = new IsoDateTimeParser(context, input);
            state.position = dayStart + 2;
            return state.endOfDateTime(false) == null ? null : date;
        }

        IsoDate date = readPlainDate(context, input, false, false);
        return date == null ? null : new IsoDate(IsoDate.REFERENCE_ISO_YEAR, date.month(), date.day());
    }

    public static IsoTime parseTimeString(JSContext context, String input) {
        IsoDateTimeParser state = start(context, input, INVALID_TIME);
        if (state == null) {
            return null;
        }
        if (!state.take('T') && !state.take('t')) {
            if (state.parseDate(true, false) != null && !context.hasPendingException()) {
                if (!state.takeTimeSeparator()) {
                    return context.rejectRangeError(INVALID_DATE);
                }
            } else {
                context.clearPendingException();
                state.position = 0;
                if (isAmbiguousTimeStringWithoutDesignator(input)) {
                    return context.rejectRangeError(INVALID_DATE);
                }
            }
        }
        IsoTime time = state.parseTime();
        return time != null && state.optionalOffset(true, false) != null && state.endOfDateTime(false) != null
                ? time
                : null;
    }

    /**
     * The time zone that a method gets as its time zone argument: an identifier, or a string in ISO 8601 format with a
     * time zone, a {@code Z} or an offset (ParseTemporalTimeZoneString).
     *
     * @param context
     *            the context, which gets a RangeError when the string has none of the formats, an invalid annotation or
     *            nothing that says the time zone
     * @param input
     *            the string
     * @return the identifier as the string has it, or null after an error. It can still be the name of an unknown time
     *         zone, or an offset with seconds, which only a time can have.
     */
    public static String parseTimeZone(JSContext context, String input) {
        IsoDateTimeParser state = new IsoDateTimeParser(context, input);
        if (state.isTimeZoneIdentifier(0, input.length())) {
            return input;
        }
        ParsedAnnotations annotations = input.isEmpty() ? null : state.readAnyFormat();
        if (annotations == null) {
            return context.rejectRangeError(INVALID_TIME_ZONE);
        }
        if (annotations.timeZoneAnnotation() != null) {
            return annotations.timeZoneAnnotation();
        }
        if (state.offsetStart < 0) {
            return context.rejectRangeError(INVALID_TIME_ZONE);
        }
        String offset = input.substring(state.offsetStart, state.offsetEnd);
        return offset.equalsIgnoreCase("Z") ? "UTC" : offset;
    }

    public static IsoDate parseYearMonthString(JSContext context, String input) {
        return readPlainDate(context, input, false, true);
    }

    private static IsoDate readPlainDate(JSContext context, String input, boolean enforceRange, boolean yearMonth) {
        IsoDateTimeParser state = start(context, input, INVALID_YEAR);
        if (state == null) {
            return null;
        }
        IsoDate date = state.parseDate(enforceRange, yearMonth);
        if (date == null || !state.readPlainDateSuffix()) {
            return null;
        }
        return date;
    }

    private static IsoDateTimeParser start(JSContext context, String input, String emptyError) {
        if (input == null || input.isEmpty()) {
            return context.rejectRangeError(emptyError);
        }
        if (input.indexOf('\u2212') >= 0) {
            return context.rejectRangeError(INVALID_DATE);
        }
        return new IsoDateTimeParser(context, input);
    }
    record ParsedAnnotations(String calendarAnnotation, String timeZoneAnnotation) {
        static final ParsedAnnotations EMPTY = new ParsedAnnotations(null, null);
    }
}
