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
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.temporal.calendar.IsoMonth;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalPartialDate;
import com.caoccao.qjs4j.core.temporal.iso.IsoOffset;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;

/**
 * The fields of a date, a time or both that a Temporal method gets as the properties of an object
 * (PrepareCalendarFields). They are read in alphabetical order, each converted before the next one is read, so that the
 * first conversion that fails is the last script that runs.
 */
public final class TemporalFields {
    /** All fields of a date: {@link #DAY}, {@link #MONTH} and {@link #YEAR}. */
    public static final int DATE = 1 | 1 << 1 | 1 << 5;
    /** The field {@code day}. */
    public static final int DAY = 1;
    /** The fields {@code month} and {@code monthCode}. */
    public static final int MONTH = 1 << 1;
    /** The field {@code offset}. */
    public static final int OFFSET = 1 << 2;
    /** The fields from {@code hour} to {@code nanosecond}. */
    public static final int TIME = 1 << 3;
    private static final int[] TIME_MAXIMUM = {23, 59, 59, 999, 999, 999};
    /** The field {@code timeZone}. */
    public static final int TIME_ZONE = 1 << 4;
    /** The field {@code year}, and {@code era} and {@code eraYear} when the calendar has eras. */
    public static final int YEAR = 1 << 5;
    private boolean any;
    private final JSContext context;
    private Double day;
    private String era;
    private Double eraYear;
    private Double month;
    private IsoMonth monthCode;
    private IsoOffset offset;
    private final JSObject source;
    private final Double[] time = new Double[TIME_MAXIMUM.length];
    private String timeZoneId;
    private Double year;

    private TemporalFields(JSContext context, JSObject source) {
        this.context = context;
        this.source = source;
    }

    /**
     * The fields of the date, limited to numbers that a date can have.
     *
     * @param overflow
     *            whether other numbers are an error
     * @return the fields, or null after an error
     */
    public TemporalPartialDate date(String overflow) {
        if (TemporalOverflow.REJECT.matches(overflow)
                && !(isInteger(year) && isByte(month) && isByte(day) && isInteger(eraYear))) {
            return TemporalError.INTEGER_OUT_OF_RANGE.reject(context);
        }
        return new TemporalPartialDate(toInteger(day), toInteger(month), monthCode, toInteger(year), era,
                toInteger(eraYear));
    }

    /** Whether the object has any of the fields. */
    public boolean hasAny() {
        return any;
    }

    private Double integer(JSPropertyKey key) {
        JSValue value = read(key);
        if (value instanceof JSUndefined) {
            return null;
        }
        double number = JSTypeConversions.toDouble(context, value);
        if (context.hasPendingException()) {
            return null;
        }
        if (!Double.isFinite(number)) {
            return TemporalError.EXPECTED_FINITE_INTEGER.reject(context);
        }
        return number < 0 ? Math.ceil(number) : Math.floor(number);
    }

    /** The offset, or null without one. */
    public IsoOffset offset() {
        return offset;
    }

    private Double positiveInteger(JSPropertyKey key) {
        Double value = integer(key);
        return value != null && value <= 0 ? TemporalError.EXPECTED_POSITIVE_INTEGER.reject(context) : value;
    }

    private JSValue read(JSPropertyKey key) {
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSValue value = source.get(key);
        if (context.hasPendingException() || value == null || value instanceof JSUndefined) {
            return JSUndefined.INSTANCE;
        }
        any = true;
        return value;
    }

    private void readEra() {
        JSValue value = read(JSPropertyKey.ERA);
        if (!(value instanceof JSUndefined)) {
            era = JSTypeConversions.toJavaString(context, value);
        }
        eraYear = integer(JSPropertyKey.ERA_YEAR);
    }

    private void readMonth() {
        month = positiveInteger(JSPropertyKey.MONTH);
        JSValue value = read(JSPropertyKey.MONTH_CODE);
        if (!(value instanceof JSUndefined)) {
            monthCode = IsoMonth.fromField(context, value);
        }
    }

    private void readOffset() {
        JSValue value = read(JSPropertyKey.OFFSET);
        if (value instanceof JSUndefined) {
            return;
        }
        if (value instanceof JSObject) {
            value = JSTypeConversions.toPrimitive(context, value, JSTypeConversions.PreferredType.STRING);
            if (context.hasPendingException()) {
                return;
            }
        }
        if (value instanceof JSString text) {
            offset = IsoStringParser.parseOffset(context, text.value());
        } else {
            TemporalError.OFFSET_NOT_STRING.raise(context);
        }
    }

