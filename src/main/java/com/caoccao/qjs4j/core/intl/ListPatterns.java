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

import com.caoccao.qjs4j.utils.Ascii;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The words and punctuation that a language has between the elements of a list, from CLDR. The first two elements,
 * those in the middle and the last one can have different patterns, and so has a list of two.
 */
public final class ListPatterns {
    private static final LocaleDataCache<Name, ListPatterns> CACHE = new LocaleDataCache<>();
    private static final String FIRST = "{0}";
    private static final String SECOND = "{1}";
    private static final Map<String, Map<String, ListPatterns>> TABLES = new HashMap<>();

    static {
        for (String line : ListPatternData.PATTERNS) {
            String[] fields = line.split("\t");
            ListPatterns patterns = new ListPatterns(fields[1], fields[2], fields[3], fields[4]);
            Map<String, ListPatterns> table = TABLES.computeIfAbsent(fields[0], key -> new HashMap<>());
            for (String locale : fields[5].split(" ")) {
                table.put(locale, patterns);
            }
        }
    }

    private final String end;
    private final String middle;
    private final String start;
    private final String two;

    private ListPatterns(String two, String start, String middle, String end) {
        this.two = two;
        this.start = start;
        this.middle = middle;
        this.end = end;
    }

    /**
     * Join the elements of a list.
     *
     * @param language
     *            the language, as some words depend on the element after them
     * @param elements
     *            the elements
     * @return the elements and the text between and around them
     */
    public List<Part> join(String language, List<String> elements) {
        List<Part> parts = new ArrayList<>();
        int last = elements.size() - 1;
        for (int i = 0; i <= last; i++) {
            String element = elements.get(i);
            if (i == 0) {
                parts.add(new Part(element, true));
                continue;
            }
            String pattern = last == 1
                    ? inContext(language, two, element)
                    : i == 1 ? start : i == last ? inContext(language, end, element) : middle;
            int first = pattern.indexOf(FIRST);
            int second = pattern.indexOf(SECOND);
            addText(parts, 0, pattern.substring(0, first));
            addText(parts, parts.size(), pattern.substring(first + FIRST.length(), second));
            parts.add(new Part(element, true));
            addText(parts, parts.size(), pattern.substring(second + SECOND.length()));
        }
        return parts;
    }

    private static void addText(List<Part> parts, int index, String text) {
        if (!text.isEmpty()) {
            parts.add(index, new Part(text, false));
        }
    }

    private static ListPatterns find(Name name) {
        String kind = switch (name.type()) {
            case "conjunction" -> "standard";
            case "disjunction" -> "or";
            default -> "unit";
        };
        Map<String, ListPatterns> table = TABLES.get("long".equals(name.style()) ? kind : kind + '-' + name.style());
        for (String locale : LocaleInheritance.chain(name.locale())) {
            ListPatterns patterns = table.get(locale);
            if (patterns != null) {
                return patterns;
            }
        }
        throw new IllegalArgumentException(name.toString());
    }

    /**
     * The patterns of a language.
     *
     * @param locale
     *            the locale
     * @param type
     *            conjunction, disjunction or unit
     * @param style
     *            long, short or narrow
     * @return the patterns
     */
    public static ListPatterns get(Locale locale, String type, String style) {
        return CACHE.get(new Name(locale, type, style), ListPatterns::find);
    }

    /**
     * The pattern before an element. As in ICU, the Spanish words for "and" and "or" change before the same sound, as
     * in "padre e hijo", and the Hebrew letter for "and" gets a hyphen before other scripts.
     */
    private static String inContext(String language, String pattern, String element) {
        if (element.isEmpty()) {
            return pattern;
        }
        String text = Ascii.toLowerCase(element);
        return switch (language) {
            case "es" -> switch (pattern) {
                case "{0} y {1}" ->
                    text.startsWith("i") || text.startsWith("hi") && !text.startsWith("hia") && !text.startsWith("hie")
                            ? "{0} e {1}"
                            : pattern;
                case "{0} o {1}" -> text.startsWith("o") || text.startsWith("ho") || text.startsWith("8")
                        || text.equals("11") || text.startsWith("11 ") ? "{0} u {1}" : pattern;
                default -> pattern;
            };
            case "he",
                    "iw" ->
                pattern.equals("{0} \u05D5{1}")
                        && Character.UnicodeScript.of(element.codePointAt(0)) != Character.UnicodeScript.HEBREW
                                ? "{0} \u05D5-{1}"
                                : pattern;
            default -> pattern;
        };
    }

    private record Name(Locale locale, String type, String style) {
    }

    /**
     * An element of a list, or the text between two of them.
     *
     * @param text
     *            the text
     * @param element
     *            whether it is an element
     */
    public record Part(String text, boolean element) {
    }
}
