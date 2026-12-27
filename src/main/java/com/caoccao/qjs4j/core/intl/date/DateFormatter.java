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

import com.caoccao.qjs4j.core.intl.IntlNumberingSystem;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Formats dates with a pattern, as the SimpleDateFormat of ICU does. */
public final class DateFormatter {
    private static final String DATE_FIELDS = "yYMLdDFwWe";
    private static final List<String> OPTIONS = List.of("weekday", "era", "year", "month", "day", "dayPeriod", "hour",
            "minute", "second", "fractionalSecond", "timeZoneName");
    private static final String TIME_FIELDS = "hHkKmsS";
    /** The character after the year in Japanese and Chinese patterns. */
    private static final char YEAR_CHARACTER = '\u5E74';
    private final boolean hebrewYear;
    /** The kinds of the numbers that are not digits of the usual numbering system, by the letter of their field. */
    private final Map<Character, String> kinds = new TreeMap<>();
    final DateLocale locale;
    private final DatePattern pattern;
    private DateZoneNames zoneNames;

    /**
     * Create a format.
     *
     * @param locale
     *            the names and symbols
     * @param pattern
     *            the pattern
     * @param dateNumbers
     *            the kind of the numbers of the date, or of one field as in d=hanidays, or null
     * @param timeNumbers
     *            the kind of the numbers of the time, or null
     */
    DateFormatter(DateLocale locale, String pattern, String dateNumbers, String timeNumbers) {
        this.locale = locale;
        this.pattern = new DatePattern(pattern);
        String numbers = dateNumbers == null && locale.calendar == TemporalCalendarId.JAPANESE
                && locale.locale.getLanguage().equals("ja") && pattern.indexOf(YEAR_CHARACTER) >= 0
                        ? "y=jpanyear"
                        : dateNumbers;
        setNumbers(numbers, DATE_FIELDS);
        setNumbers(timeNumbers, TIME_FIELDS);
        hebrewYear = "hebr".equals(numbers);
    }

    private String dayPeriod(DateFields fields, int width) {
        DayPeriods periods = DayPeriods.of(locale.locale);
        int hour = fields.dateTime().getHour();
        if (periods != null) {
            boolean exact = (!pattern.hasMinute || fields.dateTime().getMinute() == 0)
                    && (!pattern.hasSecond || fields.dateTime().getSecond() == 0);
            String name = periods.noon() && hour == 12 && exact ? dayPeriodName("noon", width) : null;
            String period = periods.hours()[hour];
            if (name == null && !period.equals("am") && !period.equals("pm")) {
                name = dayPeriodName(period, width);
            }
            if (name != null) {
                return name;
            }
        }
        return halfOfDay(hour, width);
    }

    private String dayPeriodName(String period, int width) {
        String size = width == 4 || width > 5 ? "wide" : width == 5 ? "narrow" : "abbreviated";
        String name = find("dayPeriod/format/" + size + '/' + period);
        return name == null ? find("dayPeriod/format/abbreviated/" + period) : name;
    }

    /** The digits of a number in the numbering system. */
    private String digits(int value, int minimumDigits, String numberingSystem) {
        String text = Integer.toString(Math.abs(value));
        if (text.length() < minimumDigits) {
            text = "0".repeat(minimumDigits - text.length()) + text;
        }
        text = IntlNumberingSystem.localize(text, numberingSystem);
        return value < 0 ? locale.symbols.minusSign() + text : text;
    }

    private String era(DateFields fields, int width) {
        if (isLunisolar()) {
            return digits(fields.era(), 1, locale.numberingSystem);
        }
        String size = width == 5 ? "narrow" : width == 4 ? "wide" : "abbreviated";
        return find("eras/" + size + '/' + fields.era());
    }

    /** A text of the calendar, or else of the Gregorian one. */
    private String find(String path) {
        String text = locale.texts.find(locale.calendarName + '/' + path);
        return text == null ? locale.texts.find(DateLocale.GREGORIAN + '/' + path) : text;
    }

    private String format(DateFields fields, char field, int width) {
        ZonedDateTime dateTime = fields.dateTime();
        int hour = dateTime.getHour();
        return switch (field) {
            case 'G' -> era(fields, width);
            case 'y', 'Y' -> year(fields.year(), width);
            case 'u' -> year(fields.relatedYear(), width);
            case 'r' -> digits(relatedYear(fields), width, locale.numberingSystem);
            case 'U' -> isLunisolar() ? yearName(fields) : year(fields.year(), width);
            case 'M', 'L' -> month(fields, field == 'L', width);
            case 'd' -> number('d', fields.day(), width);
            case 'E', 'e', 'c' -> weekday(dateTime.getDayOfWeek().getValue() % 7, field == 'c', width);
            case 'a' -> halfOfDay(hour, width);
            case 'b' -> hour == 12 && (!pattern.hasMinute || dateTime.getMinute() == 0)
                    && (!pattern.hasSecond || dateTime.getSecond() == 0) && dayPeriodName("noon", width) != null
                            ? dayPeriodName("noon", width)
                            : halfOfDay(hour, width);
            case 'B' -> dayPeriod(fields, width);
            case 'h' -> number('h', hour % 12 == 0 ? 12 : hour % 12, width);
            case 'H' -> number('H', hour, width);
            case 'k' -> number('k', hour == 0 ? 24 : hour, width);
            case 'K' -> number('K', hour % 12, width);
            case 'm' -> number('m', dateTime.getMinute(), width);
            case 's' -> number('s', dateTime.getSecond(), width);
            case 'S' -> fraction(dateTime.getNano() / 1_000_000, width);
            case 'z', 'v', 'O' -> zoneName(dateTime, field, width);
            default -> "";
        };
    }

