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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.intl.IntlNumberOptions;
import com.caoccao.qjs4j.core.intl.IntlNumberOptions.NumberDigits;
import com.caoccao.qjs4j.core.intl.IntlNumberOptions.RoundingOptions;
import com.caoccao.qjs4j.core.intl.IntlServiceObject;
import com.caoccao.qjs4j.core.intl.PluralRulesData;
import com.caoccao.qjs4j.core.intl.PluralSelector;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;

import java.util.List;
import java.util.Locale;

/**
 * Intl.PluralRules instance object.
 */
public final class JSIntlPluralRules extends IntlServiceObject {
    public static final String NAME = "Intl.PluralRules";
    private final String compactDisplay;
    private final NumberDigits digits;
    private final String notation;
    private final PluralSelector selector;
    private final String type;

    public JSIntlPluralRules(JSContext context, Locale locale, String type, String notation, String compactDisplay,
            NumberDigits digits) {
        super(context, locale);
        this.type = type;
        this.notation = notation;
        this.compactDisplay = compactDisplay;
        this.digits = digits;
        selector = new PluralSelector(locale, "ordinal".equals(type), notation, compactDisplay, digits);
    }

    @Override
    protected void defineResolvedOptions(JSObject options) {
        options.createDataProperty(JSPropertyKey.TYPE, new JSString(type));
        options.createDataProperty(JSPropertyKey.NOTATION, new JSString(notation));
        if ("compact".equals(notation)) {
            options.createDataProperty(JSPropertyKey.COMPACT_DISPLAY, new JSString(compactDisplay));
        }
        options.createDataProperty(JSPropertyKey.MINIMUM_INTEGER_DIGITS, JSNumber.of(digits.minimumIntegerDigits()));
        RoundingOptions rounding = digits.rounding();
        if (!digits.usesSignificant() || !"auto".equals(rounding.roundingPriority())) {
            IntlNumberOptions.defineDigitRange(options, false, digits.fraction().minimum(),
                    digits.fraction().maximum());
        }
        if (digits.usesSignificant()) {
            IntlNumberOptions.defineDigitRange(options, true, digits.significant().minimum(),
                    digits.significant().maximum());
        }
        JSArray categories = options.getContext().createJSArray();
        for (String category : getPluralCategories()) {
            categories.push(new JSString(category));
        }
        options.createDataProperty(JSPropertyKey.PLURAL_CATEGORIES, categories);
        IntlNumberOptions.defineRounding(options, rounding.roundingIncrement(), rounding.roundingMode(),
                rounding.roundingPriority(), rounding.trailingZeroDisplay());
    }

    public String getNotation() {
        return notation;
    }

    public List<String> getPluralCategories() {
        return PluralRulesData.categories(locale, "ordinal".equals(type));
    }

    public String getType() {
        return type;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    public String select(double number) {
        return selector.select(number);
    }

    public String selectRange(double start, double end) {
        if (Double.isNaN(start) || Double.isNaN(end)) {
            throw new JSRangeErrorException("NaN is not allowed");
        }
        return PluralRulesData.range(locale, select(start), select(end));
    }
}
