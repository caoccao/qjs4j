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
import com.caoccao.qjs4j.core.temporal.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalFields;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;

/**
 * Implementation of Temporal.PlainTime constructor and static methods.
 */
public final class TemporalPlainTimeConstructor {
    private static final String METHOD = "Temporal.PlainTime.from";

    private TemporalPlainTimeConstructor() {
    }

    /**
     * Temporal.PlainTime.compare(one, two)
     */
    public static JSValue compare(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalReceiver.PLAIN_TIME.compare(context, args,
                (left, right) -> left.getIsoTime().compareTo(right.getIsoTime()));
    }

    /**
     * Temporal.PlainTime(hour?, minute?, second?, millisecond?, microsecond?, nanosecond?)
     */
    public static JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!TemporalUtils.requireNewTarget(context, "PlainTime")) {
            return JSUndefined.INSTANCE;
        }
        IsoTime isoTime = readTimeArguments(context, args, 0);
        if (isoTime == null) {
            return JSUndefined.INSTANCE;
        }

        if (!isoTime.isValid()) {
            return TemporalError.INVALID_TIME.undefined(context);
        }

        JSObject resolvedPrototype = TemporalUtils.resolveTemporalPrototype(context, "PlainTime");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalPlainTime.create(context, isoTime, resolvedPrototype);
    }

    /**
     * Temporal.PlainTime.from(item, options?)
     */
    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue item = JSValue.argumentOrUndefined(args, 0);
        JSValue options = JSValue.argumentOrUndefined(args, 1);
        return toTemporalTime(context, item, options);
    }

    static IsoTime optionalTime(JSContext context, JSValue[] arguments) {
        if (arguments.length == 0 || arguments[0] instanceof JSUndefined) {
            return IsoTime.MIDNIGHT;
        }
        JSTemporalPlainTime time = toTemporalTimeObject(context, arguments[0]);
        return time == null ? null : time.getIsoTime();
    }

    static IsoTime readTimeArguments(JSContext context, JSValue[] args, int start) {
        if (args.length <= start) {
            return IsoTime.MIDNIGHT;
        }
        int[] fields = new int[6];
        int count = Math.min(fields.length, args.length - start);
        for (int i = 0; i < count; i++) {
            JSValue argument = args[start + i];
            if (!(argument instanceof JSUndefined)) {
                fields[i] = TemporalUtils.toIntegerThrowOnInfinity(context, argument);
                if (context.hasPendingException()) {
                    return null;
                }
            }
        }
        return new IsoTime(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5]);
    }

    /**
     * Read the fields of a time, at least one of which has to be there.
     *
     * @param defaults
     *            the values of the other ones
     * @param method
     *            the name of the method for the errors
     * @return the time, or undefined after an error
     */
    static JSValue timeFromFields(JSContext context, JSObject source, JSValue options, IsoTime defaults,
            String method) {
        TemporalFields fields = TemporalFields.read(context, source, TemporalCalendarId.ISO8601, TemporalFields.TIME,
                false);
        if (fields == null) {
            return JSUndefined.INSTANCE;
        }
        if (!fields.hasAny()) {
            return TemporalError.TIME_FIELD_MISSING.undefined(context);
        }
        String overflow = TemporalOptions.overflow(context, options, method);
        IsoTime time = overflow == null ? null : fields.time(overflow, defaults);
        return time == null ? JSUndefined.INSTANCE : JSTemporalPlainTime.create(context, time);
    }

    private static JSValue timeFromString(JSContext context, String input, JSValue options) {
        IsoTime time = IsoStringParser.parseTime(context, input);
        return time == null || TemporalOptions.overflow(context, options, METHOD) == null
                ? JSUndefined.INSTANCE
                : JSTemporalPlainTime.create(context, time);
    }

    /**
     * ToTemporalTime abstract operation.
     */
    public static JSValue toTemporalTime(JSContext context, JSValue item, JSValue options) {
        if (item instanceof JSTemporalPlainTime plainTime) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            return JSTemporalPlainTime.create(context, plainTime.getIsoTime());
        }
        if (item instanceof JSTemporalPlainDateTime plainDateTime) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            return JSTemporalPlainTime.create(context, plainDateTime.getIsoDateTime().time());
        }
        if (item instanceof JSTemporalZonedDateTime zonedDateTime) {
            if (TemporalOptions.overflow(context, options, METHOD) == null) {
                return JSUndefined.INSTANCE;
            }
            return JSTemporalPlainTime.create(context,
                    IsoDateTime.createFromEpochNanosecondsAndTimeZoneId(zonedDateTime.getEpochNanoseconds(),
                            zonedDateTime.getTimeZoneId()).time());
        }
        if (item instanceof JSObject itemObject) {
            return timeFromFields(context, itemObject, options, IsoTime.MIDNIGHT, METHOD);
        }
        if (item instanceof JSString itemString) {
            return timeFromString(context, itemString.value(), options);
        }
        return TemporalError.TIME_ARGUMENT.undefined(context);
    }

    public static JSTemporalPlainTime toTemporalTimeObject(JSContext context, JSValue item) {
        return TemporalReceiver.PLAIN_TIME.convert(context, item);
    }
}
