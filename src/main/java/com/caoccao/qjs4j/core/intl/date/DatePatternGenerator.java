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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Finds the pattern of a locale and a calendar for a skeleton, in the way of the DateTimePatternGenerator of ICU. It
 * takes the pattern whose fields are most like those of the skeleton, changes the widths of the fields, and appends the
 * fields that no pattern has together.
 */
final class DatePatternGenerator {
    /** The names of the patterns that append a field, by the number of the field. */
    private static final String[] APPENDED = {"Era", "Year", "Quarter", "Month", "Week", "*", "Day-Of-Week", "*", "*",
            "Day", "*", "Hour", "Minute", "Second", "*", "Timezone"};
    private static final String[] CANONICAL = {"G", "y", "Q", "M", "w", "W", "E", "D", "F", "d", "a", "H", "m", "s",
            "S", "v"};
    private static final int DATE_MASK = (1 << DateSkeleton.DAY_PERIOD) - 1;
    private static final int EXTRA_FIELD = 0x10000;
    private static final String[] FIELD_NAMES = {"era", "year", "quarter", "month", "week", "weekOfMonth", "weekday",
            "dayOfYear", "weekdayOfMonth", "day", "dayperiod", "hour", "minute", "second", "", "zone"};
    private static final int FRACTION_MASK = 1 << DateSkeleton.FRACTION;
    private static final int MISSING_FIELD = 0x1000;
    private static final int SECOND_MASK = 1 << DateSkeleton.SECOND;
    private final String calendar;
    private final String decimalSeparator;
    /** The letter of the hours that the locale prefers. */
    private final char defaultHour;
    /** The patterns, by the first letter of their fields. */
    private final Map<Character, List<Entry>> entries = new TreeMap<>();
    /** The patterns that join a date and a time, for a full, long, medium and short date. */
    private final String[] joins;
    private final DateTexts texts;

    /**
     * Read the patterns.
     *
     * @param texts
     *            the texts of the locale
     * @param calendar
     *            the calendar as CLDR names it
     * @param defaultHour
     *            the letter of the hours that the locale prefers
     * @param decimalSeparator
     *            the character before the fraction of a second
     * @param styles
     *            whether the patterns of the date and time styles count as well
     */
    DatePatternGenerator(DateTexts texts, String calendar, char defaultHour, String decimalSeparator, boolean styles) {
        this.texts = texts;
        this.calendar = calendar;
        this.defaultHour = defaultHour;
        this.decimalSeparator = decimalSeparator;
        for (String item : CANONICAL) {
            add(item, null);
        }
        String[] patterns = texts.list(calendar + "/DateTimePatterns");
        for (int index = 0; styles && index < 8; index++) {
            add(DatePattern.withoutOverride(patterns[index]), null);
        }
        Set<String> skeletons = new HashSet<>();
        for (Map.Entry<String, String> entry : texts.children(calendar + "/availableFormats").entrySet()) {
            if (skeletons.add(entry.getKey())) {
                add(entry.getValue(), entry.getKey());
            }
        }
        joins = joins(texts, calendar);
    }

    private void add(String pattern, String givenSkeleton) {
        DateSkeleton skeleton = new DateSkeleton(givenSkeleton == null ? pattern : givenSkeleton);
        String base = skeleton.base();
        List<Entry> list = entries.computeIfAbsent(base.charAt(0), key -> new ArrayList<>());
        Entry sameBase = null;
        Entry sameFields = null;
        for (Entry entry : list) {
            if (sameBase == null && entry.base.equals(base)) {
                sameBase = entry;
            }
            if (sameFields == null && entry.skeleton.hasSameFields(skeleton)) {
                sameFields = entry;
            }
        }
        if (givenSkeleton == null && (sameBase != null && !sameBase.given || sameFields != null)
                || sameFields != null && sameFields.given) {
            return;
        }
        for (Entry entry : list) {
            if (entry.base.equals(base) && Arrays.equals(entry.skeleton.types, skeleton.types)) {
                entry.pattern = pattern;
                entry.given = givenSkeleton != null;
                return;
            }
        }
        list.add(new Entry(base, skeleton, pattern, givenSkeleton != null));
    }

