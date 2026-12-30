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

package com.caoccao.qjs4j.builtins.temporal.duration;

import com.caoccao.qjs4j.builtins.temporal.TemporalReceiver;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.intl.IntlDurationFormatBuiltins;
import com.caoccao.qjs4j.core.intl.JSIntlObject;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.TemporalUnitOption;
import com.caoccao.qjs4j.core.temporal.duration.TemporalDurationConversion;
import com.caoccao.qjs4j.core.temporal.format.TemporalDurationToStringOptions;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundOptions;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundingMode;

import java.math.BigInteger;

/**
 * Implementation of Temporal.Duration prototype methods.
 */
public final class TemporalDurationPrototype {

    private static final BigInteger MAX_ABSOLUTE_TIME_NANOSECONDS = TemporalConstants.MAX_ABSOLUTE_TIME_NANOSECONDS;

    private static final TemporalReceiver<JSTemporalDuration> RECEIVER = TemporalReceiver.DURATION;

    private TemporalDurationPrototype() {
    }

    public static JSValue abs(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalDuration duration = RECEIVER.require(context, thisArg, "abs");
        if (duration == null) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalDuration.create(context, duration.getDuration().abs());
    }

    public static JSValue add(JSContext context, JSValue thisArg, JSValue[] args) {
        return addOrSubtract(context, thisArg, args, 1);
    }

    private static JSValue addOrSubtract(JSContext context, JSValue thisArg, JSValue[] args, int sign) {
        JSTemporalDuration duration = RECEIVER.require(context, thisArg, sign > 0 ? "add" : "subtract");
        if (duration == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalDuration rightRecord = TemporalDurationConversion.toDuration(context,
                JSValue.argumentOrUndefined(args, 0));
        if (rightRecord == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalDuration leftRecord = duration.getDuration();

        if (leftRecord.hasCalendarUnits() || rightRecord.hasCalendarUnits()) {
            return TemporalError.CALENDAR_UNITS_ADDED.undefined(context);
        }

        BigInteger leftNanoseconds = leftRecord.dayTimeNanoseconds();
        BigInteger rightNanoseconds = rightRecord.dayTimeNanoseconds();
        BigInteger signedRightNanoseconds;
        if (sign < 0) {
            signedRightNanoseconds = rightNanoseconds.negate();
        } else {
            signedRightNanoseconds = rightNanoseconds;
        }
        BigInteger totalNanoseconds = leftNanoseconds.add(signedRightNanoseconds);
        if (totalNanoseconds.abs().compareTo(MAX_ABSOLUTE_TIME_NANOSECONDS) > 0) {
            return TemporalError.TIME_DURATION_OUT_OF_RANGE.undefined(context);
        }

        TemporalUnit receiverLargestUnit = leftRecord.largestUnitOfDuration();
        TemporalUnit otherLargestUnit = rightRecord.largestUnitOfDuration();
        TemporalUnit largestUnit = receiverLargestUnit.coarserDurationUnit(otherLargestUnit);
        TemporalDuration balanced = TemporalDuration.createBalance(totalNanoseconds, largestUnit);
        TemporalDuration normalized = balanced.normalizeFloat64RepresentableFields();
        if (!TemporalDuration.isDurationRecordTimeRangeValid(normalized)) {
            return TemporalError.INVALID_DURATION.undefined(context);
        }
        return JSTemporalDuration.create(context, normalized);
    }

    public static JSValue blank(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "blank",
                duration -> duration.getDuration().isBlank() ? JSBoolean.TRUE : JSBoolean.FALSE);
    }

    public static JSValue days(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.DAYS.call(context, thisArg, args);
    }

    public static JSValue hours(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.HOURS.call(context, thisArg, args);
    }

    public static JSValue microseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.MICROSECONDS.call(context, thisArg, args);
    }

