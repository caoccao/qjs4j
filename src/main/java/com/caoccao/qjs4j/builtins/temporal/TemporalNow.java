/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.builtins.temporal;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.JSTemporalInstant;
import com.caoccao.qjs4j.core.temporal.JSTemporalPlainDate;
import com.caoccao.qjs4j.core.temporal.JSTemporalPlainDateTime;
import com.caoccao.qjs4j.core.temporal.JSTemporalPlainTime;
import com.caoccao.qjs4j.core.temporal.JSTemporalZonedDateTime;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.iso.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.timezone.TemporalTimeZone;

import java.math.BigInteger;
import java.time.Instant;
import java.time.ZoneId;

/**
 * Implementation of Temporal.Now namespace methods.
 */
public final class TemporalNow {
    private static final BigInteger BILLION = TemporalConstants.BI_SECOND_NANOSECONDS;

    private TemporalNow() {
    }

    private static IsoDateTime currentDateTime(JSContext context, JSValue[] args) {
        String timeZone = getTimeZone(context, args);
        return timeZone == null ? null : IsoDateTime.createFromEpochNsAndTimeZoneId(systemEpochNs(), timeZone);
    }

    private static String getTimeZone(JSContext context, JSValue[] args) {
        if (args.length == 0 || args[0] instanceof JSUndefined || args[0] == null) {
            return ZoneId.systemDefault().getId();
        }
        JSValue timeZoneValue = args[0];
        if (!(timeZoneValue instanceof JSString timeZoneString)) {
            return context.rejectTypeError("Temporal error: Time zone must be string");
        }

        String normalizedTimeZoneId = TemporalTimeZone.parseTimeZoneIdentifierString(context, timeZoneString.value());
        if (context.hasPendingException() || normalizedTimeZoneId == null) {
            return null;
        }
        try {
            TemporalTimeZone.resolveTimeZone(normalizedTimeZoneId);
        } catch (Exception ignored) {
            return context.rejectRangeError("Temporal error: Invalid time zone: " + normalizedTimeZoneId);
        }
        return normalizedTimeZoneId;
    }

    public static JSValue instant(JSContext context, JSValue thisArg, JSValue[] args) {
        BigInteger epochNs = systemEpochNs();
        return JSTemporalInstant.create(context, epochNs);
    }

    public static JSValue plainDateISO(JSContext context, JSValue thisArg, JSValue[] args) {
        IsoDateTime isoDateTime = currentDateTime(context, args);
        return isoDateTime == null
                ? JSUndefined.INSTANCE
                : JSTemporalPlainDate.create(context, isoDateTime.date(), TemporalCalendarId.ISO8601);
    }

    public static JSValue plainDateTimeISO(JSContext context, JSValue thisArg, JSValue[] args) {
        IsoDateTime isoDateTime = currentDateTime(context, args);
        return isoDateTime == null
                ? JSUndefined.INSTANCE
                : JSTemporalPlainDateTime.create(context, isoDateTime, TemporalCalendarId.ISO8601);
    }

    public static JSValue plainTimeISO(JSContext context, JSValue thisArg, JSValue[] args) {
        IsoDateTime isoDateTime = currentDateTime(context, args);
        return isoDateTime == null ? JSUndefined.INSTANCE : JSTemporalPlainTime.create(context, isoDateTime.time());
    }

    private static BigInteger systemEpochNs() {
        Instant currentInstant = Instant.now();
        return BigInteger.valueOf(currentInstant.getEpochSecond()).multiply(BILLION)
                .add(BigInteger.valueOf(currentInstant.getNano()));
    }

    public static JSValue timeZoneId(JSContext context, JSValue thisArg, JSValue[] args) {
        return new JSString(ZoneId.systemDefault().getId());
    }

    public static JSValue zonedDateTimeISO(JSContext context, JSValue thisArg, JSValue[] args) {
        String timeZoneId = getTimeZone(context, args);
        if (context.hasPendingException() || timeZoneId == null) {
            return JSUndefined.INSTANCE;
        }
        BigInteger epochNs = systemEpochNs();
        return JSTemporalZonedDateTime.create(context, epochNs, timeZoneId, TemporalCalendarId.ISO8601);
    }
}
