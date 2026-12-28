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

package com.caoccao.qjs4j.builtins.temporal.zoned;

import com.caoccao.qjs4j.builtins.temporal.TemporalLocaleFormat;
import com.caoccao.qjs4j.builtins.temporal.TemporalReceiver;
import com.caoccao.qjs4j.builtins.temporal.duration.TemporalCalendarDifference;
import com.caoccao.qjs4j.builtins.temporal.duration.TemporalDateAddition;
import com.caoccao.qjs4j.builtins.temporal.duration.TemporalDateArithmetic;
import com.caoccao.qjs4j.builtins.temporal.plain.TemporalCalendarFields;
import com.caoccao.qjs4j.builtins.temporal.plain.TemporalDateProperty;
import com.caoccao.qjs4j.builtins.temporal.plain.TemporalPlainTimeConstructor;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalFields;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalPartialDate;
import com.caoccao.qjs4j.core.temporal.format.TemporalZonedDateTimeToStringSettings;
import com.caoccao.qjs4j.core.temporal.iso.IsoOffset;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundSettings;
import com.caoccao.qjs4j.core.temporal.timezone.TemporalZonedDateTimeOptions;

import java.math.BigInteger;

/**
 * Implementation of Temporal.ZonedDateTime prototype methods.
 */
public final class TemporalZonedDateTimePrototype {
    private static final TemporalDateArithmetic<JSTemporalZonedDateTime> ARITHMETIC = new TemporalDateArithmetic<>(
            TemporalReceiver.ZONED_DATE_TIME, TemporalDateAddition::apply, TemporalCalendarDifference::between);
    private static final TemporalReceiver<JSTemporalZonedDateTime> RECEIVER = TemporalReceiver.ZONED_DATE_TIME;

    private TemporalZonedDateTimePrototype() {
    }

    public static JSValue add(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.shift(context, thisArg, args, 1);
    }