    /** Give the fields of a pattern the widths that a skeleton asks for. */
    private String adjust(Match match, DateSkeleton wanted, String pattern, boolean fraction, boolean hourWidth) {
        StringBuilder result = new StringBuilder();
        for (String token : DateSkeleton.tokens(pattern)) {
            DateSkeleton.Row row = DateSkeleton.row(token);
            int field = row == null ? -1 : row.field();
            if (field < 0) {
                result.append(token);
            } else if (fraction && field == DateSkeleton.SECOND) {
                result.append(token).append(decimalSeparator).append(wanted.field(DateSkeleton.FRACTION));
            } else if (wanted.types[field] == 0) {
                result.append(token);
            } else {
                result.append(adjust(match, wanted, token, row, hourWidth));
            }
        }
        return result.toString();
    }

    private String adjust(Match match, DateSkeleton wanted, String token, DateSkeleton.Row row, boolean hourWidth) {
        int field = row.field();
        String wantedField = wanted.field(field);
        char wantedLetter = wantedField.charAt(0);
        int width = wantedField.length();
        if (wantedLetter == 'E' && width < 3) {
            width = 3;
        }
        if (field == DateSkeleton.HOUR && !hourWidth || field == DateSkeleton.MINUTE || field == DateSkeleton.SECOND) {
            width = token.length();
        } else if (match.skeleton != null && wantedLetter != 'c' && wantedLetter != 'e') {
            String skeletonField = match.skeleton.field(field);
            int skeletonWidth = skeletonField == null ? 0 : skeletonField.length();
            boolean number = row.type() > 0;
            if (skeletonWidth == width || number != wanted.types[field] > 0) {
                width = token.length();
            }
        }
        char letter = field == DateSkeleton.HOUR || field == DateSkeleton.MONTH || field == DateSkeleton.WEEKDAY
                || field == DateSkeleton.YEAR && wantedLetter != 'Y' ? token.charAt(0) : wantedLetter;
        if (letter == 'E' && width < 3) {
            letter = 'e';
        }
        if (field == DateSkeleton.HOUR) {
            letter = hour(letter, wantedLetter);
        }
        return String.valueOf(letter).repeat(width);
    }

    /** The pattern that is most like a skeleton, only counting some fields. */
    private Match best(DateSkeleton wanted, int fieldMask) {
        int bestDistance = Integer.MAX_VALUE;
        int bestMissing = -1;
        Match best = null;
        for (List<Entry> list : entries.values()) {
            for (Entry entry : list) {
                int distance = 0;
                int missing = 0;
                int extra = 0;
                for (int field = 0; field < DateSkeleton.FIELDS; field++) {
                    int wantedType = (fieldMask & 1 << field) == 0 ? 0 : wanted.types[field];
                    int type = entry.skeleton.types[field];
                    if (wantedType == type) {
                        continue;
                    }
                    if (wantedType == 0) {
                        distance += EXTRA_FIELD;
                        extra |= 1 << field;
                    } else if (type == 0) {
                        distance += MISSING_FIELD;
                        missing |= 1 << field;
                    } else {
                        distance += Math.abs(wantedType - type);
                    }
                }
                if (distance < bestDistance || distance == bestDistance && bestMissing < missing) {
                    bestDistance = distance;
                    bestMissing = missing;
                    best = new Match(entry.pattern, entry.given ? entry.skeleton : null, missing, extra);
                    if (distance == 0) {
                        return best;
                    }
                }
            }
        }
        return best;
    }

    /** A pattern with all fields of a skeleton that a mask has, even if no pattern of the locale has all of them. */
    private String bestAppended(DateSkeleton wanted, int fieldMask, boolean hourWidth) {
        if (fieldMask == 0) {
            return "";
        }
        Match match = best(wanted, fieldMask);
        String pattern = adjust(match, wanted, match.pattern, false, hourWidth);
        int missing = match.missing;
        int before = 0;
        while (missing != 0 && missing != before) {
            if ((missing & (SECOND_MASK | FRACTION_MASK)) == FRACTION_MASK
                    && (fieldMask & (SECOND_MASK | FRACTION_MASK)) == (SECOND_MASK | FRACTION_MASK)) {
                pattern = adjust(match, wanted, pattern, true, hourWidth);
                missing &= ~FRACTION_MASK;
                continue;
            }
            int start = missing;
            match = best(wanted, missing);
            missing = match.missing;
            String added = adjust(match, wanted, match.pattern, false, hourWidth);
            int found = start & ~missing;
            int top = found == 0 ? 0 : 31 - Integer.numberOfLeadingZeros(found);
            String join = texts.find(calendar + "/appendItems/" + APPENDED[top]);
            if (join == null) {
                join = "{0} \u251C{2}: {1}\u2524";
            }
            String name = texts.find("fields/" + FIELD_NAMES[top]);
            pattern = DatePattern.join(join, pattern, added, "'" + (name == null ? "F" + top : name) + "'");
            before = missing;
        }
        return pattern;
    }