    private void readTimeZone(boolean required) {
        JSValue value = read(JSPropertyKey.TIME_ZONE);
        if (context.hasPendingException()) {
            return;
        }
        if (!(value instanceof JSUndefined)) {
            timeZoneId = TemporalTimeZone.toTimeZoneIdentifier(context, value);
        } else if (required) {
            TemporalError.TIME_ZONE_REQUIRED.raise(context);
        }
    }

    /**
     * The time that the fields say.
     *
     * @param overflow
     *            whether numbers that a time cannot have are an error; they are limited otherwise
     * @param defaults
     *            the values of the fields that the object does not have
     * @return the time, or null after an error
     */
    public IsoTime time(String overflow, IsoTime defaults) {
        int[] values = {defaults.hour(), defaults.minute(), defaults.second(), defaults.millisecond(),
                defaults.microsecond(), defaults.nanosecond()};
        boolean reject = TemporalOverflow.REJECT.matches(overflow);
        for (int i = 0; i < values.length; i++) {
            if (time[i] != null) {
                double limited = Math.max(0, Math.min(TIME_MAXIMUM[i], time[i]));
                if (reject && limited != time[i]) {
                    return TemporalError.INVALID_TIME_FIELDS.reject(context);
                }
                values[i] = (int) limited;
            }
        }
        return new IsoTime(values[0], values[1], values[2], values[3], values[4], values[5]);
    }

    /** The time zone, or null without one. */
    public String timeZoneId() {
        return timeZoneId;
    }

    /**
     * The calendar of an object that has the fields of a date: the one of a Temporal object, or its property
     * {@code calendar}.
     *
     * @param context
     *            the context
     * @param source
     *            the object
     * @return the calendar, ISO 8601 without one, or null after an error
     */
    public static TemporalCalendarId calendar(JSContext context, JSObject source) {
        TemporalCalendarId calendar = TemporalCalendarId.ofTemporalObject(source);
        if (calendar != null) {
            return calendar;
        }
        JSValue value = source.get(JSPropertyKey.CALENDAR);
        if (context.hasPendingException()) {
            return null;
        }
        return value == null || value instanceof JSUndefined
                ? TemporalCalendarId.ISO8601
                : TemporalCalendarId.fromArgument(context, value);
    }

    private static boolean isByte(Double value) {
        return value == null || value <= 255;
    }

    private static boolean isInteger(Double value) {
        return value == null || value.intValue() == value;
    }

    /**
     * Read the fields of an object.
     *
     * @param context
     *            the context
     * @param source
     *            the object
     * @param calendar
     *            the calendar, which decides whether there are eras
     * @param groups
     *            the fields, such as {@link #DATE}
     * @param timeZoneRequired
     *            whether an object without a time zone is an error
     * @return the fields, or null after an error
     */
    public static TemporalFields read(JSContext context, JSObject source, TemporalCalendarId calendar, int groups,
            boolean timeZoneRequired) {
        TemporalFields fields = new TemporalFields(context, source);
        boolean withTime = (groups & TIME) != 0;
        if ((groups & DAY) != 0) {
            fields.day = fields.positiveInteger(JSPropertyKey.DAY);
        }
        if ((groups & YEAR) != 0 && calendar.hasEra()) {
            fields.readEra();
        }
        if (withTime) {
            fields.time[0] = fields.integer(JSPropertyKey.HOUR);
            fields.time[4] = fields.integer(JSPropertyKey.MICROSECOND);
            fields.time[3] = fields.integer(JSPropertyKey.MILLISECOND);
            fields.time[1] = fields.integer(JSPropertyKey.MINUTE);
        }
        if ((groups & MONTH) != 0) {
            fields.readMonth();
        }
        if (withTime) {
            fields.time[5] = fields.integer(JSPropertyKey.NANOSECOND);
        }
        if ((groups & OFFSET) != 0) {
            fields.readOffset();
        }
        if (withTime) {
            fields.time[2] = fields.integer(JSPropertyKey.SECOND);
        }
        if ((groups & TIME_ZONE) != 0) {
            fields.readTimeZone(timeZoneRequired);
        }
        if ((groups & YEAR) != 0) {
            fields.year = fields.integer(JSPropertyKey.YEAR);
        }
        return context.hasPendingException() ? null : fields;
    }

    private static Integer toInteger(Double value) {
        return value == null ? null : value.intValue();
    }
}
