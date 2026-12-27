/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.intl.date;

import com.caoccao.qjs4j.core.intl.IntlLikelySubtags;
import com.caoccao.qjs4j.core.intl.LocaleDataCache;
import com.caoccao.qjs4j.core.intl.NumberSymbols;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;

import java.time.format.FormatStyle;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/** The patterns, names and preferences of a locale for dates in a calendar. */
public final class DateLocale {
    private static final LocaleDataCache<Key, DateLocale> CACHE = new LocaleDataCache<>();
    private static final Map<String, List<String>> CALENDARS = new HashMap<>();
    static final String GREGORIAN = "gregorian";
    private static final Map<String, Character> HOURS = new HashMap<>();
    /** The languages together with each region that CLDR has them for, such as de_AT. */
    private static final Set<String> LANGUAGE_REGIONS = new HashSet<>();
    private static final Set<String> LANGUAGES = new HashSet<>();
    /** The skeletons of the times in each style. */
    private static final String[] TIMES = {"jmmsszzzz", "jmmssz", "jmmss", "jmm"};
    private static final Map<String, Week> WEEKS = new HashMap<>();
    private static final String WORLD = "001";
    static {
        for (String line : DateFormatData.CALENDARS) {
            int separator = line.indexOf('\t');
            List<String> calendars = List.of(line.substring(0, separator).replace(GREGORIAN, "gregory")
                    .replace("ethiopic-amete-alem", "ethioaa").split(" "));
            for (String region : line.substring(separator + 1).split(" ")) {
                CALENDARS.put(region, calendars);
            }
        }
        for (String line : DateFormatData.HOUR_CYCLES) {
            for (String region : line.substring(2).split(" ")) {
                HOURS.put(region, line.charAt(0));
            }
        }
        for (String line : DateFormatData.LANGUAGE_REGIONS) {
            String[] names = line.split(" ");
            LANGUAGES.add(names[0].split("_")[0]);
            for (int index = 1; index < names.length; index++) {
                LANGUAGE_REGIONS.add(names[0] + '_' + names[index]);
            }
        }
        for (String line : DateFormatData.WEEKS) {
            int start = line.charAt(2) - '0';
            int end = line.charAt(4) - '0';
            Week week = new Week(line.charAt(0) - '0',
                    IntStream.rangeClosed(1, 7)
                            .filter(day -> start <= end ? day >= start && day <= end : day >= start || day <= end)
                            .boxed().toList());
            for (String region : line.substring(6).split(" ")) {
                WEEKS.put(region, week);
            }
        }
    }
    final TemporalCalendarId calendar;
    /** The calendar as CLDR names it. */
    final String calendarName;
    private final char defaultHour;
    private final LocaleDataCache<String, DateFormatter> formatters = new LocaleDataCache<>();
    private final DatePatternGenerator generator;
    private final boolean hourGiven;
    final Locale locale;
    final String numberingSystem;
    final NumberSymbols symbols;

    final DateTexts texts;

    private DateLocale(Key key) {
        locale = key.locale;
        calendar = TemporalCalendarId.fromIdentifier(key.calendar);
        calendarName = switch (calendar) {
            case GREGORY -> GREGORIAN;
            case ETHIOAA -> "ethiopic-amete-alem";
            default -> key.calendar;
        };
        numberingSystem = key.numberingSystem;
        symbols = NumberSymbols.of(locale, numberingSystem);
        texts = DateTexts.of(locale);
        hourGiven = key.hourCycle != null;
        defaultHour = hour(hourGiven ? key.hourCycle : hourCycle(locale));
        generator = new DatePatternGenerator(texts, calendarName, defaultHour, symbols.decimalSeparator(), true);
    }

    /**
     * The pattern for the fields of a skeleton.
     *
     * @param skeleton
     *            the skeleton
     * @return the pattern
     */
    String bestPattern(String skeleton) {
        return generator.bestPattern(skeleton, false);
    }

