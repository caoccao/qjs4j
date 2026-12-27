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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.intl.IntlBoundFunctionObject;
import com.caoccao.qjs4j.core.intl.IntlBuiltins;
import com.caoccao.qjs4j.core.intl.date.DateFormatSettings;
import com.caoccao.qjs4j.core.intl.date.DateFormatter;
import com.caoccao.qjs4j.core.intl.date.DateKind;
import com.caoccao.qjs4j.core.intl.date.DateLocale;
import com.caoccao.qjs4j.core.intl.date.DatePart;
import com.caoccao.qjs4j.core.intl.date.DateRangeFormatter;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.FormatStyle;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TimeZone;

/**
 * Intl.DateTimeFormat instance object. Stores all resolved options per ECMA-402.
 */
public final class JSIntlDateTimeFormat extends IntlBoundFunctionObject {
    private static final String INVALID_DATE = "Invalid Date";
    public static final String NAME = "Intl.DateTimeFormat";
    private final DateLocale dateLocale;
    private final Map<DateKind, Optional<DateFormatter>> formatters = new EnumMap<>(DateKind.class);
    private final Map<DateKind, DateRangeFormatter> rangeFormatters = new EnumMap<>(DateKind.class);
    private final DateFormatSettings settings;

    /**
     * Create a format.
     *
     * @param context
     *            the context
     * @param locale
     *            the locale with the extensions that count
     * @param settings
     *            what the script asks for
     */
    public JSIntlDateTimeFormat(JSContext context, Locale locale, DateFormatSettings settings) {
        super(context, locale);
        this.settings = settings;
        dateLocale = DateLocale.of(locale, settings.calendar(), settings.numberingSystem(), settings.localeHourCycle());
        formatters.put(DateKind.NUMBER,
                Optional.of(settings.hasStyle()
                        ? dateLocale.style(settings.dateStyle(), settings.timeStyle(), settings.hourCycle())
                        : dateLocale.pattern(settings.skeleton(), settings.hasHours() ? settings.hourCycle() : null)));
    }

    @Override
    protected void defineResolvedOptions(JSObject options) {
        // Property order per ECMA-402: locale, calendar, numberingSystem, timeZone,
        // hourCycle, hour12, weekday, era, year, month, day, dayPeriod,
        // hour, minute, second, fractionalSecondDigits, timeZoneName, dateStyle, timeStyle
        IntlBuiltins.defineStringOption(options, "calendar", settings.calendar());
        options.createDataProperty(JSPropertyKey.NUMBERING_SYSTEM, new JSString(settings.numberingSystem()));
        options.createDataProperty(JSPropertyKey.TIME_ZONE, new JSString(settings.timeZone()));
        if (settings.hasHours()) {
            String hourCycle = settings.hourCycle();
            options.createDataProperty(JSPropertyKey.HOUR_CYCLE, new JSString(hourCycle));
            options.createDataProperty(JSPropertyKey.HOUR12,
                    JSBoolean.valueOf("h11".equals(hourCycle) || "h12".equals(hourCycle)));
        }
        if (!settings.hasStyle()) {
            // The widths are those of the pattern, which has what the locale has for the fields that were asked for.
            formatter(DateKind.NUMBER).options().forEach((name, value) -> {
                if (name.equals("fractionalSecondDigits")) {
                    options.createDataProperty(JSPropertyKey.FRACTIONAL_SECOND_DIGITS,
                            JSNumber.of(Integer.parseInt(value)));
                } else {
                    IntlBuiltins.defineStringOption(options, name, value);
                }
            });
        }
        defineStyle(options, JSPropertyKey.DATE_STYLE, settings.dateStyle());
        defineStyle(options, JSPropertyKey.TIME_STYLE, settings.timeStyle());
    }

    /**
     * Format a value.
     *
     * @param kind
     *            the kind of the value, which the format has fields for
     * @param epochMillis
     *            the time in milliseconds
     * @return the text
     */
    public String format(DateKind kind, double epochMillis) {
        return Double.isFinite(epochMillis) ? formatter(kind).format(toDateTime(kind, epochMillis)) : INVALID_DATE;
    }

    public String format(double epochMillis) {
        return format(DateKind.NUMBER, epochMillis);
    }

