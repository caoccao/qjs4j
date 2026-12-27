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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What CLDR has in place of withdrawn languages, regions and other parts of a locale identifier. */
final class IntlLocaleAliases {
    private static final Map<String, String> LANGUAGES = table(LocaleAliasData.LANGUAGES);
    private static final Map<String, String> REGIONS = table(LocaleAliasData.REGIONS);
    private static final Map<String, String> SCRIPTS = table(LocaleAliasData.SCRIPTS);
    private static final Map<String, String> SUBDIVISIONS = table(LocaleAliasData.SUBDIVISIONS);
    private static final Map<String, String> VALUES = table(LocaleAliasData.VALUES);
    private static final Map<String, String> VARIANTS = table(LocaleAliasData.VARIANTS);

    private IntlLocaleAliases() {
    }

    /**
     * The replacement of a language.
     *
     * @param language
     *            the language in lower case, with a region or a variant after it if it is only replaced together with
     *            that
     * @return a language with the script and the region that it has unless the locale identifier has others, or null
     */
    static String language(String language) {
        return LANGUAGES.get(language);
    }

    /**
     * The replacements of a region.
     *
     * @param region
     *            the region in upper case
     * @return the regions that it has been divided into, the most important one first, or none
     */
    static List<String> regions(String region) {
        String regions = REGIONS.get(region);
        return regions == null ? List.of() : List.of(regions.split(" "));
    }

    static String script(String script) {
        return SCRIPTS.get(script);
    }

    /**
     * Read a generated table.
     *
     * @param lines
     *            lines with a replacement, a tab and what it replaces
     * @return the replacements
     */
    private static Map<String, String> table(String[] lines) {
        Map<String, String> table = new HashMap<>();
        for (String line : lines) {
            int end = line.indexOf('\t');
            for (String alias : line.substring(end + 1).split(" ")) {
                table.put(alias, line.substring(0, end));
            }
        }
        return table;
    }

    /**
     * The canonical value of a field of an extension.
     *
     * @param key
     *            the key of the field
     * @param value
     *            the value in lower case
     * @return the value, or its replacement
     */
    static String value(String key, String value) {
        return key.equals("rg") || key.equals("sd")
                ? SUBDIVISIONS.getOrDefault(value, value)
                : VALUES.getOrDefault(key + '-' + value, value);
    }

    static String variant(String variant) {
        return VARIANTS.get(variant);
    }
}
