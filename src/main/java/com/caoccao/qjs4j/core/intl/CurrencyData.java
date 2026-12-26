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
    private static final Map<String, String> NARROW_SYMBOLS = LocaleInheritance.table(NumberFormatData.NARROW_SYMBOLS);

    /** What locale data has instead of the symbol of the currency {@code XXX}, which stands for no currency. */
    private static final String NO_SYMBOL = "\u00A4";
    private static final Map<String, String> PATTERNS = LocaleInheritance.table(NumberFormatData.CURRENCY_PATTERNS);
    private static final Map<String, String> SYMBOLS = LocaleInheritance.table(NumberFormatData.CURRENCY_SYMBOLS);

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

    private static String name(Locale locale, String code, String plural) {
        boolean hasNames = false;
        for (String name : LocaleInheritance.chain(locale)) {
            String lines = CurrencyNameData.names(name);
            int start = lines == null ? -1 : lines.indexOf('\n' + code + '\t');
            hasNames |= lines != null;
            if (start >= 0) {
                start += code.length() + 2;
                return LocaleInheritance.form(lines.substring(start, lines.indexOf('\n', start)), plural);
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
        return LocaleInheritance.form(LocaleInheritance.find(NAME_PATTERNS, locale), plural).replace("{1}",
                name(locale, code, plural));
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
        String symbol = symbol(NARROW_SYMBOLS, locale, code);
        return symbol == null ? symbol(locale, code) : symbol;
    }

    /**
     * The pattern and the separators that amounts of a currency have in a locale, where they are special.
     *
     * @param locale
     *            the locale
     * @param code
     *            the code of the currency in upper case
     * @return the pattern, the decimal separator and the group separator, or null
     */
    static String[] pattern(Locale locale, String code) {
        String fields = LocaleInheritance.field('\t' + LocaleInheritance.find(PATTERNS, locale), code);
        return fields == null ? null : fields.split("\\|", -1);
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
        String symbol = symbol(SYMBOLS, locale, code);
        return symbol == null || symbol.equals(NO_SYMBOL) ? code : symbol;
    }

    private static String symbol(Map<String, String> table, Locale locale, String code) {
        for (String name : LocaleInheritance.chain(locale)) {
            String line = table.get(name);
            String symbol = line == null ? null : LocaleInheritance.field('\t' + line, code);
            if (symbol != null) {
                return symbol;
            }
        }
        return null;
    }
}
