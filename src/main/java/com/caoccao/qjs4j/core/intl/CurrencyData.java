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

import java.util.Currency;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** What CLDR knows about currencies: their decimals, symbols and names. */
public final class CurrencyData {
    private static final Map<String, Integer> DIGITS = new HashMap<>();
    private static final Map<String, String> NAME_PATTERNS = LocaleInheritance
            .table(NumberFormatData.CURRENCY_NAME_PATTERNS);
    /** What locale data has instead of the symbol of the currency {@code XXX}, which stands for no currency. */
    private static final String NO_SYMBOL = "\u00A4";

    static {
        for (String line : NumberFormatData.CURRENCY_DIGITS) {
            String[] fields = line.split(" ");
            for (int index = 1; index < fields.length; index++) {
                DIGITS.put(fields[index], Integer.valueOf(fields[0]));
            }
        }
    }

    private CurrencyData() {
    }

    private static Currency currency(String code) {
        try {
            return Currency.getInstance(code);
        } catch (IllegalArgumentException ignored) {
            // A well-formed code that Java does not know.
            return null;
        }
    }

    /**
     * The number of decimals that amounts of a currency have.
     *
     * @param code
     *            the code of the currency in upper case
     * @return the number
     */
    public static int digits(String code) {
        return DIGITS.getOrDefault(code, 2);
    }

    /** The value for a key in a line with fields such as {@code one=US dollar}, or null. */
    private static String field(String line, String key) {
        int start = line.indexOf('\t' + key + '=');
        if (start < 0) {
            return null;
        }
        start += key.length() + 2;
        int end = line.indexOf('\t', start);
        return line.substring(start, end < 0 ? line.length() : end);
    }

    private static String name(Locale locale, String code, String plural) {
        boolean hasNames = false;
        for (String name : LocaleInheritance.chain(locale)) {
            String lines = CurrencyNameData.names(name);
            int start = lines == null ? -1 : lines.indexOf('\n' + code + '\t');
            hasNames |= lines != null;
            if (start >= 0) {
                String line = lines.substring(start + 1, lines.indexOf('\n', start + 1));
                String form = field(line, plural);
                return form == null ? line.split("\t", 3)[1] : form;
            }
        }
        // Java has the names of more languages, but not their plural forms.
        Currency currency = hasNames ? null : currency(code);
        return currency == null ? code : currency.getDisplayName(locale);
    }

    /**
     * An amount with the name of its currency, such as {@code {0} US dollars}.
     *
     * @param locale
     *            the locale
     * @param code
     *            the code of the currency in upper case
     * @param plural
     *            the plural category of the amount
     * @return the pattern
     */
    static String namePattern(Locale locale, String code, String plural) {
        String patterns = LocaleInheritance.find(NAME_PATTERNS, locale);
        String pattern = field(patterns, plural);
        if (pattern == null) {
            pattern = patterns.split("\t", 2)[0];
        }
        return pattern.replace("{1}", name(locale, code, plural));
    }

    /**
     * The narrow symbol of a currency, which can stand for several currencies.
     *
     * @param locale
     *            the locale
     * @param code
     *            the code of the currency in upper case
     * @return the narrow symbol, or the usual one without it
     */
    static String narrowSymbol(Locale locale, String code) {
        for (String name : LocaleInheritance.chain(locale)) {
            String line = NarrowSymbols.LINES.get(name);
            String symbol = line == null ? null : field('\t' + line, code);
            if (symbol != null) {
                return symbol;
            }
        }
        return symbol(locale, code);
    }

    /**
     * The symbol of a currency.
     *
     * @param locale
     *            the locale
     * @param code
     *            the code of the currency in upper case
     * @return the symbol, or the code without it
     */
    static String symbol(Locale locale, String code) {
        Currency currency = currency(code);
        String symbol = currency == null ? NO_SYMBOL : currency.getSymbol(locale);
        return symbol.equals(NO_SYMBOL) ? code : symbol;
    }

    private static final class NarrowSymbols {
        static final Map<String, String> LINES = LocaleInheritance.table(NumberFormatData.NARROW_SYMBOLS);
    }
}
