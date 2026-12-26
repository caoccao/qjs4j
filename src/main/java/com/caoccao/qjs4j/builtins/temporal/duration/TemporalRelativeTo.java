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

package com.caoccao.qjs4j.builtins.temporal.duration;

import com.caoccao.qjs4j.builtins.temporal.zoned.TemporalZonedDateTimeConstructor;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.iso.IsoCalendarDateTime;
import com.caoccao.qjs4j.core.temporal.iso.IsoDateTimeParser;
import com.caoccao.qjs4j.core.temporal.timezone.TemporalZonedDateTimeOptions;
import com.caoccao.qjs4j.core.temporal.timezone.TemporalZonedDateTimePropertyBagData;

import java.math.BigInteger;

/**
 * The value of the option {@code relativeTo}, from which on a duration is measured: a date, or an instant in a time
 * zone.
 *
 * @param calendar
 *            the calendar, which decides how long years and months are
 * @param date
 *            the date, or null for an instant
 * @param epochNanoseconds
 *            the instant, or null for a date
 * @param timeZoneId
 *            the time zone of the instant
 */
record TemporalRelativeTo(TemporalCalendarId calendar, IsoDate date, BigInteger epochNanoseconds, String timeZoneId) {

    private static TemporalRelativeTo of(JSContext context, IsoDate date, TemporalCalendarId calendar) {
        return date.isWithinSupportedRange()
                ? new TemporalRelativeTo(calendar, date, null, null)
                : TemporalError.DURATION_FIELD_OUT_OF_RANGE.reject(context);
    }

    /** The durations that begin there. */
    TemporalRelativeDuration durations(JSContext context) {
        return epochNanoseconds == null
                ? TemporalRelativeDuration.from(context, date.atTime(IsoTime.MIDNIGHT), calendar)
                : TemporalRelativeDuration.from(context, epochNanoseconds, timeZoneId, calendar);
    }

    private static TemporalRelativeTo parsePropertyBag(JSContext context, JSObject object) {
        TemporalZonedDateTimePropertyBagData fields = TemporalZonedDateTimeConstructor
                .parseZonedDateTimePropertyBag(context, object, false);
        if (fields == null || context.hasPendingException()) {
            return null;
        }
        if (fields.timeZoneId() != null) {
            return parseRelativeToValue(context, TemporalZonedDateTimeConstructor
                    .createZonedDateTimeFromPropertyBag(context, fields, TemporalZonedDateTimeOptions.DEFAULT_FROM));
        }
        String monthCode = fields.parsedMonthCode() == null ? null : fields.parsedMonthCode().monthCode();
        IsoDate date = IsoDate.calendarDateToIsoDate(context, fields.calendarId(), fields.year(), fields.month(),
                monthCode, fields.day(), "constrain");
        return date == null || context.hasPendingException() ? null : of(context, date, fields.calendarId());
    }

    static TemporalRelativeTo parseRelativeToOption(JSContext context, JSValue optionsValue) {
        if (JSTypeChecking.isUndefinedOrMissing(optionsValue)) {
            return null;
        }
        if (!(optionsValue instanceof JSObject optionsObject)) {
            return TemporalError.INVALID_OPTIONS.reject(context);
        }
        JSValue relativeToValue = optionsObject.get(JSPropertyKey.fromString("relativeTo"));
        return context.hasPendingException() ? null : parseRelativeToValue(context, relativeToValue);
    }

    /**
     * GetTemporalRelativeToOption, after the property has been read.
     *
     * @param context
     *            the context
     * @param value
     *            the value of the property
     * @return the value as a date or an instant, or null for undefined and after an error
     */
    static TemporalRelativeTo parseRelativeToValue(JSContext context, JSValue value) {
        if (context.hasPendingException() || JSTypeChecking.isUndefinedOrMissing(value)) {
            return null;
        }
        if (value instanceof JSTemporalPlainDate plainDate) {
            return of(context, plainDate.getIsoDate(), plainDate.getCalendarId());
        }
        if (value instanceof JSTemporalPlainDateTime plainDateTime) {
            return of(context, plainDateTime.getIsoDateTime().date(), plainDateTime.getCalendarId());
        }
        if (value instanceof JSTemporalZonedDateTime zonedDateTime) {
            return new TemporalRelativeTo(zonedDateTime.getCalendarId(), null, zonedDateTime.getEpochNanoseconds(),
                    zonedDateTime.getTimeZoneId());
        }
        if (value instanceof JSString string) {
            return parseString(context, string);
        }
        if (value instanceof JSObject object) {
            return parsePropertyBag(context, object);
        }
        return TemporalError.INVALID_RELATIVE_TO.reject(context);
    }

    private static TemporalRelativeTo parseString(JSContext context, JSString string) {
        if (IsoDateTimeParser.hasTimeZoneAnnotation(string.value())) {
            return parseRelativeToValue(context,
                    TemporalZonedDateTimeConstructor.toTemporalZonedDateTime(context, string));
        }
        IsoCalendarDateTime parsed = IsoCalendarDateTime.parseDateTimeString(context, string.value());
        return parsed == null || context.hasPendingException() ? null : of(context, parsed.date(), parsed.calendar());
    }
}
