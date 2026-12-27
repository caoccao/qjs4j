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

package com.caoccao.qjs4j.core.intl.collation;

import com.caoccao.qjs4j.core.intl.LocaleDataCache;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/** A collation of CLDR: the weights of the characters, and the settings that a language has for it. */
public final class Collation {
    private static final Map<Integer, Collation> COLLATIONS = new ConcurrentHashMap<>();
    private static final String DEFAULT = "default";
    private static final LocaleDataCache<Locale, Map<String, String>> INHERITED = new LocaleDataCache<>();
    private static final Map<String, Map<String, String>> LOCALES = new HashMap<>();
    private static final Map<String, String> PARENTS = new HashMap<>();
    private static final String ROOT = "root";
    private static final String SEARCH = "search";
    /** The groups that stay before all others unless a language moves them. */
    private static final Set<String> SPECIAL_GROUPS = Set.of("space", "punct", "symbol", "currency", "digit");
    /** The types that a script cannot ask for. */
    private static final Set<String> UNNAMED = Set.of(DEFAULT, SEARCH, "standard");
    static {
        for (String line : CollationData.LOCALES) {
            String[] fields = line.split("\t");
            Map<String, String> types = new HashMap<>();
            for (int index = 1; index < fields.length; index++) {
                int separator = fields[index].indexOf('=');
                types.put(fields[index].substring(0, separator), fields[index].substring(separator + 1));
            }
            LOCALES.put(fields[0], types);
        }
        for (String line : CollationData.PARENTS) {
            int separator = line.indexOf(' ');
            PARENTS.put(line.substring(0, separator), line.substring(separator + 1));
        }
    }
    final boolean backwardSecondary;
    /** The first primary weights of the groups of characters if the language has them in another order, or null. */
    private final int[] groups;
    /** The places of the groups in the order of the language. */
    private final int[] places;
    private final boolean punctuationIgnored;
    final CollationTable table;

    private final boolean upperFirst;

    private Collation(String[] data) {
        table = CollationTable.of(data);
        Map<String, String> settings = new HashMap<>();
        for (String setting : data[0].split(" ")) {
            int separator = setting.indexOf(':');
            if (separator > 0) {
                settings.put(setting.substring(0, separator), setting.substring(separator + 1));
            }
        }
        backwardSecondary = settings.containsKey("backwards");
        punctuationIgnored = "shifted".equals(settings.get("alternate"));
        upperFirst = "upper".equals(settings.get("caseFirst"));
        String order = settings.get("reorder");
        if (order == null || "others".equals(order)) {
            groups = null;
            places = null;
        } else {
            List<String> names = new ArrayList<>();
            groups = new int[CollationData.GROUPS.length];
            for (int index = 0; index < groups.length; index++) {
                String[] fields = CollationData.GROUPS[index].split(" ");
                names.add(fields[0]);
                groups[index] = (int) (Long.parseLong(fields[1]) << 16);
            }
            places = places(names, List.of(order.split(",")));
        }
    }

    /**
     * Whether the language ignores spaces and punctuation.
     *
     * @return true if it does
     */
    public boolean isPunctuationIgnored() {
        return punctuationIgnored;
    }

    /**
     * Whether the language puts a word in upper case before the same one in lower case.
     *
     * @return true if it does, false if the case comes last
     */
    public boolean isUpperFirst() {
        return upperFirst;
    }

    /**
     * Compare two primary weights that differ.
     *
     * @param left
     *            a primary weight
     * @param right
     *            the other one
     * @return a negative number if the first one is before the other in the order of the language, or else a positive
     *         one
     */
    int order(long left, long right) {
        if (groups != null) {
            int comparison = Integer.compare(place(left), place(right));
            if (comparison != 0) {
                return comparison;
            }
        }
        return Long.compare(left, right);
    }

    private int place(long primary) {
        int low = 0;
        int high = groups.length - 1;
        while (low <= high) {
            int middle = low + high >>> 1;
            if ((groups[middle] & 0xFFFF_FFFFL) <= primary) {
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        // What is before the first group stays there.
        return high < 0 ? -1 : places[high];
    }

    private static List<String> chain(Locale locale) {
        List<String> names = new ArrayList<>();
        StringBuilder id = new StringBuilder(locale.getLanguage());
        for (String part : List.of(locale.getScript(), locale.getCountry())) {
            if (!part.isEmpty()) {
                id.append('_').append(part);
            }
        }
        for (String name = id.toString(); !name.isEmpty() && !name.equals(ROOT);) {
            names.add(name);
            name = PARENTS.getOrDefault(name, name.substring(0, Math.max(name.lastIndexOf('_'), 0)));
        }
        names.add(ROOT);
        return names;
    }

    /** The collations of a locale with those that it inherits, by their type. */
    private static Map<String, String> collations(Locale locale) {
        return INHERITED.get(locale, key -> {
            Map<String, String> collations = new HashMap<>();
            for (String name : chain(key)) {
                LOCALES.getOrDefault(name, Map.of()).forEach(collations::putIfAbsent);
            }
            return Map.copyOf(collations);
        });
    }

    /**
     * Whether a locale has a collation of a type besides the usual one and that for a search.
     *
     * @param locale
     *            the locale
     * @param type
     *            the type, such as {@code phonebk}, or null
     * @return true if it has
     */
    public static boolean isSupported(Locale locale, String type) {
        return type != null && !UNNAMED.contains(type) && collations(locale).containsKey(type);
    }

    /**
     * The collation of a locale.
     *
     * @param locale
     *            the locale
     * @param type
     *            a type that the locale supports, or null for the usual one
     * @return the collation
     */
    public static Collation of(Locale locale, String type) {
        Map<String, String> collations = collations(locale);
        String index = collations.get(type == null ? collations.get(DEFAULT) : type);
        return COLLATIONS.computeIfAbsent(Integer.valueOf(index),
                number -> new Collation(CollationData.COLLATIONS[number]));
    }

    /**
     * The collation of a locale for a search, which finds a word whatever its accents in some languages.
     *
     * @param locale
     *            the locale
     * @return the collation
     */
    public static Collation ofSearch(Locale locale) {
        return of(locale, SEARCH);
    }

    private static int[] places(List<String> names, List<String> order) {
        int[] places = new int[names.size()];
        Set<String> moved = new HashSet<>(order);
        int place = 0;
        for (int index = 0; index < places.length; index++) {
            if (SPECIAL_GROUPS.contains(names.get(index))) {
                places[index] = place++;
            }
        }
        for (String name : order) {
            places[names.indexOf(name)] = place++;
        }
        for (int index = 0; index < places.length; index++) {
            if (!moved.contains(names.get(index)) && !SPECIAL_GROUPS.contains(names.get(index))) {
                places[index] = place++;
            }
        }
        return places;
    }

    /**
     * The types that any locale has.
     *
     * @return the types in alphabetical order
     */
    public static SortedSet<String> types() {
        SortedSet<String> types = new TreeSet<>();
        LOCALES.values().forEach(names -> types.addAll(names.keySet()));
        types.removeAll(UNNAMED);
        return Collections.unmodifiableSortedSet(types);
    }

    /**
     * The types that a locale supports.
     *
     * @param locale
     *            the locale
     * @return the types in alphabetical order
     */
    public static SortedSet<String> types(Locale locale) {
        SortedSet<String> types = new TreeSet<>(collations(locale).keySet());
        types.removeAll(UNNAMED);
        return types;
    }
}
