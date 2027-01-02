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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The order in which locales inherit from each other in CLDR, for tables that only have what a locale changes. */
public final class LocaleInheritance {
    private static final LocaleDataCache<Locale, List<String>> CHAINS = new LocaleDataCache<>();
    private static final Map<String, String> PARENTS = new HashMap<>();
    private static final String ROOT = "root";

    static {
        for (String line : NumberFormatData.PARENTS) {
            String[] names = line.split(" ");
            for (int index = 1; index < names.length; index++) {
                PARENTS.put(names[index], names[0]);
            }
        }
    }

    private LocaleInheritance() {
    }

    /**
     * The names of a locale and of all locales that it inherits from, beginning with its own.
     *
     * @param locale
     *            the locale
     * @return the names, such as {@code es_MX}, {@code es_419}, {@code es} and {@code root}
     */
    public static List<String> chain(Locale locale) {
        return CHAINS.get(locale, LocaleInheritance::findChain);
    }

    /**
     * A field of a generated line, such as {@code one=US dollar}.
     *
     * @param line
     *            the line, with a tab before each field
     * @param key
     *            the name of the field
     * @return the value, or null
     */
    static String field(String line, String key) {
        int start = line.indexOf('\t' + key + '=');
        if (start < 0) {
            return null;
        }
        start += key.length() + 2;
        int end = line.indexOf('\t', start);
        return line.substring(start, end < 0 ? line.length() : end);
    }

    /**
     * The value of the nearest locale that has one.
     *
     * @param table
     *            the values by the name of a locale, with one for {@code root}
     * @param locale
     *            the locale
     * @return the value
     */
    static String find(Map<String, String> table, Locale locale) {
        for (String name : chain(locale)) {
            String value = table.get(name);
            if (value != null) {
                return value;
            }
        }
        throw new IllegalArgumentException(locale.toString());
    }

    /**
     * The value for a numbering system of the nearest locale that has one, or else the value for {@code latn}.
     *
     * @param table
     *            the values by the name of a locale, with the numbering system after it unless that is {@code latn}, as
     *            in {@code ar@arab}
     * @param locale
     *            the locale
     * @param numberingSystem
     *            the numbering system
     * @return the value
     */
    static String find(Map<String, String> table, Locale locale, String numberingSystem) {
        if (!IntlNumberingSystem.LATIN.equals(numberingSystem)) {
            for (String name : chain(locale)) {
                String value = table.get(name + '@' + numberingSystem);
                if (value != null) {
                    return value;
                }
            }
        }
        return find(table, locale);
    }

    private static List<String> findChain(Locale locale) {
        List<String> names = new ArrayList<>();
        StringBuilder id = new StringBuilder(locale.getLanguage());
        for (String part : List.of(locale.getScript(), locale.getCountry())) {
            if (!part.isEmpty()) {
                id.append('_').append(part);
            }
        }
        String name = id.length() == 0 ? ROOT : id.toString();
        while (!name.equals(ROOT)) {
            names.add(name);
            int end = name.lastIndexOf('_');
            name = PARENTS.getOrDefault(name, end < 0 ? ROOT : name.substring(0, end));
        }
        names.add(ROOT);
        return List.copyOf(names);
    }

    /**
     * The form of a text for a plural category.
     *
     * @param line
     *            the text, and the fields for the plural categories with another one
     * @param plural
     *            the plural category
     * @return the form
     */
    static String form(String line, String plural) {
        String form = field(line, plural);
        int end = line.indexOf('\t');
        return form != null ? form : end < 0 ? line : line.substring(0, end);
    }

    /**
     * Read a generated table.
     *
     * @param lines
     *            lines with the names of locales, a tab and their common value
     * @return the values by the name of a locale
     */
    static Map<String, String> table(String[] lines) {
        Map<String, String> table = new HashMap<>();
        for (String line : lines) {
            int end = line.indexOf('\t');
            for (String name : line.substring(0, end).split(" ")) {
                table.put(name, line.substring(end + 1));
            }
        }
        return table;
    }
}
