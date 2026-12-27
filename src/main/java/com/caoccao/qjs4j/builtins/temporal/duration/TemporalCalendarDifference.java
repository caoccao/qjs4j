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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalDifferenceSettings;

/** Calendar differences and rounding boundaries for dates and year-months. */
public final class TemporalCalendarDifference {
    private TemporalCalendarDifference() {
    }

    public static JSValue between(JSContext context, JSTemporalCalendarDate first, JSTemporalCalendarDate second,
            JSValue options, boolean since, TemporalUnit smallest) {
        TemporalCalendarId calendar = first.getCalendarId();
        if (calendar != second.getCalendarId()) {
            context.throwRangeError("Mismatched calendars.");
            return JSUndefined.INSTANCE;
        }
        boolean monthDifference = smallest == TemporalUnit.MONTH;
        TemporalDifferenceSettings settings = TemporalDifferenceSettings.read(context, since, options,
                method(monthDifference ? "PlainYearMonth" : "PlainDate", since), TemporalUnit.YEAR, smallest,
                monthDifference ? TemporalUnit.YEAR : TemporalUnit.DAY);
        if (context.hasPendingException() || settings == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalDuration result = dateUntil(context, first.getIsoDate(), second.getIsoDate(), calendar, settings,
                smallest);
        if (result == null) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalDuration.create(context, since ? result.negated() : result);
    }

    public static JSValue between(JSContext context, JSTemporalPlainDateTime plainDateTime,
            JSTemporalPlainDateTime other, JSValue optionsArg, boolean since) {
        if (!plainDateTime.getCalendarId().equals(other.getCalendarId())) {
            context.throwRangeError("Mismatched calendars.");
            return JSUndefined.INSTANCE;
        }

        TemporalDifferenceSettings settings = TemporalDifferenceSettings.read(context, since, optionsArg,
                method("PlainDateTime", since), TemporalUnit.YEAR, TemporalUnit.NANOSECOND, TemporalUnit.DAY);
        if (context.hasPendingException() || settings == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalDuration durationRecord = differenceDateTimes(context, plainDateTime.getIsoDateTime(),
                other.getIsoDateTime(), plainDateTime.getCalendarId(), settings);
        return finishDifference(context, durationRecord, since);
    }

    public static JSValue between(JSContext context, JSTemporalZonedDateTime zonedDateTime,
            JSTemporalZonedDateTime other, JSValue optionsArg, boolean since) {
        if (!zonedDateTime.getCalendarId().equals(other.getCalendarId())) {
            context.throwRangeError("Mismatched calendars.");
            return JSUndefined.INSTANCE;
        }

        TemporalDifferenceSettings settings = zonedSettings(context, since, optionsArg);
        if (context.hasPendingException() || settings == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalDuration durationRecord = differenceTemporalZonedDateTime(context, zonedDateTime, other, settings);
        return finishDifference(context, durationRecord, since);
    }

    /**
     * The difference between two dates or months.
     *
     * @param smallest
     *            the unit that needs no rounding: days, or months if the days do not count
     */
    private static TemporalDuration dateUntil(JSContext context, IsoDate first, IsoDate second,
            TemporalCalendarId calendar, TemporalDifferenceSettings settings, TemporalUnit smallest) {
        if (first.equals(second)) {
            return TemporalDuration.ZERO;
        }
        IsoDate start = first;
        IsoDate end = second;
        if (smallest == TemporalUnit.MONTH) {
            start = first.firstDayOfMonth(calendar);
            end = second.firstDayOfMonth(calendar);
            if (!start.isWithinSupportedRange() || !end.isWithinSupportedRange()) {
                return TemporalError.DATE_OUT_OF_RANGE.reject(context);
            }
        }
        TemporalRelativeDuration duration = TemporalRelativeDuration.from(context, start.atMidnight(), calendar);
        return settings.smallestUnit() == smallest && settings.roundingIncrement() == 1
                ? duration.untilDate(end, settings.largestUnit())
                : duration.untilDate(end, settings);
    }

    private static TemporalDuration differenceDateTimes(JSContext context, IsoDateTime start, IsoDateTime end,
            TemporalCalendarId calendarId, TemporalDifferenceSettings settings) {
        return TemporalRelativeDuration.from(context, start, calendarId).untilDateTime(end, settings.largestUnit(),
                settings.smallestUnit(), settings.roundingIncrement(), settings.roundingMode());
    }

    private static TemporalDuration differenceTemporalZonedDateTime(JSContext context,
            JSTemporalZonedDateTime startZonedDateTime, JSTemporalZonedDateTime endZonedDateTime,
            TemporalDifferenceSettings settings) {
        if (settings.largestUnit().isDateUnit()) {
            String startTimeZoneId = TemporalTimeZone.primaryTimeZoneIdentifier(startZonedDateTime.getTimeZoneId());
            String endTimeZoneId = TemporalTimeZone.primaryTimeZoneIdentifier(endZonedDateTime.getTimeZoneId());
            if (!startTimeZoneId.equals(endTimeZoneId)) {
                return TemporalError.TIME_ZONE_MISMATCH.reject(context);
            }
        }
        if (settings.smallestUnit() == TemporalUnit.DAY
                && settings.roundingIncrement() > IsoDate.MAX_SUPPORTED_EPOCH_DAY) {
            // No date has a neighbor that many days away.
            return TemporalError.EPOCH_DAYS_OUT_OF_RANGE.reject(context);
        }
        return TemporalRelativeDuration.from(context, startZonedDateTime.getEpochNanoseconds(),
                startZonedDateTime.getTimeZoneId(), startZonedDateTime.getCalendarId())
                .untilInstant(endZonedDateTime.getEpochNanoseconds(), settings.largestUnit(), settings.smallestUnit(),
                        settings.roundingIncrement(), settings.roundingMode());
    }

    private static JSValue finishDifference(JSContext context, TemporalDuration durationRecord, boolean since) {
        if (context.hasPendingException() || durationRecord == null) {
            return JSUndefined.INSTANCE;
        }

        TemporalDuration resultRecord = (since ? durationRecord.negated() : durationRecord)
                .normalizeFloat64RepresentableFields();
        if (!resultRecord.isValid() || !TemporalDuration.isDurationRecordTimeRangeValid(resultRecord)) {
            return TemporalError.INVALID_DURATION.undefined(context);
        }
        return JSTemporalDuration.create(context, resultRecord);
    }

    private static String method(String type, boolean since) {
        return "Temporal." + type + ".prototype." + (since ? "since" : "until");
    }

    /** V8 has the name of {@code since} in the errors of both methods. */
    private static TemporalDifferenceSettings zonedSettings(JSContext context, boolean since, JSValue options) {
        return TemporalDifferenceSettings.read(context, since, options, method("ZonedDateTime", true),
                TemporalUnit.YEAR, TemporalUnit.NANOSECOND, TemporalUnit.HOUR);
    }
}
