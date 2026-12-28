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
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.iso.IsoString;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;

/**
 * Implementation of Temporal.PlainDate constructor and static methods.
 */
public final class TemporalPlainDateConstructor {
    private static final String METHOD = "Temporal.PlainDate.from";

    private TemporalPlainDateConstructor() {
    }

    /**
     * Temporal.PlainDate.compare(one, two)
     */
    public static JSValue compare(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalReceiver.PLAIN_DATE.compare(context, args,
                (left, right) -> left.getIsoDate().compareTo(right.getIsoDate()));
    }

    /**
     * Temporal.PlainDate(isoYear, isoMonth, isoDay, calendar?)
     */
    public static JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!TemporalUtils.requireNewTarget(context, "PlainDate")) {
            return JSUndefined.INSTANCE;
        }
        IsoDate isoDate = readDateArguments(context, args);
        if (isoDate == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalCalendarId calendarId = TemporalCalendarId.fromConstructorArgument(context,
                JSValue.argumentOrUndefined(args, 3));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        if (!isoDate.isReal()) {
            return TemporalError.INVALID_ISO_DATE.undefined(context);
        }
        if (!isoDate.isWithinSupportedRange()) {
            return TemporalError.DATE_OUT_OF_RANGE.undefined(context);
        }

        JSObject resolvedPrototype = TemporalUtils.resolveTemporalPrototype(context, "PlainDate");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalPlainDate.create(context, isoDate, calendarId, resolvedPrototype);
    }

    private static JSValue dateFromString(JSContext context, String input, JSValue options) {
        IsoString parsed = IsoStringParser.parseDateTime(context, input);
        if (parsed == null || TemporalOptions.overflow(context, options, METHOD) == null) {
            return JSUndefined.INSTANCE;
        }
        return parsed.date().isWithinSupportedRange()
                ? JSTemporalPlainDate.create(context, parsed.date(), parsed.calendar())
                : TemporalError.DATE_OUT_OF_RANGE.undefined(context);
    }

    /**
     * Temporal.PlainDate.from(item, options?)
     */
    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue item = JSValue.argumentOrUndefined(args, 0);
        JSValue options = JSValue.argumentOrUndefined(args, 1);
        return toTemporalDate(context, item, options);
    }

    static IsoDate readDateArguments(JSContext context, JSValue[] args) {
        int isoYear = TemporalUtils.toIntegerThrowOnInfinity(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return null;
        }
        int isoMonth = TemporalUtils.toIntegerThrowOnInfinity(context, JSValue.argumentOrUndefined(args, 1));
        if (context.hasPendingException()) {
            return null;
        }
        int isoDay = TemporalUtils.toIntegerThrowOnInfinity(context, JSValue.argumentOrUndefined(args, 2));
        if (context.hasPendingException()) {
            return null;
        }
        return new IsoDate(isoYear, isoMonth, isoDay);
    }

    /**
     * ToTemporalDate abstract operation — converts item to JSTemporalPlainDate.
     */
    public static JSValue toTemporalDate(JSContext context, JSValue item, JSValue options) {
        if (item instanceof JSTemporalPlainDate plainDate) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            return JSTemporalPlainDate.create(context, plainDate.getIsoDate(), plainDate.getCalendarId());
        }
        if (item instanceof JSTemporalPlainDateTime plainDateTime) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            return JSTemporalPlainDate.create(context, plainDateTime.getIsoDateTime().date(),
                    plainDateTime.getCalendarId());
        }
        if (item instanceof JSTemporalZonedDateTime zonedDateTime) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            IsoDateTime localDateTime = zonedDateTime.toLocalDateTime();
            return JSTemporalPlainDate.create(context, localDateTime.date(), zonedDateTime.getCalendarId());
        }
        if (item instanceof JSObject itemObject) {
            return TemporalCalendarFields.dateFromFields(context, itemObject, options);
        }
        if (item instanceof JSString itemString) {
            return dateFromString(context, itemString.value(), options);
        }
        return TemporalError.DATE_ARGUMENT.undefined(context);
    }

}
