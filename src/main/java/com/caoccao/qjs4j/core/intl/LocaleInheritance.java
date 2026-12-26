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
final class LocaleInheritance {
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
    static List<String> chain(Locale locale) {
        List<String> names = new ArrayList<>();
        StringBuilder id = new StringBuilder(locale.getLanguage());
        for (String part : List.of(locale.getScript(), locale.getCountry())) {
            if (!part.isEmpty()) {
                id.append('_').append(part);
            }
        }
        String name = id.isEmpty() ? ROOT : id.toString();
        while (!name.equals(ROOT)) {
            names.add(name);
            int end = name.lastIndexOf('_');
            name = PARENTS.getOrDefault(name, end < 0 ? ROOT : name.substring(0, end));
        }
        names.add(ROOT);
        return names;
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
        return chain(locale).stream().map(table::get).filter(value -> value != null).findFirst().orElseThrow();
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