    private DateFormatter newStyle(FormatStyle dateStyle, FormatStyle timeStyle, String hourCycle) {
        String[] patterns = texts.list(calendarName + "/DateTimePatterns");
        String date = dateStyle == null ? null : patterns[4 + dateStyle.ordinal()];
        String time = timeStyle == null ? null : patterns[timeStyle.ordinal()];
        if (time != null && hourGiven) {
            time = new DatePatternGenerator(texts, calendarName, defaultHour, symbols.decimalSeparator(), false)
                    .bestPattern(TIMES[timeStyle.ordinal()], false);
        }
        String pattern = date == null
                ? DatePattern.withoutOverride(time)
                : time == null
                        ? DatePattern.withoutOverride(date)
                        : DatePattern.join(DatePatternGenerator.joins(texts, calendarName)[dateStyle.ordinal()],
                                DatePattern.withoutOverride(time), DatePattern.withoutOverride(date));
        if (time != null) {
            char hour = hour(hourCycle);
            if (DateFormatter.hour(pattern) != hour) {
                String skeleton = new DateSkeleton(pattern).toString().replaceAll("[abB]", "").replaceAll("[hHKk]",
                        String.valueOf(hour));
                return pattern(skeleton, hourCycle);
            }
        }
        return new DateFormatter(this, pattern, date == null ? null : DatePattern.override(date),
                time == null ? null : DatePattern.override(time));
    }

    /**
     * The format for the fields of a skeleton, with the widths that the locale prefers for hours.
     *
     * @param skeleton
     *            the skeleton
     * @return the format
     */
    public DateFormatter pattern(String skeleton) {
        return formatters.get(skeleton, key -> new DateFormatter(this, bestPattern(skeleton), null, null));
    }

    /**
     * The format for the fields that a script asks for.
     *
     * @param skeleton
     *            the skeleton
     * @param hourCycle
     *            the hour cycle, or null if there are no hours
     * @return the format
     */
    public DateFormatter pattern(String skeleton, String hourCycle) {
        return formatters.get(skeleton + ' ' + hourCycle, key -> {
            String pattern = generator.bestPattern(skeleton, true);
            return new DateFormatter(this, hourCycle == null ? pattern : replaceHours(pattern, hour(hourCycle)), null,
                    null);
        });
    }

    /**
     * The format for a date style and a time style.
     *
     * @param dateStyle
     *            the style of the date, or null
     * @param timeStyle
     *            the style of the time, or null
     * @param hourCycle
     *            the hour cycle; it does not matter without a time
     * @return the format
     */
    public DateFormatter style(FormatStyle dateStyle, FormatStyle timeStyle, String hourCycle) {
        return formatters.get(dateStyle + " " + timeStyle + ' ' + hourCycle,
                key -> newStyle(dateStyle, timeStyle, hourCycle));
    }

    /**
     * The same data for a format whose hours are not the usual ones.
     *
     * @param hourCycle
     *            the hour cycle
     * @return the data
     */
    public DateLocale withHourCycle(String hourCycle) {
        return hour(hourCycle) == defaultHour ? this : of(locale, calendar.identifier(), numberingSystem, hourCycle);
    }

    /**
     * The calendars that people in the region of a locale use.
     *
     * @param locale
     *            the locale
     * @return the calendars as ECMA-402 names them, the usual one first
     */
    public static List<String> calendars(Locale locale) {
        return calendars(region(locale));
    }

    /**
     * The calendars that people in a region use.
     *
     * @param region
     *            the region
     * @return the calendars as ECMA-402 names them, the usual one first
     */
    public static List<String> calendars(String region) {
        List<String> calendars = CALENDARS.get(region);
        return calendars == null ? CALENDARS.get(WORLD) : calendars;
    }

    /**
     * The name of a field of a date.
     *
     * @param locale
     *            the locale that the name is for
     * @param field
     *            the field as CLDR names it, with {@code -short} or {@code -narrow} at its end for a shorter name
     * @return the name
     */
    public static String fieldName(Locale locale, String field) {
        return DateTexts.of(locale).find("fields/" + field);
    }

    /**
     * Whether CLDR has data for a language.
     *
     * @param language
     *            the canonical code of the language
     * @return whether there is data
     */
    public static boolean hasLanguage(String language) {
        return LANGUAGES.contains(language);
    }

