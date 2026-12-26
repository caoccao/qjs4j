/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

import com.caoccao.qjs4j.core.*;

import java.util.*;

import static com.caoccao.qjs4j.core.intl.IntlNumberOptions.*;

/**
 * Intl.NumberFormat constructor and prototype methods.
 */
final class IntlNumberFormatBuiltins {
    private static final String[] COMPACT_DISPLAY_VALUES = {"short", "long"};

    private static final String[] CURRENCY_DISPLAY_VALUES = {"code", "symbol", "narrowSymbol", "name"};

    private static final String[] CURRENCY_SIGN_VALUES = {"standard", "accounting"};

    private static final String[] NUMBER_STYLE_VALUES = {"decimal", "currency", "percent", "unit"};

    private static final String[] SIGN_DISPLAY_VALUES = {"auto", "never", "always", "exceptZero", "negative"};

    private static final String[] UNIT_DISPLAY_VALUES = {"short", "narrow", "long"};

    private IntlNumberFormatBuiltins() {
    }

    static JSValue createNumberFormat(JSContext context, JSObject prototype, JSValue[] args) {
        try {
            IntlFormatOptions.ConstructorLocale constructor = IntlFormatOptions.ConstructorLocale.resolve(context,
                    prototype, args, "NumberFormat");
            if (constructor == null) {
                return JSUndefined.INSTANCE;
            }
            JSValue optionsArgument = JSValue.argumentOrUndefined(args, 1);
            JSObject optionsObject;
            if (JSTypeChecking.isUndefinedOrMissing(optionsArgument)) {
                optionsObject = IntlFormatOptions.emptyOptions(context);
            } else {
                optionsObject = JSTypeConversions.toObject(context, optionsArgument);
                if (optionsObject == null) {
                    return context.throwTypeError("Cannot convert "
                            + JSTypeConversions.toJavaString(context, optionsArgument) + " to object");
                }
            }

            // Option read order must match ECMA-402.
            JSValue matcherError = IntlFormatOptions.localeMatcherError(context, optionsObject, "Intl.NumberFormat");
            if (matcherError != null) {
                return matcherError;
            }

            String numberingSystemOption = IntlFormatOptions.readStringOption(context, optionsObject,
                    JSPropertyKey.NUMBERING_SYSTEM);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!IntlFormatOptions.validateUnicodeType(context, "numberingSystem", numberingSystemOption)) {
                return context.getPendingException();
            }
            if (numberingSystemOption != null) {
                numberingSystemOption = numberingSystemOption.toLowerCase(Locale.ROOT);
            }

            String style = IntlFormatOptions.normalizedStringOption(context, optionsObject, JSPropertyKey.STYLE,
                    "decimal", NUMBER_STYLE_VALUES);
            String currency = IntlFormatOptions.readStringOption(context, optionsObject, JSPropertyKey.CURRENCY);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (currency != null) {
                if (!isWellFormedCurrencyCode(currency)) {
                    return context.throwRangeError("Invalid currency code: " + currency);
                }
                currency = currency.toUpperCase(Locale.ROOT);
            }

            String currencyDisplay = IntlFormatOptions.normalizedStringOption(context, optionsObject,
                    JSPropertyKey.CURRENCY_DISPLAY, "symbol", CURRENCY_DISPLAY_VALUES);
            String currencySign = IntlFormatOptions.normalizedStringOption(context, optionsObject,
                    JSPropertyKey.CURRENCY_SIGN, "standard", CURRENCY_SIGN_VALUES);
            String unit = IntlFormatOptions.readStringOption(context, optionsObject, JSPropertyKey.UNIT);
            String unitDisplay = IntlFormatOptions.normalizedStringOption(context, optionsObject,
                    JSPropertyKey.UNIT_DISPLAY, "short", UNIT_DISPLAY_VALUES);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            if ("currency".equals(style) && currency == null) {
                return context.throwTypeError("Currency code is required with currency style");
            }
            if ("unit".equals(style) && unit == null) {
                return context.throwTypeError("Unit is required with unit style");
            }
            if (unit != null) {
                if (!isWellFormedUnitIdentifier(unit)) {
                    return context.throwRangeError("Invalid unit argument: " + unit);
                }
            }

            DigitOptions digits = DigitOptions.read(context, optionsObject);
            if (digits == null) {
                return JSUndefined.INSTANCE;
            }
            String notation = digits.notation();
            int minimumIntegerDigits = digits.minimumIntegerDigits();
            DigitRange fractionDigits = digits.fractionDigits();

            DigitRange significantDigits = DigitRange.readSignificant(context, optionsObject);
            if (significantDigits == null) {
                return JSUndefined.INSTANCE;
            }

            RoundingOptions rounding = readRoundingOptions(context, optionsObject, true);
            if (rounding == null) {
                return JSUndefined.INSTANCE;
            }

            String compactDisplay = IntlFormatOptions.normalizedStringOption(context, optionsObject,
                    JSPropertyKey.COMPACT_DISPLAY, "short", COMPACT_DISPLAY_VALUES);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            JSValue useGroupingValue = optionsObject.get(JSPropertyKey.USE_GROUPING);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            String useGroupingMode = parseUseGroupingOption(context, useGroupingValue, notation);
            String signDisplay = IntlFormatOptions.normalizedStringOption(context, optionsObject,
                    JSPropertyKey.SIGN_DISPLAY, "auto", SIGN_DISPLAY_VALUES);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            int minimumFractionDefault = 0;
            int maximumFractionDefault = "percent".equals(style) ? 0 : 3;
            if ("currency".equals(style) && "standard".equals(notation)) {
                minimumFractionDefault = CurrencyData.digits(currency);
                maximumFractionDefault = minimumFractionDefault;
            }

            // SetNumberFormatDigitOptions: which of the two kinds of digits are used, or both.
            String roundingPriority = rounding.roundingPriority();
            boolean automatic = "auto".equals(roundingPriority);
            boolean useSignificantDigits = !automatic || significantDigits.specified();
            boolean useFractionDigits = !automatic
                    || !significantDigits.specified() && (fractionDigits.specified() || !"compact".equals(notation));
            if (useSignificantDigits) {
                significantDigits = significantDigits.resolveSignificant();
            }
            if (useFractionDigits) {
                fractionDigits = fractionDigits.resolveFraction(minimumFractionDefault, maximumFractionDefault);
            } else {
                fractionDigits = new DigitRange(0, 0);
            }
            if (!useSignificantDigits && !useFractionDigits) {
                // Compact notation shows integers, but at least two digits.
                useSignificantDigits = true;
                significantDigits = new DigitRange(1, 2);
                roundingPriority = "morePrecision";
            }

            if (rounding.roundingIncrement() != 1) {
                if (useSignificantDigits) {
                    return context.throwTypeError("Invalid roundingIncrement for current rounding settings");
                }
                if (!fractionDigits.minimum().equals(fractionDigits.maximum())) {
                    return context.throwRangeError(
                            "maximumFractionDigits and minimumFractionDigits must be equal when roundingIncrement is used");
                }
            }

            IntlFormatOptions.NumberingLocale numbering = IntlFormatOptions.NumberingLocale
                    .resolve(constructor.locale(), numberingSystemOption);
            JSIntlNumberFormat numberFormat = new JSIntlNumberFormat(context, numbering.locale(), style, currency,
                    useGroupingMode, minimumIntegerDigits, fractionDigits.minimum(), fractionDigits.maximum(),
                    useSignificantDigits, useSignificantDigits ? significantDigits.minimum() : 0,
                    useSignificantDigits ? significantDigits.maximum() : 0, unit, unitDisplay, signDisplay,
                    rounding.roundingMode(), numbering.numberingSystem(), notation,
                    "compact".equals(notation) ? compactDisplay : null, currencyDisplay, currencySign,
                    rounding.roundingIncrement(), roundingPriority, rounding.trailingZeroDisplay());
            return constructor.finish(numberFormat);
        } catch (IllegalArgumentException e) {
            return context.throwRangeError(e.getMessage());
        }
    }

    private static JSValue formatNumberRange(JSContext context, JSValue thisArg, JSValue[] args, boolean toParts) {
        if (!(thisArg instanceof JSIntlNumberFormat numberFormat)) {
            String method = toParts ? "formatRangeToParts" : "formatRange";
            return context.throwTypeError("Intl.NumberFormat.prototype." + method + " called on incompatible receiver");
        }
        JSValue startValue = JSValue.argumentOrUndefined(args, 0);
        JSValue endValue = JSValue.argumentOrUndefined(args, 1);
        if (startValue instanceof JSUndefined || endValue instanceof JSUndefined) {
            return context.throwTypeError("start and end must not be undefined");
        }
        NumberValue start = toNumberValue(context, numberFormat, startValue);
        NumberValue end = start == null ? null : toNumberValue(context, numberFormat, endValue);
        if (end == null) {
            return JSUndefined.INSTANCE;
        }
        if (start.isNaN()) {
            return context.throwRangeError("Invalid start : " + JSCall.describeValue(startValue));
        }
        if (end.isNaN()) {
            return context.throwRangeError("Invalid end : " + JSCall.describeValue(endValue));
        }
        return toParts
                ? numberFormat.formatRangeToParts(context, start, end)
                : new JSString(numberFormat.formatRange(start, end));
    }

    private static boolean isWellFormedCurrencyCode(String currencyCode) {
        if (currencyCode.length() != 3) {
            return false;
        }
        for (int index = 0; index < currencyCode.length(); index++) {
            char character = currencyCode.charAt(index);
            if (!((character >= 'A' && character <= 'Z') || (character >= 'a' && character <= 'z'))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isWellFormedUnitIdentifier(String unitIdentifier) {
        if (!unitIdentifier.equals(unitIdentifier.toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (IntlBuiltins.SANCTIONED_SIMPLE_UNITS.contains(unitIdentifier)) {
            return true;
        }
        String[] parts = unitIdentifier.split("-per-", -1);
        if (parts.length != 2) {
            return false;
        }
        return IntlBuiltins.SANCTIONED_SIMPLE_UNITS.contains(parts[0])
                && IntlBuiltins.SANCTIONED_SIMPLE_UNITS.contains(parts[1]);
    }

    static JSValue numberFormatFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlNumberFormat numberFormat)) {
            return context.throwTypeError("Intl.NumberFormat.prototype.format called on incompatible receiver");
        }
        NumberValue value = toNumberValue(context, numberFormat, JSValue.argumentOrUndefined(args, 0));
        return value == null ? JSUndefined.INSTANCE : new JSString(numberFormat.format(value));
    }

    static JSValue numberFormatFormatGetter(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlNumberFormat numberFormat)) {
            return context.throwTypeError("Intl.NumberFormat.prototype.format called on incompatible receiver");
        }
        return numberFormat.getOrCreateBoundFunction(context, 1, IntlNumberFormatBuiltins::numberFormatFormat);
    }

    static JSValue numberFormatFormatRange(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatNumberRange(context, thisArg, args, false);
    }

    static JSValue numberFormatFormatRangeToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatNumberRange(context, thisArg, args, true);
    }

    static JSValue numberFormatFormatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlNumberFormat numberFormat)) {
            return context.throwTypeError("Intl.NumberFormat.prototype.formatToParts called on incompatible receiver");
        }
        NumberValue value = toNumberValue(context, numberFormat, JSValue.argumentOrUndefined(args, 0));
        return value == null ? JSUndefined.INSTANCE : numberFormat.formatToParts(context, value);
    }

    private static String parseUseGroupingOption(JSContext context, JSValue useGroupingValue, String notation) {
        String defaultValue = "compact".equals(notation) ? "min2" : "auto";
        if (JSTypeChecking.isUndefinedOrMissing(useGroupingValue)) {
            return defaultValue;
        }
        if (useGroupingValue instanceof JSBoolean jsBoolean) {
            if (jsBoolean.value()) {
                return "always";
            }
            return "false";
        }
        if (useGroupingValue instanceof JSNull) {
            return "false";
        }
        if (useGroupingValue instanceof JSString jsString) {
            String value = jsString.value();
            if ("auto".equals(value) || "always".equals(value) || "min2".equals(value)) {
                return value;
            }
            if ("true".equals(value) || "false".equals(value)) {
                return defaultValue;
            }
            if (value.isEmpty()) {
                return "false";
            }
            context.throwRangeError("Invalid option value: " + value);
            return defaultValue;
        }
        if (useGroupingValue instanceof JSNumber jsNumber) {
            double number = jsNumber.value();
            if (number == 0) {
                return "false";
            }
            context.throwRangeError("Invalid option value: " + useGroupingValue);
            return defaultValue;
        }
        boolean booleanValue = JSTypeChecking.isTruthy(useGroupingValue);
        if (!booleanValue) {
            return "false";
        }
        context.throwRangeError("Invalid option value: " + JSTypeConversions.toJavaString(context, useGroupingValue));
        return defaultValue;
    }

    /** ToIntlMathematicalValue; the result is null after an exception. */
    private static NumberValue toNumberValue(JSContext context, JSIntlNumberFormat numberFormat, JSValue value) {
        JSValue primitive = value instanceof JSObject
                ? JSTypeConversions.toPrimitive(context, value, JSTypeConversions.PreferredType.NUMBER)
                : value;
        if (context.hasPendingException()) {
            return null;
        }
        if (primitive instanceof JSBigInt bigInt) {
            return NumberValue.of(bigInt.value());
        }
        if (primitive instanceof JSString string) {
            return numberFormat.toNumberValue(string.value());
        }
        double number = JSTypeConversions.toDouble(context, primitive);
        return context.hasPendingException() ? null : NumberValue.of(number);
    }
}
