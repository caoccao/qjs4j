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

import com.caoccao.qjs4j.core.intl.IntlBuiltins;
import com.caoccao.qjs4j.core.intl.IntlServiceObject;
import com.caoccao.qjs4j.core.intl.NumberValue;
import com.caoccao.qjs4j.core.intl.PluralRulesData;
import com.caoccao.qjs4j.core.intl.RelativeTimePatterns;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Intl.RelativeTimeFormat instance object.
 */
public final class JSIntlRelativeTimeFormat extends IntlServiceObject {
    private static final int MAXIMUM_FRACTION_DIGITS = 3;
    public static final String NAME = "Intl.RelativeTimeFormat";
    /** Where the number is in a pattern. */
    private static final String NUMBER = "{0}";
    private final String numberingSystem;
    private final String numeric;
    private final String style;

    public JSIntlRelativeTimeFormat(JSContext context, Locale locale, String style, String numeric,
            String numberingSystem) {
        super(context, locale);
        this.style = style;
        this.numeric = numeric;
        this.numberingSystem = numberingSystem != null ? numberingSystem : "latn";
    }

    @Override
    protected void defineResolvedOptions(JSObject options) {
        options.createDataProperty(JSPropertyKey.STYLE, new JSString(getStyle()));
        options.createDataProperty(JSPropertyKey.NUMERIC, new JSString(getNumeric()));
        options.createDataProperty(JSPropertyKey.NUMBERING_SYSTEM, new JSString(getNumberingSystem()));
    }

    public String format(double value, String unit) {
        String normalizedUnit = checkArguments(value, unit, "format");
        String name = name(value, normalizedUnit);
        return name != null
                ? name
                : pattern(value, normalizedUnit).replace(NUMBER, numberFormat().format(Math.abs(value)));
    }

    public JSArray formatToParts(JSContext context, double value, String unit) {
        String normalizedUnit = checkArguments(value, unit, "formatToParts");
        JSArray result = context.createJSArray();
        String name = name(value, normalizedUnit);
        String pattern = name != null ? name : pattern(value, normalizedUnit);
        int number = name != null ? -1 : pattern.indexOf(NUMBER);
        if (number < 0) {
            addLiteral(context, result, pattern);
            return result;
        }
        addLiteral(context, result, pattern.substring(0, number));
        JSArray numberParts = numberFormat().formatToParts(context, Math.abs(value));
        for (int index = 0; index < numberParts.getLength(); index++) {
            JSObject part = (JSObject) numberParts.get(index);
            part.createDataProperty(JSPropertyKey.UNIT, new JSString(normalizedUnit));
            result.push(part);
        }
        addLiteral(context, result, pattern.substring(number + NUMBER.length()));
        return result;
    }

    public String getNumberingSystem() {
        return numberingSystem;
    }

    public String getNumeric() {
        return numeric;
    }

    public String getStyle() {
        return style;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /** What the language calls the time, such as "yesterday", if that is asked for. */
    private String name(double value, String unit) {
        return "auto".equals(numeric) ? RelativeTimePatterns.name(locale, style, unit, value) : null;
    }

    private JSIntlNumberFormat numberFormat() {
        return new JSIntlNumberFormat(context, locale, "decimal", null, "auto", 1, 0, MAXIMUM_FRACTION_DIGITS, false, 0,
                null, null, "auto", "halfExpand", numberingSystem);
    }

    /** The pattern for a number. Its plural form is the one of the number as it is written. */
    private String pattern(double value, String unit) {
        BigDecimal number = NumberValue.of(Math.abs(value)).magnitude()
                .setScale(MAXIMUM_FRACTION_DIGITS, RoundingMode.HALF_UP).stripTrailingZeros();
        String plural = PluralRulesData.select(locale, false, number.scale() < 0 ? number.setScale(0) : number, 0);
        return RelativeTimePatterns.pattern(locale, style, unit, value < 0 || isNegativeZero(value), plural);
    }

    private static void addLiteral(JSContext context, JSArray parts, String text) {
        if (!text.isEmpty()) {
            parts.push(IntlBuiltins.createPartObject(context, "literal", text));
        }
    }

    /**
     * Check the arguments of a method in V8's order.
     *
     * @return the unit in its singular form
     */
    private static String checkArguments(double value, String unit, String method) {
        if (!Double.isFinite(value)) {
            throw new JSRangeErrorException(
                    "Value need to be finite number for Intl.RelativeTimeFormat.prototype." + method + "()");
        }
        String normalizedUnit = normalizeUnit(unit);
        if (normalizedUnit == null) {
            throw new JSRangeErrorException(
                    "Invalid unit argument for Intl.RelativeTimeFormat.prototype." + method + "() '" + unit + "'");
        }
        return normalizedUnit;
    }

    private static boolean isNegativeZero(double value) {
        return Double.doubleToRawLongBits(value) == Double.doubleToRawLongBits(-0.0d);
    }

    private static String normalizeUnit(String unit) {
        return switch (unit) {
            case "seconds", "second" -> "second";
            case "minutes", "minute" -> "minute";
            case "hours", "hour" -> "hour";
            case "days", "day" -> "day";
            case "weeks", "week" -> "week";
            case "months", "month" -> "month";
            case "quarters", "quarter" -> "quarter";
            case "years", "year" -> "year";
            default -> null;
        };
    }
}
