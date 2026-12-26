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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** How a locale shortens numbers in compact notation, such as 1200 to "1.2K": the patterns by power of ten. */
final class CompactPatterns {
    private static final Map<String, String> CURRENCY = LocaleInheritance
            .table(NumberFormatData.COMPACT_CURRENCY_PATTERNS);
    private static final Map<String, String> LONG = LocaleInheritance.table(NumberFormatData.COMPACT_LONG_PATTERNS);
    private static final Map<String, String> SHORT = LocaleInheritance.table(NumberFormatData.COMPACT_SHORT_PATTERNS);
    private final List<Entry> entries = new ArrayList<>();
    private final Locale locale;

    /**
     * Read the patterns of a locale.
     *
     * @param locale
     *            the locale
     * @param numberingSystem
     *            the numbering system
     * @param longForm
     *            whether to write "1.2 thousand" rather than "1.2K", where the locale has both
     * @param currency
     *            whether the patterns include a currency, which only have a short form
     */
    CompactPatterns(Locale locale, String numberingSystem, boolean longForm, boolean currency) {
        this.locale = locale;
        String lines = LocaleInheritance.find(currency ? CURRENCY : longForm ? LONG : SHORT, locale, numberingSystem);
        if (lines.isEmpty() && longForm) {
            lines = LocaleInheritance.find(SHORT, locale, numberingSystem);
        }
        for (String line : lines.split("\n")) {
            String[] fields = line.split("\t", -1);
            Map<String, String> patterns = new HashMap<>();
            for (int index = 3; index < fields.length; index++) {
                int separator = fields[index].indexOf('=');
                patterns.put(fields[index].substring(0, separator), fields[index].substring(separator + 1));
            }
            entries.add(new Entry(Integer.parseInt(fields[0]), Integer.parseInt(fields[1]), fields[2], patterns));
        }
    }

    private Entry entry(int magnitude) {
        Entry result = null;
        for (Entry entry : entries) {
            if (entry.magnitude() <= magnitude) {
                result = entry;
            }
        }
        return result;
    }

    /**
     * The pattern for a number.
     *
     * @param magnitude
     *            the power of ten of the first digit of the number
     * @param shortened
     *            what remains of the number, without its sign and with the decimals that it shows
     * @param negative
     *            whether the number is negative
     * @return the pattern, or null when the locale writes such a number in full
     */
    NumberPattern pattern(int magnitude, BigDecimal shortened, boolean negative) {
        Entry entry = entry(magnitude);
        if (entry == null) {
            return null;
        }
        // Some languages have a word of its own for exactly one thousand, which is not a plural category. As in ICU, it
        // is not for a negative number.
        String pattern = !negative && shortened.compareTo(BigDecimal.ONE) == 0 ? entry.plurals().get("1") : null;
        if (pattern == null) {
            pattern = entry.plurals().getOrDefault(PluralRulesData.select(locale, false, shortened, 0), entry.other());
        }
        return pattern.isEmpty() ? null : NumberPattern.of(pattern);
    }

    /**
     * The power of ten that a number is divided by.
     *
     * @param magnitude
     *            the power of ten of the first digit of the number
     * @return the power
     */
    int power(int magnitude) {
        Entry entry = entry(magnitude);
        return entry == null ? 0 : entry.power();
    }

    private record Entry(int magnitude, int power, String other, Map<String, String> plurals) {
    }
}
