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

package com.caoccao.qjs4j.builtins.temporal.duration;

import com.caoccao.qjs4j.builtins.temporal.zoned.TemporalZonedDateTimeConstructor;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalFields;
import com.caoccao.qjs4j.core.temporal.TemporalOverflow;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalPartialDate;
import com.caoccao.qjs4j.core.temporal.iso.IsoString;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;
import com.caoccao.qjs4j.core.temporal.timezone.TemporalZonedDateTimeOptions;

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
                : TemporalError.DATE_OUT_OF_RANGE.reject(context);
    }

    /** The durations that begin there. */
    TemporalRelativeDuration durations(JSContext context) {
        return epochNanoseconds == null
                ? TemporalRelativeDuration.from(context, date.atTime(IsoTime.MIDNIGHT), calendar)
                : TemporalRelativeDuration.from(context, epochNanoseconds, timeZoneId, calendar);
    }

    private static TemporalRelativeTo fromFields(JSContext context, JSObject source) {
        TemporalCalendarId calendar = TemporalFields.calendar(context, source);
        TemporalFields fields = calendar == null
                ? null
                : TemporalFields.read(context, source, calendar, TemporalZonedDateTimeConstructor.FIELDS, false);
        if (fields == null) {
            return null;
        }
        if (fields.timeZoneId() != null) {
            return parseRelativeToValue(context, TemporalZonedDateTimeConstructor.fromFields(context, fields, calendar,
                    TemporalZonedDateTimeOptions.DEFAULT_FROM));
        }
        TemporalPartialDate partial = fields.date(TemporalOverflow.CONSTRAIN.jsName());
        if (!partial.isDate()) {
            return TemporalError.DATE_FIELDS_MISSING.reject(context);
        }
        IsoDate date = partial.toDate(context, calendar, TemporalOverflow.CONSTRAIN.jsName());
        return date == null ? null : of(context, date, calendar);
    }

    /**
     * Read the option from an argument that can be undefined.
     *
     * @param context
     *            the context
     * @param options
     *            the argument
     * @return the value, or undefined without one and after an error
     */
    static JSValue read(JSContext context, JSValue options) {
        if (options instanceof JSUndefined) {
            return options;
        }
        if (options instanceof JSObject object) {
            JSValue value = object.get(JSPropertyKey.fromString("relativeTo"));
            return context.hasPendingException() || value == null ? JSUndefined.INSTANCE : value;
        }
        context.throwTypeError("Temporal error: Option must be object: relativeTo.");
        return JSUndefined.INSTANCE;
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
            return fromString(context, string.value());
        }
        if (value instanceof JSObject object) {
            return fromFields(context, object);
        }
        return TemporalError.RELATIVE_TO_ARGUMENT.reject(context);
    }

    private static TemporalRelativeTo fromString(JSContext context, String text) {
        IsoString parsed = IsoStringParser.parseRelativeTo(context, text,
                timeZone -> TemporalTimeZone.fromAnnotation(context, timeZone));
        if (parsed == null) {
            return null;
        }
        return parsed.timeZoneId() == null
                ? of(context, parsed.date(), parsed.calendar())
                : parseRelativeToValue(context, TemporalZonedDateTimeConstructor.fromString(context, parsed,
                        TemporalZonedDateTimeOptions.DEFAULT_FROM));
    }
}
