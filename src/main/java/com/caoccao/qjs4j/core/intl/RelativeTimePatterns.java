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

/** How a language writes a time that is relative to now, from CLDR. */
public final class RelativeTimePatterns {
    private static final LocaleDataCache<Name, String> CACHE = new LocaleDataCache<>();
    /** From each width, a search goes on to the ones after it. */
    private static final List<String> WIDTHS = List.of("narrow", "short", "long");

    private RelativeTimePatterns() {
    }

    /** The text of the nearest locale that has one for the width, or else for the next width; empty without one. */
    private static String find(Name name) {
        List<String> locales = LocaleInheritance.chain(name.locale());
        for (String width : WIDTHS.subList(WIDTHS.indexOf(name.style()), WIDTHS.size())) {
            String start = '\n' + width + ' ' + name.line() + '\t';
            for (String locale : locales) {
                String lines = RelativeTimeData.names(locale);
                int index = lines.indexOf(start);
                if (index >= 0) {
                    index += start.length() - 1;
                    String text = LocaleInheritance.field(lines.substring(index, lines.indexOf('\n', index)),
                            name.key());
                    if (text != null) {
                        return text;
                    }
                }
            }
        }
        return "";
    }

    /**
     * The text for a time that has a name of its own, such as "yesterday".
     *
     * @param locale
     *            the locale
     * @param style
     *            long, short or narrow
     * @param unit
     *            the unit
     * @param offset
     *            the number of units from now
     * @return the text, or null when there is none
     */
    public static String name(Locale locale, String style, String unit, double offset) {
        if (offset != Math.rint(offset) || Math.abs(offset) > 2) {
            return null;
        }
        String text = CACHE.get(new Name(locale, style, unit + " now", String.valueOf((int) offset)),
                RelativeTimePatterns::find);
        return text.isEmpty() ? null : text;
    }

    /**
     * The pattern for a number of units.
     *
     * @param locale
     *            the locale
     * @param style
     *            long, short or narrow
     * @param unit
     *            the unit
     * @param past
     *            whether the time is in the past
     * @param plural
     *            the plural category of the number
     * @return the pattern, such as {@code in {0} days}
     */
    public static String pattern(Locale locale, String style, String unit, boolean past, String plural) {
        String line = unit + (past ? " past" : " future");
        String pattern = CACHE.get(new Name(locale, style, line, plural), RelativeTimePatterns::find);
        return pattern.isEmpty()
                ? CACHE.get(new Name(locale, style, line, "other"), RelativeTimePatterns::find)
                : pattern;
    }

    private record Name(Locale locale, String style, String line, String key) {
    }
}
