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
import java.util.List;

/**
 * The fields of a date pattern with their widths, such as {@code yMMMd}. A field has a type, and the difference of two
 * types says how well a pattern with one of them replaces the other. This is the DateTimeMatcher of ICU.
 */
final class DateSkeleton {
    static final int DAY_PERIOD = 10;
    static final int ERA = 0;
    static final int FIELDS = 16;
    static final int FRACTION = 14;
    static final int HOUR = 11;
    private static final int LONG = -0x104;
    static final int MINUTE = 12;
    static final int MONTH = 3;
    private static final int NARROW = -0x101;
    private static final int NUMERIC = 0x100;
    /** The distance between the letters for one field. */
    private static final int OTHER_LETTER = 0x10;
    /**
     * The letters of the patterns: the number of the field, and then a type for each shortest width. The types are M
     * for numbers, S for short, L for long, N for narrow and R for the shortest names. The number after a type is for a
     * letter that is less usual.
     */
    private static final Row[][] ROWS = rows("G0 1S 4L 5N", "y1 1M", "Y1 1M+1", "u1 1M+2", "r1 1M+3", "U1 1S 4L 5N",
            "Q2 1M 3S 4L 5N", "q2 1M+1 3S-1 4L-1 5N-1", "M3 1M 3S 4L 5N", "L3 1M+1 3S-1 4L-1 5N-1", "w4 1M", "W5 1M",
            "E6 1S 4L 5N 6R", "c6 1M+2 3S-2 4L-2 5N-2 6R-2", "e6 1M+1 3S-1 4L-1 5N-1 6R-1", "d9 1M", "g9 1M+1", "D7 1M",
            "F8 1M", "a10 1S 4L 5N", "b10 1S-1 4L-1 5N-1", "B10 1S-3 4L-3 5N-3", "H11 1M+10", "k11 1M+11", "h11 1M",
            "K11 1M+1", "m12 1M", "s13 1M", "A13 1M+1", "S14 1M", "v15 1S-2 4L-2", "z15 1S 4L", "Z15 1N-1 4L-1 5S-1",
            "O15 1S-1 4L-1", "V15 1S-1 2L-1", "X15 1N-1 2S-1 4L-1", "x15 1N-1 2S-1 4L-1");
    static final int SECOND = 13;
    private static final int SHORT = -0x103;
    private static final int SHORTEST = -0x102;
    static final int WEEKDAY = 6;
    static final int YEAR = 1;
    /** The letters and widths of the fields with the shortest width of their type. */
    private final String[] base = new String[FIELDS];
    private boolean dayPeriodAdded;
    /** The letters and widths of the fields. */
    private final String[] fields = new String[FIELDS];
    final int[] types = new int[FIELDS];

    /**
     * Read the fields of a pattern or a skeleton.
     *
     * @param pattern
     *            the pattern
     */
    DateSkeleton(String pattern) {
        for (String token : tokens(pattern)) {
            Row row = row(token);
            if (row != null) {
                set(row, token);
            }
        }
        if (fields[MINUTE] != null && fields[FRACTION] != null && fields[SECOND] == null) {
            set(ROWS['s'][0], "s");
        }
        if (fields[HOUR] != null) {
            char hour = fields[HOUR].charAt(0);
            if (hour != 'h' && hour != 'K') {
                fields[DAY_PERIOD] = null;
                base[DAY_PERIOD] = null;
                types[DAY_PERIOD] = 0;
            } else if (fields[DAY_PERIOD] == null) {
                set(ROWS['a'][0], "a");
                dayPeriodAdded = true;
            }
        }
    }

    /** The fields with the shortest width of their type. */
    String base() {
        return join(base);
    }

    /** The width of a type that a pattern can have for the shortest name of it, or 0. */
    int baseWidth(int field) {
        return base[field] == null ? 0 : base[field].length();
    }

    /**
     * A field as the pattern has it.
     *
     * @param field
     *            the number of the field
     * @return the letters, or null if there is no such field
     */
    String field(int field) {
        return fields[field];
    }

    /** The bits of the fields that are there. */
    int fieldMask() {
        int mask = 0;
        for (int field = 0; field < FIELDS; field++) {
            if (types[field] != 0) {
                mask |= 1 << field;
            }
        }
        return mask;
    }

    boolean hasSameFields(DateSkeleton other) {
        return Arrays.equals(fields, other.fields);
    }

    private void set(Row row, String letters) {
        fields[row.field] = letters;
        base[row.field] = String.valueOf(row.letter).repeat(row.width);
        types[row.field] = row.type > 0 ? row.type + letters.length() : row.type;
    }

    /** The skeleton of the pattern. */
    @Override
    public String toString() {
        String text = join(fields);
        return dayPeriodAdded ? text.replaceFirst("a", "") : text;
    }

    private static String join(String[] fields) {
        StringBuilder text = new StringBuilder();
        for (String field : fields) {
            if (field != null) {
                text.append(field);
            }
        }
        return text.toString();
    }

    private static int quoteEnd(String pattern, int start) {
        int length = pattern.length();
        for (int index = start + 1; index < length; index++) {
            if (pattern.charAt(index) == '\'') {
                if (index + 1 == length || pattern.charAt(index + 1) != '\'') {
                    return index + 1;
                }
                index++;
            }
        }
        return length;
    }

    /**
     * The meaning of a field.
     *
     * @param letters
     *            the letters of the field
     * @return the meaning, or null if the letters are not a field
     */
    static Row row(String letters) {
        char letter = letters.charAt(0);
        Row found = null;
        if (letter < ROWS.length && ROWS[letter] != null) {
            for (Row row : ROWS[letter]) {
                if (found == null || row.width <= letters.length()) {
                    found = row;
                }
            }
        }
        return found;
    }

    private static Row[][] rows(String... lines) {
        Row[][] rows = new Row[128][];
        for (String line : lines) {
            String[] parts = line.split(" ");
            Row[] types = new Row[parts.length - 1];
            for (int index = 0; index < types.length; index++) {
                String part = parts[index + 1];
                int type = switch (part.charAt(1)) {
                    case 'S' -> SHORT;
                    case 'L' -> LONG;
                    case 'N' -> NARROW;
                    case 'R' -> SHORTEST;
                    default -> NUMERIC;
                };
                int other = part.length() == 2 ? 0 : Integer.parseInt(part.substring(2));
                types[index] = new Row(part.charAt(0) - '0', line.charAt(0), Integer.parseInt(parts[0].substring(1)),
                        type + other * OTHER_LETTER);
            }
            rows[line.charAt(0)] = types;
        }
        return rows;
    }

    /**
     * The parts of a pattern.
     *
     * @param pattern
     *            the pattern
     * @return the fields, quoted texts with their quotes, and all other characters one by one
     */
    static List<String> tokens(String pattern) {
        List<String> tokens = new ArrayList<>();
        int length = pattern.length();
        for (int start = 0; start < length;) {
            char character = pattern.charAt(start);
            int end = start + 1;
            if (character == '\'') {
                end = quoteEnd(pattern, start);
            } else if (DatePattern.isLetter(character)) {
                while (end < length && pattern.charAt(end) == character) {
                    end++;
                }
            }
            tokens.add(pattern.substring(start, end));
            start = end;
        }
        return tokens;
    }

    /**
     * What a letter means.
     *
     * @param width
     *            the least number of letters
     * @param letter
     *            the letter
     * @param field
     *            the number of the field
     * @param type
     *            the type, which is positive for a number
     */
    record Row(int width, char letter, int field, int type) {
    }
}
