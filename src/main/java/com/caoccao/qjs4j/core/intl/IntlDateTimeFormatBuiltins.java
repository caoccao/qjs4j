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
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.error.BuiltinErrors;

import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.FormatStyle;
import java.util.*;

/**
 * ECMA-402 DateTimeFormat initialization, Temporal conversion and range formatting.
 */
final class IntlDateTimeFormatBuiltins {
    private static final String[] FORMAT_STYLE_VALUES = {"short", "medium", "long", "full"};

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
        String nu = unicodeExtensions.get("nu");
        IntlBuiltins.appendMatchingExtension(tag, baseLength, "nu", numberingSystem,
                nu == null ? null : nu.toLowerCase(Locale.ROOT));
        return tag.length() == baseLength ? base : Locale.forLanguageTag(tag.toString());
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

        boolean hasDefaultDateComponents = false;
        boolean hasDefaultTimeComponents = false;
        boolean hasDateComponent = dateFields.specified();
        boolean hasTimeComponent = timeFields.specified() || fractionalSecondDigits != null;
        if (dateStyle != null || timeStyle != null) {
            if (hasDateComponent || dateFields.era() != null || hasTimeComponent || timeZoneNameOption != null) {
                return context.throwTypeError("Invalid option : option");
            }
            if ("date".equals(required) && timeStyle != null) {
                return context.throwTypeError("Invalid option : timeStyle");
            }
            if ("time".equals(required) && dateStyle != null) {
                return context.throwTypeError("Invalid option : dateStyle");
            }
        } else if (!(hasDateComponent && !"time".equals(required) || hasTimeComponent && !"date".equals(required))) {
            if (!"time".equals(defaults)) {
                dateFields = dateFields.withDate("numeric", "numeric", "numeric");
                hasDefaultDateComponents = true;
            }
            if (!"date".equals(defaults)) {
                timeFields = timeFields.withClock("numeric");
                hasDefaultTimeComponents = true;
            }
            if (fixedTimeZone != null && timeZoneNameOption == null) {
                timeZoneNameOption = TemporalUtils.isOffsetTimeZoneIdentifier(fixedTimeZone) ? "shortOffset" : "short";
            }
        }

        // Resolve calendar from locale unicode extension if not specified in options
        Map<String, String> unicodeExtensions = IntlLocaleTag.parseUnicodeExtensions(locale.toLanguageTag());
        // If option value is not a supported calendar, treat as if not specified
        if (calendar != null && !IntlBuiltins.isSupportedCalendar(calendar)) {
            calendar = null;
        }
        if (calendar == null) {
            if (unicodeExtensions.containsKey("ca")) {
                String extensionCalendar = IntlBuiltins.canonicalizeCalendar(unicodeExtensions.get("ca"));
                if (IntlBuiltins.isSupportedCalendar(extensionCalendar)) {
                    calendar = extensionCalendar;
                }
            }
        }
        if (calendar == null) {
            calendar = "gregory";
        }

        // Resolve numberingSystem
        // If option value is not supported, treat as if not specified
        if (numberingSystem != null && !isSupportedDateTimeNumberingSystem(numberingSystem)) {
            numberingSystem = null;
        }
        if (numberingSystem == null && unicodeExtensions.containsKey("nu")) {
            String localeNumberingSystem = unicodeExtensions.get("nu").toLowerCase(Locale.ROOT);
            if (isSupportedDateTimeNumberingSystem(localeNumberingSystem)) {
                numberingSystem = localeNumberingSystem;
            }
        }

        // Resolve hourCycle per ECMA-402:
        // 1. If hour12 is not undefined, it takes precedence (sets hourCycle to null, resolved later)
        // 2. Else if hourCycle option is set, use it
        // 3. Else if locale has -u-hc- extension, use it
        // 4. Else use locale default
        if (hour12 != null) {
            hourCycle = null;
        }

        String hourCycleFromExtension = unicodeExtensions.containsKey("hc") ? unicodeExtensions.get("hc") : null;

