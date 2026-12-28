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

import com.caoccao.qjs4j.builtins.temporal.TemporalLocaleFormat;
import com.caoccao.qjs4j.builtins.temporal.TemporalReceiver;
import com.caoccao.qjs4j.builtins.temporal.duration.TemporalCalendarDifference;
import com.caoccao.qjs4j.builtins.temporal.duration.TemporalDateAddition;
import com.caoccao.qjs4j.builtins.temporal.duration.TemporalDateArithmetic;
import com.caoccao.qjs4j.builtins.temporal.zoned.TemporalOffsetInterpretation;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalFields;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalPartialDate;

import java.math.BigInteger;

/**
 * Implementation of Temporal.PlainDate prototype methods.
 */
public final class TemporalPlainDatePrototype {
    private static final TemporalDateArithmetic<JSTemporalPlainDate> ARITHMETIC = new TemporalDateArithmetic<>(
            TemporalReceiver.PLAIN_DATE, TemporalDateAddition::apply,
            (context, left, right, options, sinceOperation) -> TemporalCalendarDifference.between(context, left, right,
                    options, sinceOperation, TemporalUnit.DAY));
    private static final TemporalReceiver<JSTemporalPlainDate> RECEIVER = TemporalReceiver.PLAIN_DATE;

    private TemporalPlainDatePrototype() {
    }

    public static JSValue add(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.shift(context, thisArg, args, 1);
    }

    public static JSValue daysInWeek(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDateProperty.daysInWeek(context, thisArg, RECEIVER);
    }

    public static JSValue equals(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.equalTo(context, thisArg, args, JSTemporalCalendarDate::sameDate);
    }

    public static JSValue since(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.between(context, thisArg, args, true);
    }

    public static JSValue subtract(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.shift(context, thisArg, args, -1);
    }

    public static JSValue toJSON(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "toJSON", plainDate -> new JSString(plainDate.getIsoDate().toString()));
    }

    public static JSValue toLocaleString(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalLocaleFormat.formatDate(context, thisArg, args, RECEIVER);
    }

    public static JSValue toPlainDateTime(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalPlainDate plainDate = RECEIVER.require(context, thisArg, "toPlainDateTime");
        if (plainDate == null) {
            return JSUndefined.INSTANCE;
        }
        IsoTime time = TemporalPlainTimeConstructor.optionalTime(context, args);
        if (time == null) {
            return JSUndefined.INSTANCE;
        }

        return TemporalPlainDateTimeConstructor.dateTime(context, plainDate.getIsoDate(), time,
                plainDate.getCalendarId());
    }

    public static JSValue toPlainMonthDay(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalPlainDate plainDate = RECEIVER.require(context, thisArg, "toPlainMonthDay");
        if (plainDate == null) {
            return JSUndefined.INSTANCE;
        }
        return TemporalCalendarFields.monthDayOf(context, plainDate.getIsoDate(), plainDate.getCalendarId());
    }

    public static JSValue toPlainYearMonth(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalPlainDate plainDate = RECEIVER.require(context, thisArg, "toPlainYearMonth");
        if (plainDate == null) {
            return JSUndefined.INSTANCE;
        }
        return TemporalCalendarFields.yearMonthOf(context, plainDate.getIsoDate(), plainDate.getCalendarId());
    }

    public static JSValue toStringMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDateFormat.formatDate(context, thisArg, args, RECEIVER);
    }

    public static JSValue toZonedDateTime(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalPlainDate plainDate = RECEIVER.require(context, thisArg, "toZonedDateTime");
        if (plainDate == null) {
            return JSUndefined.INSTANCE;
        }

        JSValue item = JSValue.argumentOrUndefined(args, 0);
        JSValue timeZoneLike = item;
        JSValue plainTimeLike = JSUndefined.INSTANCE;
        if (item instanceof JSObject itemObject) {
            JSValue maybeTimeZone = itemObject.get(JSPropertyKey.TIME_ZONE);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!(maybeTimeZone instanceof JSUndefined) && maybeTimeZone != null) {
                timeZoneLike = maybeTimeZone;
                plainTimeLike = itemObject.get(JSPropertyKey.fromString("plainTime"));
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
            }
        }

        String timeZoneId = TemporalTimeZone.toTimeZoneIdentifier(context, timeZoneLike);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        IsoDate isoDate = plainDate.getIsoDate();
        boolean hasPlainTimeArgument = !(plainTimeLike instanceof JSUndefined) && plainTimeLike != null;
        IsoTime isoTime = IsoTime.MIDNIGHT;
        if (hasPlainTimeArgument) {
            JSValue temporalTime = TemporalPlainTimeConstructor.toTemporalTime(context, plainTimeLike,
                    JSUndefined.INSTANCE);
            if (context.hasPendingException() || !(temporalTime instanceof JSTemporalPlainTime plainTime)) {
                return JSUndefined.INSTANCE;
            }
            isoTime = plainTime.getIsoTime();
            if (!isoDate.atTime(isoTime).requireInRange(context)) {
                return JSUndefined.INSTANCE;
            }
        }

        BigInteger epochNanoseconds = hasPlainTimeArgument
                ? isoDate.atTime(isoTime).toEpochNanoseconds(timeZoneId)
                : TemporalTimeZone.startOfDayToEpochNanoseconds(isoDate, timeZoneId);
        if (!TemporalOffsetInterpretation.requireInstant(context, epochNanoseconds, timeZoneId)) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalZonedDateTime.create(context, epochNanoseconds, timeZoneId, plainDate.getCalendarId());
    }

    public static JSValue until(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.between(context, thisArg, args, false);
    }

    public static JSValue valueOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.rejectValueOf(context);
    }

    public static JSValue with(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.withFields(context, thisArg, args, TemporalPlainDatePrototype::withFields);
    }

    public static JSValue withCalendar(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.withCalendar(context, thisArg, args, (childContext, plainDate,
                calendarId) -> JSTemporalPlainDate.create(childContext, plainDate.getIsoDate(), calendarId));
    }

    private static JSValue withFields(JSContext context, JSTemporalPlainDate plainDate, JSObject source,
            JSValue[] args) {
        TemporalCalendarId calendar = plainDate.getCalendarId();
        TemporalFields fields = TemporalCalendarFields.partial(context, source, calendar, TemporalFields.DATE);
        String overflow = fields == null
                ? null
                : TemporalOptions.overflow(context, JSValue.argumentOrUndefined(args, 1),
                        "Temporal.PlainDate.prototype.with");
        TemporalPartialDate partial = overflow == null ? null : fields.date(overflow);
        IsoDate date = partial == null ? null : partial.replaceIn(context, plainDate.getIsoDate(), calendar, overflow);
        return date == null ? JSUndefined.INSTANCE : JSTemporalPlainDate.create(context, date, calendar);
    }

}
