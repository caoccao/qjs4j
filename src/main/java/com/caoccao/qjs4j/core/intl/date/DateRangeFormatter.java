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

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Formats two dates as a range, in the way of the DateIntervalFormat of ICU. A pattern of a range has the fields of the
 * first date and then those of the second one. It depends on the largest field that differs, because what both dates
 * have in common is only written once.
 */
public final class DateRangeFormatter {
    /** The pattern of a date without a time that a range of times gets if the days differ. */
    private static final String DATE = "yMd";
    private static final String DATE_FIELDS = "EdMyGYuQqLlWwDFgecUr";
    /** The fields of a time. ICU leaves out the difference to UTC, which is O, in a range. */
    private static final String TIME_FIELDS = "hHkKmsSabBzvVZA";
    private final DateFormatter dateFormatter;
    /** The date and the time on their own, for a time range without a pattern on one day, or null. */
    private final DateFormatter datePart;
    private final String fallback;
    private final DateLocale locale;
    private final Map<Unit, Parts> parts = new EnumMap<>(Unit.class);
    private final RangePatterns patterns;
    private final String skeleton;
    private final DateFormatter timePart;

    /**
     * Create a format.
     *
     * @param locale
     *            the names and patterns; its hours are those of the format for a single date
     * @param skeleton
     *            the fields
     */
    public DateRangeFormatter(DateLocale locale, String skeleton) {
        this.locale = locale;
        this.skeleton = skeleton;
        patterns = RangePatterns.of(locale);
        fallback = patterns.fallback();
        dateFormatter = formatter(locale.bestPattern(skeleton));
        String fields = normalizeHours(skeleton);
        String date = fields(fields, DATE_FIELDS);
        String time = fields(fields, TIME_FIELDS);
        String normalizedDate = normalize(date, "yMEd");
        String normalizedTime = normalize(time, "hHkKmzv");
        RangePatterns.Match match = patterns.best(time.isEmpty() ? normalizedDate : normalizedTime);
        boolean single = match != null;
        datePart = single && !normalizedDate.isEmpty() ? formatter(locale.bestPattern(normalizedDate)) : null;
        timePart = single && !normalizedTime.isEmpty() ? formatter(locale.bestPattern(normalizedTime)) : null;
        boolean found = match != null && match.difference() != RangePatterns.Match.OTHER_FIELDS;
        if (found) {
            if (time.isEmpty()) {
                addDatePatterns(normalizedDate, match);
            } else {
                addTimePatterns(normalizedTime, match);
            }
        }
        if (!time.isEmpty() && date.isEmpty()) {
            String pattern = locale.bestPattern(DATE + time);
            for (Unit unit : List.of(Unit.DAY, Unit.MONTH, Unit.YEAR)) {
                parts.put(unit, new Parts(null, formatter(pattern)));
            }
            parts.put(Unit.ERA, new Parts(null, formatter(locale.bestPattern("G" + DATE + time))));
        } else if (found && !time.isEmpty()) {
            addMissingFields(date);
            for (Unit unit : List.of(Unit.HALF_OF_DAY, Unit.HOUR, Unit.MINUTE)) {
                Parts range = parts.get(unit);
                if (range != null && range.first != null) {
                    set(unit, DatePattern.join(join(), range.first.pattern() + range.second.pattern(),
                            locale.bestPattern(date)));
                }
            }
        }
    }

    /**
     * Take the pattern for the case that a field of the date is the largest one that differs. If the format does not
     * have that field, the range has to show it.
     *
     * @return the skeletons with the field if the format does not have it, or else those that were passed
     */
    private Skeletons addDatePattern(Unit unit, Skeletons skeletons, int difference) {
        RangePatterns.Match match = new RangePatterns.Match(skeletons.found, difference);
        String pattern = patterns.find(skeletons.found, unit);
        Skeletons extended = skeletons;
        if (pattern == null) {
            if (isIgnored(skeletons.found, unit)) {
                return skeletons;
            }
            extended = new Skeletons(unit.letter + skeletons.wanted, unit.letter + skeletons.found);
            pattern = patterns.find(extended.found, unit);
            if (pattern == null && difference == RangePatterns.Match.SAME) {
                match = patterns.best(extended.found);
                if (match != null && match.difference() != RangePatterns.Match.OTHER_FIELDS) {
                    pattern = patterns.find(match.skeleton(), unit);
                }
            }
        }
        if (pattern != null) {
            set(unit,
                    match.difference() == RangePatterns.Match.SAME
                            ? pattern
                            : RangePatterns.adjust(skeletons.wanted, match, pattern));
        }
        return extended;
    }

