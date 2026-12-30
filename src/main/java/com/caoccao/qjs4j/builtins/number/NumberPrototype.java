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

package com.caoccao.qjs4j.builtins.number;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.intl.JSIntlObject;
import com.caoccao.qjs4j.utils.DtoaConverter;

/**
 * Implementation of JavaScript Number.prototype methods. Based on ES2020 Number.prototype specification.
 */
public final class NumberPrototype {
    public static final long MAX_SAFE_INTEGER = 9007199254740991L; // 2^53 - 1

    /**
     * Number.isFinite(value) ES2020 20.1.2.2
     */
    public static JSValue isFinite(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSBoolean.valueOf(
                JSValue.argumentOrUndefined(args, 0) instanceof JSNumber number && Double.isFinite(number.value()));
    }

    public static boolean isInteger(double value) {
        // An infinity less itself is NaN.
        return value - Math.floor(value) == 0;
    }

    /**
     * Number.isInteger(value) ES2020 20.1.2.3
     */
    public static JSValue isInteger(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSBoolean
                .valueOf(JSValue.argumentOrUndefined(args, 0) instanceof JSNumber number && isInteger(number.value()));
    }

    /**
     * Number.isNaN(value) ES2020 20.1.2.4
     */
    public static JSValue isNaN(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSBoolean.valueOf(
                JSValue.argumentOrUndefined(args, 0) instanceof JSNumber number && Double.isNaN(number.value()));
    }

    public static boolean isSafeInteger(double value) {
        return isInteger(value) && Math.abs(value) <= MAX_SAFE_INTEGER;
    }

    /**
     * Number.isSafeInteger(value) ES2020 20.1.2.5
     */
    public static JSValue isSafeInteger(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSBoolean.valueOf(
                JSValue.argumentOrUndefined(args, 0) instanceof JSNumber number && isSafeInteger(number.value()));
    }

    /**
     * Number.parseFloat(string) ES2020 20.1.2.12
     */
    public static JSValue parseFloat(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSGlobalObject.GlobalFunction.parseFloat(context, thisArg, args);
    }

    /**
     * Number.parseInt(string, radix) ES2020 20.1.2.13
     */
    public static JSValue parseInt(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSGlobalObject.GlobalFunction.parseInt(context, thisArg, args);
    }

    /**
     * Number.prototype.toExponential(fractionDigits) ES2020 20.1.3.2
     */
    public static JSValue toExponential(JSContext context, JSValue thisArg, JSValue[] args) {
        JSNumber number = toThisNumber(thisArg);
        if (number == null) {
            return context.throwTypeError("Number.prototype.toExponential requires that 'this' be a Number");
        }
        double value = number.value();
        // Per ES spec: compute f (step 2), check NaN (step 4),
        // check Infinity (step 7), then validate range (step 8)
        boolean hasDigitsArg = args.length > 0 && !args[0].isUndefined();
        double fractionDigitsRaw = hasDigitsArg ? JSTypeConversions.toInteger(context, args[0]) : 0;
        if (Double.isNaN(value)) {
            return new JSString("NaN");
        }
        if (Double.isInfinite(value)) {
            return new JSString(value > 0 ? "Infinity" : "-Infinity");
        }
        if (!hasDigitsArg) {
            return new JSString(DtoaConverter.convertExponentialWithoutFractionDigits(value));
        }
        int fractionDigits = (int) fractionDigitsRaw;
        if (fractionDigits < 0 || fractionDigits > DtoaConverter.MAX_DIGITS) {
            return context.throwRangeError("toExponential() argument must be between 0 and 100");
        }
        return new JSString(DtoaConverter.convertExponentialWithFractionDigits(value, fractionDigits));
    }

    /**
     * Number.prototype.toFixed(fractionDigits) ES2020 20.1.3.3
     */
    public static JSValue toFixed(JSContext context, JSValue thisArg, JSValue[] args) {
        JSNumber number = toThisNumber(thisArg);
        if (number == null) {
            return context.throwTypeError("Number.prototype.toFixed requires that 'this' be a Number");
        }
        double value = number.value();
        int fractionDigits = 0;
        // Get fractionDigits
        if (args.length > 0 && !args[0].isUndefined()) {
            fractionDigits = (int) JSTypeConversions.toInteger(context, args[0]);
        }
        // RangeError if out of bounds [0, 100]
        if (fractionDigits < 0 || fractionDigits > DtoaConverter.MAX_DIGITS) {
            return context.throwRangeError("toFixed() digits argument must be between 0 and 100");
        }
        return new JSString(DtoaConverter.convertFixed(value, fractionDigits));
    }

