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
import com.caoccao.qjs4j.core.intl.NumberReader;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** The texts of a locale for dates, such as patterns and the names of months, by their paths in the data of CLDR. */
final class DateTexts {
    private static final Map<String, String> ALIASES = new HashMap<>();
    private static final LocaleDataCache<Locale, DateTexts> CACHE = new LocaleDataCache<>();
    /** The texts that each locale has itself. */
    private static final Map<String, NavigableMap<String, String>> OWN = new ConcurrentHashMap<>();
    private static final Map<Integer, String[]> PATHS = new ConcurrentHashMap<>();
    private static final Map<Integer, String[]> TEXTS = new ConcurrentHashMap<>();
    static {
        for (String line : DateFormatData.ALIASES) {
            int separator = line.indexOf(' ');
            ALIASES.put(line.substring(0, separator), line.substring(separator + 1));
        }
    }
    private final Map<String, Optional<String>> found = new ConcurrentHashMap<>();
    private final Map<String, String[]> lists = new ConcurrentHashMap<>();

    /** The texts of the locale and then of those that it inherits from. */
    private final List<NavigableMap<String, String>> tables = new ArrayList<>();

    private DateTexts(Locale locale) {
        for (String name : LocaleInheritance.chain(locale)) {
            NavigableMap<String, String> table = OWN.computeIfAbsent(name, DateTexts::read);
            if (!table.isEmpty()) {
                tables.add(table);
            }
        }
    }

    /**
     * The texts below a path.
     *
     * @param path
     *            the path
     * @return the texts by the rest of their paths, in the order of ICU: those of the locale before those that it
     *         inherits
     */
    Map<String, String> children(String path) {
        Map<String, String> children = new LinkedHashMap<>();
        for (String current = path; current != null; current = alias(current)) {
            for (NavigableMap<String, String> table : tables) {
                // The character after the slash ends the range.
                for (Map.Entry<String, String> entry : table.subMap(current + '/', current + '0').entrySet()) {
                    children.putIfAbsent(entry.getKey().substring(current.length() + 1), entry.getValue());
                }
            }
        }
        return children;
    }

    /**
     * The text at a path.
     *
     * @param path
     *            the path
     * @return the text, or null
     */
    String find(String path) {
        return found.computeIfAbsent(path, this::search).orElse(null);
    }

    /**
     * The texts of a list.
     *
     * @param path
     *            the path of the list
     * @return the texts, none if there is no list
     */
    String[] list(String path) {
        return lists.computeIfAbsent(path, key -> {
            String text = find(key);
            return text == null ? new String[0] : text.split("\t", -1);
        });
    }

    private Optional<String> search(String path) {
        for (String current = path; current != null; current = alias(current)) {
            for (NavigableMap<String, String> table : tables) {
                String text = table.get(current);
                if (text != null) {
                    return Optional.of(text);
                }
            }
        }
        return Optional.empty();
    }

    /** The path that has the texts if no locale has any at this one, or null. */
    private static String alias(String path) {
        for (int end = path.length(); end > 0; end = path.lastIndexOf('/', end - 1)) {
            String target = ALIASES.get(path.substring(0, end));
            if (target != null) {
                return target + path.substring(end);
            }
        }
        return null;
    }

    private static String chunk(Map<Integer, String[]> chunks, int number, boolean path) {
        return chunks.computeIfAbsent(number / DateFormatData.CHUNK,
                chunk -> (path ? DateFormatData.paths(chunk) : DateFormatData.texts(chunk)).split("\n", -1))[number
                        % DateFormatData.CHUNK];
    }

    static DateTexts of(Locale locale) {
        return CACHE.get(locale, DateTexts::new);
    }

    private static NavigableMap<String, String> read(String locale) {
        NavigableMap<String, String> texts = new TreeMap<>();
        String numbers = DateFormatData.numbers(locale);
        if (numbers != null) {
            NumberReader reader = new NumberReader(numbers);
            int path = 0;
            while (reader.hasNext()) {
                path += reader.next();
                texts.put(chunk(PATHS, path, true), chunk(TEXTS, reader.next(), false));
            }
        }
        return texts;
    }
}
