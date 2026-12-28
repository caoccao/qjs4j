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

package com.caoccao.qjs4j.builtins.temporal.instant;

import com.caoccao.qjs4j.builtins.temporal.TemporalLocaleFormat;
import com.caoccao.qjs4j.builtins.temporal.TemporalReceiver;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.duration.TemporalDurationConversion;
import com.caoccao.qjs4j.core.temporal.format.TemporalInstantToStringOptions;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalDifferenceSettings;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundSettings;

import java.math.BigInteger;

/**
 * Implementation of Temporal.Instant prototype methods.
 */
public final class TemporalInstantPrototype {
    private static final long MAX_ROUNDING_INCREMENT = TemporalConstants.MAX_ROUNDING_INCREMENT;
    private static final TemporalReceiver<JSTemporalInstant> RECEIVER = TemporalReceiver.INSTANT;

    private TemporalInstantPrototype() {
    }

    public static JSValue add(JSContext context, JSValue thisArg, JSValue[] args) {
        return addOrSubtract(context, thisArg, args, 1);
    }

    private static JSValue addOrSubtract(JSContext context, JSValue thisArg, JSValue[] args, int sign) {
        JSTemporalInstant instant = RECEIVER.require(context, thisArg, sign > 0 ? "add" : "subtract");
        if (instant == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalDuration durationRecord = TemporalDurationConversion.toDuration(context,
                JSValue.argumentOrUndefined(args, 0));
        if (durationRecord == null) {
            return JSUndefined.INSTANCE;
        }
        if (durationRecord.hasAnyDateUnits()) {
            return TemporalError.LARGEST_UNIT_IS_DATE.undefined(context);
        }

        BigInteger totalNanoseconds = durationRecord.timeNanoseconds();
        if (sign < 0) {
            totalNanoseconds = totalNanoseconds.negate();
        }

        BigInteger result = instant.getEpochNanoseconds().add(totalNanoseconds);
        if (!TemporalUtils.isValidEpochNanoseconds(result)) {
            return TemporalError.INSTANT_OUT_OF_RANGE.undefined(context);
        }
        return JSTemporalInstant.create(context, result);
    }

    private static JSValue difference(JSContext context, JSValue thisArg, JSValue[] args, boolean since) {
        return RECEIVER.convertedDifference(context, thisArg, args, since,
                (childContext, instant, other, options, backwards) -> backwards
                        ? instantDifference(childContext, instant, other, options, "since")
                        : instantDifference(childContext, other, instant, options, "until"));
    }

    public static JSValue epochMilliseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "epochMilliseconds",
                value -> JSNumber.of(TemporalUtils.epochMilliseconds(value.getEpochNanoseconds())));
    }

    public static JSValue epochNanoseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "epochNanoseconds",
                instant -> new JSBigInt(instant.getEpochNanoseconds()));
    }

    public static JSValue equals(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.equalTo(context, thisArg, args,
                (left, right) -> left.getEpochNanoseconds().equals(right.getEpochNanoseconds()));
    }

    private static JSString formatInstantWithOptions(JSContext context, JSTemporalInstant instant, JSValue optionsArg) {
        TemporalInstantToStringOptions instantToStringOptions = TemporalInstantToStringOptions.read(context,
                optionsArg);
        if (context.hasPendingException() || instantToStringOptions == null) {
            return null;
        }

        BigInteger roundedEpochNanoseconds = instantToStringOptions.roundedEpoch(context,
                instant.getEpochNanoseconds());
        if (roundedEpochNanoseconds == null) {
            return null;
        }

        String timeZoneId = instantToStringOptions.timeZoneId();
        IsoDateTime isoDateTime;
        String zoneSuffix;
        if (timeZoneId == null) {
            isoDateTime = IsoDateTime.createByEpochNanoseconds(roundedEpochNanoseconds);
            zoneSuffix = "Z";
        } else {
            int offsetSeconds = TemporalTimeZone.getOffsetSecondsFor(roundedEpochNanoseconds, timeZoneId);
            isoDateTime = IsoDateTime.createFromEpochNanosecondsAndOffset(roundedEpochNanoseconds, offsetSeconds);
            zoneSuffix = TemporalTimeZone.formatOffsetRoundedToMinute(offsetSeconds);
        }

        String dateTimeText = instantToStringOptions.format(isoDateTime);
        return new JSString(dateTimeText + zoneSuffix);
    }

    private static JSValue instantDifference(JSContext context, JSTemporalInstant leftInstant,
            JSTemporalInstant rightInstant, JSValue optionsArg, String method) {
        TemporalDifferenceSettings differenceOptions = TemporalDifferenceSettings.read(context, false, optionsArg,
                "Temporal.Instant.prototype." + method, TemporalUnit.HOUR, TemporalUnit.NANOSECOND,
                TemporalUnit.SECOND);
        if (context.hasPendingException() || differenceOptions == null) {
            return JSUndefined.INSTANCE;
        }

        BigInteger differenceNanoseconds = leftInstant.getEpochNanoseconds()
                .subtract(rightInstant.getEpochNanoseconds());
        TemporalDuration normalizedDuration = differenceOptions.roundTimeDifference(differenceNanoseconds);
        if (!TemporalDuration.isDurationRecordTimeRangeValid(normalizedDuration)) {
            return TemporalError.INVALID_DURATION.undefined(context);
        }
        return JSTemporalDuration.create(context, normalizedDuration);
    }

    public static JSValue round(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalInstant instant = RECEIVER.require(context, thisArg, "round");
        if (instant == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalRoundSettings settings = TemporalRoundSettings.readForInstant(context, args);
        if (settings == null) {
            return JSUndefined.INSTANCE;
        }

        BigInteger incrementNanoseconds = settings.smallestUnit().fixedNanoseconds()
                .multiply(BigInteger.valueOf(settings.roundingIncrement()));
        BigInteger epochNanoseconds = instant.getEpochNanoseconds();
        BigInteger rounded = settings.roundingMode().roundBigIntegerToIncrementAsIfPositive(epochNanoseconds,
                incrementNanoseconds);
        if (!TemporalUtils.isValidEpochNanoseconds(rounded)) {
            return TemporalError.INSTANT_OUT_OF_RANGE.undefined(context);
        }
        return JSTemporalInstant.create(context, rounded);
    }

    public static JSValue since(JSContext context, JSValue thisArg, JSValue[] args) {
        return difference(context, thisArg, args, true);
    }

    public static JSValue subtract(JSContext context, JSValue thisArg, JSValue[] args) {
        return addOrSubtract(context, thisArg, args, -1);
    }

    public static JSValue toJSON(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalInstant instant = RECEIVER.require(context, thisArg, "toJSON");
        if (instant == null) {
            return JSUndefined.INSTANCE;
        }
        JSString formatted = formatInstantWithOptions(context, instant, JSUndefined.INSTANCE);
        if (context.hasPendingException() || formatted == null) {
            return JSUndefined.INSTANCE;
        }
        return formatted;
    }

    public static JSValue toLocaleString(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalInstant instant = RECEIVER.require(context, thisArg, "toLocaleString");
        if (instant == null) {
            return JSUndefined.INSTANCE;
        }
        return TemporalLocaleFormat.formatDateTime(context, instant, args, "all",
                "Temporal.Instant.prototype.toLocaleString");
    }

    public static JSValue toStringMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalInstant instant = RECEIVER.require(context, thisArg, "toString");
        if (instant == null) {
            return JSUndefined.INSTANCE;
        }
        JSValue optionsArg = JSValue.argumentOrUndefined(args, 0);
        JSString formatted = formatInstantWithOptions(context, instant, optionsArg);
        if (context.hasPendingException() || formatted == null) {
            return JSUndefined.INSTANCE;
        }
        return formatted;
    }

    public static JSValue toZonedDateTimeISO(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalInstant instant = RECEIVER.require(context, thisArg, "toZonedDateTimeISO");
        if (instant == null) {
            return JSUndefined.INSTANCE;
        }
        String timeZoneId = TemporalTimeZone.toTimeZoneIdentifier(context, JSValue.argumentOrUndefined(args, 0));
        if (timeZoneId == null) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalZonedDateTime.create(context, instant.getEpochNanoseconds(), timeZoneId,
                TemporalCalendarId.ISO8601);
    }

    public static JSValue until(JSContext context, JSValue thisArg, JSValue[] args) {
        return difference(context, thisArg, args, false);
    }

    public static JSValue valueOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.rejectValueOf(context);
    }
}
