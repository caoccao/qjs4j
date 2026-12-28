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

import com.caoccao.qjs4j.builtins.temporal.TemporalReceiver;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalFields;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalPartialDate;
import com.caoccao.qjs4j.core.temporal.iso.IsoString;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;

/**
 * Implementation of Temporal.PlainDateTime constructor and static methods.
 */
public final class TemporalPlainDateTimeConstructor {
    private static final String METHOD = "Temporal.PlainDateTime.from";

    private TemporalPlainDateTimeConstructor() {
    }

    /**
     * Temporal.PlainDateTime.compare(one, two)
     */
    public static JSValue compare(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalReceiver.PLAIN_DATE_TIME.compare(context, args,
                (left, right) -> left.getIsoDateTime().compareTo(right.getIsoDateTime()));
    }

    /**
     * Temporal.PlainDateTime(isoYear, isoMonth, isoDay, hour?, minute?, second?, millisecond?, microsecond?,
     * nanosecond?, calendar?)
     */
    public static JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!TemporalUtils.requireNewTarget(context, "PlainDateTime")) {
            return JSUndefined.INSTANCE;
        }

        IsoDate isoDate = TemporalPlainDateConstructor.readDateArguments(context, args);
        if (isoDate == null) {
            return JSUndefined.INSTANCE;
        }

        IsoTime isoTime = TemporalPlainTimeConstructor.readTimeArguments(context, args, 3);
        if (isoTime == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalCalendarId calendarId = TemporalCalendarId.fromConstructorArgument(context,
                JSValue.argumentOrUndefined(args, 9));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        if (!isoDate.isReal()) {
            return TemporalError.INVALID_ISO_DATE.undefined(context);
        }

        if (!isoTime.isValid()) {
            return TemporalError.INVALID_TIME.undefined(context);
        }

        IsoDateTime isoDateTime = isoDate.atTime(isoTime);
        if (!isoDateTime.requireInRange(context)) {
            return JSUndefined.INSTANCE;
        }
        JSObject resolvedPrototype = TemporalUtils.resolveTemporalPrototype(context, "PlainDateTime");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalPlainDateTime.create(context, isoDateTime, calendarId, resolvedPrototype);
    }

    /** Create a date and time, unless the date is null because of an error. */
    static JSValue dateTime(JSContext context, IsoDate date, IsoTime time, TemporalCalendarId calendar) {
        if (date == null) {
            return JSUndefined.INSTANCE;
        }
        IsoDateTime dateTime = date.atTime(time);
        return dateTime.requireInRange(context)
                ? JSTemporalPlainDateTime.create(context, dateTime, calendar)
                : JSUndefined.INSTANCE;
    }

    private static JSValue dateTimeFromFields(JSContext context, JSObject source, JSValue options) {
        TemporalCalendarId calendar = TemporalFields.calendar(context, source);
        TemporalFields fields = calendar == null
                ? null
                : TemporalFields.read(context, source, calendar, TemporalFields.DATE | TemporalFields.TIME, false);
        String overflow = fields == null ? null : TemporalOptions.overflow(context, options, METHOD);
        TemporalPartialDate partial = overflow == null ? null : fields.date(overflow);
        IsoTime time = partial == null ? null : fields.time(overflow, IsoTime.MIDNIGHT);
        if (time == null) {
            return JSUndefined.INSTANCE;
        }
        if (!fields.hasAny()) {
            return TemporalError.DATE_TIME_FIELDS_MISSING.undefined(context);
        }
        return dateTime(context, partial.toDate(context, calendar, overflow), time, calendar);
    }

    private static JSValue dateTimeFromString(JSContext context, String input, JSValue options) {
        IsoString parsed = IsoStringParser.parseDateTime(context, input);
        return parsed == null || TemporalOptions.overflow(context, options, METHOD) == null
                ? JSUndefined.INSTANCE
                : dateTime(context, parsed.date(), parsed.timeOrMidnight(), parsed.calendar());
    }

    /**
     * Temporal.PlainDateTime.from(item, options?)
     */
    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue item = JSValue.argumentOrUndefined(args, 0);
        JSValue options = JSValue.argumentOrUndefined(args, 1);
        return toTemporalDateTime(context, item, options);
    }

    /**
     * ToTemporalDateTime abstract operation.
     */
    public static JSValue toTemporalDateTime(JSContext context, JSValue item, JSValue options) {
        if (item instanceof JSTemporalPlainDateTime plainDateTime) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            return JSTemporalPlainDateTime.create(context, plainDateTime.getIsoDateTime(),
                    plainDateTime.getCalendarId());
        }
        if (item instanceof JSTemporalPlainDate plainDate) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            return dateTime(context, plainDate.getIsoDate(), IsoTime.MIDNIGHT, plainDate.getCalendarId());
        }
        if (item instanceof JSTemporalZonedDateTime zonedDateTime) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            IsoDateTime localDateTime = zonedDateTime.toLocalDateTime();
            return JSTemporalPlainDateTime.create(context, localDateTime, zonedDateTime.getCalendarId());
        }
        if (item instanceof JSObject itemObject) {
            return dateTimeFromFields(context, itemObject, options);
        }
        if (item instanceof JSString itemString) {
            return dateTimeFromString(context, itemString.value(), options);
        }
        return TemporalError.DATE_TIME_ARGUMENT.undefined(context);
    }

}