    private void addDatePatterns(String wanted, RangePatterns.Match match) {
        Skeletons skeletons = new Skeletons(wanted, match.skeleton());
        addDatePattern(Unit.DAY, skeletons, match.difference());
        Skeletons withMonth = addDatePattern(Unit.MONTH, skeletons, match.difference());
        if (withMonth != skeletons && parts.containsKey(Unit.MONTH)) {
            // A range with the month that the format does not have needs the year for the era as well.
            Skeletons withYear = addDatePattern(Unit.YEAR, withMonth, match.difference());
            addDatePattern(Unit.ERA, withYear, match.difference());
        } else {
            addDatePattern(Unit.YEAR, skeletons, match.difference());
            addDatePattern(Unit.ERA, skeletons, match.difference());
        }
    }

    /** If the days differ, both dates are complete, with the fields that differ. */
    private void addMissingFields(String date) {
        String fields = skeleton;
        for (Unit unit : List.of(Unit.DAY, Unit.MONTH, Unit.YEAR, Unit.ERA)) {
            if (date.indexOf(unit.letter) < 0) {
                fields = unit.letter + fields;
                parts.put(unit, new Parts(null, formatter(locale.bestPattern(fields))));
            }
        }
    }

    private void addTimePatterns(String wanted, RangePatterns.Match match) {
        for (Unit unit : List.of(Unit.MINUTE, Unit.HOUR, Unit.HALF_OF_DAY)) {
            String pattern = patterns.find(match.skeleton(), unit);
            if (pattern == null && unit == Unit.HALF_OF_DAY) {
                pattern = patterns.find(match.skeleton(), Unit.HOUR);
            }
            if (pattern != null) {
                set(unit,
                        match.difference() == RangePatterns.Match.SAME
                                ? pattern
                                : RangePatterns.adjust(wanted, match, pattern));
            }
        }
    }

    /**
     * Format a range.
     *
     * @param start
     *            the first date
     * @param end
     *            the last date
     * @return the parts, or null if both dates have the same text
     */
    public List<DatePart> format(ZonedDateTime start, ZonedDateTime end) {
        DateFields first = DateFields.of(start, locale.calendar);
        DateFields last = DateFields.of(end, locale.calendar);
        Unit unit = Unit.largestDifference(first, last);
        if (unit == null) {
            return null;
        }
        List<Part> result = new ArrayList<>();
        Parts range = parts.get(unit);
        boolean startFirst = true;
        if (range == null) {
            if (isIgnored(dateFormatter.pattern(), unit)) {
                return null;
            }
            startFirst = formatBoth(dateFormatter, first, last, unit.level > Unit.DAY.level, result);
        } else if (range.first == null) {
            startFirst = formatBoth(range.second, first, last, unit.level > Unit.DAY.level, result);
        } else {
            range.first.format(first, (field, text) -> add(result, field, text));
            range.second.format(last, (field, text) -> add(result, field, text));
        }
        return withSources(result, startFirst);
    }

    /**
     * Format both dates, or the date once and both times if the date is the same.
     *
     * @return whether the first date comes first
     */
    private boolean formatBoth(DateFormatter formatter, DateFields first, DateFields last, boolean sameDay,
            List<Part> result) {
        if (!sameDay || datePart == null || timePart == null) {
            return formatPattern(fallback, formatter, first, last, result);
        }
        boolean startFirst = true;
        for (String token : split(join())) {
            if (token.equals("{0}")) {
                startFirst = formatPattern(fallback, timePart, first, last, result);
            } else if (token.equals("{1}")) {
                datePart.format(first, (field, text) -> add(result, field, text));
            } else {
                add(result, '\0', DateFormatter.withoutNarrowSpaces(token));
            }
        }
        return startFirst;
    }

    private DateFormatter formatter(String pattern) {
        return new DateFormatter(locale, pattern, null, null);
    }

    /** The pattern that joins a date and a time. ICU only takes the one of the Gregorian calendar. */
    private String join() {
        return locale.texts.list(DateLocale.GREGORIAN + "/DateTimePatterns")[8];
    }

