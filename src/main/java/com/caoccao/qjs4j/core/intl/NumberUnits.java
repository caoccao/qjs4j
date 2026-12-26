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

package com.caoccao.qjs4j.core.intl;

import java.util.List;
import java.util.Locale;

/** The names and symbols of units, as in {@code 5 km/h}. */
final class NumberUnits {
    private static final LocaleDataCache<Name, String> CACHE = new LocaleDataCache<>();
    /** The entry with the text between two units. */
    private static final String PER = "per";
    private static final String SHORT = "short";

    private NumberUnits() {
    }

    /**
     * The entry of a unit from the nearest locale that has one for the width, or else for the short one.
     *
     * @param locales
     *            the names of the locale and of those that it inherits from
     * @param width
     *            the width
     * @param unit
     *            the unit
     * @return the pattern, and the patterns that differ from it with their keys, or null
     */
    private static String find(List<String> locales, String width, String unit) {
        String start = '\n' + width + ' ' + unit + '\t';
        for (String name : locales) {
            String lines = UnitNameData.patterns(name);
            int index = lines == null ? -1 : lines.indexOf(start);
            if (index >= 0) {
                index += start.length();
                return lines.substring(index, lines.indexOf('\n', index));
            }
        }
        return width.equals(SHORT) ? null : find(locales, SHORT, unit);
    }

    /**
     * A number with its unit.
     *
     * @param locale
     *            the locale
     * @param unit
     *            the identifier of the unit, which can be a compound with {@code -per-}
     * @param width
     *            long, short or narrow, or null for short
     * @param plural
     *            the plural category of the number
     * @return the pattern, such as {@code {0} km/h}, which some languages have without a number for one or two
     */
    static String pattern(Locale locale, String unit, String width, String plural) {
        return CACHE.get(new Name(locale, unit, width == null ? SHORT : width, plural), NumberUnits::pattern);
    }

    private static String pattern(Name name) {
        List<String> locales = LocaleInheritance.chain(name.locale());
        String unit = name.unit();
        String display = name.width();
        String plural = name.plural();
        String patterns = find(locales, display, unit);
        if (patterns != null) {
            return LocaleInheritance.form(patterns, plural);
        }
        int separator = unit.indexOf("-per-");
        String numerators = separator < 0 ? null : find(locales, display, unit.substring(0, separator));
        String denominators = separator < 0 ? null : find(locales, display, unit.substring(separator + 5));
        if (numerators == null || denominators == null) {
            // Only Java can ask for a unit that ECMA-402 does not have.
            return "{0} " + unit;
        }
        String numerator = LocaleInheritance.form(numerators, plural);
        String per = LocaleInheritance.field(denominators, PER);
        if (per == null) {
            String denominator = LocaleInheritance.form(denominators, "one").replace("{0}", "");
            per = find(locales, display, PER).replace("{1}", trimSpaces(denominator));
        }
        return per.replace("{0}", numerator);
    }

    /** The text without spaces around it, also those that do not break a line. */
    private static String trimSpaces(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && Character.isSpaceChar(text.charAt(start))) {
            start++;
        }
        while (end > start && Character.isSpaceChar(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    private record Name(Locale locale, String unit, String width, String plural) {
    }
}
