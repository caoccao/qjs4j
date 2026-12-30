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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoDateTime;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.core.intl.date.DateFormatSettings;
import com.caoccao.qjs4j.core.intl.date.DateKind;
import com.caoccao.qjs4j.core.intl.date.DateLocale;
import com.caoccao.qjs4j.core.intl.date.DatePart;

import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.FormatStyle;
import java.util.*;

/**
 * ECMA-402 DateTimeFormat initialization, Temporal conversion and range formatting.
 */
public final class IntlDateTimeFormatBuiltins {
    private static final String[] FORMAT_STYLE_VALUES = {"short", "medium", "long", "full"};
    private static final Set<String> HOUR_CYCLES = Set.of("h11", "h12", "h23", "h24");

    private static final IsoDate UNIX_EPOCH_DATE = new IsoDate(1970, 1, 1);

    private IntlDateTimeFormatBuiltins() {
    }

    /**
     * Build resolved locale tag according to ECMA-402 ResolveLocale rules. Unicode extension keys are included only if:
     * - The extension value matched the resolved value AND - No option explicitly overrode it
     */
    private static Locale buildResolvedLocale(Locale locale, Map<String, String> unicodeExtensions, String calendar,
            String hourCycle, Boolean hour12, String numberingSystem) {
        Locale base = IntlLocaleTag.stripUnicodeExtensions(locale);
        StringBuilder tag = new StringBuilder(base.toLanguageTag());
        int baseLength = tag.length();
        IntlBuiltins.appendMatchingExtension(tag, baseLength, "ca", calendar,
                IntlBuiltins.canonicalizeCalendar(unicodeExtensions.get("ca")));
        if (hour12 == null) {
            IntlBuiltins.appendMatchingExtension(tag, baseLength, "hc", hourCycle, unicodeExtensions.get("hc"));
        }
        String requestedNumberingSystem = unicodeExtensions.get("nu");
        IntlBuiltins.appendMatchingExtension(tag, baseLength, "nu", numberingSystem,
                requestedNumberingSystem == null ? null : requestedNumberingSystem.toLowerCase(Locale.ROOT));
        return tag.length() == baseLength ? base : Locale.forLanguageTag(tag.toString());
    }

    /**
     * Check whether a format can format a value: whether it has the calendar and any of the fields of the value, and
     * whether the time is valid.
     *
     * @return false with an exception pending if it cannot
     */
    private static boolean checkFormattable(JSContext context, JSIntlDateTimeFormat format,
            DateTimeFormattable formattable, JSValue value) {
        if (!isTemporalCalendarCompatibleWithDateTimeFormat(context, formattable, format)) {
            return false;
        }
        if (!format.hasFieldsOf(formattable.kind())) {
            rejectTemporal(context, value);
            return false;
        }
        return isFormattableEpochMillisValid(context, formattable);
    }