    /**
     * Format a date.
     *
     * @param fields
     *            the fields of the date
     * @param output
     *            what takes the letter of each field, or 0 for a text, and its text
     */
    void format(DateFields fields, Output output) {
        for (DatePattern.Item item : pattern.items) {
            char field = item.field();
            String text = field == '\0' ? item.text() : format(fields, field, item.text().length());
            if (!text.isEmpty()) {
                output.add(field, field == '\0' ? text : withoutNarrowSpaces(text));
            }
        }
    }

    /**
     * Format a date.
     *
     * @param dateTime
     *            the date in its time zone
     * @return the text
     */
    public String format(ZonedDateTime dateTime) {
        StringBuilder result = new StringBuilder();
        format(DateFields.of(dateTime, locale.calendar), (field, text) -> result.append(text));
        return result.toString();
    }

    /**
     * Format a date.
     *
     * @param dateTime
     *            the date in its time zone
     * @param source
     *            the source of the parts, or null
     * @return the parts
     */
    public List<DatePart> format(ZonedDateTime dateTime, String source) {
        List<DatePart> parts = new ArrayList<>();
        format(DateFields.of(dateTime, locale.calendar), (field, text) -> {
            int last = parts.size() - 1;
            boolean joined = field == '\0' && last >= 0 && parts.get(last).type().equals(DatePart.LITERAL);
            String value = joined ? parts.remove(last).value() + text : text;
            parts.add(new DatePart(type(field), value, source));
        });
        return parts;
    }

    private String fraction(int milliseconds, int width) {
        int value = width == 1 ? milliseconds / 100 : width == 2 ? milliseconds / 10 : milliseconds;
        return digits(value, Math.min(width, 3), locale.numberingSystem)
                + digits(0, 1, locale.numberingSystem).repeat(Math.max(width - 3, 0));
    }

    /** The name of the half of the day, such as AM. */
    private String halfOfDay(int hour, int width) {
        String path = width == 4 ? "AmPmMarkers" : width == 5 ? "AmPmMarkersNarrow" : "AmPmMarkersAbbr";
        return names(path)[hour / 12];
    }

    private boolean isLunisolar() {
        return locale.calendar == TemporalCalendarId.CHINESE || locale.calendar == TemporalCalendarId.DANGI;
    }

    private String month(DateFields fields, boolean standAlone, int width) {
        int month = fields.month();
        if (locale.calendar == TemporalCalendarId.HEBREW) {
            boolean leapYear = fields.isHebrewLeapYear();
            if (width >= 3) {
                // Adar has another name in a year with two of them.
                month = leapYear && month == 6 ? 13 : month;
            } else if (!leapYear && month >= 6) {
                month--;
            }
        }
        String name;
        String kind = standAlone ? "stand-alone/" : "format/";
        if (width < 3) {
            name = number(standAlone ? 'L' : 'M', month + 1, width);
            kind = "numeric/all";
        } else {
            kind += width == 3 ? "abbreviated" : width == 5 ? "narrow" : "wide";
            String[] months = names("monthNames/" + kind);
            name = month < months.length ? months[month] : "";
        }
        String leap = fields.leapMonth() ? find("monthPatterns/" + kind + "/leap") : null;
        return leap == null ? name : DatePattern.join(leap, name);
    }

    /** A list of names of the calendar, or else of the Gregorian one. */
    private String[] names(String path) {
        String[] names = locale.texts.list(locale.calendarName + '/' + path);
        return names.length == 0 ? locale.texts.list(DateLocale.GREGORIAN + '/' + path) : names;
    }

    private String number(char field, int value, int minimumDigits) {
        String kind = kinds.get(field);
        if (kind == null) {
            return digits(value, minimumDigits, locale.numberingSystem);
        }
        String text = DateNumbers.format(value, kind);
        // A kind such as hanidec has digits of its own, the others use the ones of the Latin script.
        return text != null ? text : digits(value, kind.equals("hanidec") ? minimumDigits : 1, kind);
    }

