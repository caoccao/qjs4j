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

package com.caoccao.qjs4j.builtins.temporal.zoned;

import com.caoccao.qjs4j.builtins.temporal.TemporalReceiver;
import com.caoccao.qjs4j.builtins.temporal.instant.TemporalInstantConstructor;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalFields;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalPartialDate;
import com.caoccao.qjs4j.core.temporal.iso.IsoString;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;
import com.caoccao.qjs4j.core.temporal.timezone.TemporalZonedDateTimeOptions;

import java.math.BigInteger;
import java.time.*;

/**
 * Implementation of Temporal.ZonedDateTime constructor and static methods.
 */
public final class TemporalZonedDateTimeConstructor {
    /** The fields of a time in a time zone. */
    public static final int FIELDS = TemporalFields.DATE | TemporalFields.TIME | TemporalFields.OFFSET
            | TemporalFields.TIME_ZONE;

    private TemporalZonedDateTimeConstructor() {
    }

    /**
     * Temporal.ZonedDateTime.compare(one, two)
     */
    public static JSValue compare(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalReceiver.ZONED_DATE_TIME.compare(context, args,
                (left, right) -> left.getEpochNanoseconds().compareTo(right.getEpochNanoseconds()));
    }

    /**
     * Temporal.ZonedDateTime(epochNanoseconds, timeZone, calendar?)
     */
    public static JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!TemporalUtils.requireNewTarget(context, "ZonedDateTime")) {
            return JSUndefined.INSTANCE;
        }

        BigInteger epochNanoseconds = TemporalInstantConstructor.readEpochNanoseconds(context,
                JSValue.argumentOrUndefined(args, 0));
        if (epochNanoseconds == null) {
            return JSUndefined.INSTANCE;
        }

        if (!(JSValue.argumentOrUndefined(args, 1) instanceof JSString timeZoneString)) {
            return TemporalError.TIME_ZONE_NOT_STRING.undefined(context);
        }
        String timeZoneId = TemporalTimeZone.fromIdentifier(context, timeZoneString.value());
        if (context.hasPendingException() || timeZoneId == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalCalendarId calendarId = TemporalCalendarId.fromConstructorArgument(context,
                JSValue.argumentOrUndefined(args, 2));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        JSObject resolvedPrototype = TemporalUtils.resolveTemporalPrototype(context, "ZonedDateTime");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalZonedDateTime.create(context, epochNanoseconds, timeZoneId, calendarId, resolvedPrototype);
    }

    private static JSValue create(JSContext context, BigInteger instant, String timeZoneId,
            TemporalCalendarId calendar) {
        return instant == null
                ? JSUndefined.INSTANCE
                : JSTemporalZonedDateTime.create(context, instant, timeZoneId, calendar);
    }

    /**
     * Temporal.ZonedDateTime.from(item, options?)
     */
    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue item = JSValue.argumentOrUndefined(args, 0);
        JSValue optionsArg = JSValue.argumentOrUndefined(args, 1);

        return toTemporalZonedDateTime(context, item, optionsArg);
    }

    private static JSValue fromFields(JSContext context, JSObject source, JSValue options) {
        TemporalCalendarId calendar = TemporalFields.calendar(context, source);
        TemporalFields fields = calendar == null ? null : TemporalFields.read(context, source, calendar, FIELDS, true);
        return fields == null
                ? JSUndefined.INSTANCE
                : fromFields(context, fields, calendar, readOptions(context, options));
    }

    /**
     * Create a time from fields that have been read.
     *
     * @param context
     *            the context
     * @param fields
     *            the fields, with a time zone
     * @param calendar
     *            the calendar
     * @param options
     *            how to resolve invalid and ambiguous fields, or null after an error
     * @return the time, or undefined after an error
     */
    public static JSValue fromFields(JSContext context, TemporalFields fields, TemporalCalendarId calendar,
            TemporalZonedDateTimeOptions options) {
        TemporalPartialDate partial = options == null ? null : fields.date(options.overflow());
        IsoTime time = partial == null ? null : fields.time(options.overflow(), IsoTime.MIDNIGHT);
        IsoDate date = time == null ? null : partial.toDate(context, calendar, options.overflow());
        return date == null
                ? JSUndefined.INSTANCE
                : create(context, TemporalOffsetInterpretation.interpret(context, date, time, fields.offset(), false,
                        fields.timeZoneId(), options), fields.timeZoneId(), calendar);
    }

    /**
     * Create a time from a string that has been read.
     *
     * @param context
     *            the context
     * @param parsed
     *            what the string has, with a time zone
     * @param options
     *            how to resolve ambiguous times, or null after an error
     * @return the time, or undefined after an error
     */
    public static JSValue fromString(JSContext context, IsoString parsed, TemporalZonedDateTimeOptions options) {
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        if (!parsed.date().isWithinSupportedRange()) {
            return TemporalError.DATE_OUT_OF_RANGE.undefined(context);
        }
        return create(context, TemporalOffsetInterpretation.interpret(context, parsed.date(), parsed.time(),
                parsed.offset(), true, parsed.timeZoneId(), options), parsed.timeZoneId(), parsed.calendar());
    }

    private static TemporalZonedDateTimeOptions readOptions(JSContext context, JSValue options) {
        return TemporalZonedDateTimeOptions.read(context, options, "reject", "Temporal.ZonedDateTime.from");
    }

    public static JSValue toTemporalZonedDateTime(JSContext context, JSValue item) {
        return toTemporalZonedDateTime(context, item, JSUndefined.INSTANCE);
    }

    private static JSValue toTemporalZonedDateTime(JSContext context, JSValue item, JSValue options) {
        if (item instanceof JSTemporalZonedDateTime zonedDateTime) {
            return readOptions(context, options) == null
                    ? JSUndefined.INSTANCE
                    : JSTemporalZonedDateTime.create(context, zonedDateTime.getEpochNanoseconds(),
                            zonedDateTime.getTimeZoneId(), zonedDateTime.getCalendarId());
        }
        if (item instanceof JSObject source) {
            return fromFields(context, source, options);
        }
        if (item instanceof JSString text) {
            IsoString parsed = IsoStringParser.parseZonedDateTime(context, text.value(),
                    timeZone -> TemporalTimeZone.fromAnnotation(context, timeZone));
            return parsed == null ? JSUndefined.INSTANCE : fromString(context, parsed, readOptions(context, options));
        }
        return TemporalError.ZONED_DATE_TIME_ARGUMENT.undefined(context);
    }

    public static JSTemporalZonedDateTime toTemporalZonedDateTimeObject(JSContext context, JSValue item) {
        return TemporalReceiver.ZONED_DATE_TIME.convert(context, item);
    }
}