        if (hourCycle == null && hour12 == null && hourCycleFromExtension != null) {
            if ("h11".equals(hourCycleFromExtension) || "h12".equals(hourCycleFromExtension)
                    || "h23".equals(hourCycleFromExtension) || "h24".equals(hourCycleFromExtension)) {
                hourCycle = hourCycleFromExtension;
            }
        }

        // If hour12 is set, derive hourCycle from locale default
        if (hour12 != null) {
            if (hour12) {
                // Prefer h12 for most locales, h11 for ja
                String lang = locale.getLanguage();
                hourCycle = "ja".equals(lang) ? "h11" : "h12";
            } else {
                hourCycle = "h23";
            }
        }

        // Resolve the locale tag BEFORE modifying hourCycle for no-hour-component.
        // Per spec, ResolveLocale (step 9) runs before [[HourCycle]] nullification (step 32).
        // The pre-nullification hourCycle value determines which extensions appear in the locale tag.
        Locale resolvedLocale = buildResolvedLocale(locale, unicodeExtensions, calendar, hourCycle, hour12,
                numberingSystem);

        // Finalize hourCycle for the instance:
        // - If no hour component, set to null (step 32 of CreateDateTimeFormat)
        // - If still null (no option/extension/hour12), use locale default
        String hourCycleForInstant = hourCycle;
        boolean hasHourComponent = timeFields.hour() != null || timeStyle != null;
        if (!hasHourComponent) {
            hourCycle = null;
        } else if (hourCycle == null) {
            hourCycle = IntlBuiltins.getLocaleDefaultHourCycle(locale);
            hourCycleForInstant = hourCycle;
        }

