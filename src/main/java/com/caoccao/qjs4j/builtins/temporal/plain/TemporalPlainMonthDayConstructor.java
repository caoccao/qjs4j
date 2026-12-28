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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.iso.IsoString;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;

/**
 * Implementation of Temporal.PlainMonthDay constructor and static methods.
 */
public final class TemporalPlainMonthDayConstructor {
    private static final String METHOD = "Temporal.PlainMonthDay.from";

    private TemporalPlainMonthDayConstructor() {
    }

    /**
     * Temporal.PlainMonthDay(isoMonth, isoDay, calendar?, referenceISOYear?)
     */
    public static JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalCalendarFields.constructPartialDate(context, args, IsoDate.REFERENCE_ISO_YEAR,
                TemporalPlainMonthDayConstructor::create);
    }

    private static JSValue create(JSContext context, int isoMonth, int isoDay, TemporalCalendarId calendarId,
            int referenceYear) {
        IsoDate isoDate = new IsoDate(referenceYear, isoMonth, isoDay);
        if (!isoDate.isReal()) {
            return TemporalError.INVALID_ISO_DATE.undefined(context);
        }
        if (!isoDate.isWithinSupportedRange()) {
            return TemporalError.DATE_OUT_OF_RANGE.undefined(context);
        }

        JSObject resolvedPrototype = TemporalUtils.resolveTemporalPrototype(context, "PlainMonthDay");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalPlainMonthDay.create(context, isoDate, calendarId, resolvedPrototype);
    }

    /**
     * Temporal.PlainMonthDay.from(item, options?)
     */
    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue item = JSValue.argumentOrUndefined(args, 0);
        JSValue options = JSValue.argumentOrUndefined(args, 1);
        return toTemporalMonthDay(context, item, options);
    }

    private static JSValue monthDayFromString(JSContext context, String input, JSValue options) {
        IsoString parsed = IsoStringParser.parseMonthDay(context, input);
        if (parsed == null || TemporalOptions.overflow(context, options, METHOD) == null) {
            return JSUndefined.INSTANCE;
        }
        IsoDate date = parsed.date();
        if (parsed.calendar() == TemporalCalendarId.ISO8601) {
            return JSTemporalPlainMonthDay.create(context,
                    new IsoDate(IsoDate.REFERENCE_ISO_YEAR, date.month(), date.day()), parsed.calendar());
        }
        return date.isWithinSupportedRange()
                ? TemporalCalendarFields.monthDayOf(context, date, parsed.calendar())
                : TemporalError.DATE_OUT_OF_RANGE.undefined(context);
    }

    public static JSValue toTemporalMonthDay(JSContext context, JSValue item, JSValue options) {
        if (item instanceof JSTemporalPlainMonthDay plainMonthDay) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            return JSTemporalPlainMonthDay.create(context, plainMonthDay.getIsoDate(), plainMonthDay.getCalendarId());
        }
        if (item instanceof JSObject itemObject) {
            return TemporalCalendarFields.monthDayFromFields(context, itemObject, options);
        }
        if (item instanceof JSString itemString) {
            return monthDayFromString(context, itemString.value(), options);
        }
        return TemporalError.MONTH_DAY_ARGUMENT.undefined(context);
    }

}
