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

package com.caoccao.qjs4j.builtins.temporal;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.intl.IntlDateTimeFormatBuiltins;
import com.caoccao.qjs4j.core.intl.JSIntlObject;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.calendar.IsoCalendarDate;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;

/** Intl.DateTimeFormat setup shared by the Temporal toLocaleString methods. */
public final class TemporalLocaleFormat {
    private TemporalLocaleFormat() {
    }

    /**
     * {@code Temporal.ZonedDateTime.prototype.toLocaleString}: the instant, in the object's time zone and with its
     * calendar, which is the ISO calendar or the formatter's.
     */
    public static JSValue format(JSContext context, JSTemporalZonedDateTime zonedDateTime, JSValue[] args) {
        JSValue formatter = JSIntlObject.createDateTimeFormat(context, null, args, "any", "all",
                zonedDateTime.getTimeZoneId(), "Temporal.ZonedDateTime.prototype.toLocaleString");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (zonedDateTime.getCalendarId() != TemporalCalendarId.ISO8601
                && !matchesCalendar(context, formatter, zonedDateTime.getCalendarId())) {
            return JSUndefined.INSTANCE;
        }
        JSValue instant = JSTemporalInstant.create(context, zonedDateTime.getEpochNanoseconds());
        return context.hasPendingException()
                ? JSUndefined.INSTANCE
                : IntlDateTimeFormatBuiltins.format(context, formatter, new JSValue[]{instant});
    }

    private static JSValue formatDate(JSContext context, JSTemporalCalendarDate date, JSValue[] args, String method) {
        JSValue formatter = JSIntlObject.createDateTimeFormat(context, null, args, "date", "date", null, method);
        if (context.hasPendingException() || (!(date instanceof JSTemporalPlainDate)
                && !matchesCalendar(context, formatter, date.getCalendarId()))) {
            return JSUndefined.INSTANCE;
        }
        if (date instanceof JSTemporalPlainYearMonth && date.getCalendarId() != TemporalCalendarId.ISO8601) {
            IsoCalendarDate fields = date.toIsoCalendarDate();
            IsoDate middle = IsoDate.calendarDateToIsoDate(context, date.getCalendarId(), fields.year(), null,
                    fields.monthCode(), 15, "constrain");
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (middle != null) {
                date = JSTemporalPlainYearMonth.create(context, middle, date.getCalendarId());
            }
        }
        return IntlDateTimeFormatBuiltins.format(context, formatter, new JSValue[]{date});
    }

    public static <T extends JSTemporalCalendarDate> JSValue formatDate(JSContext context, JSValue receiver,
            JSValue[] args, TemporalReceiver<T> type) {
        T date = type.require(context, receiver, "toLocaleString");
        return date == null
                ? JSUndefined.INSTANCE
                : formatDate(context, date, args, type.typeName() + ".prototype.toLocaleString");
    }

    /**
     * The {@code toLocaleString} of an object with a time.
     *
     * @param components
     *            the components to show when the options name none: "all", or "time" for an object without a date
     * @param method
     *            the method, for the errors to name
     */
    public static JSValue formatDateTime(JSContext context, JSValue value, JSValue[] args, String components,
            String method) {
        JSValue formatter = JSIntlObject.createDateTimeFormat(context, null, args,
                "time".equals(components) ? "time" : "any", components, null, method);
        return context.hasPendingException()
                ? JSUndefined.INSTANCE
                : IntlDateTimeFormatBuiltins.format(context, formatter, new JSValue[]{value});
    }

    static boolean matchesCalendar(JSContext context, JSValue formatter, TemporalCalendarId calendar) {
        JSValue options = IntlDateTimeFormatBuiltins.resolvedOptions(context, formatter, JSValue.NO_ARGS);
        if (context.hasPendingException()) {
            return false;
        }
        if (options instanceof JSObject object) {
            JSValue value = object.get(JSPropertyKey.CALENDAR);
            if (context.hasPendingException()) {
                return false;
            }
            TemporalCalendarId formatterCalendar = TemporalCalendarId.fromConstructorArgument(context, value);
            if (context.hasPendingException()) {
                return false;
            }
            if (!calendar.equals(formatterCalendar)) {
                context.throwRangeError("Mismatched calendars.");
                return false;
            }
        }
        return true;
    }
}
