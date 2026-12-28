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

import com.caoccao.qjs4j.builtins.temporal.TemporalReceiver;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.iso.IsoString;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;
import com.caoccao.qjs4j.exceptions.JSErrorException;

import java.math.BigInteger;

/**
 * Implementation of Temporal.Instant constructor and static methods.
 */
public final class TemporalInstantConstructor {

    private TemporalInstantConstructor() {
    }

    /**
     * Temporal.Instant.compare(one, two)
     */
    public static JSValue compare(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalReceiver.INSTANT.compare(context, args,
                (left, right) -> left.getEpochNanoseconds().compareTo(right.getEpochNanoseconds()));
    }

    /**
     * Temporal.Instant(epochNanoseconds)
     */
    public static JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!TemporalUtils.requireNewTarget(context, "Instant")) {
            return JSUndefined.INSTANCE;
        }
        BigInteger epochNanoseconds = readEpochNanoseconds(context, JSValue.argumentOrUndefined(args, 0));
        if (epochNanoseconds == null) {
            return JSUndefined.INSTANCE;
        }
        JSObject resolvedPrototype = TemporalUtils.resolveTemporalPrototype(context, "Instant");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalInstant.create(context, epochNanoseconds, resolvedPrototype);
    }

    /**
     * Temporal.Instant.from(item)
     */
    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue item = JSValue.argumentOrUndefined(args, 0);
        return toTemporalInstant(context, item);
    }

    /**
     * Temporal.Instant.fromEpochMilliseconds(epochMilliseconds)
     */
    public static JSValue fromEpochMilliseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue epochMillisecondsArgument = JSValue.argumentOrUndefined(args, 0);
        double epochMilliseconds = JSTypeConversions.toDouble(context, epochMillisecondsArgument);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (!Double.isFinite(epochMilliseconds) || epochMilliseconds != Math.rint(epochMilliseconds)
                || epochMilliseconds < Long.MIN_VALUE || epochMilliseconds >= -(double) Long.MIN_VALUE) {
            return TemporalError.EXPECTED_FINITE_INTEGER.undefined(context);
        }
        BigInteger epochNanoseconds = BigInteger.valueOf((long) epochMilliseconds)
                .multiply(TemporalConstants.BI_MILLISECOND_NANOSECONDS);
        if (!TemporalUtils.isValidEpochNanoseconds(epochNanoseconds)) {
            return TemporalError.INSTANT_OUT_OF_RANGE.undefined(context);
        }
        return JSTemporalInstant.create(context, epochNanoseconds);
    }

    /**
     * Temporal.Instant.fromEpochNanoseconds(epochNanoseconds)
     */
    public static JSValue fromEpochNanoseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        BigInteger epochNanoseconds = readEpochNanoseconds(context, JSValue.argumentOrUndefined(args, 0));
        if (epochNanoseconds == null) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalInstant.create(context, epochNanoseconds);
    }

    public static BigInteger readEpochNanoseconds(JSContext context, JSValue epochNanosecondsArgument) {
        final JSBigInt bigInt;
        try {
            bigInt = JSTypeConversions.toBigInt(context, epochNanosecondsArgument);
        } catch (JSErrorException conversionException) {
            context.throwError(conversionException);
            return null;
        }
        if (context.hasPendingException()) {
            return null;
        }
        BigInteger epochNanoseconds = bigInt.value();
        if (!TemporalUtils.isValidEpochNanoseconds(epochNanoseconds)) {
            return TemporalError.NANOSECONDS_OUT_OF_RANGE.reject(context);
        }
        return epochNanoseconds;
    }

    public static JSValue toTemporalInstant(JSContext context, JSValue item) {
        if (item instanceof JSTemporalInstant instant) {
            return JSTemporalInstant.create(context, instant.getEpochNanoseconds());
        }
        if (item instanceof JSTemporalZonedDateTime zonedDateTime) {
            return JSTemporalInstant.create(context, zonedDateTime.getEpochNanoseconds());
        }

        JSValue primitiveItem = item;
        if (item instanceof JSObject objectItem) {
            primitiveItem = JSTypeConversions.toPrimitive(context, objectItem, JSTypeConversions.PreferredType.STRING);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }
        if (!(primitiveItem instanceof JSString instantString)) {
            return TemporalError.INSTANT_ARGUMENT.undefined(context);
        }

        IsoString parsed = IsoStringParser.parseInstant(context, instantString.value());
        if (parsed == null) {
            return JSUndefined.INSTANCE;
        }
        BigInteger epochNanoseconds = TemporalTimeZone.utcDateTimeToEpochNanoseconds(parsed.date(), parsed.time(),
                BigInteger.valueOf(parsed.offset().nanoseconds()));
        if (!TemporalUtils.isValidEpochNanoseconds(epochNanoseconds)) {
            return TemporalError.INSTANT_OUT_OF_RANGE.undefined(context);
        }
        return JSTemporalInstant.create(context, epochNanoseconds);
    }

}
