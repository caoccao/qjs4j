/*
 * Copyright (c) 2025-2027. caoccao.com Sam Cao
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
import java.util.Locale;

/** Finds the plural category of a number in the form in which a formatter with the same options would show it. */
public final class PluralSelector {
    private final CompactPatterns compactPatterns;
    private final Locale locale;
    private final String notation;
    private final boolean ordinal;
    private final NumberRounding rounding;

    /**
     * Create a selector.
     *
     * @param locale
     *            the locale
     * @param ordinal
     *            whether the numbers tell a position, as in "1st"
     * @param notation
     *            the notation
     * @param compactDisplay
     *            the form of compact notation
     * @param digits
     *            the settings for the digits
     */
    public PluralSelector(Locale locale, boolean ordinal, String notation, String compactDisplay,
            IntlNumberOptions.NumberDigits digits) {
        this.locale = locale;
        this.ordinal = ordinal;
        this.notation = notation;
        rounding = NumberRounding.of(digits);
        compactPatterns = "compact".equals(notation)
                ? new CompactPatterns(locale, IntlNumberingSystem.defaultOf(locale), "long".equals(compactDisplay),
                        false)
                : null;
    }

    /**
     * Find the category of a number.
     *
     * @param number
     *            the number
     * @return the category
     */
    public String select(double number) {
        if (!Double.isFinite(number)) {
            return "other";
        }
        BigDecimal magnitude = BigDecimal.valueOf(Math.abs(number));
        boolean negative = number < 0;
        if ("standard".equals(notation)) {
            return PluralRulesData.select(locale, ordinal, rounding.round(magnitude, negative), 0);
        }
        NumberRounding.Scaled scaled = rounding.scale(magnitude, negative,
                compactPatterns != null
                        ? compactPatterns::power
                        : NumberRounding.exponents("engineering".equals(notation)));
        return PluralRulesData.select(locale, ordinal, scaled.number().movePointRight(scaled.power()), scaled.power());
    }
}