        JSIntlDateTimeFormat dateTimeFormat = new JSIntlDateTimeFormat(context, resolvedLocale, dateStyle, timeStyle,
                calendar, numberingSystem, timeZone, hourCycle, hourCycleForInstant, dateFields, timeFields,
                fractionalSecondDigits, timeZoneNameOption, hasDefaultDateComponents, hasDefaultTimeComponents);
        return constructor.finish(dateTimeFormat);
    }

    private static JSIntlDateTimeFormat createTemporalDateTimeFormat(JSContext context,
            JSIntlDateTimeFormat baseDateTimeFormat, DateTimeFormattableKind formattableKind, JSValue value) {
        boolean instant = formattableKind == DateTimeFormattableKind.INSTANT;
        boolean fullDate = instant || formattableKind == DateTimeFormattableKind.PLAIN_DATE
                || formattableKind == DateTimeFormattableKind.PLAIN_DATE_TIME;
        boolean supportsYear = fullDate || formattableKind == DateTimeFormattableKind.PLAIN_YEAR_MONTH;
        boolean supportsDay = fullDate || formattableKind == DateTimeFormattableKind.PLAIN_MONTH_DAY;
        boolean supportsMonth = supportsYear || supportsDay;
        boolean supportsTime = instant || formattableKind == DateTimeFormattableKind.PLAIN_DATE_TIME
                || formattableKind == DateTimeFormattableKind.PLAIN_TIME;

        FormatStyle dateStyle = baseDateTimeFormat.getDateStyle();
        FormatStyle timeStyle = baseDateTimeFormat.getTimeStyle();
        IntlDateFields date = baseDateTimeFormat.dateFields();
        IntlTimeFields time = baseDateTimeFormat.timeFields();
        Integer fractionalSecondDigits = baseDateTimeFormat.getFractionalSecondDigits();

        if (baseDateTimeFormat.hasDefaultDateComponents()) {
            date = date.withDate(null, null, null);
        }
        if (baseDateTimeFormat.hasDefaultTimeComponents()) {
            time = time.withClock(null);
        }

        if ((formattableKind == DateTimeFormattableKind.PLAIN_YEAR_MONTH
                || formattableKind == DateTimeFormattableKind.PLAIN_MONTH_DAY) && dateStyle != null) {
            date = date.withStyle(dateStyle);
            dateStyle = null;
        }

        boolean hasTime = timeStyle != null || time.specified() || fractionalSecondDigits != null;
        // An era by itself does not trigger the incompatible-options error.
        boolean requestedComponents = hasTime || dateStyle != null || date.specified();
        if (!supportsTime) {
            timeStyle = null;
            time = IntlTimeFields.EMPTY;
            fractionalSecondDigits = null;
            hasTime = false;
        }
        if (!supportsMonth) {
            dateStyle = null;
        }
        date = date.forTemporal(fullDate, supportsYear, supportsMonth, supportsDay);
        boolean hasDate = dateStyle != null || date.specified();
        if (!hasDate && !hasTime) {
            if (requestedComponents && date.era() == null) {
                return rejectTemporal(context, value);
            }
            date = date.withDate(supportsYear ? "numeric" : null, supportsMonth ? "numeric" : null,
                    supportsDay ? "numeric" : null);
            if (supportsTime) {
                time = time.withClock("numeric");
                hasTime = true;
            }
        }
        String effectiveHourCycle = instant || hasTime
                ? resolveHourCycle(baseDateTimeFormat)
                : baseDateTimeFormat.getHourCycle();

        return new JSIntlDateTimeFormat(context, baseDateTimeFormat.getLocale(), dateStyle, timeStyle,
                baseDateTimeFormat.getCalendar(), baseDateTimeFormat.getNumberingSystem(),
                instant ? baseDateTimeFormat.getTimeZone() : "UTC", effectiveHourCycle,
                instant ? effectiveHourCycle : baseDateTimeFormat.getHourCycleForInstant(), date, time,
                fractionalSecondDigits, instant ? baseDateTimeFormat.getTimeZoneNameOption() : null, false, false);
    }

    private static JSValue datePartsToJSArray(JSContext context, List<JSIntlDateTimeFormat.DatePart> parts) {
        JSArray array = context.createJSArray();
        for (JSIntlDateTimeFormat.DatePart part : parts) {
            JSObject partObj = IntlBuiltins.createPartObject(context, part.type(), part.value());
            array.push(partObj);
        }
        return array;
    }

    static JSValue dateTimeFormatFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDateTime(context, thisArg, args, false);
    }

    static JSValue dateTimeFormatFormatGetter(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlDateTimeFormat dateTimeFormat)) {
            return BuiltinErrors.incompatibleReceiver(context,
                    thisArg instanceof JSObject ? "UnwrapDateTimeFormat" : "get Intl.DateTimeFormat.prototype.format",
                    thisArg);
        }
        return dateTimeFormat.getOrCreateBoundFunction(context, 1, IntlDateTimeFormatBuiltins::dateTimeFormatFormat);
    }

    static JSValue dateTimeFormatFormatRange(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDateRange(context, thisArg, args, false);
    }

    static JSValue dateTimeFormatFormatRangeToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDateRange(context, thisArg, args, true);
    }

    static JSValue dateTimeFormatFormatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatDateTime(context, thisArg, args, true);
    }

    private static boolean differsOnlyInTimeParts(List<JSIntlDateTimeFormat.DatePart> startParts,
            List<JSIntlDateTimeFormat.DatePart> endParts) {
        if (startParts.size() != endParts.size()) {
            return false;
        }
        boolean hasDifference = false;
        boolean hasHourDifference = false;
        for (int index = 0; index < startParts.size(); index++) {
            JSIntlDateTimeFormat.DatePart startPart = startParts.get(index);
            JSIntlDateTimeFormat.DatePart endPart = endParts.get(index);
            if (startPart.equals(endPart)) {
                continue;
            }
            hasDifference = true;
            String type = startPart.type();
            if (!"hour".equals(type) && !"minute".equals(type) && !"second".equals(type)
                    && !"fractionalSecond".equals(type) && !"dayPeriod".equals(type)) {
                return false;
            }
            if ("hour".equals(type)) {
                hasHourDifference = true;
            }
        }
        return hasDifference && hasHourDifference;
    }

    /**
     * The formatter for a value: the given one for a number, or one with the components that the kind of Temporal
     * object has. It also checks the value: its calendar first, then the options, then the time.
     *
     * @return the formatter; null with an exception pending
     */
    private static JSIntlDateTimeFormat effectiveFormat(JSContext context, JSIntlDateTimeFormat format,
            DateTimeFormattable formattable, JSValue value) {
        if (!isTemporalCalendarCompatibleWithDateTimeFormat(context, formattable, format)) {
            return null;
        }
        JSIntlDateTimeFormat effective = getEffectiveDateTimeFormat(context, format, formattable.kind(), value);
        return effective != null && isFormattableEpochMillisValid(context, formattable) ? effective : null;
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
                    endFormattable.kind() == DateTimeFormattableKind.NUMBER
                            ? JSNumber.of(endFormattable.epochMillis())
                            : endArg);
        }
        JSIntlDateTimeFormat effectiveDateTimeFormat = effectiveFormat(context, dateTimeFormat, startFormattable,
                startArg);
        if (effectiveDateTimeFormat == null
                || effectiveFormat(context, dateTimeFormat, endFormattable, endArg) == null) {
            return JSUndefined.INSTANCE;
        }
        double startDate = startFormattable.epochMillis();
        double endDate = endFormattable.epochMillis();

        if (!toParts && Double.compare(startDate, endDate) == 0) {
            return new JSString(effectiveDateTimeFormat.format(startDate));
        }

        List<JSIntlDateTimeFormat.DatePart> startParts = effectiveDateTimeFormat.formatToPartsList(startDate);
        List<JSIntlDateTimeFormat.DatePart> endParts = effectiveDateTimeFormat.formatToPartsList(endDate);

        if (toParts) {
            JSArray result = context.createJSArray();
            writeDateRange(effectiveDateTimeFormat, startParts, endParts,
                    (type, value, source) -> result.push(IntlBuiltins.createPartObject(context, type, value, source)));
            return result;
        }
        StringBuilder text = new StringBuilder();
        writeDateRange(effectiveDateTimeFormat, startParts, endParts, (type, value, source) -> text.append(value));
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
                ? new DateTimeFormattable(DateTimeFormattableKind.NUMBER, System.currentTimeMillis(), null)
                : toDateTimeFormattable(context, value);
        JSIntlDateTimeFormat effectiveDateTimeFormat = formattable == null
                ? null
                : effectiveFormat(context, dateTimeFormat, formattable, value);
        if (effectiveDateTimeFormat == null) {
            return JSUndefined.INSTANCE;
        }
        if (toParts) {
            return datePartsToJSArray(context, effectiveDateTimeFormat.formatToPartsList(formattable.epochMillis()));
        }
        return new JSString(effectiveDateTimeFormat.format(formattable.epochMillis()));
    }

    private static DateTimeFormattable fromPlainDateTime(JSContext context, DateTimeFormattableKind kind,
            IsoDateTime dateTime, TemporalCalendarId calendar, String errorMessage) {
        try {
            double millis = dateTime.toLocalDateTime().toInstant(ZoneOffset.UTC).toEpochMilli();
            return new DateTimeFormattable(kind, millis, calendar);
        } catch (DateTimeException e) {
            return context.rejectRangeError(errorMessage);
        }
    }

    private static JSIntlDateTimeFormat getEffectiveDateTimeFormat(JSContext context,
            JSIntlDateTimeFormat baseDateTimeFormat, DateTimeFormattableKind formattableKind, JSValue value) {
        return switch (formattableKind) {
            case NUMBER -> baseDateTimeFormat;
            case ZONED_DATE_TIME -> rejectTemporal(context, value);
            default -> createTemporalDateTimeFormat(context, baseDateTimeFormat, formattableKind, value);
        };
    }

    private static boolean isFormattableEpochMillisValid(JSContext context, DateTimeFormattable formattable) {
        if (!Double.isFinite(formattable.epochMillis())) {
            context.throwRangeError("Invalid time value");
            return false;
        }
        if (formattable.kind() == DateTimeFormattableKind.NUMBER
                && Math.abs(formattable.epochMillis()) > JSDate.MAX_TIME_VALUE) {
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
        if (formattable.kind() == DateTimeFormattableKind.ZONED_DATE_TIME) {
            return true;
        }
        String canonicalTemporalCalendarId = IntlBuiltins.canonicalizeCalendar(temporalCalendarId.identifier());
        // A whole date in the ISO calendar can be shown in any calendar; a part of one cannot.
        if ("iso8601".equals(canonicalTemporalCalendarId) && (formattable.kind() == DateTimeFormattableKind.PLAIN_DATE
                || formattable.kind() == DateTimeFormattableKind.PLAIN_DATE_TIME)) {
            return true;
        }
        String formatterCalendarId = dateTimeFormat.getCalendar();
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
            char c = offsetPart.charAt(i);
            if (c != ':' && (c < '0' || c > '9')) {
                return null;
            }
        }

        int hours;
        int minutes;

        if (offsetPart.contains(":")) {
            String[] hm = offsetPart.split(":", -1);
            if (hm.length != 2) {
                return null;
            }
            // Both parts must be exactly 2 digits
            if (hm[0].length() != 2 || hm[1].length() != 2) {
                return null;
            }
            int hourTens = hm[0].charAt(0) - '0';
            int hourOnes = hm[0].charAt(1) - '0';
            int minuteTens = hm[1].charAt(0) - '0';
            int minuteOnes = hm[1].charAt(1) - '0';
            if (hourTens < 0 || hourTens > 9 || hourOnes < 0 || hourOnes > 9 || minuteTens < 0 || minuteTens > 9
                    || minuteOnes < 0 || minuteOnes > 9) {
                return null;
            }
            hours = hourTens * 10 + hourOnes;
            minutes = minuteTens * 10 + minuteOnes;
        } else if (offsetPart.length() == 4) {
            int h0 = offsetPart.charAt(0) - '0';
            int h1 = offsetPart.charAt(1) - '0';
            int m0 = offsetPart.charAt(2) - '0';
            int m1 = offsetPart.charAt(3) - '0';
            if (h0 < 0 || h0 > 9 || h1 < 0 || h1 > 9 || m0 < 0 || m0 > 9 || m1 < 0 || m1 > 9) {
                return null;
            }
            hours = h0 * 10 + h1;
            minutes = m0 * 10 + m1;
        } else if (offsetPart.length() == 2) {
            int h0 = offsetPart.charAt(0) - '0';
            int h1 = offsetPart.charAt(1) - '0';
            if (h0 < 0 || h0 > 9 || h1 < 0 || h1 > 9) {
                return null;
            }
            hours = h0 * 10 + h1;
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

    private static String resolveHourCycle(JSIntlDateTimeFormat formatter) {
        String cycle = formatter.getHourCycle();
        if (cycle != null) {
            return cycle;
        }
        cycle = formatter.getHourCycleForInstant();
        if (cycle != null) {
            return cycle;
        }
        Locale locale = formatter.getLocale();
        cycle = IntlLocaleTag.parseUnicodeExtensions(locale.toLanguageTag()).get("hc");
        return "h11".equals(cycle) || "h12".equals(cycle) || "h23".equals(cycle) || "h24".equals(cycle)
                ? cycle
                : IntlBuiltins.getLocaleDefaultHourCycle(locale);
    }

    private static DateTimeFormattable toDateTimeFormattable(JSContext context, JSValue value) {
        if (value instanceof JSTemporalInstant temporalInstant) {
            return new DateTimeFormattable(DateTimeFormattableKind.INSTANT,
                    toEpochMillisFromEpochNanoseconds(temporalInstant.getEpochNanoseconds()), null);
        }
        if (value instanceof JSTemporalPlainDate temporalPlainDate) {
            return fromPlainDateTime(context, DateTimeFormattableKind.PLAIN_DATE,
                    temporalPlainDate.getIsoDate().atMidnight(), temporalPlainDate.getCalendarId(),
                    "Invalid Temporal.PlainDate value");
        }
        if (value instanceof JSTemporalPlainDateTime temporalPlainDateTime) {
            return fromPlainDateTime(context, DateTimeFormattableKind.PLAIN_DATE_TIME,
                    temporalPlainDateTime.getIsoDateTime(), temporalPlainDateTime.getCalendarId(),
                    "Invalid Temporal.PlainDateTime value");
        }
        if (value instanceof JSTemporalPlainMonthDay temporalPlainMonthDay) {
            return fromPlainDateTime(context, DateTimeFormattableKind.PLAIN_MONTH_DAY,
                    temporalPlainMonthDay.getIsoDate().atMidnight(), temporalPlainMonthDay.getCalendarId(),
                    "Invalid Temporal.PlainMonthDay value");
        }
        if (value instanceof JSTemporalPlainTime temporalPlainTime) {
            return fromPlainDateTime(context, DateTimeFormattableKind.PLAIN_TIME,
                    UNIX_EPOCH_DATE.atTime(temporalPlainTime.getIsoTime()), null, "Invalid Temporal.PlainTime value");
        }
        if (value instanceof JSTemporalPlainYearMonth temporalPlainYearMonth) {
            return fromPlainDateTime(context, DateTimeFormattableKind.PLAIN_YEAR_MONTH,
                    temporalPlainYearMonth.getIsoDate().atMidnight(), temporalPlainYearMonth.getCalendarId(),
                    "Invalid Temporal.PlainYearMonth value");
        }
        if (value instanceof JSTemporalZonedDateTime temporalZonedDateTime) {
            return new DateTimeFormattable(DateTimeFormattableKind.ZONED_DATE_TIME,
                    toEpochMillisFromEpochNanoseconds(temporalZonedDateTime.getEpochNanoseconds()),
                    temporalZonedDateTime.getCalendarId());
        }

        double epochMillis = JSTypeConversions.toDouble(context, value);
        if (context.hasPendingException()) {
            return null;
        }
        return new DateTimeFormattable(DateTimeFormattableKind.NUMBER, epochMillis, null);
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
            char c = timeZone.charAt(i);
            if (c > 127 && Character.isLetter(c)) {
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

    private static void writeDateRange(JSIntlDateTimeFormat format, List<JSIntlDateTimeFormat.DatePart> start,
            List<JSIntlDateTimeFormat.DatePart> end, DateRangeOutput output) {
        int first = 0;
        int startLimit = start.size();
        int endLimit = end.size();
        if (startLimit == endLimit) {
            while (first < startLimit && start.get(first).equals(end.get(first))) {
                first++;
            }
            if (first == startLimit) {
                output.append(start, 0, first, "shared");
                return;
            }
            boolean sameYear = true;
            for (int i = first; i < startLimit; i++) {
                if ("year".equals(start.get(i).type()) && !start.get(i).equals(end.get(i))) {
                    sameYear = false;
                    break;
                }
            }
            if ((format.hasTextMonth() && sameYear) || differsOnlyInTimeParts(start, end)) {
                while (startLimit > first && start.get(startLimit - 1).equals(end.get(endLimit - 1))) {
                    startLimit--;
                    endLimit--;
                }
            } else {
                first = 0;
            }
        }
        output.append(start, 0, first, "shared");
        output.append(start, first, startLimit, "startRange");
        output.append("literal", " \u2013 ", "shared");
        output.append(end, first, endLimit, "endRange");
        output.append(start, startLimit, start.size(), "shared");
    }

    private interface DateRangeOutput {
        default void append(List<JSIntlDateTimeFormat.DatePart> parts, int start, int end, String source) {
            for (int i = start; i < end; i++) {
                JSIntlDateTimeFormat.DatePart part = parts.get(i);
                append(part.type(), part.value(), source);
            }
        }

        void append(String type, String value, String source);
    }

    private record DateTimeFormattable(DateTimeFormattableKind kind, double epochMillis,
            TemporalCalendarId calendarId) {
    }

    private enum DateTimeFormattableKind {
        INSTANT,
        NUMBER,
        PLAIN_DATE,
        PLAIN_DATE_TIME,
        PLAIN_MONTH_DAY,
        PLAIN_TIME,
        PLAIN_YEAR_MONTH,
        ZONED_DATE_TIME
    }
}
