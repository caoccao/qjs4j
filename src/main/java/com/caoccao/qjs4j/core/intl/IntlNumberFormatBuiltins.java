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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.error.BuiltinErrors;

import java.util.*;

import static com.caoccao.qjs4j.core.intl.IntlNumberOptions.*;

/**
 * Intl.NumberFormat constructor and prototype methods.
 */
public final class IntlNumberFormatBuiltins {
    private static final String[] COMPACT_DISPLAY_VALUES = {"short", "long"};

    private static final String[] CURRENCY_DISPLAY_VALUES = {"code", "symbol", "narrowSymbol", "name"};

    private static final String[] CURRENCY_SIGN_VALUES = {"standard", "accounting"};

    private static final String[] NUMBER_STYLE_VALUES = {"decimal", "currency", "percent", "unit"};

    private static final String[] SIGN_DISPLAY_VALUES = {"auto", "never", "always", "exceptZero", "negative"};

    private static final String[] UNIT_DISPLAY_VALUES = {"short", "narrow", "long"};

    private IntlNumberFormatBuiltins() {
    }

    static JSValue createNumberFormat(JSContext context, JSObject prototype, JSValue[] args, String service) {
        IntlFormatOptions.ConstructorLocale constructor = IntlFormatOptions.ConstructorLocale.resolve(context,
                prototype, args, "NumberFormat");
        if (constructor == null) {
            return JSUndefined.INSTANCE;
        }
        IntlOptions options = IntlOptions.coerce(context, JSValue.argumentOrUndefined(args, 1), service);
        if (options == null) {
            return JSUndefined.INSTANCE;
        }

        options.localeMatcher();
        String numberingSystemOption = options.numberingSystem();
        String style = options.choice(JSPropertyKey.STYLE, "decimal", NUMBER_STYLE_VALUES);
        String currency = options.string(JSPropertyKey.CURRENCY);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (currency == null) {
            if ("currency".equals(style)) {
                return context.throwTypeError("Currency code is required with currency style.");
            }
        } else if (!isWellFormedCurrencyCode(currency)) {
            return context.throwRangeError("Invalid currency code : " + currency);
        } else {
            currency = currency.toUpperCase(Locale.ROOT);
        }
        String currencyDisplay = options.choice(JSPropertyKey.CURRENCY_DISPLAY, "symbol", CURRENCY_DISPLAY_VALUES);
        String currencySign = options.choice(JSPropertyKey.CURRENCY_SIGN, "standard", CURRENCY_SIGN_VALUES);
        String unit = options.string(JSPropertyKey.UNIT);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (unit == null) {
            if ("unit".equals(style)) {
                return context.throwTypeError("Invalid unit argument for " + service + "() ''");
            }
        } else if (!isWellFormedUnitIdentifier(unit)) {
            return context.throwRangeError("Invalid unit argument for " + service + "() '" + unit + "'");
        }
        String unitDisplay = options.choice(JSPropertyKey.UNIT_DISPLAY, "short", UNIT_DISPLAY_VALUES);
        String notation = readNotation(options);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        boolean compact = "compact".equals(notation);
        int minimumFractionDefault = 0;
        int maximumFractionDefault = "percent".equals(style) ? 0 : 3;
        if ("currency".equals(style) && "standard".equals(notation)) {
            minimumFractionDefault = CurrencyData.digits(currency);
            maximumFractionDefault = minimumFractionDefault;
        }
        NumberDigits digits = readDigits(options, minimumFractionDefault, maximumFractionDefault, compact);
        if (digits == null) {
            return JSUndefined.INSTANCE;
        }
        String compactDisplay = options.choice(JSPropertyKey.COMPACT_DISPLAY, "short", COMPACT_DISPLAY_VALUES);
        String useGrouping = readUseGrouping(options, compact ? "min2" : "auto");
        String signDisplay = options.choice(JSPropertyKey.SIGN_DISPLAY, "auto", SIGN_DISPLAY_VALUES);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        IntlFormatOptions.NumberingLocale numbering = IntlFormatOptions.NumberingLocale.resolve(constructor.locale(),
                numberingSystemOption);
        RoundingOptions rounding = digits.rounding();
        boolean significant = digits.usesSignificant();
        JSIntlNumberFormat numberFormat = new JSIntlNumberFormat(context, numbering.locale(), style, currency,
                useGrouping, digits.minimumIntegerDigits(), digits.fraction().minimum(), digits.fraction().maximum(),
                significant, significant ? digits.significant().minimum() : 0,
                significant ? digits.significant().maximum() : 0, unit, unitDisplay, signDisplay,
                rounding.roundingMode(), numbering.numberingSystem(), notation, compact ? compactDisplay : null,
                currencyDisplay, currencySign, rounding.roundingIncrement(), rounding.roundingPriority(),
                rounding.trailingZeroDisplay());
        return constructor.finish(numberFormat);
    }

