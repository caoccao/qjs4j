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

import com.caoccao.qjs4j.core.intl.LocaleDataCache;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** The patterns of a locale for ranges of dates, by their skeleton and the largest field that differs. */
final class RangePatterns {
    private static final LocaleDataCache<DateLocale, RangePatterns> CACHE = new LocaleDataCache<>();
    private static final int DIFFERENT_FIELD = 0x1000;
    private static final String FALLBACK = "fallback";
    private static final int TEXT_AND_NUMBER = 0x100;
    private String fallback = "{0} \u2013 {1}";
    private final Map<String, Map<DateRangeFormatter.Unit, String>> patterns = new LinkedHashMap<>();

    private RangePatterns(DateLocale locale) {
        locale.texts.children(locale.calendarName + "/intervalFormats").forEach((path, pattern) -> {
            int separator = path.indexOf('/');
            if (path.equals(FALLBACK)) {
                fallback = pattern;
            } else if (separator > 0) {
                DateRangeFormatter.Unit unit = switch (path.charAt(separator + 1)) {
                    case 'G' -> DateRangeFormatter.Unit.ERA;
                    case 'y' -> DateRangeFormatter.Unit.YEAR;
                    case 'M' -> DateRangeFormatter.Unit.MONTH;
                    case 'd' -> DateRangeFormatter.Unit.DAY;
                    case 'a', 'B' -> DateRangeFormatter.Unit.HALF_OF_DAY;
                    case 'm' -> DateRangeFormatter.Unit.MINUTE;
                    default -> DateRangeFormatter.Unit.HOUR;
                };
                patterns.computeIfAbsent(path.substring(0, separator),
                        key -> new EnumMap<>(DateRangeFormatter.Unit.class)).putIfAbsent(unit, pattern);
            }
        });
    }

    /**
     * Find the skeleton that is most like another one.
     *
     * @param skeleton
     *            the skeleton
     * @return the best skeleton of the locale, or null if there is none
     */
    Match best(String skeleton) {
        String usual = skeleton.replace('z', 'v').replace('k', 'H').replace('K', 'h').replaceAll("[ab]", "");
        int[] wanted = widths(usual);
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        int bestDifference = 0;
        for (String candidate : patterns.keySet()) {
            int[] widths = widths(candidate);
            int distance = 0;
            int difference = Match.OTHER_WIDTHS;
            for (int letter = 'A'; letter <= 'z'; letter++) {
                if (wanted[letter] == widths[letter]) {
                    continue;
                }
                if (wanted[letter] == 0 || widths[letter] == 0) {
                    difference = Match.OTHER_FIELDS;
                    distance += DIFFERENT_FIELD;
                } else if (letter == 'M' && wanted[letter] <= 2 != widths[letter] <= 2) {
                    distance += TEXT_AND_NUMBER;
                } else {
                    distance += Math.abs(wanted[letter] - widths[letter]);
                }
            }
            if (distance < bestDistance) {
                best = candidate;
                bestDistance = distance;
                bestDifference = distance == 0 ? Match.SAME : difference;
            }
        }
        if (best == null) {
            return null;
        }
        boolean otherLetters = !usual.equals(skeleton) && bestDifference != Match.OTHER_FIELDS;
        return new Match(best, otherLetters ? Match.OTHER_LETTERS : bestDifference);
    }

    /** The pattern for ranges that have no other one. */
    String fallback() {
        return fallback;
    }

    /**
     * Find a pattern.
     *
     * @param skeleton
     *            the skeleton
     * @param unit
     *            the largest field that differs
     * @return the pattern, or null
     */
    String find(String skeleton, DateRangeFormatter.Unit unit) {
        return patterns.getOrDefault(skeleton, Map.of()).get(unit);
    }

    /**
     * Give the fields of a pattern the widths that a skeleton asks for.
     *
     * @param wanted
     *            the skeleton
     * @param match
     *            the skeleton that the pattern is for
     * @param pattern
     *            the pattern
     * @return the pattern with other widths
     */
    static String adjust(String wanted, Match match, String pattern) {
        int[] wantedWidths = widths(wanted);
        int[] widths = widths(match.skeleton);
        for (char letter : new char[]{'a', 'b'}) {
            widths[letter] = Math.max(widths[letter], 1);
        }
        StringBuilder result = new StringBuilder();
        for (String token : DateSkeleton.tokens(pattern)) {
            char letter = token.charAt(0);
            if (!DatePattern.isLetter(letter)) {
                result.append(token);
                continue;
            }
            if (match.difference == Match.OTHER_LETTERS) {
                letter = switch (letter) {
                    case 'v' -> wantedWidths['z'] > 0 ? 'z' : letter;
                    case 'h' -> wantedWidths['K'] > 0 ? 'K' : letter;
                    case 'H' -> wantedWidths['k'] > 0 ? 'k' : letter;
                    case 'a' -> wantedWidths['b'] > 0 ? 'b' : letter;
                    default -> letter;
                };
            }
            char field = letter == 'L' ? 'M' : letter;
            int width = token.length() == widths[field]
                    ? Math.max(wantedWidths[field], token.length())
                    : token.length();
            result.append(String.valueOf(letter).repeat(width));
        }
        return result.toString();
    }

    static RangePatterns of(DateLocale locale) {
        return CACHE.get(locale, RangePatterns::new);
    }

    private static int[] widths(String skeleton) {
        int[] widths = new int[128];
        for (int index = 0; index < skeleton.length(); index++) {
            widths[skeleton.charAt(index)]++;
        }
        return widths;
    }

    /**
     * A skeleton of the locale that is like another one.
     *
     * @param skeleton
     *            the skeleton of the locale
     * @param difference
     *            how the two differ
     */
    record Match(String skeleton, int difference) {
        static final int OTHER_FIELDS = -1;
        static final int OTHER_LETTERS = 2;
        static final int OTHER_WIDTHS = 1;
        static final int SAME = 0;
    }
}
