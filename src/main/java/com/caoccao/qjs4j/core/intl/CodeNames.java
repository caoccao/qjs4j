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
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/** The names that the languages have for all codes of a kind, such as those of regions. */
public final class CodeNames {
    static final CodeNames CALENDARS = new CodeNames(DisplayNameData.CALENDARS, CalendarNameData::names);
    /** The names of languages, some of them with a script or a region. */
    static final CodeNames LANGUAGES = new CodeNames(DisplayNameData.LANGUAGES, LanguageNameData::names);
    public static final CodeNames REGIONS = new CodeNames(DisplayNameData.REGIONS, RegionNameData::names);
    static final CodeNames SCRIPTS = new CodeNames(DisplayNameData.SCRIPTS, ScriptNameData::names);
    /** What a code for a short name has at its end. */
    private static final char SHORT = '-';
    /** The names of variants, whose codes are in upper case. */
    static final CodeNames VARIANTS = new CodeNames(DisplayNameData.VARIANTS, VariantNameData::names);
    private final UnaryOperator<String> data;
    private final Map<String, Integer> lines = new HashMap<>();
    /** The names that each locale has itself, in the order of the codes. */
    private final Map<String, String[]> names = new ConcurrentHashMap<>();

    private CodeNames(String codes, UnaryOperator<String> data) {
        this.data = data;
        for (String code : codes.split(" ")) {
            lines.put(code, lines.size());
        }
    }

    /**
     * The name of a code.
     *
     * @param locale
     *            the locale that the name is for
     * @param code
     *            the code in its canonical form
     * @return the name, or null
     */
    public String find(Locale locale, String code) {
        Integer line = lines.get(code);
        if (line == null) {
            return null;
        }
        for (String name : LocaleInheritance.chain(locale)) {
            String[] own = names.computeIfAbsent(name, key -> data.apply(key).split("\n"));
            if (line < own.length && !own[line].isEmpty()) {
                return own[line];
            }
        }
        return null;
    }

    /**
     * The name of a code.
     *
     * @param locale
     *            the locale that the name is for
     * @param code
     *            the code in its canonical form
     * @param shortName
     *            whether to use the short name if there is one
     * @return the name, or null
     */
    String find(Locale locale, String code, boolean shortName) {
        String name = shortName ? find(locale, code + SHORT) : null;
        return name == null ? find(locale, code) : name;
    }
}