    public static JSValue milliseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.MILLISECONDS.call(context, thisArg, args);
    }

    public static JSValue minutes(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.MINUTES.call(context, thisArg, args);
    }

    public static JSValue months(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.MONTHS.call(context, thisArg, args);
    }

    public static JSValue nanoseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.NANOSECONDS.call(context, thisArg, args);
    }

    public static JSValue negated(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalDuration duration = RECEIVER.require(context, thisArg, "negated");
        if (duration == null) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalDuration.create(context, duration.getDuration().negated());
    }

    private static RoundArguments parseRoundOptions(JSContext context, JSValue roundTo, TemporalDuration duration) {
        TemporalOptions options = TemporalOptions.roundTo(context, roundTo, "Temporal.Duration.prototype.round",
                TemporalError.ROUND_TO_NOT_OBJECT);
        if (options == null) {
            return null;
        }
        TemporalUnitOption largestOption = options.largestUnit();
        TemporalRelativeTo relativeTo = TemporalRelativeTo.parseRelativeToValue(context, options.relativeTo());
        long increment = options.roundingIncrement();
        TemporalRoundingMode mode = options.roundingMode(TemporalRoundingMode.HALF_EXPAND);
        TemporalUnitOption smallestOption = options.smallestUnit(false);
        if (context.hasPendingException()) {
            return null;
        }
        if (smallestOption.auto()) {
            return TemporalError.AUTO_UNIT.reject(context);
        }
        if (largestOption.isUnset() && smallestOption.isUnset()) {
            return TemporalError.NO_LARGEST_SMALLEST_UNIT.reject(context);
        }
        TemporalUnit smallest = smallestOption.orElse(TemporalUnit.NANOSECOND);
        TemporalUnit largest = largestOption.orElse(smallest.coarserDurationUnit(duration.largestUnitOfDuration()));
        if (smallest.isLargerThan(largest)) {
            return TemporalError.UNIT_ORDER_ROUND.reject(context);
        }
        if (smallest.isTimeUnit() && !TemporalOptions.validateIncrement(context, increment,
                smallest.getMaximumSubDayIncrement(), false)) {
            return null;
        }
        if (increment > 1 && smallest.isDateUnit() && largest != smallest) {
            return TemporalError.INCREMENT_OF_DATE_UNIT.reject(context);
        }
        return new RoundArguments(new TemporalRoundOptions(smallest, largest, increment, mode), relativeTo);
    }

    public static JSValue round(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalDuration duration = RECEIVER.require(context, thisArg, "round");
        if (duration == null) {
            return JSUndefined.INSTANCE;
        }
        RoundArguments arguments = parseRoundOptions(context, JSValue.argumentOrUndefined(args, 0),
                duration.getDuration());
        if (context.hasPendingException() || arguments == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalRoundOptions roundOptions = arguments.options();
        TemporalRelativeTo relativeTo = arguments.relativeTo();

        TemporalDuration durationRecord = duration.getDuration();
        boolean requiresRelativeTo = durationRecord.hasCalendarUnits()
                || roundOptions.smallestUnit().requiresRelativeTo() || roundOptions.largestUnit().requiresRelativeTo();
        if (requiresRelativeTo && relativeTo == null) {
            return TemporalError.CALENDAR_UNIT_WITHOUT_START.undefined(context);
        }

        TemporalDuration rounded = relativeTo == null
                ? TemporalDurationArithmetic.roundWithoutRelativeTo(context, durationRecord, roundOptions)
                : relativeTo.durations(context).round(durationRecord, roundOptions.largestUnit(),
                        roundOptions.smallestUnit(), roundOptions.roundingIncrement(), roundOptions.roundingMode());
        if (rounded == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalDuration normalizedDurationRecord = rounded.normalizeFloat64RepresentableFields();
        if (!normalizedDurationRecord.isValid()
                || !TemporalDuration.isDurationRecordTimeRangeValid(normalizedDurationRecord)) {
            return TemporalError.INVALID_DURATION.undefined(context);
        }
        return JSTemporalDuration.create(context, normalizedDurationRecord);
    }

    public static JSValue seconds(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.SECONDS.call(context, thisArg, args);
    }

    public static JSValue sign(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "sign", duration -> JSNumber.of(duration.getDuration().sign()));
    }

    public static JSValue subtract(JSContext context, JSValue thisArg, JSValue[] args) {
        return addOrSubtract(context, thisArg, args, -1);
    }

    public static JSValue toJSON(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "toJSON", duration -> new JSString(duration.getDuration().toString()));
    }

    public static JSValue toLocaleString(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalDuration duration = RECEIVER.require(context, thisArg, "toLocaleString");
        if (duration == null) {
            return JSUndefined.INSTANCE;
        }
        JSValue durationFormat = JSIntlObject.createDurationFormat(context, null, args,
                "Temporal.Duration.prototype.toLocaleString");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return IntlDurationFormatBuiltins.format(context, durationFormat, new JSValue[]{duration});
    }

    public static JSValue toString(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalDuration duration = RECEIVER.require(context, thisArg, "toString");
        if (duration == null) {
            return JSUndefined.INSTANCE;
        }

        JSValue optionsValue = JSValue.argumentOrUndefined(args, 0);
        TemporalDurationToStringOptions options = TemporalDurationToStringOptions.read(context, optionsValue);
        if (context.hasPendingException() || options == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalDuration durationRecord = duration.getDuration();
        if (options.roundingIncrementNanoseconds() == 1) {
            return new JSString(durationRecord.formatWithPrecision(options));
        }
        BigInteger dayTimeNanoseconds = durationRecord.dayTimeNanoseconds();
        BigInteger incrementNanoseconds = BigInteger.valueOf(options.roundingIncrementNanoseconds());
        BigInteger roundedDayTimeNanoseconds = options.roundingMode()
                .roundBigIntegerToIncrementSigned(dayTimeNanoseconds, incrementNanoseconds);
        if (roundedDayTimeNanoseconds.abs().compareTo(MAX_ABSOLUTE_TIME_NANOSECONDS) > 0) {
            return TemporalError.INVALID_DURATION.undefined(context);
        }

        TemporalUnit largestExistingDayTimeUnit = durationRecord.hasAnyDateUnits()
                ? TemporalUnit.DAY
                : durationRecord.largestDayTimeUnit();
        TemporalUnit largestBalancingUnit = largestExistingDayTimeUnit.coarserDurationUnit(TemporalUnit.SECOND);
        TemporalDuration balancedDayTime = TemporalDuration.createBalance(roundedDayTimeNanoseconds,
                largestBalancingUnit);
        TemporalDuration roundedDurationRecord = new TemporalDuration(durationRecord.years(), durationRecord.months(),
                durationRecord.weeks(), balancedDayTime.days(), balancedDayTime.hours(), balancedDayTime.minutes(),
                balancedDayTime.seconds(), balancedDayTime.milliseconds(), balancedDayTime.microseconds(),
                balancedDayTime.nanoseconds());
        if (!roundedDurationRecord.isValid()
                || !TemporalDuration.isDurationRecordTimeRangeValid(roundedDurationRecord)) {
            return TemporalError.INVALID_DURATION.undefined(context);
        }

        String formattedDuration = roundedDurationRecord.formatWithPrecision(options);
        return new JSString(formattedDuration);
    }

    public static JSValue total(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalDuration duration = RECEIVER.require(context, thisArg, "total");
        if (duration == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalOptions options = TemporalOptions.requireOrString(context, JSValue.argumentOrUndefined(args, 0),
                JSPropertyKey.UNIT, "Temporal.Duration.prototype.total", TemporalError.TOTAL_OF_REQUIRED,
                TemporalError.TOTAL_OF_NOT_OBJECT);
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalRelativeTo relativeTo = TemporalRelativeTo.parseRelativeToValue(context, options.relativeTo());
        TemporalUnitOption unitOption = options.totalUnit();
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (unitOption.auto()) {
            return TemporalError.AUTO_UNIT.undefined(context);
        }
        TemporalUnit unit = unitOption.unit();

        TemporalDuration durationRecord = duration.getDuration();
        boolean requiresRelativeTo = durationRecord.hasCalendarUnits() || unit.requiresRelativeTo();
        if (requiresRelativeTo && relativeTo == null) {
            return TemporalError.STARTING_POINT_REQUIRED.undefined(context);
        }

        Double totalValue = relativeTo == null
                ? Double.valueOf(TemporalDurationArithmetic.totalWithoutRelativeTo(durationRecord, unit))
                : relativeTo.durations(context).total(durationRecord, unit);
        if (totalValue == null || context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSNumber.of(totalValue);
    }

    public static JSValue valueOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.rejectValueOf(context);
    }

    public static JSValue weeks(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.WEEKS.call(context, thisArg, args);
    }

    public static JSValue with(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalDuration duration = RECEIVER.require(context, thisArg, "with");
        if (duration == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalDuration result = TemporalDurationConversion.with(context, duration.getDuration(),
                JSValue.argumentOrUndefined(args, 0));
        return result == null ? JSUndefined.INSTANCE : JSTemporalDuration.create(context, result);
    }

    public static JSValue years(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDurationProperty.YEARS.call(context, thisArg, args);
    }

    /** What round() gets as its argument. */
    private record RoundArguments(TemporalRoundOptions options, TemporalRelativeTo relativeTo) {
    }
}
