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

import java.util.Locale;
import java.util.Map;

/**
 * The symbols that a locale uses in numbers of one numbering system. Some have more than one character, such as a minus
 * sign with a mark for the text direction.
 */
public record NumberSymbols(String decimalSeparator, String groupSeparator, String currencyDecimalSeparator,
        String currencyGroupSeparator, String minusSign, String plusSign, String percentSign, String exponentSeparator,
        String infinity, String nan, String approximatelySign, String timeSeparator) {
    private static final LocaleDataCache<Key, NumberSymbols> CACHE = new LocaleDataCache<>();
    private static final Map<String, String> SYMBOLS = LocaleInheritance.table(NumberFormatData.NUMBER_SYMBOLS);

    /**
     * The symbols of a locale.
     *
     * @param locale
     *            the locale
     * @param numberingSystem
     *            the numbering system
     * @return the symbols
     */
    public static NumberSymbols of(Locale locale, String numberingSystem) {
        return CACHE.get(new Key(locale, numberingSystem), NumberSymbols::find);
    }

    private static NumberSymbols find(Key key) {
        String[] symbols = LocaleInheritance.find(SYMBOLS, key.locale(), key.numberingSystem()).split("\t", -1);
        return new NumberSymbols(symbols[0], symbols[1], symbols[2], symbols[3], symbols[4], symbols[5], symbols[6],
                symbols[7], symbols[8], symbols[9], symbols[10], symbols[11]);
    }

    private record Key(Locale locale, String numberingSystem) {
    }
}