    /**
     * CreateDateTimeFormat (ECMA-402 11.1.2).
     *
     * @param required
     *            "date", "time" or "any": which components keep the defaults away
     * @param defaults
     *            "date", "time" or "all": which components are added when there are none
     * @param fixedTimeZone
     *            the time zone of the Temporal.ZonedDateTime to format, which the options must not name then, or null
     * @param service
     *            the caller, for the errors to name
     */
    static JSValue createDateTimeFormat(JSContext context, JSObject prototype, JSValue[] args, String required,
            String defaults, String fixedTimeZone, String service) {
        IntlFormatOptions.ConstructorLocale constructor = IntlFormatOptions.ConstructorLocale.resolve(context,
                prototype, args, "DateTimeFormat");
        if (constructor == null) {
            return JSUndefined.INSTANCE;
        }
        IntlOptions options = IntlOptions.coerce(context, JSValue.argumentOrUndefined(args, 1), service);
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        Locale locale = constructor.locale();
        options.localeMatcher();
        String calendar = IntlBuiltins.canonicalizeCalendar(options.unicodeType(JSPropertyKey.CALENDAR));
        String numberingSystem = options.numberingSystem();
        Boolean hour12 = options.logical(JSPropertyKey.HOUR12);
        String hourCycle = options.choice(JSPropertyKey.HOUR_CYCLE, null, "h11", "h12", "h23", "h24");
        JSValue timeZoneValue = options.read(JSPropertyKey.TIME_ZONE);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String timeZone;
        if (timeZoneValue instanceof JSUndefined) {
            timeZone = fixedTimeZone != null ? fixedTimeZone : ZoneId.systemDefault().getId();
        } else if (fixedTimeZone != null) {
            return context.throwTypeError("Invalid time zone specified: " + fixedTimeZone);
        } else {
            timeZone = JSTypeConversions.toJavaString(context, timeZoneValue);
        }
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        timeZone = validateAndCanonicalizeTimeZone(timeZone);
        if (timeZone == null) {
            return context.throwRangeError("Invalid time zone specified: " + JSCall.describeValue(timeZoneValue));
        }

        IntlDateFields dateFields = IntlDateFields.read(options);
        IntlTimeFields timeFields = IntlTimeFields.read(options);
        Integer fractionalSecondDigits = options.integer(JSPropertyKey.FRACTIONAL_SECOND_DIGITS, 1, 3);
        String timeZoneNameOption = options.choice(JSPropertyKey.TIME_ZONE_NAME, null, "long", "short", "longOffset",
                "shortOffset", "longGeneric", "shortGeneric");
        options.choice(JSPropertyKey.FORMAT_MATCHER, null, "best fit", "basic");
        FormatStyle dateStyle = parseFormatStyle(options.choice(JSPropertyKey.DATE_STYLE, null, FORMAT_STYLE_VALUES));
        FormatStyle timeStyle = parseFormatStyle(options.choice(JSPropertyKey.TIME_STYLE, null, FORMAT_STYLE_VALUES));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        boolean hasDateComponent = dateFields.specified();
        boolean hasTimeComponent = timeFields.specified() || fractionalSecondDigits != null;
        boolean hasStyle = dateStyle != null || timeStyle != null;
        if (hasStyle) {
            if (hasDateComponent || dateFields.era() != null || hasTimeComponent || timeZoneNameOption != null) {
                return context.throwTypeError("Invalid option : option");
            }
            if ("date".equals(required) && timeStyle != null) {
                return context.throwTypeError("Invalid option : timeStyle");
            }
            if ("time".equals(required) && dateStyle != null) {
                return context.throwTypeError("Invalid option : dateStyle");
            }
        }

        Map<String, String> unicodeExtensions = IntlLocaleTag.parseUnicodeExtensions(locale.toLanguageTag());
        // An option or an extension with a calendar or a numbering system that is not supported does not count.
        if (!IntlBuiltins.isSupportedCalendar(calendar)) {
            calendar = IntlBuiltins.canonicalizeCalendar(unicodeExtensions.get("ca"));
        }
        if (!IntlBuiltins.isSupportedCalendar(calendar)) {
            calendar = DateLocale.calendars(locale).get(0);
        }
        if (!isSupportedDateTimeNumberingSystem(numberingSystem)) {
            String extension = unicodeExtensions.get("nu");
            numberingSystem = extension == null ? null : extension.toLowerCase(Locale.ROOT);
        }
        if (!isSupportedDateTimeNumberingSystem(numberingSystem)) {
            numberingSystem = IntlNumberingSystem.defaultOf(locale);
        }
        String localeHourCycle = unicodeExtensions.get("hc");
        if (localeHourCycle != null && !HOUR_CYCLES.contains(localeHourCycle)) {
            localeHourCycle = null;
        }
        if (hour12 != null) {
            hourCycle = DateLocale.hourCycle(locale, hour12);
            localeHourCycle = null;
        } else if (hourCycle == null) {
            hourCycle = localeHourCycle;
        } else if (!hourCycle.equals(localeHourCycle)) {
            // The option replaces the extension of the locale.
            localeHourCycle = null;
        }
        Locale resolvedLocale = buildResolvedLocale(locale, unicodeExtensions, calendar, hourCycle, hour12,
                numberingSystem);
        if (hourCycle == null) {
            hourCycle = DateLocale.hourCycle(locale);
        }
        String skeleton = null;
        StringBuilder components = new StringBuilder();
        if (!hasStyle) {
            StringBuilder fields = new StringBuilder();
            dateFields.addTo(fields, components);
            timeFields.addTo(fields, components, DateLocale.hour(hourCycle));
            if (fractionalSecondDigits != null) {
                fields.append("S".repeat(fractionalSecondDigits));
                components.append('S');
            }
            if (timeZoneNameOption != null) {
                fields.append(switch (timeZoneNameOption) {
                    case "long" -> "zzzz";
                    case "longOffset" -> "OOOO";
                    case "shortOffset" -> "O";
                    case "longGeneric" -> "vvvv";
                    case "shortGeneric" -> "v";
                    default -> "z";
                });
                components.append("zOv");
            }
            if (!(hasDateComponent && !"time".equals(required) || hasTimeComponent && !"date".equals(required))) {
                if (!"time".equals(defaults)) {
                    fields.append("yMd");
                }
                if (!"date".equals(defaults)) {
                    fields.append(DateLocale.hour(hourCycle)).append("ms");
                }
            }
            skeleton = fields.toString();
        }
        return constructor.finish(new JSIntlDateTimeFormat(context, resolvedLocale,
                new DateFormatSettings(calendar, numberingSystem, timeZone, hourCycle, localeHourCycle, dateStyle,
                        timeStyle, skeleton, components.toString(), fixedTimeZone != null)));
    }