    /**
     * Format a range.
     *
     * @param kind
     *            the kind of both values, which the format has fields for
     * @param start
     *            the first time in milliseconds
     * @param end
     *            the last time in milliseconds
     * @return the parts with their sources
     */
    public List<DatePart> formatRangeToParts(DateKind kind, double start, double end) {
        DateRangeFormatter formatter = rangeFormatters.computeIfAbsent(kind,
                key -> new DateRangeFormatter(dateLocale.withHourCycle(settings.hourCycle()),
                        kind.skeleton(settings, formatter(DateKind.NUMBER).skeleton())));
        List<DatePart> parts = formatter.format(toDateTime(kind, start), toDateTime(kind, end));
        return parts == null ? formatToParts(kind, start, DatePart.SHARED) : parts;
    }

    /** The format for a kind of values, or null if the format has none of their fields. */
    private DateFormatter formatter(DateKind kind) {
        return formatters.computeIfAbsent(kind, key -> {
            DateFormatter formatter = formatters.get(DateKind.NUMBER).orElseThrow();
            String skeleton = formatter.skeleton();
            String wanted = kind.skeleton(settings, skeleton);
            return wanted.isEmpty()
                    ? Optional.empty()
                    : Optional.of(wanted.equals(skeleton)
                            ? formatter
                            : dateLocale.withHourCycle(settings.hourCycle()).pattern(wanted));
        }).orElse(null);
    }

    /**
     * Format a value.
     *
     * @param kind
     *            the kind of the value, which the format has fields for
     * @param epochMillis
     *            the time in milliseconds
     * @param source
     *            the source of the parts, or null
     * @return the parts
     */
    public List<DatePart> formatToParts(DateKind kind, double epochMillis, String source) {
        if (!Double.isFinite(epochMillis)) {
            return List.of(new DatePart("literal", INVALID_DATE, source));
        }
        return formatter(kind).format(toDateTime(kind, epochMillis), source);
    }

    public JSFunction getBoundFormatFunction() {
        return boundFunction;
    }

    /**
     * What the script asked for.
     *
     * @return the settings
     */
    public DateFormatSettings getSettings() {
        return settings;
    }

    /**
     * Whether the format has fields of a kind of values.
     *
     * @param kind
     *            the kind
     * @return false if a value of the kind cannot be formatted
     */
    public boolean hasFieldsOf(DateKind kind) {
        boolean dateOnly = settings.timeStyle() == null;
        boolean timeOnly = settings.dateStyle() == null;
        return switch (kind) {
            case ZONED_DATE_TIME -> false;
            case PLAIN_DATE, PLAIN_MONTH_DAY, PLAIN_YEAR_MONTH ->
                !(settings.hasStyle() && timeOnly) && formatter(kind) != null;
            case PLAIN_TIME -> !(settings.hasStyle() && dateOnly) && formatter(kind) != null;
            default -> formatter(kind) != null;
        };
    }

    public void setBoundFormatFunction(JSFunction boundFormatFunction) {
        boundFunction = boundFormatFunction;
    }

    private ZonedDateTime toDateTime(DateKind kind, double epochMillis) {
        return Instant.ofEpochMilli((long) epochMillis).atZone(kind.isPlain() ? ZoneOffset.UTC : zoneId());
    }

    private ZoneId zoneId() {
        String timeZone = settings.timeZone();
        if (timeZone != null) {
            try {
                return ZoneId.of(timeZone);
            } catch (DateTimeException e) {
                // An abbreviation, such as PST, that ZoneId.SHORT_IDS maps to a region.
                String region = ZoneId.SHORT_IDS.get(timeZone);
                if (region != null) {
                    return ZoneId.of(region);
                }
                // TimeZone knows more aliases, and answers GMT for one it does not know.
                TimeZone tz = TimeZone.getTimeZone(timeZone);
                if (!"GMT".equals(tz.getID()) || "GMT".equalsIgnoreCase(timeZone)) {
                    return tz.toZoneId();
                }
            }
        }
        return ZoneId.systemDefault();
    }

    private static void defineStyle(JSObject options, JSPropertyKey name, FormatStyle style) {
        if (style != null) {
            options.createDataProperty(name, new JSString(style.name().toLowerCase(Locale.ROOT)));
        }
    }
}