    /**
     * Number.prototype.toLocaleString() ECMA-402 15.4.1: format through {@code Intl.NumberFormat}, with the default
     * locale and options when none are given. A call without arguments does not fall back to {@code toString()}, which
     * would leave {@code (1234567.891).toLocaleString()} without grouping separators.
     */
    public static JSValue toLocaleString(JSContext context, JSValue thisArg, JSValue[] args) {
        JSNumber number = toThisNumber(thisArg);
        if (number == null) {
            return context.throwTypeError("Number.prototype.toLocaleString requires that 'this' be a Number");
        }
        JSValue numberFormatValue = JSIntlObject.createNumberFormat(context, null, args,
                "Number.prototype.toLocaleString");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return new JSString(((JSIntlNumberFormat) numberFormatValue).format(number.value()));
    }

    /**
     * Number.prototype.toPrecision(precision) ES2020 20.1.3.5
     */
    public static JSValue toPrecision(JSContext context, JSValue thisArg, JSValue[] args) {
        JSNumber number = toThisNumber(thisArg);
        if (number == null) {
            return context.throwTypeError("Number.prototype.toPrecision requires that 'this' be a Number");
        }
        double value = number.value();
        // Per ES spec: if precision is undefined, use toString (step 2)
        if (args.length == 0 || args[0] instanceof JSUndefined) {
            return new JSString(DtoaConverter.convert(value));
        }
        // Compute p (step 3), then check NaN (step 4), Infinity (step 7),
        // then validate range (step 8)
        double precisionRaw = JSTypeConversions.toInteger(context, args[0]);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (Double.isNaN(value)) {
            return new JSString("NaN");
        }
        if (Double.isInfinite(value)) {
            return new JSString(value > 0 ? "Infinity" : "-Infinity");
        }
        int precision = (int) precisionRaw;
        if (precision < 1 || precision > DtoaConverter.MAX_PRECISION) {
            return context.throwRangeError("toPrecision() argument must be between 1 and 100");
        }
        return new JSString(DtoaConverter.convertWithPrecision(value, precision));
    }

    /**
     * Number.prototype.toString(radix) ES2020 20.1.3.6
     */
    public static JSValue toString(JSContext context, JSValue thisArg, JSValue[] args) {
        JSNumber number = toThisNumber(thisArg);
        if (number == null) {
            return context.throwTypeError("Number.prototype.toString requires that 'this' be a Number");
        }
        double value = number.value();
        // Per ES spec: compute radix (step 2-3), validate range (step 4),
        // then handle special values (steps 6+)
        int radix = args.length > 0 && !(args[0] instanceof JSUndefined)
                ? (int) JSTypeConversions.toInteger(context, args[0])
                : 10;
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (radix < 2 || radix > 36) {
            return context.throwRangeError("toString() radix argument must be between 2 and 36");
        }
        if (Double.isNaN(value)) {
            return new JSString("NaN");
        }
        if (Double.isInfinite(value)) {
            return new JSString(value > 0 ? "Infinity" : "-Infinity");
        }
        if (radix == 10) {
            return new JSString(DtoaConverter.convert(value));
        }
        return new JSString(DtoaConverter.convertToRadix(value, radix));
    }

    /**
     * The number of a receiver, or null if it is neither a number nor an object that holds one. These functions run in
     * hot loops, so they do without the calls of an {@code Optional}, which HotSpot would not always compile into the
     * loop.
     */
    private static JSNumber toThisNumber(JSValue receiver) {
        if (receiver instanceof JSNumber number) {
            return number;
        }
        return receiver instanceof JSNumberObject boxed ? boxed.getValue() : null;
    }

    /**
     * Number.prototype.valueOf() ES2020 20.1.3.7
     */
    public static JSValue valueOf(JSContext context, JSValue thisArg, JSValue[] args) {
        JSNumber number = toThisNumber(thisArg);
        return number == null
                ? context.throwTypeError("Number.prototype.valueOf requires that 'this' be a Number")
                : number;
    }
}