    private static JSValue datePartsToJSArray(JSContext context, List<DatePart> parts) {
        JSArray array = context.createJSArray();
        for (DatePart part : parts) {
            array.push(part.source() == null
                    ? IntlBuiltins.createPartObject(context, part.type(), part.value())
                    : IntlBuiltins.createPartObject(context, part.type(), part.value(), part.source()));
        }
        return array;
    }

    public static JSValue format(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDateTime(context, thisArg, args, false);
    }

    private static JSValue formatDateRange(JSContext context, JSValue thisArg, JSValue[] args, boolean toParts) {
        if (!(thisArg instanceof JSIntlDateTimeFormat dateTimeFormat)) {
            String method = toParts ? "formatRangeToParts" : "formatRange";
            return BuiltinErrors.incompatibleReceiver(context, "Intl.DateTimeFormat.prototype." + method, thisArg);
        }
        JSValue startArg = JSValue.argumentOrUndefined(args, 0);
        JSValue endArg = JSValue.argumentOrUndefined(args, 1);
        if (startArg instanceof JSUndefined || endArg instanceof JSUndefined) {
            return context.throwTypeError("Invalid time value");
        }
        DateTimeFormattable startFormattable = toDateTimeFormattable(context, startArg);
        DateTimeFormattable endFormattable = startFormattable == null ? null : toDateTimeFormattable(context, endArg);
        if (endFormattable == null) {
            return JSUndefined.INSTANCE;
        }
        if (startFormattable.kind() != endFormattable.kind()) {
            return rejectTemporal(context,
                    endFormattable.kind() == DateKind.NUMBER ? JSNumber.of(endFormattable.epochMillis()) : endArg);
        }
        if (!checkFormattable(context, dateTimeFormat, startFormattable, startArg)
                || !checkFormattable(context, dateTimeFormat, endFormattable, endArg)) {
            return JSUndefined.INSTANCE;
        }
        List<DatePart> parts = dateTimeFormat.formatRangeToParts(startFormattable.kind(),
                startFormattable.epochMillis(), endFormattable.epochMillis());
        if (toParts) {
            return datePartsToJSArray(context, parts);
        }
        StringBuilder text = new StringBuilder();
        for (DatePart part : parts) {
            text.append(part.value());
        }
        return new JSString(text.toString());
    }

