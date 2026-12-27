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
import com.caoccao.qjs4j.core.intl.LocaleInheritance;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** The names that a locale has for time zones, for groups of them and for their regions. */
final class ZoneTexts {
    private static final LocaleDataCache<Locale, ZoneTexts> CACHE = new LocaleDataCache<>();
    /** The names of a line, for the standard time, the summer time and both: first the long and then the short ones. */
    private static final List<String> KINDS = List.of("ls", "ld", "lg", "ss", "sd", "sg");
    private static final Map<String, Integer> NAMED = new HashMap<>();
    /** The lines with the names that each locale has itself. */
    private static final Map<String, String[]> NAMES = new ConcurrentHashMap<>();
    /** In place of a name that a locale does not take from the one it inherits from. */
    private static final String NO_NAME = "\u2205\u2205\u2205";
    /** The names of regions that each locale has itself. */
    private static final Map<String, String[]> REGION_NAMES = new ConcurrentHashMap<>();
    private static final Map<String, Integer> REGIONS = new HashMap<>();
    static {
        for (String name : ZoneData.NAMED.split(" ")) {
            NAMED.put(name, NAMED.size());
        }
        for (String line : ZoneData.REGIONS) {
            REGIONS.put(line.substring(0, line.indexOf(' ')), REGIONS.size());
        }
    }
    private final Map<String, Optional<String>> found = new ConcurrentHashMap<>();
    private final List<String> locales;

    private ZoneTexts(Locale locale) {
        locales = LocaleInheritance.chain(locale);
    }

    /**
     * A name of a time zone or of a group.
     *
     * @param zone
     *            the time zone or the group
     * @param kind
     *            l for a long or s for a short name, and then s for the standard time, d for the summer time or g for
     *            both
     * @return the name, or null
     */
    String name(String zone, String kind) {
        Integer line = NAMED.get(zone);
        return line == null
                ? null
                : found.computeIfAbsent(zone + '/' + kind, key -> search(line, KINDS.indexOf(kind))).orElse(null);
    }

    /**
     * The name of a region.
     *
     * @param region
     *            the region of a time zone
     * @return the name, or the region if there is none
     */
    String region(String region) {
        int line = REGIONS.get(region);
        for (String locale : locales) {
            String name = line(REGION_NAMES, locale, ZoneRegionNameData::names, line);
            if (!name.isEmpty()) {
                return name;
            }
        }
        return region;
    }

    private Optional<String> search(int line, int kind) {
        for (String locale : locales) {
            String[] names = line(NAMES, locale, ZoneNameData::names, line).split("\t");
            if (kind < names.length && !names[kind].isEmpty()) {
                return names[kind].equals(NO_NAME) ? Optional.empty() : Optional.of(names[kind]);
            }
        }
        return Optional.empty();
    }

    /** A line of the text that a locale has itself, which is empty if the locale inherits it. */
    private static String line(Map<String, String[]> texts, String locale, Function<String, String> data, int number) {
        String[] lines = texts.computeIfAbsent(locale, key -> data.apply(key).split("\n"));
        return number < lines.length ? lines[number] : "";
    }

    static ZoneTexts of(Locale locale) {
        return CACHE.get(locale, ZoneTexts::new);
    }
}
