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
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalFields;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.calendar.IsoCalendarDate;
import com.caoccao.qjs4j.core.temporal.calendar.IsoMonth;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalPartialDate;

/**
 * Implementation of Temporal.PlainMonthDay prototype methods.
 */
public final class TemporalPlainMonthDayPrototype {

    private static final TemporalReceiver<JSTemporalPlainMonthDay> RECEIVER = TemporalReceiver.PLAIN_MONTH_DAY;

    private TemporalPlainMonthDayPrototype() {
    }

    public static JSValue equals(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.equalTo(context, thisArg, args, JSTemporalCalendarDate::sameDate);
    }

    public static JSValue referenceISOYear(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "referenceISOYear",
                plainMonthDay -> JSNumber.of(plainMonthDay.getIsoDate().year()));
    }

    public static JSValue toJSON(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalPlainMonthDay plainMonthDay = RECEIVER.require(context, thisArg, "toJSON");
        if (plainMonthDay == null) {
            return JSUndefined.INSTANCE;
        }
        return TemporalDateFormat.format(context, plainMonthDay, "auto");
    }

    public static JSValue toLocaleString(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalLocaleFormat.formatDate(context, thisArg, args, RECEIVER);
    }

    public static JSValue toPlainDate(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalPlainMonthDay plainMonthDay = RECEIVER.require(context, thisArg, "toPlainDate");
        if (plainMonthDay == null) {
            return JSUndefined.INSTANCE;
        }
        if (args.length == 0 || !(args[0] instanceof JSObject source)) {
            return TemporalError.YEAR_ARGUMENT.undefined(context);
        }
        TemporalCalendarId calendar = plainMonthDay.getCalendarId();
        TemporalFields fields = TemporalFields.read(context, source, calendar, TemporalFields.YEAR, false);
        if (fields == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalPartialDate year = fields.date("constrain");
        boolean hasYear = year.year() != null;
        if (!hasYear && (year.era() == null || year.eraYear() == null)) {
            return TemporalError.YEAR_FIELDS_MISSING.undefined(context);
        }
        IsoCalendarDate monthDay = plainMonthDay.getIsoDate().toIsoCalendarDate(calendar);
        IsoDate date = new TemporalPartialDate(monthDay.day(), null, IsoMonth.parseByMonthCode(monthDay.monthCode()),
                year.year(), hasYear ? null : year.era(), hasYear ? null : year.eraYear())
                .toDate(context, calendar, "constrain");
        return date == null ? JSUndefined.INSTANCE : JSTemporalPlainDate.create(context, date, calendar);
    }

    public static JSValue toStringMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDateFormat.formatDate(context, thisArg, args, RECEIVER);
    }

    public static JSValue valueOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.rejectValueOf(context);
    }

    public static JSValue with(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.withFields(context, thisArg, args, TemporalPlainMonthDayPrototype::withFields);
    }

    private static JSValue withFields(JSContext context, JSTemporalPlainMonthDay plainMonthDay, JSObject source,
            JSValue[] args) {
        TemporalCalendarId calendar = plainMonthDay.getCalendarId();
        TemporalFields fields = TemporalCalendarFields.partial(context, source, calendar, TemporalFields.DATE);
        // V8 has the name of the other method in this error.
        String overflow = fields == null
                ? null
                : TemporalOptions.overflow(context, JSValue.argumentOrUndefined(args, 1),
                        "Temporal.PlainYearMonth.prototype.with");
        TemporalPartialDate partial = overflow == null ? null : fields.date(overflow);
        if (partial == null) {
            return JSUndefined.INSTANCE;
        }
        IsoCalendarDate original = plainMonthDay.getIsoDate().toIsoCalendarDate(calendar);
        boolean keepMonth = partial.month() == null && partial.monthCode() == null;
        return TemporalCalendarFields.monthDay(context, calendar,
                new TemporalPartialDate(partial.day() == null ? Integer.valueOf(original.day()) : partial.day(),
                        partial.month(),
                        keepMonth ? IsoMonth.parseByMonthCode(original.monthCode()) : partial.monthCode(),
                        partial.year(), partial.era(), partial.eraYear()),
                overflow);
    }
}