    private static JSValue formatDateTime(JSContext context, JSValue thisArg, JSValue[] args, boolean toParts) {
        if (!(thisArg instanceof JSIntlDateTimeFormat dateTimeFormat)) {
            return BuiltinErrors.incompatibleReceiver(context,
                    toParts
                            ? "Intl.DateTimeFormat.prototype.formatToParts"
                            : "get Intl.DateTimeFormat.prototype.format",
                    thisArg);
        }
        JSValue value = JSValue.argumentOrUndefined(args, 0);
        DateTimeFormattable formattable = value instanceof JSUndefined
                ? new DateTimeFormattable(DateKind.NUMBER, System.currentTimeMillis(), null)
                : toDateTimeFormattable(context, value);
        if (formattable == null || !checkFormattable(context, dateTimeFormat, formattable, value)) {
            return JSUndefined.INSTANCE;
        }
        return toParts
                ? datePartsToJSArray(context,
                        dateTimeFormat.formatToParts(formattable.kind(), formattable.epochMillis(), null))
                : new JSString(dateTimeFormat.format(formattable.kind(), formattable.epochMillis()));
    }

    /**
     * Intl.DateTimeFormat.prototype.formatRange(startDate, endDate)
     */
    public static JSValue formatRange(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDateRange(context, thisArg, args, false);
    }

