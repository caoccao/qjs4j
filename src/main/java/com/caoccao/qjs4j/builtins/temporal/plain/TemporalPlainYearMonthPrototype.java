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
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalFields;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalPartialDate;

/**
 * Implementation of Temporal.PlainYearMonth prototype methods.
 */
public final class TemporalPlainYearMonthPrototype {
    private static final TemporalDateArithmetic<JSTemporalPlainYearMonth> ARITHMETIC = new TemporalDateArithmetic<>(
            TemporalReceiver.PLAIN_YEAR_MONTH, TemporalDateAddition::apply,
            (context, left, right, options, sinceOperation) -> TemporalCalendarDifference.between(context, left, right,
                    options, sinceOperation, TemporalUnit.MONTH));
    private static final TemporalReceiver<JSTemporalPlainYearMonth> RECEIVER = TemporalReceiver.PLAIN_YEAR_MONTH;

    private TemporalPlainYearMonthPrototype() {
    }

    public static JSValue add(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.shift(context, thisArg, args, 1);
    }

    public static JSValue equals(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.equalTo(context, thisArg, args, JSTemporalCalendarDate::sameDate);
    }

    public static JSValue referenceISODay(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "referenceISODay",
                plainYearMonth -> JSNumber.of(plainYearMonth.getIsoDate().day()));
    }

    public static JSValue since(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.between(context, thisArg, args, true);
    }

    public static JSValue subtract(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.shift(context, thisArg, args, -1);
    }

    public static JSValue toJSON(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalPlainYearMonth plainYearMonth = RECEIVER.require(context, thisArg, "toJSON");
        if (plainYearMonth == null) {
            return JSUndefined.INSTANCE;
        }
        return new JSString(plainYearMonth.getIsoDate().toYearMonthString());
    }

    public static JSValue toLocaleString(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalLocaleFormat.formatDate(context, thisArg, args, RECEIVER);
    }

    public static JSValue toPlainDate(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalPlainYearMonth plainYearMonth = RECEIVER.require(context, thisArg, "toPlainDate");
        if (plainYearMonth == null) {
            return JSUndefined.INSTANCE;
        }
        if (args.length == 0 || !(args[0] instanceof JSObject source)) {
            return TemporalError.YEAR_ARGUMENT.undefined(context);
        }
        TemporalCalendarId calendar = plainYearMonth.getCalendarId();
        TemporalFields fields = TemporalFields.read(context, source, calendar, TemporalFields.DAY, false);
        if (fields == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalPartialDate partial = fields.date("constrain");
        if (partial.day() == null) {
            return TemporalError.YEAR_MONTH_DAY_FIELD_MISSING.undefined(context);
        }
        IsoDate date = partial.orElse(plainYearMonth.getIsoDate(), calendar, false).toDate(context, calendar,
                "constrain");
        return date == null ? JSUndefined.INSTANCE : JSTemporalPlainDate.create(context, date, calendar);
    }

    public static JSValue toStringMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDateFormat.formatDate(context, thisArg, args, RECEIVER);
    }

    public static JSValue until(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.between(context, thisArg, args, false);
    }

    public static JSValue valueOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.rejectValueOf(context);
    }

    public static JSValue with(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.withFields(context, thisArg, args, TemporalPlainYearMonthPrototype::withFields);
    }

    private static JSValue withFields(JSContext context, JSTemporalPlainYearMonth plainYearMonth, JSObject source,
            JSValue[] args) {
        TemporalCalendarId calendar = plainYearMonth.getCalendarId();
        TemporalFields fields = TemporalCalendarFields.partial(context, source, calendar,
                TemporalFields.MONTH | TemporalFields.YEAR);
        String overflow = fields == null
                ? null
                : TemporalOptions.overflow(context, JSValue.argumentOrUndefined(args, 1),
                        "Temporal.PlainYearMonth.prototype.with");
        TemporalPartialDate partial = overflow == null ? null : fields.date(overflow);
        return partial == null
                ? JSUndefined.INSTANCE
                : TemporalCalendarFields.yearMonth(context, calendar,
                        partial.orElse(plainYearMonth.getIsoDate(), calendar, false), overflow);
    }
}