    public static JSValue format(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlNumberFormat numberFormat)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.NumberFormat.prototype.format", thisArg);
        }
        NumberValue value = toNumberValue(context, numberFormat, JSValue.argumentOrUndefined(args, 0));
        return value == null ? JSUndefined.INSTANCE : new JSString(numberFormat.format(value));
    }

    private static JSValue formatNumberRange(JSContext context, JSValue thisArg, JSValue[] args, boolean toParts) {
        if (!(thisArg instanceof JSIntlNumberFormat numberFormat)) {
            String method = toParts ? "formatRangeToParts" : "formatRange";
            return BuiltinErrors.incompatibleReceiver(context, "Intl.NumberFormat.prototype." + method, thisArg);
        }
        JSValue startValue = JSValue.argumentOrUndefined(args, 0);
        JSValue endValue = JSValue.argumentOrUndefined(args, 1);
        if (startValue instanceof JSUndefined) {
            return context.throwTypeError("Invalid start : undefined");
        }
        if (endValue instanceof JSUndefined) {
            return context.throwTypeError("Invalid end : undefined");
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

    public static JSValue formatRange(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatNumberRange(context, thisArg, args, false);
    }

    public static JSValue formatRangeToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatNumberRange(context, thisArg, args, true);
    }

    public static JSValue formatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlNumberFormat numberFormat)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.NumberFormat.prototype.formatToParts", thisArg);
        }
        NumberValue value = toNumberValue(context, numberFormat, JSValue.argumentOrUndefined(args, 0));
        return value == null ? JSUndefined.INSTANCE : numberFormat.formatToParts(context, value);
    }

    public static JSValue getFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject receiver)) {
            return BuiltinErrors.incompatibleReceiver(context, "get Intl.NumberFormat.prototype.format", thisArg);
        }
        JSIntlNumberFormat numberFormat = IntlLegacyConstructor.unwrap(context, receiver, JSIntlNumberFormat.class,
                "NumberFormat");
        if (numberFormat == null) {
            return context.getPendingException();
        }
        return numberFormat.getOrCreateBoundFunction(context, 1, IntlNumberFormatBuiltins::format);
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

    /** GetBooleanOrStringNumberFormatOption for {@code useGrouping}: a strategy, or {@code false} for no grouping. */
    private static String readUseGrouping(IntlOptions options, String fallback) {
        JSContext context = options.context();
        JSValue value = options.read(JSPropertyKey.USE_GROUPING);
        if (context.hasPendingException() || value instanceof JSUndefined) {
            return fallback;
        }
        if (value == JSBoolean.TRUE) {
            return "always";
        }
        if (JSTypeConversions.toBoolean(value) == JSBoolean.FALSE) {
            return "false";
        }
        String text = JSTypeConversions.toJavaString(context, value);
        if (context.hasPendingException()) {
            return null;
        }
        return switch (text) {
            case "true", "false" -> fallback;
            case "min2", "auto", "always" -> text;
            default -> options.rejectValue(JSPropertyKey.USE_GROUPING, JSCall.describeValue(value));
        };
    }

    public static JSValue resolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlNumberFormat.class, "NumberFormat");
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