    /**
     * The options that ask for the fields of the pattern.
     *
     * @return the values by the names of the options, in the order of ECMA-402
     */
    public Map<String, String> options() {
        Map<String, String> options = new LinkedHashMap<>();
        for (String name : OPTIONS) {
            for (DatePattern.Item item : pattern.items) {
                char field = item.field();
                String type = field == 'r' ? "year" : type(field);
                String value = field == '\0' || !type.equals(name) ? null : option(field, item.text().length());
                if (value != null) {
                    options.putIfAbsent(name.equals("fractionalSecond") ? "fractionalSecondDigits" : name, value);
                }
            }
        }
        return options;
    }

    /** The pattern. */
    String pattern() {
        return pattern.toString();
    }

    private int relatedYear(DateFields fields) {
        return isLunisolar() ? fields.relatedYear() : fields.dateTime().getYear();
    }

    private void setNumbers(String numbers, String fields) {
        if (numbers == null) {
            return;
        }
        int separator = numbers.indexOf('=');
        if (separator > 0) {
            kinds.put(numbers.charAt(0), numbers.substring(separator + 1));
        } else {
            for (int index = 0; index < fields.length(); index++) {
                kinds.put(fields.charAt(index), numbers);
            }
        }
    }

    /**
     * The skeleton of the pattern.
     *
     * @return the letters of the fields
     */
    public String skeleton() {
        return new DateSkeleton(pattern.toString()).toString();
    }

    private String weekday(int day, boolean standAlone, int width) {
        String size = switch (width) {
            case 4 -> "wide";
            case 5 -> "narrow";
            case 6 -> "short";
            default -> "abbreviated";
        };
        return names("dayNames/" + (standAlone ? "stand-alone/" : "format/") + size)[day];
    }

    private String year(int year, int width) {
        int value = hebrewYear && year > 5000 && year < 6000 ? year - 5000 : year;
        if (width == 2 && !kinds.containsKey('y')) {
            String digits = digits(Math.abs(value) % 100, 2, locale.numberingSystem);
            return value < 0 ? locale.symbols.minusSign() + digits : digits;
        }
        return number('y', value, width);
    }

    private String yearName(DateFields fields) {
        return names("cyclicNameSets/years/format/abbreviated")[fields.year() - 1];
    }

    private String zoneName(ZonedDateTime dateTime, char field, int width) {
        DateZoneNames names = zoneNames;
        if (names == null) {
            names = new DateZoneNames(locale.locale, locale.texts, locale.numberingSystem);
            zoneNames = names;
        }
        return names.name(dateTime, field, width);
    }

    /**
     * The letter of the hours in the pattern.
     *
     * @return the letter, or 0 if there are no hours
     */
    static char hour(String pattern) {
        for (String token : DateSkeleton.tokens(pattern)) {
            if ("hHkK".indexOf(token.charAt(0)) >= 0) {
                return token.charAt(0);
            }
        }
        return '\0';
    }

    private static String option(char field, int width) {
        String text = width == 5 ? "narrow" : width == 4 ? "long" : "short";
        return switch (field) {
            // The pattern has a shorter field where the script did not ask for it.
            case 'G', 'E', 'c' -> width < 3 ? null : text;
            case 'M', 'L' -> width > 2 ? text : width == 2 ? "2-digit" : "numeric";
            case 'B', 'b' -> text;
            case 'S' -> Integer.toString(width);
            case 'z' -> text;
            case 'O' -> text + "Offset";
            case 'v' -> text + "Generic";
            case 'a', 'e', 'U' -> null;
            default -> width == 2 ? "2-digit" : "numeric";
        };
    }

    /** The type of a part as ECMA-402 names it. */
    static String type(char field) {
        return switch (field) {
            case '\0' -> DatePart.LITERAL;
            case 'G' -> "era";
            case 'y', 'Y', 'u' -> "year";
            case 'r' -> "relatedYear";
            case 'U' -> "yearName";
            case 'M', 'L' -> "month";
            case 'd' -> "day";
            case 'E', 'e', 'c' -> "weekday";
            case 'a', 'b', 'B' -> "dayPeriod";
            case 'h', 'H', 'k', 'K' -> "hour";
            case 'm' -> "minute";
            case 's' -> "second";
            case 'S' -> "fractionalSecond";
            default -> "timeZoneName";
        };
    }

    /**
     * V8 turns the narrow spaces that newer versions of CLDR have into ordinary ones, because web pages expect these.
     */
    static String withoutNarrowSpaces(String text) {
        return text.indexOf('\u202F') < 0 && text.indexOf('\u2009') < 0
                ? text
                : text.replace('\u202F', ' ').replace('\u2009', ' ');
    }

    /** Takes the parts of a date. */
    interface Output {
        /**
         * Take a part.
         *
         * @param field
         *            the letter of the field, or 0 for a text
         * @param text
         *            the text
         */
        void add(char field, String text);
    }
}