    /**
     * Intl.DateTimeFormat.prototype.formatRangeToParts(startDate, endDate)
     */
    public static JSValue formatRangeToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDateRange(context, thisArg, args, true);
    }

    /**
     * Intl.DateTimeFormat.prototype.formatToParts(date)
     */
    public static JSValue formatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDateTime(context, thisArg, args, true);
    }

    private static DateTimeFormattable fromPlainDateTime(JSContext context, DateKind kind, IsoDateTime dateTime,
            TemporalCalendarId calendar, String errorMessage) {
        try {
            double millis = dateTime.toLocalDateTime().toInstant(ZoneOffset.UTC).toEpochMilli();
            return new DateTimeFormattable(kind, millis, calendar);
        } catch (DateTimeException e) {
            return context.rejectRangeError(errorMessage);
        }
    }

    /**
     * Getter for Intl.DateTimeFormat.prototype.format.
     */
    public static JSValue getFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject receiver)) {
            return BuiltinErrors.incompatibleReceiver(context, "get Intl.DateTimeFormat.prototype.format", thisArg);
        }
        JSIntlDateTimeFormat dateTimeFormat = IntlLegacyConstructor.unwrap(context, receiver,
                JSIntlDateTimeFormat.class, "DateTimeFormat");
        if (dateTimeFormat == null) {
            return context.getPendingException();
        }
        return dateTimeFormat.getOrCreateBoundFunction(context, 1, IntlDateTimeFormatBuiltins::format);
    }

    private static boolean isFormattableEpochMillisValid(JSContext context, DateTimeFormattable formattable) {
        if (!Double.isFinite(formattable.epochMillis())) {
            context.throwRangeError("Invalid time value");
            return false;
        }
        if (formattable.kind() == DateKind.NUMBER && Math.abs(formattable.epochMillis()) > JSDate.MAX_TIME_VALUE) {
            context.throwRangeError("Invalid time value");
            return false;
        }
        return true;
    }

    private static boolean isSupportedDateTimeNumberingSystem(String numberingSystem) {
        if (numberingSystem == null) {
            return false;
        }
        return IntlFormatOptions.SUPPORTED_NUMBERING_SYSTEMS.contains(numberingSystem);
    }

    private static boolean isTemporalCalendarCompatibleWithDateTimeFormat(JSContext context,
            DateTimeFormattable formattable, JSIntlDateTimeFormat dateTimeFormat) {
        TemporalCalendarId temporalCalendarId = formattable.calendarId();
        if (temporalCalendarId == null) {
            return true;
        }
        if (formattable.kind() == DateKind.ZONED_DATE_TIME) {
            return true;
        }
        String canonicalTemporalCalendarId = IntlBuiltins.canonicalizeCalendar(temporalCalendarId.identifier());
        // A whole date in the ISO calendar can be shown in any calendar; a part of one cannot.
        if ("iso8601".equals(canonicalTemporalCalendarId)
                && (formattable.kind() == DateKind.PLAIN_DATE || formattable.kind() == DateKind.PLAIN_DATE_TIME)) {
            return true;
        }
        String formatterCalendarId = dateTimeFormat.getSettings().calendar();
        if (formatterCalendarId == null || formatterCalendarId.isEmpty()) {
            return true;
        }
        String canonicalFormatterCalendarId = IntlBuiltins.canonicalizeCalendar(formatterCalendarId);
        if (!canonicalTemporalCalendarId.equals(canonicalFormatterCalendarId)) {
            context.throwRangeError("Mismatched calendars.");
            return false;
        }
        return true;
    }

    /**
     * Normalize an offset timezone string to the canonical form: +HH:MM or -HH:MM. -00 and -00:00 normalize to +00:00.
     */
    private static String normalizeOffsetTimeZone(String timeZone) {
        char sign = timeZone.charAt(0);
        String offsetPart = timeZone.substring(1);

        // Reject any non-digit, non-colon characters (e.g., '.', ',')
        for (int i = 0; i < offsetPart.length(); i++) {
            char character = offsetPart.charAt(i);
            if (character != ':' && (character < '0' || character > '9')) {
                return null;
            }
        }

        int hours;
        int minutes;

        if (offsetPart.contains(":")) {
            String[] parts = offsetPart.split(":", -1);
            if (parts.length != 2) {
                return null;
            }
            // Both parts must be exactly 2 digits
            if (parts[0].length() != 2 || parts[1].length() != 2) {
                return null;
            }
            int hourTens = parts[0].charAt(0) - '0';
            int hourOnes = parts[0].charAt(1) - '0';
            int minuteTens = parts[1].charAt(0) - '0';
            int minuteOnes = parts[1].charAt(1) - '0';
            if (hourTens < 0 || hourTens > 9 || hourOnes < 0 || hourOnes > 9 || minuteTens < 0 || minuteTens > 9
                    || minuteOnes < 0 || minuteOnes > 9) {
                return null;
            }
            hours = hourTens * 10 + hourOnes;
            minutes = minuteTens * 10 + minuteOnes;
        } else if (offsetPart.length() == 4) {
            int hourTens = offsetPart.charAt(0) - '0';
            int hourOnes = offsetPart.charAt(1) - '0';
            int minuteTens = offsetPart.charAt(2) - '0';
            int minuteOnes = offsetPart.charAt(3) - '0';
            if (hourTens < 0 || hourTens > 9 || hourOnes < 0 || hourOnes > 9 || minuteTens < 0 || minuteTens > 9
                    || minuteOnes < 0 || minuteOnes > 9) {
                return null;
            }
            hours = hourTens * 10 + hourOnes;
            minutes = minuteTens * 10 + minuteOnes;
        } else if (offsetPart.length() == 2) {
            int hourTens = offsetPart.charAt(0) - '0';
            int hourOnes = offsetPart.charAt(1) - '0';
            if (hourTens < 0 || hourTens > 9 || hourOnes < 0 || hourOnes > 9) {
                return null;
            }
            hours = hourTens * 10 + hourOnes;
            minutes = 0;
        } else {
            return null;
        }

        if (hours < 0 || hours > 23 || minutes < 0 || minutes > 59) {
            return null;
        }

        // Normalize -00:00 to +00:00
        if (hours == 0 && minutes == 0) {
            sign = '+';
        }

        return String.format("%c%02d:%02d", sign, hours, minutes);
    }

    private static FormatStyle parseFormatStyle(String rawStyle) {
        if (rawStyle == null) {
            return null;
        }
        return switch (rawStyle) {
            case "short" -> FormatStyle.SHORT;
            case "medium" -> FormatStyle.MEDIUM;
            case "long" -> FormatStyle.LONG;
            case "full" -> FormatStyle.FULL;
            default -> null;
        };
    }

    /** The TypeError for a value that cannot be formatted with the formatter's options, or with the other end. */
    private static <T> T rejectTemporal(JSContext context, JSValue value) {
        return context.rejectTypeError("Invalid argument for Temporal " + JSCall.describeValue(value));
    }

    public static JSValue resolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlDateTimeFormat.class, "DateTimeFormat");
    }

    private static DateTimeFormattable toDateTimeFormattable(JSContext context, JSValue value) {
        if (value instanceof JSTemporalInstant temporalInstant) {
            return new DateTimeFormattable(DateKind.INSTANT,
                    toEpochMillisFromEpochNanoseconds(temporalInstant.getEpochNanoseconds()), null);
        }
        if (value instanceof JSTemporalPlainDate temporalPlainDate) {
            return fromPlainDateTime(context, DateKind.PLAIN_DATE, temporalPlainDate.getIsoDate().atMidnight(),
                    temporalPlainDate.getCalendarId(), "Invalid Temporal.PlainDate value");
        }
        if (value instanceof JSTemporalPlainDateTime temporalPlainDateTime) {
            return fromPlainDateTime(context, DateKind.PLAIN_DATE_TIME, temporalPlainDateTime.getIsoDateTime(),
                    temporalPlainDateTime.getCalendarId(), "Invalid Temporal.PlainDateTime value");
        }
        if (value instanceof JSTemporalPlainMonthDay temporalPlainMonthDay) {
            return fromPlainDateTime(context, DateKind.PLAIN_MONTH_DAY, temporalPlainMonthDay.getIsoDate().atMidnight(),
                    temporalPlainMonthDay.getCalendarId(), "Invalid Temporal.PlainMonthDay value");
        }
        if (value instanceof JSTemporalPlainTime temporalPlainTime) {
            return fromPlainDateTime(context, DateKind.PLAIN_TIME,
                    UNIX_EPOCH_DATE.atTime(temporalPlainTime.getIsoTime()), null, "Invalid Temporal.PlainTime value");
        }
        if (value instanceof JSTemporalPlainYearMonth temporalPlainYearMonth) {
            return fromPlainDateTime(context, DateKind.PLAIN_YEAR_MONTH,
                    temporalPlainYearMonth.getIsoDate().atMidnight(), temporalPlainYearMonth.getCalendarId(),
                    "Invalid Temporal.PlainYearMonth value");
        }
        if (value instanceof JSTemporalZonedDateTime temporalZonedDateTime) {
            return new DateTimeFormattable(DateKind.ZONED_DATE_TIME,
                    toEpochMillisFromEpochNanoseconds(temporalZonedDateTime.getEpochNanoseconds()),
                    temporalZonedDateTime.getCalendarId());
        }

        double epochMillis = JSTypeConversions.toDouble(context, value);
        if (context.hasPendingException()) {
            return null;
        }
        return new DateTimeFormattable(DateKind.NUMBER, epochMillis, null);
    }

    private static double toEpochMillisFromEpochNanoseconds(BigInteger epochNanoseconds) {
        BigInteger[] quotientAndRemainder = epochNanoseconds
                .divideAndRemainder(TemporalConstants.BI_MILLISECOND_NANOSECONDS);
        BigInteger epochMilliseconds = quotientAndRemainder[0];
        if (epochNanoseconds.signum() < 0 && quotientAndRemainder[1].signum() != 0) {
            epochMilliseconds = epochMilliseconds.subtract(BigInteger.ONE);
        }
        return epochMilliseconds.doubleValue();
    }

    /**
     * Validate and canonicalize a time zone string. Returns the canonical time zone name, or null if invalid.
     */
    private static String validateAndCanonicalizeTimeZone(String timeZone) {
        if (timeZone == null || timeZone.isEmpty()) {
            return null;
        }
        // Reject U+2212 MINUS SIGN per ECMA-402: only ASCII hyphen-minus is valid
        if (timeZone.indexOf('\u2212') >= 0) {
            return null;
        }
        // Reject non-ASCII letters
        for (int i = 0; i < timeZone.length(); i++) {
            char character = timeZone.charAt(i);
            if (character > 127 && Character.isLetter(character)) {
                return null;
            }
        }
        // Check for offset timezone format
        if (timeZone.startsWith("+") || timeZone.startsWith("-")) {
            return normalizeOffsetTimeZone(timeZone);
        }
        // Named timezone - case-insensitive lookup via the comprehensive map
        String canonical = IntlBuiltins.getTimezoneLookupMap().get(timeZone.toLowerCase(Locale.ROOT));
        return canonical;
    }

    private record DateTimeFormattable(DateKind kind, double epochMillis, TemporalCalendarId calendarId) {
    }
}