    /** Use the hours and the names for parts of the day that the locale has in its patterns. */
    private String normalizeHours(String skeleton) {
        StringBuilder others = new StringBuilder();
        int hourWidth = 0;
        int periodWidth = 0;
        char hour = '\0';
        char period = '\0';
        int place = 0;
        for (String token : DateSkeleton.tokens(skeleton)) {
            char letter = token.charAt(0);
            if ("hHkKj".indexOf(letter) >= 0) {
                hour = letter;
                hourWidth = token.length();
                place = others.length();
            } else if ("abB".indexOf(letter) >= 0) {
                period = letter;
                periodWidth = token.length();
            } else {
                others.append(token);
            }
        }
        if (hour == '\0') {
            return skeleton;
        }
        String pattern = String.join("", DateSkeleton.tokens(locale.bestPattern(String.valueOf(hour))).stream()
                .filter(token -> token.charAt(0) != '\'').toList());
        hour = pattern.indexOf('h') >= 0
                ? 'h'
                : pattern.indexOf('K') >= 0 ? 'K' : pattern.indexOf('k') >= 0 ? 'k' : 'H';
        period = pattern.indexOf('b') >= 0 ? 'b' : pattern.indexOf('B') >= 0 ? 'B' : period == '\0' ? 'a' : period;
        String hours = String.valueOf(hour);
        if (hour == 'h' || hour == 'K') {
            int width = periodWidth >= 5 || hourWidth >= 5 ? 5 : periodWidth >= 3 || hourWidth >= 3 ? 3 : 1;
            hours += String.valueOf(period).repeat(width);
        }
        return others.insert(place, hours).toString();
    }

    private void set(Unit unit, String pattern) {
        int split = secondPart(pattern);
        parts.put(unit, new Parts(formatter(pattern.substring(0, split)), formatter(pattern.substring(split))));
    }

    private static void add(List<Part> parts, char field, String text) {
        int last = parts.size() - 1;
        if (field == '\0' && last >= 0 && parts.get(last).field == '\0') {
            parts.set(last, new Part(field, parts.get(last).text + text));
        } else if (!text.isEmpty()) {
            parts.add(new Part(field, text));
        }
    }

    /** The fields of a skeleton that are among some letters. */
    private static String fields(String skeleton, String letters) {
        StringBuilder fields = new StringBuilder();
        DateSkeleton.tokens(skeleton).stream().filter(token -> letters.indexOf(token.charAt(0)) >= 0)
                .forEach(fields::append);
        return fields.toString();
    }

    private static boolean formatPattern(String pattern, DateFormatter formatter, DateFields first, DateFields last,
            List<Part> result) {
        for (String token : split(pattern)) {
            if (token.equals("{0}")) {
                formatter.format(first, (field, text) -> add(result, field, text));
            } else if (token.equals("{1}")) {
                formatter.format(last, (field, text) -> add(result, field, text));
            } else {
                add(result, '\0', DateFormatter.withoutNarrowSpaces(token));
            }
        }
        return pattern.indexOf("{0}") < pattern.indexOf("{1}");
    }

    /** Whether a pattern has no field that is as small as a unit. */
    private static boolean isIgnored(String pattern, Unit unit) {
        for (String token : DateSkeleton.tokens(pattern)) {
            if (DatePattern.isLetter(token.charAt(0)) && unit.level <= level(token.charAt(0))) {
                return false;
            }
        }
        return true;
    }

    private static int level(char letter) {
        return switch (letter) {
            case 'y', 'Y', 'u', 'U', 'r' -> 10;
            case 'M', 'L', 'D', 'Q', 'q', 'w' -> 20;
            case 'd', 'c', 'e', 'E', 'F', 'W' -> 30;
            case 'a', 'A' -> 40;
            case 'h', 'H', 'k', 'K' -> 50;
            case 'm' -> 60;
            case 's' -> 70;
            case 'S' -> 80;
            case 'b', 'B' -> -1;
            default -> 0;
        };
    }

    /**
     * The skeleton with each field in the width that patterns of ranges have.
     *
     * @param skeleton
     *            the skeleton of a date or of a time
     * @param last
     *            the letters of the fields that come last, in their order
     * @return the skeleton
     */
    private static String normalize(String skeleton, String last) {
        List<String> tokens = DateSkeleton.tokens(skeleton);
        StringBuilder normalized = new StringBuilder();
        tokens.stream().filter(token -> last.indexOf(token.charAt(0)) < 0).forEach(normalized::append);
        for (int index = 0; index < last.length(); index++) {
            char letter = last.charAt(index);
            for (String token : tokens) {
                if (token.charAt(0) == letter) {
                    int width = switch (letter) {
                        case 'y' -> token.length();
                        case 'M', 'E' -> token.length() < (letter == 'M' ? 3 : 4) ? 1 : Math.min(token.length(), 5);
                        default -> 1;
                    };
                    normalized.append(String.valueOf(letter).repeat(width));
                }
            }
        }
        return normalized.toString();
    }

