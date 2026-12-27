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

package com.caoccao.qjs4j.builtins.temporal.plain;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSTemporalPlainDate;
import com.caoccao.qjs4j.core.JSTemporalPlainMonthDay;
import com.caoccao.qjs4j.core.JSTemporalPlainYearMonth;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalFields;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.IsoCalendarDate;
import com.caoccao.qjs4j.core.temporal.calendar.IsoCalendarMonth;
import com.caoccao.qjs4j.core.temporal.calendar.IsoMonth;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarConversion;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalPartialDate;

/** Resolves calendar date, month-day and year-month fields supplied to Temporal constructors. */
public final class TemporalCalendarFields {
    private TemporalCalendarFields() {
    }

    /** The first day of a month in a calendar, which can be before the first date of Temporal. */
    private static IsoDate calendarYearMonth(JSContext context, TemporalCalendarId calendar, TemporalPartialDate fields,
            String overflow) {
        if (calendar == TemporalCalendarId.ISO8601) {
            return fields.toIsoYearMonth(context, overflow);
        }
        if (fields.year() == null && fields.eraYear() == null) {
            return TemporalError.YEAR_MONTH_WITHOUT_YEAR.reject(context);
        }
        Integer year = fields.resolveYear(context, calendar);
        IsoCalendarMonth month = year == null
                ? null
                : IsoCalendarMonth.resolve(context, calendar, year, fields.month(), fields.code(), overflow);
        if (month == null) {
            return null;
        }
        IsoDate date = TemporalCalendarConversion.toIso(calendar, year, month, 1);
        if (IsoDate.isValidYearMonth(date.year(), date.month())) {
            return date;
        }
        return (date.isBeyondCalendars() ? TemporalError.DATE_ERROR : TemporalError.YEAR_MONTH_OUT_OF_RANGE)
                .reject(context);
    }

    static JSValue constructPartialDate(JSContext context, JSValue[] args, int referenceDefault,
            PartialDateFactory factory) {
        if (!TemporalUtils.requireNewTarget(context, "PlainYearMonth")) {
            return JSUndefined.INSTANCE;
        }

        int first = TemporalUtils.toIntegerThrowOnInfinity(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        int second = TemporalUtils.toIntegerThrowOnInfinity(context, JSValue.argumentOrUndefined(args, 1));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        TemporalCalendarId calendarId = TemporalCalendarId.fromConstructorArgument(context,
                JSValue.argumentOrUndefined(args, 2));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        int reference = TemporalUtils.optionalIntegerArgument(context, args, 3, referenceDefault);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        return factory.create(context, first, second, calendarId, reference);
    }

    static JSValue dateFromFields(JSContext context, JSObject source, JSValue options) {
        TemporalCalendarId calendar = TemporalFields.calendar(context, source);
        TemporalFields fields = calendar == null
                ? null
                : TemporalFields.read(context, source, calendar, TemporalFields.DATE, false);
        String overflow = fields == null ? null : TemporalOptions.overflow(context, options, "Temporal.PlainDate.from");
        TemporalPartialDate partial = overflow == null ? null : fields.date(overflow);
        if (partial == null) {
            return JSUndefined.INSTANCE;
        }
        if (!partial.isDate()) {
            return TemporalError.DATE_FIELDS_MISSING.undefined(context);
        }
        IsoDate date = partial.toDate(context, calendar, overflow);
        return date == null ? JSUndefined.INSTANCE : JSTemporalPlainDate.create(context, date, calendar);
    }

    static JSValue monthDay(JSContext context, TemporalCalendarId calendar, TemporalPartialDate fields,
            String overflow) {
        IsoDate date = fields.toMonthDay(context, calendar, overflow);
        return date == null ? JSUndefined.INSTANCE : JSTemporalPlainMonthDay.create(context, date, calendar);
    }

    static JSValue monthDayFromFields(JSContext context, JSObject source, JSValue options) {
        TemporalCalendarId calendar = TemporalFields.calendar(context, source);
        TemporalFields fields = calendar == null
                ? null
                : TemporalFields.read(context, source, calendar, TemporalFields.DATE, false);
        String overflow = fields == null
                ? null
                : TemporalOptions.overflow(context, options, "Temporal.PlainMonthDay.from");
        TemporalPartialDate partial = overflow == null ? null : fields.date(overflow);
        return partial == null ? JSUndefined.INSTANCE : monthDay(context, calendar, partial, overflow);
    }

    /** The month and the day of a date, which exist in the calendar. */
    static JSValue monthDayOf(JSContext context, IsoDate date, TemporalCalendarId calendar) {
        IsoCalendarDate fields = date.toIsoCalendarDate(calendar);
        return monthDay(context, calendar, new TemporalPartialDate(fields.day(), null,
                IsoMonth.parseByMonthCode(fields.monthCode()), null, null, null), "constrain");
    }

    /** Read the argument of a method {@code with}, which has to have one of the fields. */
    public static TemporalFields partial(JSContext context, JSObject source, TemporalCalendarId calendar, int groups) {
        TemporalFields fields = TemporalFields.read(context, source, calendar, groups, false);
        return fields == null || fields.hasAny() ? fields : TemporalError.CALENDAR_FIELD_MISSING.reject(context);
    }

    static JSValue yearMonth(JSContext context, TemporalCalendarId calendar, TemporalPartialDate fields,
            String overflow) {
        IsoDate date = calendarYearMonth(context, calendar, fields, overflow);
        return date == null ? JSUndefined.INSTANCE : JSTemporalPlainYearMonth.create(context, date, calendar);
    }

    static JSValue yearMonthFromFields(JSContext context, JSObject source, JSValue options) {
        TemporalCalendarId calendar = TemporalFields.calendar(context, source);
        TemporalFields fields = calendar == null
                ? null
                : TemporalFields.read(context, source, calendar, TemporalFields.MONTH | TemporalFields.YEAR, false);
        String overflow = fields == null
                ? null
                : TemporalOptions.overflow(context, options, "Temporal.PlainYearMonth.from");
        TemporalPartialDate partial = overflow == null ? null : fields.date(overflow);
        return partial == null ? JSUndefined.INSTANCE : yearMonth(context, calendar, partial, overflow);
    }

    /** The year and the month of a date, which exist in the calendar. */
    static JSValue yearMonthOf(JSContext context, IsoDate date, TemporalCalendarId calendar) {
        IsoCalendarDate fields = date.toIsoCalendarDate(calendar);
        return yearMonth(context, calendar, new TemporalPartialDate(null, null,
                IsoMonth.parseByMonthCode(fields.monthCode()), fields.year(), null, null), "constrain");
    }

    @FunctionalInterface
    interface PartialDateFactory {
        JSValue create(JSContext context, int first, int second, TemporalCalendarId calendar, int reference);
    }
}
