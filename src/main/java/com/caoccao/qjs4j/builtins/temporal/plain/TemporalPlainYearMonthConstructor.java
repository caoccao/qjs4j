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
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.iso.IsoString;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;

/**
 * Implementation of Temporal.PlainYearMonth constructor and static methods.
 */
public final class TemporalPlainYearMonthConstructor {
    private static final String METHOD = "Temporal.PlainYearMonth.from";

    private TemporalPlainYearMonthConstructor() {
    }

    /**
     * Temporal.PlainYearMonth.compare(one, two)
     */
    public static JSValue compare(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalReceiver.PLAIN_YEAR_MONTH.compare(context, args,
                (left, right) -> left.getIsoDate().compareTo(right.getIsoDate()));
    }

    /**
     * Temporal.PlainYearMonth(isoYear, isoMonth, calendar?, referenceISODay?)
     */
    public static JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalCalendarFields.constructPartialDate(context, args, 1, TemporalPlainYearMonthConstructor::create);
    }

    private static JSValue create(JSContext context, int isoYear, int isoMonth, TemporalCalendarId calendarId,
            int referenceDay) {
        IsoDate isoDate = new IsoDate(isoYear, isoMonth, referenceDay);
        if (!isoDate.isReal()) {
            return TemporalError.INVALID_ISO_DATE.undefined(context);
        }
        if (!IsoDate.isValidYearMonth(isoYear, isoMonth)) {
            return TemporalError.YEAR_MONTH_OUT_OF_RANGE.undefined(context);
        }

        JSObject resolvedPrototype = TemporalUtils.resolveTemporalPrototype(context, "PlainYearMonth");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalPlainYearMonth.create(context, isoDate, calendarId, resolvedPrototype);
    }

    /**
     * Temporal.PlainYearMonth.from(item, options?)
     */
    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue item = JSValue.argumentOrUndefined(args, 0);
        JSValue options = JSValue.argumentOrUndefined(args, 1);
        return toTemporalYearMonth(context, item, options);
    }

    public static JSValue toTemporalYearMonth(JSContext context, JSValue item, JSValue options) {
        if (item instanceof JSTemporalPlainYearMonth plainYearMonth) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            return JSTemporalPlainYearMonth.create(context, plainYearMonth.getIsoDate(),
                    plainYearMonth.getCalendarId());
        }
        if (item instanceof JSObject itemObject) {
            return TemporalCalendarFields.yearMonthFromFields(context, itemObject, options);
        }
        if (item instanceof JSString itemString) {
            return yearMonthFromString(context, itemString.value(), options);
        }
        return TemporalError.YEAR_MONTH_ARGUMENT.undefined(context);
    }

    private static JSValue yearMonthFromString(JSContext context, String input, JSValue options) {
        IsoString parsed = IsoStringParser.parseYearMonth(context, input);
        if (parsed == null || TemporalOptions.overflow(context, options, METHOD) == null) {
            return JSUndefined.INSTANCE;
        }
        IsoDate date = parsed.date();
        if (!IsoDate.isValidYearMonth(date.year(), date.month())) {
            return TemporalError.YEAR_MONTH_OUT_OF_RANGE.undefined(context);
        }
        return parsed.calendar() == TemporalCalendarId.ISO8601
                ? JSTemporalPlainYearMonth.create(context, new IsoDate(date.year(), date.month(), 1), parsed.calendar())
                : TemporalCalendarFields.yearMonthOf(context, date, parsed.calendar());
    }

}