    /** The letter of a pattern for an hour cycle. */
    public static char hour(String hourCycle) {
        return switch (hourCycle) {
            case "h11" -> 'K';
            case "h12" -> 'h';
            case "h24" -> 'k';
            default -> 'H';
        };
    }

    /**
     * The hour cycle that a locale prefers.
     *
     * @param locale
     *            the locale
     * @return the hour cycle as ECMA-402 names it
     */
    public static String hourCycle(Locale locale) {
        return hourCycle(locale.getLanguage(), region(locale));
    }

    /**
     * The hour cycle that a locale has for 12 or for 24 hours.
     *
     * @param locale
     *            the locale
     * @param hour12
     *            whether the hours are those of half a day
     * @return the hour cycle as ECMA-402 names it
     */
    public static String hourCycle(Locale locale, boolean hour12) {
        String usual = hourCycle(locale);
        if (hour12 == (usual.equals("h11") || usual.equals("h12"))) {
            return usual;
        }
        String region = locale.getCountry().isEmpty() ? region(locale) : locale.getCountry();
        return !hour12 ? "h23" : region.equals("JP") ? "h11" : "h12";
    }

    /**
     * The hour cycle that a region prefers for a language.
     *
     * @param language
     *            the language
     * @param region
     *            the region
     * @return the hour cycle as ECMA-402 names it
     */
    public static String hourCycle(String language, String region) {
        Character hour = HOURS.get(language + '_' + region);
        if (hour == null) {
            hour = HOURS.getOrDefault(region, 'H');
        }
        return switch (hour) {
            case 'K' -> "h11";
            case 'h' -> "h12";
            case 'k' -> "h24";
            default -> "h23";
        };
    }

    /**
     * The data for a locale.
     *
     * @param locale
     *            the locale; its extensions do not count
     * @param calendar
     *            the calendar as ECMA-402 names it
     * @param numberingSystem
     *            the numbering system
     * @param hourCycle
     *            the hour cycle that the locale asks for with an extension, or null
     * @return the data
     */
    public static DateLocale of(Locale locale, String calendar, String numberingSystem, String hourCycle) {
        return CACHE.get(new Key(locale.stripExtensions(), calendar, numberingSystem, hourCycle), DateLocale::new);
    }

    /**
     * The region whose preferences count for a locale. CLDR does not know a locale such as de-US, so that it is the
     * same as the language alone.
     */
    static String region(Locale locale) {
        String language = locale.getLanguage();
        String region = locale.getCountry();
        String withScript = language + '_' + locale.getScript();
        if (LANGUAGE_REGIONS.contains(language + '_' + region) && locale.getScript().isEmpty()
                || LANGUAGE_REGIONS.contains(withScript + '_' + region)) {
            return region;
        }
        region = IntlLikelySubtags
                .maximize(new Locale.Builder().setLanguage(language).setScript(locale.getScript()).build())
                .getCountry();
        return region.isEmpty() ? WORLD : region;
    }

    private static String replaceHours(String pattern, char hour) {
        StringBuilder result = new StringBuilder();
        boolean quoted = false;
        char last = '\0';
        for (int index = 0; index < pattern.length(); index++) {
            char character = pattern.charAt(index);
            quoted ^= character == '\'';
            boolean replaced = !quoted && "HhKk".indexOf(character) >= 0;
            if (replaced && last == 'd') {
                result.append(' ');
            }
            result.append(replaced ? hour : character);
            last = character;
        }
        return result.toString();
    }

    /**
     * The week of a region.
     *
     * @param region
     *            the region
     * @return the first day and the weekend
     */
    public static Week week(String region) {
        Week week = WEEKS.get(region);
        return week == null ? WEEKS.get(WORLD) : week;
    }

    private record Key(Locale locale, String calendar, String numberingSystem, String hourCycle) {
    }

    /**
     * The week of a region. The days have numbers from 1 for Monday to 7 for Sunday.
     *
     * @param firstDay
     *            the day that a week begins with
     * @param weekend
     *            the days of the weekend, in the order of their numbers
     */
    public record Week(int firstDay, List<Integer> weekend) {
    }
}