    /** The index of the first field that a pattern has again. */
    private static int secondPart(String pattern) {
        StringBuilder found = new StringBuilder();
        int index = 0;
        for (String token : DateSkeleton.tokens(pattern)) {
            char letter = token.charAt(0);
            if (DatePattern.isLetter(letter)) {
                if (found.indexOf(String.valueOf(letter)) >= 0) {
                    return index;
                }
                found.append(letter);
            }
            index += token.length();
        }
        return index;
    }

    /** The texts and the arguments of a pattern such as {0} – {1}. */
    private static String[] split(String pattern) {
        return pattern.split("(?=\\{)|(?<=\\})");
    }

    /**
     * Find which date each part is from, as V8 does: everything between the first and the last field that comes twice
     * is from one date, and the rest is from both.
     *
     * @return the parts, or null if no field comes twice
     */
    private static List<DatePart> withSources(List<Part> parts, boolean startFirst) {
        int size = parts.size();
        int firstStart = size;
        int firstEnd = -1;
        int secondStart = size;
        int secondEnd = -1;
        for (int index = 0; index < size; index++) {
            for (int other = index + 1; other < size; other++) {
                if (parts.get(index).field != '\0' && parts.get(index).field == parts.get(other).field) {
                    firstStart = Math.min(firstStart, index);
                    firstEnd = Math.max(firstEnd, index);
                    secondStart = Math.min(secondStart, other);
                    secondEnd = Math.max(secondEnd, other);
                    break;
                }
            }
        }
        if (firstEnd < 0) {
            return null;
        }
        List<DatePart> result = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            boolean first = index >= firstStart && index <= firstEnd;
            boolean second = index >= secondStart && index <= secondEnd;
            String source = first && startFirst || second && !startFirst
                    ? DatePart.START
                    : first || second ? DatePart.END : DatePart.SHARED;
            result.add(new DatePart(DateFormatter.type(parts.get(index).field), parts.get(index).text, source));
        }
        return result;
    }

    /**
     * A part of a range.
     *
     * @param field
     *            the letter of the field, or 0 for a text
     * @param text
     *            the text
     */
    private record Part(char field, String text) {
    }

    /**
     * The formats of the two dates of a range.
     *
     * @param first
     *            the format of the first date, or null if both dates have the other one
     * @param second
     *            the format of the second date
     */
    private record Parts(DateFormatter first, DateFormatter second) {
    }

    /**
     * The skeleton of a format, and the one that the locale has for it.
     *
     * @param wanted
     *            the skeleton of the format
     * @param found
     *            the skeleton of the locale
     */
    private record Skeletons(String wanted, String found) {
    }

    /** The fields that two dates can differ in. */
    enum Unit {
        /** The day. */
        DAY('d', 30),
        /** The era. */
        ERA('G', 0),
        /** The half of the day. */
        HALF_OF_DAY('a', 40),
        /** The hour. */
        HOUR('h', 50),
        /** The millisecond. */
        MILLISECOND('S', 80),
        /** The minute. */
        MINUTE('m', 60),
        /** The month. */
        MONTH('M', 20),
        /** The second. */
        SECOND('s', 70),
        /** The year. */
        YEAR('y', 10);

        final char letter;
        /** The place of the field in a date, which is higher for a smaller field. */
        private final int level;

        Unit(char letter, int level) {
            this.letter = letter;
            this.level = level;
        }

        private static Unit largestDifference(DateFields first, DateFields last) {
            ZonedDateTime start = first.dateTime();
            ZonedDateTime end = last.dateTime();
            if (first.era() != last.era()) {
                return ERA;
            }
            if (first.year() != last.year()) {
                return YEAR;
            }
            if (first.month() != last.month()) {
                return MONTH;
            }
            if (first.day() != last.day()) {
                return DAY;
            }
            if (start.getHour() / 12 != end.getHour() / 12) {
                return HALF_OF_DAY;
            }
            if (start.getHour() != end.getHour()) {
                return HOUR;
            }
            if (start.getMinute() != end.getMinute()) {
                return MINUTE;
            }
            if (start.getSecond() != end.getSecond()) {
                return SECOND;
            }
            return start.getNano() / 1_000_000 != end.getNano() / 1_000_000 ? MILLISECOND : null;
        }
    }
}