    /**
     * The best pattern for a skeleton.
     *
     * @param skeleton
     *            the skeleton, where j stands for the hours that the locale prefers
     * @param hourWidth
     *            whether the hours have the width of the skeleton rather than that of the locale
     * @return the pattern
     */
    String bestPattern(String skeleton, boolean hourWidth) {
        DateSkeleton wanted = new DateSkeleton(replaceHours(skeleton));
        Match match = best(wanted, -1);
        if (match.missing == 0 && match.extra == 0) {
            return adjust(match, wanted, match.pattern, false, hourWidth);
        }
        int mask = wanted.fieldMask();
        String date = bestAppended(wanted, mask & DATE_MASK, hourWidth);
        String time = bestAppended(wanted, mask & ~DATE_MASK, hourWidth);
        if (date.isEmpty() || time.isEmpty()) {
            return date + time;
        }
        int style = switch (wanted.baseWidth(DateSkeleton.MONTH)) {
            case 4 -> wanted.baseWidth(DateSkeleton.WEEKDAY) > 0 ? 0 : 1;
            case 3 -> 2;
            default -> 3;
        };
        return DatePattern.join(joins[style], time, date);
    }

    /** The letter of the hours, which is the one that the locale prefers if only 0 and 12 or 24 differ. */
    private char hour(char letter, char wanted) {
        if (wanted == defaultHour) {
            return defaultHour;
        }
        return switch (wanted) {
            case 'h' -> defaultHour == 'K' ? 'K' : letter;
            case 'H' -> defaultHour == 'k' ? 'k' : letter;
            case 'k' -> defaultHour == 'H' ? 'H' : letter;
            case 'K' -> defaultHour == 'h' ? 'h' : letter;
            default -> letter;
        };
    }

    /** Replace j by the letter for the hours that the locale prefers, with the day period that they need. */
    private String replaceHours(String skeleton) {
        int start = skeleton.indexOf('j');
        if (start < 0) {
            return skeleton;
        }
        int end = skeleton.lastIndexOf('j') + 1;
        int extra = end - start - 1;
        StringBuilder text = new StringBuilder(skeleton.substring(0, start));
        if (defaultHour != 'H' && defaultHour != 'k') {
            text.append("a".repeat(extra < 2 ? 1 : 3 + (extra >> 1)));
        }
        text.append(String.valueOf(defaultHour).repeat(1 + (extra & 1)));
        return text.append(skeleton, end, skeleton.length()).toString();
    }

    /**
     * The patterns that join a date and a time.
     *
     * @param texts
     *            the texts of the locale
     * @param calendar
     *            the calendar as CLDR names it
     * @return the patterns for a full, long, medium and short date
     */
    static String[] joins(DateTexts texts, String calendar) {
        for (String name : new String[]{calendar, DateLocale.GREGORIAN}) {
            String[] joins = texts.list(name + "/DateTimePatterns%atTime");
            if (joins.length >= 4) {
                return joins;
            }
        }
        String[] patterns = texts.list(calendar + "/DateTimePatterns");
        return new String[]{patterns[9], patterns[10], patterns[11], patterns[12]};
    }

    private static final class Entry {
        private final String base;
        private boolean given;
        private String pattern;
        private final DateSkeleton skeleton;

        private Entry(String base, DateSkeleton skeleton, String pattern, boolean given) {
            this.base = base;
            this.skeleton = skeleton;
            this.pattern = pattern;
            this.given = given;
        }
    }

    /**
     * A pattern that is like a skeleton.
     *
     * @param pattern
     *            the pattern
     * @param skeleton
     *            the skeleton that the locale has the pattern for, or null if it is from the pattern itself
     * @param missing
     *            the bits of the fields that only the skeleton has
     * @param extra
     *            the bits of the fields that only the pattern has
     */
    private record Match(String pattern, DateSkeleton skeleton, int missing, int extra) {
    }
}
