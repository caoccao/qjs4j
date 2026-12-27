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

package com.caoccao.qjs4j.core.temporal;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSError;
import com.caoccao.qjs4j.core.JSUndefined;

import java.util.function.BiFunction;

/** What a Temporal method can reject in its arguments, in the words of V8, and the ways to signal it. */
public enum TemporalError {
    AMBIGUOUS_TIME("Rejecting ambiguous time zones.", JSContext::throwRangeError),
    AUTO_IN_COMPARISON("'auto' units are not allowed during comparison", JSContext::throwRangeError),
    AUTO_UNIT("Auto unit not allowed here", JSContext::throwRangeError),
    CALENDAR_ARGUMENT("Calendar must be string or calendared Temporal object.", JSContext::throwTypeError),
    CALENDAR_FIELD_MISSING("Must specify at least one calendar field.", JSContext::throwTypeError),
    CALENDAR_NOT_STRING("Calendar must be string.", JSContext::throwTypeError),
    CALENDAR_UNIT_WITHOUT_START("largestUnit when rounding Duration was not the largest provided unit",
            JSContext::throwRangeError),
    CALENDAR_UNITS_ADDED("Largest unit cannot be a calendar unit when adding two durations.",
            JSContext::throwRangeError),
    DATE_ARGUMENT("Date argument must be object or string.", JSContext::throwTypeError),
    DATE_ERROR("Date error.", JSContext::throwRangeError),
    DATE_FIELDS_MISSING("Invalid PlainDate fields provided.", JSContext::throwTypeError),
    DATE_OUT_OF_RANGE("Date is not within ISO date time limits.", JSContext::throwRangeError),
    DATE_TIME_ARGUMENT("DateTime argument must be object or string.", JSContext::throwTypeError),
    DATE_TIME_FIELDS_MISSING("PartialDateTime cannot be empty.", JSContext::throwTypeError),
    DATE_TIME_LIMITS("DateTime is not within valid limits.", JSContext::throwRangeError),
    DATE_TIME_OUT_OF_RANGE("IsoDateTime not within a valid range.", JSContext::throwRangeError),
    DAY_BOUNDS("ZonedDateTime is outside the expected day bounds", JSContext::throwRangeError),
    DAY_OUT_OF_RANGE("Day out of range", JSContext::throwRangeError),
    DAY_REQUIRED("Required day field is empty.", JSContext::throwTypeError),
    DIRECTION_ARGUMENT("directionParam must be object or string.", JSContext::throwTypeError),
    DIRECTION_REQUIRED("Must specify a direction parameter.", JSContext::throwTypeError),
    DURATION_ARGUMENT("Duration argument must be Duration or string.", JSContext::throwTypeError),
    DURATION_FIELD_OUT_OF_RANGE("Duration field out of range.", JSContext::throwRangeError),
    DURATION_FIELDS_MISSING("Did not provide any valid Duration fields.", JSContext::throwTypeError),
    DURATION_REQUIRED("Must provide a duration.", JSContext::throwTypeError),
    DURATION_STRING_UNIT("string rounding options cannot have hour or minute smallest unit.",
            JSContext::throwRangeError),
    EPOCH_DAYS_OUT_OF_RANGE("epoch days exceed maximum range.", JSContext::throwRangeError),
    EXPECTED_FINITE_INTEGER("Expected finite integer.", JSContext::throwRangeError),
    EXPECTED_POSITIVE_INTEGER("Expected positive integer.", JSContext::throwRangeError),
    FIELDS_INSUFFICIENT("Insufficient fields.", JSContext::throwTypeError),
    INCONSISTENT_MONTH("Inconsistent month/monthCode.", JSContext::throwRangeError),
    INCONSISTENT_YEAR("Inconsistent year.", JSContext::throwRangeError),
    INCREMENT_NOT_A_DIVISOR("dividend is not divisible by roundingIncrement", JSContext::throwRangeError),
    INCREMENT_OF_DATE_UNIT("roundingIncrement > 1 and largest_unit is not smallest_unit and smallest_unit is date",
            JSContext::throwRangeError),
    INCREMENT_TOO_LARGE("roundingIncrement exceeds maximum", JSContext::throwRangeError),
    INSTANT_ARGUMENT("Instant argument must be Instant or string.", JSContext::throwTypeError),
    INSTANT_OUT_OF_RANGE("Instant nanoseconds are not within a valid epoch range.", JSContext::throwRangeError),
    INTEGER_OUT_OF_RANGE("Integer out of range.", JSContext::throwRangeError),
    INTERMEDIATE_OUT_OF_RANGE("Intermediate ISO datetime was not within a valid range.", JSContext::throwRangeError),
    INVALID_CALENDAR("Invalid calendar string", JSContext::throwRangeError),
    INVALID_DATE_DURATION("Invalid DateDuration.", JSContext::throwRangeError),
    INVALID_DAY("day value is not in a valid range.", JSContext::throwRangeError),
    INVALID_DURATION("Duration was not valid.", JSContext::throwRangeError),
    INVALID_ISO_DATE("Invalid ISO date.", JSContext::throwRangeError),
    INVALID_MONTH("Month out of range.", JSContext::throwRangeError),
    INVALID_TIME("Invalid time", JSContext::throwRangeError),
    INVALID_TIME_FIELDS("Invalid time provided", JSContext::throwRangeError),
    INVALID_TIME_ZONE("Not a valid time zone string", JSContext::throwRangeError),
    INVALID_TIME_ZONE_IDENTIFIER("Invalid TimeZone Identifier", JSContext::throwRangeError),
    LARGEST_UNIT_IS_DATE("Largest unit cannot be a date unit", JSContext::throwRangeError),
    LEAP_MONTH_IN_ISO("No leap months allowed for ISO calendar", JSContext::throwRangeError),
    MONTH_CODE_MISMATCH("Month does not match monthCode.", JSContext::throwRangeError),
    MONTH_CODE_NOT_IN_CALENDAR("Month code not in calendar.", JSContext::throwRangeError),
    MONTH_CODE_NOT_IN_ISO("MonthCode was not valid for the current calendar.", JSContext::throwRangeError),
    MONTH_CODE_NOT_IN_YEAR("Month code not in year.", JSContext::throwRangeError),
    MONTH_CODE_NOT_STRING("Month code out of range.", JSContext::throwTypeError),
    MONTH_CODE_OUT_OF_RANGE("Month code out of range.", JSContext::throwRangeError),
    MONTH_DAY_ARGUMENT("MonthDay argument must be object or string.", JSContext::throwTypeError),
    MONTH_DAY_WITHOUT_DAY("Must specify day for MonthDay", JSContext::throwTypeError),
    MONTH_OUT_OF_RANGE("Month out of range", JSContext::throwRangeError),
    MONTH_REQUIRED("Required month/monthCode field is empty.", JSContext::throwTypeError),
    NANOSECONDS_OUT_OF_RANGE("Nanoseconds out of range.", JSContext::throwRangeError),
    NO_LARGEST_SMALLEST_UNIT("smallestUnit and largestUnit cannot both be None.", JSContext::throwRangeError),
    NOT_AN_ISO_DATE("not a valid ISO date.", JSContext::throwRangeError),
    NOT_IN_DAY_RANGE("Not in a valid ISO day range.", JSContext::throwRangeError),
    NOT_PARTIAL("Argument to with() must contain some date/time fields.", JSContext::throwTypeError),
    OFFSET_MISMATCH("Offsets could not be determined without disambiguation", JSContext::throwRangeError),
    OFFSET_NOT_STRING("Offset must be string.", JSContext::throwTypeError),
    OVERFLOW_IN_ADDITION("Overflow during addition.", JSContext::throwRangeError),
    RELATIVE_TO_ARGUMENT("relativeTo must be object or string.", JSContext::throwTypeError),
    ROUND_TO_NOT_OBJECT("roundTo must be an object.", JSContext::throwTypeError),
    ROUND_TO_REQUIRED("Must specify a roundTo parameter.", JSContext::throwTypeError),
    SMALLEST_UNIT_HOUR("smallestUnit cannot be Hour.", JSContext::throwRangeError),
    SMALLEST_UNIT_NOT_TIME("smallestUnit must be a valid time unit.", JSContext::throwRangeError),
    STARTING_POINT_REQUIRED("", JSContext::throwRangeError),
    TIME_ARGUMENT("Time-like argument must be object or string", JSContext::throwTypeError),
    TIME_DURATION_OUT_OF_RANGE("TimeDuration exceeds maxTimeDuration.", JSContext::throwRangeError),
    TIME_FIELD_MISSING("Must specify at least one time field.", JSContext::throwTypeError),
    TIME_ZONE_ARGUMENT("Time zone must be string or ZonedDateTime object.", JSContext::throwTypeError),
    TIME_ZONE_MISMATCH("Timezones must be the same if unit is a day unit.", JSContext::throwRangeError),
    TIME_ZONE_NOT_STRING("Time zone must be string", JSContext::throwTypeError),
    TIME_ZONE_REQUIRED("Must specify time zone.", JSContext::throwTypeError),
    TOTAL_OF_NOT_OBJECT("totalOf must be an object.", JSContext::throwTypeError),
    TOTAL_OF_REQUIRED("Must specify a totalOf parameter", JSContext::throwTypeError),
    UNIT_GROUP("Found date unit, expect time unit", JSContext::throwRangeError),
    UNIT_NOT_DATE("Unit was not part of the date unit group.", JSContext::throwRangeError),
    UNIT_NOT_TIME("Unit was not part of the time unit group.", JSContext::throwRangeError),
    UNIT_ORDER_DIFFERENCE("smallestUnit was larger than largestunit in DifferenceeSettings",
            JSContext::throwRangeError),
    UNIT_ORDER_ROUND("smallestUnit is larger than largestUnit.", JSContext::throwRangeError),
    UNKNOWN_ERA("Unknown era.", JSContext::throwRangeError),
    UNKNOWN_TIME_ZONE("Unknown time zone identifier", JSContext::throwRangeError),
    WEEKS_OR_DAYS_IN_YEAR_MONTH("Weeks and days are not allowed in this operation.", JSContext::throwRangeError),
    YEAR_ARGUMENT("year argument must be an object.", JSContext::throwTypeError),
    YEAR_FIELDS_MISSING("PartialDate must contain a year or era/era_year fields", JSContext::throwTypeError),
    YEAR_MONTH_ARGUMENT("YearMonth argument must be object or string.", JSContext::throwTypeError),
    YEAR_MONTH_DAY_FIELD_MISSING("CalendarFields must contain a day field", JSContext::throwTypeError),
    YEAR_MONTH_OUT_OF_RANGE("Exceeded valid range.", JSContext::throwRangeError),
    YEAR_MONTH_UNITS("Can only add years or months to PlainYearMonth.", JSContext::throwRangeError),
    YEAR_MONTH_WITHOUT_YEAR("Must specify year for YearMonth", JSContext::throwTypeError),
    YEAR_REQUIRED("Required year field is empty.", JSContext::throwTypeError),
    ZONED_DATE_TIME_ARGUMENT("ZonedDateTime argument must be object or string.", JSContext::throwTypeError);

    private final String message;
    private final BiFunction<JSContext, String, JSError> throwError;

    TemporalError(String detail, BiFunction<JSContext, String, JSError> throwError) {
        this.message = "Temporal error: " + detail;
        this.throwError = throwError;
    }

    public String message() {
        return message;
    }

    public JSError raise(JSContext context) {
        return throwError.apply(context, message);
    }

    /** Signal a failed conversion to a Java reference type. */
    public <T> T reject(JSContext context) {
        raise(context);
        return null;
    }

    /** Signal an abrupt completion from a native JavaScript callback. */
    public JSUndefined undefined(JSContext context) {
        raise(context);
        return JSUndefined.INSTANCE;
    }
}