    public static JSValue calendar(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "calendar",
                zonedDateTime -> new JSString(zonedDateTime.getCalendarId().identifier()));
    }

    public static JSValue daysInWeek(JSContext context, JSValue thisArg, JSValue[] args) {
        return TemporalDateProperty.daysInWeek(context, thisArg, RECEIVER);
    }

    public static JSValue epochMilliseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "epochMilliseconds",
                value -> JSNumber.of(TemporalUtils.epochMilliseconds(value.getEpochNanoseconds())));
    }

    public static JSValue epochNanoseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "epochNanoseconds",
                zonedDateTime -> new JSBigInt(zonedDateTime.getEpochNanoseconds()));
    }

    public static JSValue equals(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "equals");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        JSValue otherArg = JSValue.argumentOrUndefined(args, 0);
        JSTemporalZonedDateTime other;
        if (otherArg instanceof JSTemporalZonedDateTime otherZonedDateTime) {
            other = otherZonedDateTime;
        } else {
            other = TemporalZonedDateTimeConstructor.toTemporalZonedDateTimeObject(context, otherArg);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }
        String receiverTimeZoneId = TemporalTimeZone.primaryTimeZoneIdentifier(zonedDateTime.getTimeZoneId());
        String argumentTimeZoneId = TemporalTimeZone.primaryTimeZoneIdentifier(other.getTimeZoneId());
        boolean equal = zonedDateTime.getEpochNanoseconds().equals(other.getEpochNanoseconds())
                && receiverTimeZoneId.equals(argumentTimeZoneId)
                && zonedDateTime.getCalendarId().equals(other.getCalendarId());
        return equal ? JSBoolean.TRUE : JSBoolean.FALSE;
    }

    private static String formatZonedDateTime(JSTemporalZonedDateTime zonedDateTime) {
        String base = formatZonedDateTimeBase(zonedDateTime);
        if (zonedDateTime.getCalendarId() != TemporalCalendarId.ISO8601) {
            base += "[u-ca=" + zonedDateTime.getCalendarId() + "]";
        }
        return base;
    }

    private static String formatZonedDateTimeBase(JSTemporalZonedDateTime zonedDateTime) {
        IsoDateTime localDateTime = zonedDateTime.toLocalDateTime();
        int offsetSeconds = TemporalTimeZone.getOffsetSecondsFor(zonedDateTime.getEpochNanoseconds(),
                zonedDateTime.getTimeZoneId());
        String offset = TemporalTimeZone.formatOffsetRoundedToMinute(offsetSeconds);
        return localDateTime + offset + "[" + zonedDateTime.getTimeZoneId() + "]";
    }

    public static JSValue getTimeZoneTransition(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "getTimeZoneTransition");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalOptions options = TemporalOptions.requireOrString(context, JSValue.argumentOrUndefined(args, 0),
                JSPropertyKey.DIRECTION, "Temporal.ZonedDateTime.prototype.getTimeZoneTransition",
                TemporalError.DIRECTION_REQUIRED, TemporalError.DIRECTION_ARGUMENT);
        String direction = options == null ? null : options.direction();
        if (direction == null) {
            return JSUndefined.INSTANCE;
        }

        BigInteger transitionEpochNanoseconds;
        if ("next".equals(direction)) {
            transitionEpochNanoseconds = TemporalTimeZone.getNextTransition(zonedDateTime.getEpochNanoseconds(),
                    zonedDateTime.getTimeZoneId());
        } else {
            transitionEpochNanoseconds = TemporalTimeZone.getPreviousTransition(zonedDateTime.getEpochNanoseconds(),
                    zonedDateTime.getTimeZoneId());
        }

        if (transitionEpochNanoseconds == null) {
            return JSNull.INSTANCE;
        }
        if ("next".equals(direction)) {
            if (transitionEpochNanoseconds.compareTo(zonedDateTime.getEpochNanoseconds()) <= 0) {
                return JSNull.INSTANCE;
            }
        } else if ("previous".equals(direction)) {
            if (transitionEpochNanoseconds.compareTo(zonedDateTime.getEpochNanoseconds()) >= 0) {
                return JSNull.INSTANCE;
            }
        }
        if (!TemporalUtils.isValidEpochNanoseconds(transitionEpochNanoseconds)) {
            return JSNull.INSTANCE;
        }
        return JSTemporalZonedDateTime.create(context, transitionEpochNanoseconds, zonedDateTime.getTimeZoneId(),
                zonedDateTime.getCalendarId());
    }

    public static JSValue hoursInDay(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "hoursInDay");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalZonedDay day = TemporalZonedDay.containing(context, zonedDateTime);
        return day == null
                ? JSUndefined.INSTANCE
                : JSNumber.of(day.length().doubleValue() / TemporalConstants.BI_HOUR_NANOSECONDS.doubleValue());
    }

    public static JSValue offset(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "offset");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        int offsetSeconds = TemporalTimeZone.getOffsetSecondsFor(zonedDateTime.getEpochNanoseconds(),
                zonedDateTime.getTimeZoneId());
        return new JSString(TemporalTimeZone.formatOffset(offsetSeconds));
    }

    public static JSValue offsetNanoseconds(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "offsetNanoseconds");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        int offsetSeconds = TemporalTimeZone.getOffsetSecondsFor(zonedDateTime.getEpochNanoseconds(),
                zonedDateTime.getTimeZoneId());
        return JSNumber.of((long) offsetSeconds * 1_000_000_000L);
    }

    private static IsoOffset offsetOf(JSTemporalZonedDateTime zonedDateTime) {
        return new IsoOffset(
                TemporalTimeZone.getOffsetSecondsFor(zonedDateTime.getEpochNanoseconds(), zonedDateTime.getTimeZoneId())
                        * TemporalConstants.SECOND_NANOSECONDS,
                false);
    }

    public static JSValue round(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "round");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalRoundSettings roundSettings = TemporalRoundSettings.read(context, args,
                "Temporal.PlainDateTime.prototype.round", true);
        if (context.hasPendingException() || roundSettings == null) {
            return JSUndefined.INSTANCE;
        }

        BigInteger roundedEpochNanoseconds;
        if (roundSettings.smallestUnit() == TemporalUnit.DAY) {
            TemporalZonedDay day = TemporalZonedDay.containing(context, zonedDateTime);
            if (day == null) {
                return JSUndefined.INSTANCE;
            }
            roundedEpochNanoseconds = day.round(context, zonedDateTime.getEpochNanoseconds(),
                    roundSettings.roundingMode());
        } else {
            IsoDateTime rounded = roundSettings.roundDateTime(zonedDateTime.toLocalDateTime());
            if (!rounded.requireInRange(context)) {
                return JSUndefined.INSTANCE;
            }
            roundedEpochNanoseconds = TemporalOffsetInterpretation.interpret(context, rounded.date(), rounded.time(),
                    offsetOf(zonedDateTime), false, zonedDateTime.getTimeZoneId(),
                    TemporalZonedDateTimeOptions.KEEP_OFFSET);
        }

        if (roundedEpochNanoseconds == null || !TemporalOffsetInterpretation.requireInstant(context,
                roundedEpochNanoseconds, zonedDateTime.getTimeZoneId())) {
            return JSUndefined.INSTANCE;
        }

        return JSTemporalZonedDateTime.create(context, roundedEpochNanoseconds, zonedDateTime.getTimeZoneId(),
                zonedDateTime.getCalendarId());
    }

    public static JSValue since(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.between(context, thisArg, args, true);
    }

    public static JSValue startOfDay(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "startOfDay");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        BigInteger epochNanoseconds = TemporalTimeZone
                .startOfDayToEpochNanoseconds(zonedDateTime.toLocalDateTime().date(), zonedDateTime.getTimeZoneId());
        if (!TemporalOffsetInterpretation.requireInstant(context, epochNanoseconds, zonedDateTime.getTimeZoneId())) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalZonedDateTime.create(context, epochNanoseconds, zonedDateTime.getTimeZoneId(),
                zonedDateTime.getCalendarId());
    }

    public static JSValue subtract(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.shift(context, thisArg, args, -1);
    }

    public static JSValue timeZoneId(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "timeZoneId",
                zonedDateTime -> new JSString(zonedDateTime.getTimeZoneId()));
    }

    public static JSValue toInstant(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "toInstant");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalInstant.create(context, zonedDateTime.getEpochNanoseconds());
    }

    public static JSValue toJSON(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.read(context, thisArg, "toJSON",
                zonedDateTime -> new JSString(formatZonedDateTime(zonedDateTime)));
    }

    public static JSValue toLocaleString(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "toLocaleString");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        return TemporalLocaleFormat.format(context, zonedDateTime, args);
    }

    public static JSValue toPlainDate(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "toPlainDate");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        IsoDateTime localDateTime = zonedDateTime.toLocalDateTime();
        return JSTemporalPlainDate.create(context, localDateTime.date(), zonedDateTime.getCalendarId());
    }

    public static JSValue toPlainDateTime(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "toPlainDateTime");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        IsoDateTime localDateTime = zonedDateTime.toLocalDateTime();
        return JSTemporalPlainDateTime.create(context, localDateTime, zonedDateTime.getCalendarId());
    }

    public static JSValue toPlainTime(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "toPlainTime");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        IsoDateTime localDateTime = zonedDateTime.toLocalDateTime();
        return JSTemporalPlainTime.create(context, localDateTime.time());
    }

    public static JSValue toStringMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "toString");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        JSValue optionsValue = JSValue.argumentOrUndefined(args, 0);
        TemporalZonedDateTimeToStringSettings toStringSettings = TemporalZonedDateTimeToStringSettings.read(context,
                optionsValue);
        if (context.hasPendingException() || toStringSettings == null) {
            return JSUndefined.INSTANCE;
        }

        BigInteger roundedEpochNanoseconds = toStringSettings.roundedEpoch(context,
                zonedDateTime.getEpochNanoseconds());
        if (roundedEpochNanoseconds == null) {
            return JSUndefined.INSTANCE;
        }
        int offsetSeconds = TemporalTimeZone.getOffsetSecondsFor(roundedEpochNanoseconds,
                zonedDateTime.getTimeZoneId());
        IsoDateTime localDateTime = IsoDateTime.createFromEpochNanosecondsAndOffset(roundedEpochNanoseconds,
                offsetSeconds);
        StringBuilder stringBuilder = new StringBuilder(toStringSettings.format(localDateTime));
        if ("auto".equals(toStringSettings.offsetOption())) {
            stringBuilder.append(TemporalTimeZone.formatOffsetRoundedToMinute(offsetSeconds));
        }
        if ("auto".equals(toStringSettings.timeZoneNameOption())) {
            stringBuilder.append('[').append(zonedDateTime.getTimeZoneId()).append(']');
        } else if ("critical".equals(toStringSettings.timeZoneNameOption())) {
            stringBuilder.append("[!").append(zonedDateTime.getTimeZoneId()).append(']');
        }

        String result = TemporalUtils.maybeAppendCalendar(stringBuilder.toString(), zonedDateTime.getCalendarId(),
                toStringSettings.calendarNameOption());
        return new JSString(result);
    }

    public static JSValue until(JSContext context, JSValue thisArg, JSValue[] args) {
        return ARITHMETIC.between(context, thisArg, args, false);
    }

    public static JSValue valueOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.rejectValueOf(context);
    }

    public static JSValue with(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.withFields(context, thisArg, args, TemporalZonedDateTimePrototype::withFields);
    }

    public static JSValue withCalendar(JSContext context, JSValue thisArg, JSValue[] args) {
        return RECEIVER.withCalendar(context, thisArg, args,
                (childContext, zonedDateTime, calendarId) -> JSTemporalZonedDateTime.create(childContext,
                        zonedDateTime.getEpochNanoseconds(), zonedDateTime.getTimeZoneId(), calendarId));
    }

    private static JSValue withFields(JSContext context, JSTemporalZonedDateTime zonedDateTime, JSObject source,
            JSValue[] args) {
        TemporalCalendarId calendar = zonedDateTime.getCalendarId();
        TemporalFields fields = TemporalCalendarFields.partial(context, source, calendar,
                TemporalFields.DATE | TemporalFields.TIME | TemporalFields.OFFSET);
        TemporalZonedDateTimeOptions options = fields == null
                ? null
                : TemporalZonedDateTimeOptions.read(context, JSValue.argumentOrUndefined(args, 1), "prefer",
                        "Temporal.ZonedDateTime.prototype.with");
        TemporalPartialDate partial = options == null ? null : fields.date(options.overflow());
        IsoDateTime original = zonedDateTime.toLocalDateTime();
        IsoTime time = partial == null ? null : fields.time(options.overflow(), original.time());
        IsoDate date = time == null ? null : partial.replaceIn(context, original.date(), calendar, options.overflow());
        if (date == null) {
            return JSUndefined.INSTANCE;
        }
        String timeZoneId = zonedDateTime.getTimeZoneId();
        IsoOffset offset = fields.offset() != null ? fields.offset() : offsetOf(zonedDateTime);
        BigInteger instant = TemporalOffsetInterpretation.interpret(context, date, time, offset, false, timeZoneId,
                options);
        return instant == null
                ? JSUndefined.INSTANCE
                : JSTemporalZonedDateTime.create(context, instant, timeZoneId, calendar);
    }

    public static JSValue withPlainTime(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "withPlainTime");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }

        IsoDateTime localDateTime = zonedDateTime.toLocalDateTime();
        BigInteger epochNanoseconds;
        if (args.length > 0 && !(args[0] instanceof JSUndefined)) {
            JSValue temporalTime = TemporalPlainTimeConstructor.toTemporalTime(context, args[0], JSUndefined.INSTANCE);
            if (context.hasPendingException() || !(temporalTime instanceof JSTemporalPlainTime plainTime)) {
                return JSUndefined.INSTANCE;
            }
            IsoDateTime resultLocalDateTime = localDateTime.withTime(plainTime.getIsoTime());
            if (!resultLocalDateTime.requireInRange(context)) {
                return JSUndefined.INSTANCE;
            }
            epochNanoseconds = resultLocalDateTime.toEpochNanoseconds(zonedDateTime.getTimeZoneId());
        } else {
            epochNanoseconds = TemporalTimeZone.startOfDayToEpochNanoseconds(localDateTime.date(),
                    zonedDateTime.getTimeZoneId());
        }
        if (!TemporalOffsetInterpretation.requireInstant(context, epochNanoseconds, zonedDateTime.getTimeZoneId())) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalZonedDateTime.create(context, epochNanoseconds, zonedDateTime.getTimeZoneId(),
                zonedDateTime.getCalendarId());
    }

    public static JSValue withTimeZone(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTemporalZonedDateTime zonedDateTime = RECEIVER.require(context, thisArg, "withTimeZone");
        if (zonedDateTime == null) {
            return JSUndefined.INSTANCE;
        }
        String timeZoneId = TemporalTimeZone.toTimeZoneIdentifier(context, JSValue.argumentOrUndefined(args, 0));
        if (timeZoneId == null) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalZonedDateTime.create(context, zonedDateTime.getEpochNanoseconds(), timeZoneId,
                zonedDateTime.getCalendarId());
    }
}
