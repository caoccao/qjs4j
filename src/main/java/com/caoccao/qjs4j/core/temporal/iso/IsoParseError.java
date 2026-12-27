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

package com.caoccao.qjs4j.core.temporal.iso;

/** What can be wrong with a string that a Temporal method gets, in the words of V8. */
enum IsoParseError {
    ABRUPT_END("Parsing ended abruptly."),
    AMBIGUOUS_WITH_MONTH_DAY("Time is ambiguous with MonthDay"),
    AMBIGUOUS_WITH_YEAR_MONTH("Time is ambiguous with YearMonth"),
    ANNOTATION_CLOSE("Invalid annotation close character."),
    ANNOTATION_KEY("Invalid annotation key character."),
    ANNOTATION_KEY_START("Invalid annotation key leading character."),
    ANNOTATION_KEY_VALUE_SEPARATOR("Invalid annotation key-value separator character."),
    ANNOTATION_VALUE("Invalid annotation value character."),
    ANNOTATION_VALUE_AFTER_HYPHEN("Expected annotation value character must exist after hyphen."),
    CRITICAL_CALENDARS("Duplicate calendar value with critical flag found."),
    DATE("DateTime strings must contain a valid ISO date."),
    DATE_DURATION_ORDER("Invalid date duration part order."),
    DATE_SEPARATOR("Invalid character while parsing date separator."),
    DAY("Invalid character while parsing day value."),
    DAY_RANGE("Parsed day value not in a valid range."),
    DURATION_DESIGNATOR("Invalid duration designator."),
    DURATION_VALUE("Provided Duration field value exceeds supported range."),
    EXTENDED_YEAR("Invalid character while parsing extended year value."),
    FRACTION("Invalid character while parsing fraction part value."),
    FRACTION_TOO_LONG("Fractional time exceeds nine digits."),
    HOUR("Invalid character while parsing hour value."),
    INSTANT_FIELDS("Required fields missing from Instant string."),
    INVALID_END("Unexpected character found after parsing was completed."),
    ISO_CALENDAR_ONLY("YearMonth/MonthDay formats only allowed for ISO calendar."),
    MINUTE("Invalid character while parsing minute/second value in (0, 59] range."),
    MONTH("Invalid character while parsing month value."),
    MONTH_DAY("MonthDay was not valid."),
    MONTH_DAY_HYPHEN("MonthDay must begin with a month or '--'"),
    MONTH_RANGE("Parsed month value not in a valid range."),
    OFFSET_PRECISION("Offset must be minute precision"),
    OFFSET_SEPARATOR("Invalid time zone character after '/'."),
    OFFSET_SIGN("UTC offset needs a sign"),
    SECOND("Invalid character while parsing second value in (0, 60] range."),
    TIME_DURATION_DESIGNATOR("Invalid time duration designator."),
    TIME_DURATION_ORDER("Invalid time duration part order."),
    TIME_REQUIRED("PlainTime can only be parsed from strings with a time component."),
    TIME_SEPARATOR("Invalid character while parsing time separator."),
    TIME_ZONE("Invalid IANA time zone character after '/'."),
    TIME_ZONE_AFTER_SLASH("Expected time zone character after '/'."),
    TIME_ZONE_REQUIRED("Time zone annotation is required for parsing a zoned date time."),
    TIME_ZONE_START("Invalid time zone leading character."),
    UNKNOWN_CALENDAR("unknown calendar"),
    UNKNOWN_CRITICAL_ANNOTATION("Unrecognized annoation is marked as critical."),
    UNPAIRED_SURROGATE(""),
    UTC_IN_DATE_TIME("UTC designator is not valid for DateTime parsing."),
    UTC_IN_PLAIN("UTC designator is not valid for plain date/time parsing."),
    YEAR("Invalid character while parsing year value.");

    private final String detail;

    IsoParseError(String detail) {
        this.detail = detail;
    }

    String message() {
        return "Temporal error: " + detail;
    }
}
