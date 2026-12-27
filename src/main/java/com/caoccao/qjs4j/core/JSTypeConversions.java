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

import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.exceptions.*;
import com.caoccao.qjs4j.utils.Ascii;
import com.caoccao.qjs4j.vm.opcode.CallOpcodes;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * JavaScript type conversion operations as defined in ECMAScript specification. Based on QuickJS quickjs.c type
 * conversion implementation.
 * <p>
 * Implements all abstract operations from ES2020: - ToPrimitive - ToBoolean - ToNumber - ToString - ToObject -
 * ToInteger - ToInt32, ToUint32 - ToLength
 */
public final class JSTypeConversions {
    /** V8's TypeError message when ToPrimitive finds no method that gives a primitive. */
    private static final String CANNOT_CONVERT_TO_PRIMITIVE = "Cannot convert object to primitive value";
    private static final int MAX_CACHED_NUMBER_STRING_LENGTH = 256;
    private static final JSPropertyKey[] NUMBER_METHODS = {JSPropertyKey.VALUE_OF, JSPropertyKey.TO_STRING};
    /**
     * The last string converted to a number and its value. Not volatile: the entry is an immutable record, whose final
     * fields every thread sees fully constructed, and a stale or missed entry only costs a reparse.
     */
    private static NumberStringCacheEntry numberStringCacheEntry;

    private static final JSPropertyKey[] STRING_METHODS = {JSPropertyKey.TO_STRING, JSPropertyKey.VALUE_OF};

    /**
     * Abstract Equality Comparison (==). ES2020 7.2.14
     */
    public static boolean abstractEquals(JSContext context, JSValue x, JSValue y) {
        // Same type comparison
        if (x.getClass() == y.getClass()) {
            return strictEquals(x, y);
        }

        // null == undefined
        if ((x.isNull() && y.isUndefined()) || (x.isUndefined() && y.isNull())) {
            return true;
        }

        // ES2024 7.2.13: null and undefined only compare equal to each other
        // (and, in web-compatible hosts, to an IsHTMLDDA object). In particular,
        // an ordinary object must not be coerced when compared with a nullish value.
        if (x.isNullOrUndefined() || y.isNullOrUndefined()) {
            if (x instanceof JSObject xObject && xObject.isHTMLDDA()) {
                return y.isNullOrUndefined();
            }
            if (y instanceof JSObject yObject && yObject.isHTMLDDA()) {
                return x.isNullOrUndefined();
            }
            return false;
        }

        // Number comparison
        if (x.isNumber() && y.isString()) {
            return abstractEquals(context, x, toNumber(context, y));
        }
        if (x.isString() && y.isNumber()) {
            return abstractEquals(context, toNumber(context, x), y);
        }
        if (x.isBigInt() && y.isString()) {
            JSBigInt parsed = stringToBigInt(((JSString) y).value());
            if (parsed == null) {
                return false;
            }
            return strictEquals(x, parsed);
        }
        if (x.isString() && y.isBigInt()) {
            JSBigInt parsed = stringToBigInt(((JSString) x).value());
            if (parsed == null) {
                return false;
            }
            return strictEquals(parsed, y);
        }
        if (x instanceof JSNumber xNumber && y instanceof JSBigInt yBigInt) {
            return numberEqualsBigInt(xNumber.value(), yBigInt.value());
        }
        if (x instanceof JSBigInt xBigInt && y instanceof JSNumber yNumber) {
            return numberEqualsBigInt(yNumber.value(), xBigInt.value());
        }

        // Boolean to number
        if (x.isBoolean()) {
            return abstractEquals(context, toNumber(context, x), y);
        }
        if (y.isBoolean()) {
            return abstractEquals(context, x, toNumber(context, y));
        }

        // Object to primitive conversion (ES2020 7.2.14)
        // If one is object and other is primitive, convert object to primitive
        if (!isPrimitive(x) && isPrimitive(y)) {
            JSValue px = toPrimitive(context, x, PreferredType.DEFAULT);
            if (context.hasPendingException()) {
                return false;
            }
            return abstractEquals(context, px, y);
        }
        if (isPrimitive(x) && !isPrimitive(y)) {
            JSValue py = toPrimitive(context, y, PreferredType.DEFAULT);
            if (context.hasPendingException()) {
                return false;
            }
            return abstractEquals(context, x, py);
        }

        return false;
    }

    /**
     * Call a conversion method: {@code Symbol.toPrimitive}, {@code valueOf} or {@code toString}. A script error that
     * leaves a bytecode method as a Java exception is pending afterwards; an engine defect is not a script error and
     * propagates, so no script can catch it.
     *
     * @return the result; undefined with an exception pending when the call failed
     */
    private static JSValue callConversion(JSContext context, JSObject object, JSValue method, JSValue[] arguments) {
        try {
            return JSCall.call(context, method, object, arguments);
        } catch (RuntimeException failure) {
            context.setPendingException(context.takeRejectionReason(failure));
            return JSUndefined.INSTANCE;
        }
    }

    private static int compareBigIntAndNumber(BigInteger bigInt, double number) {
        if (Double.isNaN(number)) {
            return 1;
        }
        if (number == Double.POSITIVE_INFINITY) {
            return -1;
        }
        if (number == Double.NEGATIVE_INFINITY) {
            return 1;
        }
        return new BigDecimal(bigInt).compareTo(new BigDecimal(number));
    }

    public static boolean hasDecimalDigits(String str, int index) {
        int length = str.length();
        boolean hasIntegerDigits = false;
        while (index < length && Ascii.isDigit(str.charAt(index))) {
            hasIntegerDigits = true;
            index++;
        }

        boolean hasFractionDigits = false;
        if (index < length && str.charAt(index) == '.') {
            index++;
            while (index < length && Ascii.isDigit(str.charAt(index))) {
                hasFractionDigits = true;
                index++;
            }
        }

        if (!hasIntegerDigits && !hasFractionDigits) {
            return false;
        }

        if (index < length && (str.charAt(index) == 'e' || str.charAt(index) == 'E')) {
            index++;
            if (index < length && (str.charAt(index) == '+' || str.charAt(index) == '-')) {
                index++;
            }
            int exponentStart = index;
            while (index < length && Ascii.isDigit(str.charAt(index))) {
                index++;
            }
            if (exponentStart == index) {
                return false;
            }
        }

        return index == length;
    }

    /**
     * Check if a character is ECMAScript whitespace (StrWhiteSpaceChar). Includes all characters from the ES spec's
     * WhiteSpace and LineTerminator productions.
     */
    public static boolean isEcmaWhitespace(char c) {
        if (c <= 0x20) {
            return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == '\u000B';
        }
        return c == '\u00A0' || c == '\u1680' || (c >= '\u2000' && c <= '\u200A') || c == '\u2028' || c == '\u2029'
                || c == '\u202F' || c == '\u205F' || c == '\u3000' || c == '\uFEFF';
    }

    /**
     * Check if a value is primitive.
     */
    public static boolean isPrimitive(JSValue value) {
        return JSTypeChecking.isNullish(value) || value instanceof JSBoolean || value instanceof JSNumber
                || value instanceof JSString || value instanceof JSSymbol || value instanceof JSBigInt;
    }

    private static boolean isValidBigIntDigits(String digits, int radix) {
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            boolean valid = switch (radix) {
                case 2 -> c == '0' || c == '1';
                case 8 -> c >= '0' && c <= '7';
                case 10 -> c >= '0' && c <= '9';
                case 16 -> (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
                default -> false;
            };
            if (!valid) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidDecimalNumberString(String str) {
        int index = 0;
        int length = str.length();

        if (index < length && (str.charAt(index) == '+' || str.charAt(index) == '-')) {
            index++;
        }
        if (index >= length) {
            return false;
        }

        return hasDecimalDigits(str, index);
    }

    public static RelationalComparisonResult lessThanResult(JSContext context, JSValue x, JSValue y) {
        return lessThanResult(context, x, y, true);
    }

    public static RelationalComparisonResult lessThanResult(JSContext context, JSValue x, JSValue y,
            boolean leftFirst) {
        JSValue px;
        JSValue py;
        if (leftFirst) {
            px = toPrimitive(context, x, PreferredType.NUMBER);
            if (context.hasPendingException()) {
                return RelationalComparisonResult.UNDEFINED;
            }
            py = toPrimitive(context, y, PreferredType.NUMBER);
        } else {
            py = toPrimitive(context, y, PreferredType.NUMBER);
            if (context.hasPendingException()) {
                return RelationalComparisonResult.UNDEFINED;
            }
            px = toPrimitive(context, x, PreferredType.NUMBER);
        }
        if (context.hasPendingException()) {
            return RelationalComparisonResult.UNDEFINED;
        }

        if (px instanceof JSString xString && py instanceof JSString yString) {
            return xString.value().compareTo(yString.value()) < 0
                    ? RelationalComparisonResult.TRUE
                    : RelationalComparisonResult.FALSE;
        }

        if (px instanceof JSBigInt xBigInt) {
            if (py instanceof JSString yString) {
                JSBigInt yBigInt = tryStringToBigInt(yString.value());
                if (yBigInt == null) {
                    return RelationalComparisonResult.UNDEFINED;
                }
                return xBigInt.value().compareTo(yBigInt.value()) < 0
                        ? RelationalComparisonResult.TRUE
                        : RelationalComparisonResult.FALSE;
            }
            if (py instanceof JSBigInt yBigInt) {
                return xBigInt.value().compareTo(yBigInt.value()) < 0
                        ? RelationalComparisonResult.TRUE
                        : RelationalComparisonResult.FALSE;
            }
            double numberY = toDouble(context, py);
            if (context.hasPendingException()) {
                return RelationalComparisonResult.UNDEFINED;
            }
            if (Double.isNaN(numberY)) {
                return RelationalComparisonResult.UNDEFINED;
            }
            return compareBigIntAndNumber(xBigInt.value(), numberY) < 0
                    ? RelationalComparisonResult.TRUE
                    : RelationalComparisonResult.FALSE;
        }

        if (py instanceof JSBigInt yBigInt) {
            if (px instanceof JSString xString) {
                JSBigInt xBigInt = tryStringToBigInt(xString.value());
                if (xBigInt == null) {
                    return RelationalComparisonResult.UNDEFINED;
                }
                return xBigInt.value().compareTo(yBigInt.value()) < 0
                        ? RelationalComparisonResult.TRUE
                        : RelationalComparisonResult.FALSE;
            }
            double numberX = toDouble(context, px);
            if (context.hasPendingException()) {
                return RelationalComparisonResult.UNDEFINED;
            }
            if (Double.isNaN(numberX)) {
                return RelationalComparisonResult.UNDEFINED;
            }
            return compareBigIntAndNumber(yBigInt.value(), numberX) > 0
                    ? RelationalComparisonResult.TRUE
                    : RelationalComparisonResult.FALSE;
        }

        double numberX = toDouble(context, px);
        if (context.hasPendingException()) {
            return RelationalComparisonResult.UNDEFINED;
        }
        double numberY = toDouble(context, py);
        if (context.hasPendingException()) {
            return RelationalComparisonResult.UNDEFINED;
        }
        if (Double.isNaN(numberX) || Double.isNaN(numberY)) {
            return RelationalComparisonResult.UNDEFINED;
        }
        return numberX < numberY ? RelationalComparisonResult.TRUE : RelationalComparisonResult.FALSE;
    }

    private static boolean numberEqualsBigInt(double number, BigInteger bigInt) {
        if (Double.isNaN(number) || Double.isInfinite(number)) {
            return false;
        }
        if (Math.rint(number) != number) {
            return false;
        }
        return compareBigIntAndNumber(bigInt, number) == 0;
    }

    /**
     * OrdinaryToPrimitive(O, hint) (ES2024 7.1.1.1): call {@code toString} and {@code valueOf}, in the hint's order,
     * and give the first primitive either returns.
     *
     * @param context
     *            the execution context
     * @param object
     *            the object to convert
     * @param stringHint
     *            true for the string hint, false for the number hint
     * @return the primitive; undefined with an exception pending when a call failed or neither gave a primitive
     */
    public static JSValue ordinaryToPrimitive(JSContext context, JSObject object, boolean stringHint) {
        for (JSPropertyKey methodName : stringHint ? STRING_METHODS : NUMBER_METHODS) {
            JSValue method = object.get(methodName);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (JSTypeChecking.isCallable(method)) {
                JSValue result = callConversion(context, object, method, JSValue.NO_ARGS);
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
                if (isPrimitive(result)) {
                    return result;
                }
            }
        }
        context.throwTypeError(CANNOT_CONVERT_TO_PRIMITIVE);
        return JSUndefined.INSTANCE;
    }

    private static BigInteger parseBigIntegerDigits(String digits, int radix) {
        BigInteger value = BigInteger.ZERO;
        BigInteger radixBigInt = BigInteger.valueOf(radix);
        for (int i = 0; i < digits.length(); i++) {
            int digit = Ascii.digit(digits.charAt(i), radix);
            value = value.multiply(radixBigInt).add(BigInteger.valueOf(digit));
        }
        return value;
    }

    /**
     * Parse a radix literal string (digits after the 0x/0b/0o prefix) into a JSNumber. Handles values that overflow
     * long by using Double.
     */
    private static JSNumber parseRadixLiteral(String digits, int radix) {
        if (digits.isEmpty()) {
            return JSNumber.of(Double.NaN);
        }
        long value = 0L;
        boolean overflow = false;
        for (int i = 0; i < digits.length(); i++) {
            int digit = Ascii.digit(digits.charAt(i), radix);
            if (digit < 0) {
                return JSNumber.of(Double.NaN);
            }
            if (!overflow && value > (Long.MAX_VALUE - digit) / radix) {
                overflow = true;
            }
            if (!overflow) {
                value = value * radix + digit;
            }
        }
        if (!overflow) {
            return JSNumber.of(value);
        }
        return JSNumber.of(parseBigIntegerDigits(digits, radix).doubleValue());
    }

    private static JSNumber parseStringToNumber(String str) {
        // Trim whitespace using ES spec whitespace definition (includes U+00A0, U+2007, U+202F, etc.)
        str = stripEcmaWhitespace(str);

        if (str.isEmpty()) {
            return JSNumber.of(0.0);
        }

        // Handle special values
        if (str.equals("Infinity") || str.equals("+Infinity")) {
            return JSNumber.of(Double.POSITIVE_INFINITY);
        }
        if (str.equals("-Infinity")) {
            return JSNumber.of(Double.NEGATIVE_INFINITY);
        }

        // Handle hex numbers (0x / 0X)
        if (str.startsWith("0x") || str.startsWith("0X")) {
            return parseRadixLiteral(str.substring(2), 16);
        }

        // Handle binary numbers (0b / 0B) - ES2015
        if (str.startsWith("0b") || str.startsWith("0B")) {
            return parseRadixLiteral(str.substring(2), 2);
        }

        // Handle octal numbers (0o / 0O) - ES2015
        if (str.startsWith("0o") || str.startsWith("0O")) {
            return parseRadixLiteral(str.substring(2), 8);
        }

        // Handle legacy octal (e.g., "010" is NOT octal in ToNumber, it's decimal 10)
        // Per ES spec, ToNumber does not support legacy octal - only 0o/0O prefix.

        if (!isValidDecimalNumberString(str)) {
            return JSNumber.of(Double.NaN);
        }
        return JSNumber.of(Double.parseDouble(str));
    }

    /** ECMA-262 SameValueZero, used by includes and keyed collections. */
    public static boolean sameValueZero(JSValue left, JSValue right) {
        if (left == right) {
            return true;
        }
        if (left instanceof JSNumber a && right instanceof JSNumber b) {
            return a.value() == b.value() || Double.isNaN(a.value()) && Double.isNaN(b.value());
        }
        return strictEquals(left, right);
    }

    public static int skipLeadingWhitespace(String str) {
        int index = 0;
        while (index < str.length() && isEcmaWhitespace(str.charAt(index))) {
            index++;
        }
        return index;
    }

    /**
     * Strict Equality Comparison (===). ES2020 7.2.15
     */
    public static boolean strictEquals(JSValue x, JSValue y) {
        // IEEE 754 equality also handles NaN and the two signs of zero.
        if (x instanceof JSNumber xNum) {
            return y instanceof JSNumber yNum && xNum.value() == yNum.value();
        }

        // Different types
        if (x.getClass() != y.getClass()) {
            return false;
        }

        // Undefined and null
        if (JSTypeChecking.isNullish(x)) {
            return true;
        }

        // Strings
        if (x instanceof JSString xStr && y instanceof JSString yStr) {
            return xStr.value().equals(yStr.value());
        }

        // Booleans
        if (x instanceof JSBoolean xBool && y instanceof JSBoolean yBool) {
            return xBool == yBool;
        }

        // BigInts
        if (x instanceof JSBigInt xBigInt && y instanceof JSBigInt yBigInt) {
            return xBigInt.value().equals(yBigInt.value());
        }

        // Objects (reference equality)
        return x == y;
    }

    private static JSValue stringOperand(JSContext context, JSValue value) {
        if (value instanceof JSSymbol) {
            if (context != null) {
                context.throwTypeError("Cannot convert a Symbol value to a string");
            }
            return JSString.EMPTY;
        }
        if (!(value instanceof JSObject) || value.isNullOrUndefined() || value.isBigInt() || value.isBoolean()
                || value.isNumber()) {
            return value;
        }
        JSValue primitive = toPrimitive(context, value, PreferredType.STRING);
        if (context != null && context.hasPendingException()) {
            return JSString.EMPTY;
        }
        return primitive == value ? new JSString("[object Object]") : stringOperand(context, primitive);
    }

    /**
     * Convert string to BigInt following QuickJS JS_StringToBigInt semantics. Empty/whitespace-only strings convert to
     * 0n. Decimal strings allow an optional leading sign. Binary/octal/hex prefixes do not allow a leading sign.
     *
     */
    public static JSBigInt stringToBigInt(String value) {
        String text = value.strip();
        if (text.isEmpty()) {
            return new JSBigInt(BigInteger.ZERO);
        }

        int sign = 1;
        int start = 0;
        boolean hasSign = false;
        char first = text.charAt(0);
        if (first == '+' || first == '-') {
            hasSign = true;
            sign = first == '-' ? -1 : 1;
            start = 1;
            if (start >= text.length()) {
                return null;
            }
        }

        int radix = 10;
        int digitsStart = start;
        if (text.length() - start >= 2 && text.charAt(start) == '0') {
            char prefix = text.charAt(start + 1);
            if (prefix == 'x' || prefix == 'X' || prefix == 'o' || prefix == 'O' || prefix == 'b' || prefix == 'B') {
                if (hasSign) {
                    return null;
                }
                digitsStart = start + 2;
                radix = switch (prefix) {
                    case 'x', 'X' -> 16;
                    case 'o', 'O' -> 8;
                    default -> 2;
                };
            }
        }

        if (digitsStart >= text.length()) {
            return null;
        }
        String digits = text.substring(digitsStart);
        if (!isValidBigIntDigits(digits, radix)) {
            return null;
        }

        BigInteger bigInteger = parseBigIntegerDigits(digits, radix);
        if (sign < 0) {
            bigInteger = bigInteger.negate();
        }
        return new JSBigInt(bigInteger);
    }

    /**
     * Convert string to number following ES2020 rules.
     */
    private static JSNumber stringToNumber(String str) {
        NumberStringCacheEntry cachedEntry = numberStringCacheEntry;
        if (cachedEntry != null && cachedEntry.source().equals(str)) {
            return cachedEntry.number();
        }

        JSNumber number = parseStringToNumber(str);
        // Keep the cache bounded to one modest string. Numeric conversion is pure, so sharing the
        // most recent result between contexts is safe; the length guard prevents one conversion
        // from retaining an arbitrarily large source string for the life of the class loader.
        if (str.length() <= MAX_CACHED_NUMBER_STRING_LENGTH) {
            numberStringCacheEntry = new NumberStringCacheEntry(str, number);
        }
        return number;
    }

    /**
     * Strip leading and trailing ECMAScript whitespace from a string.
     */
    private static String stripEcmaWhitespace(String str) {
        int start = skipLeadingWhitespace(str);
        int end = str.length();
        while (end > start && isEcmaWhitespace(str.charAt(end - 1))) {
            end--;
        }
        return (start == 0 && end == str.length()) ? str : str.substring(start, end);
    }

    /**
     * ToBigInt(value) ES2020 7.1.13 Converts a value to a BigInt.
     */
    public static JSBigInt toBigInt(JSContext context, JSValue value) {
        return toBigInt(context, value, false);
    }

    /**
     * ToBigInt.
     *
     * @param context
     *            the context
     * @param value
     *            the value
     * @param nativeCode
     *            whether V8 converts the value in C++ here, which has an error text of its own
     * @return the big integer, or zero with an exception pending
     */
    public static JSBigInt toBigInt(JSContext context, JSValue value, boolean nativeCode) {
        JSValue primitive = toBigIntPrimitive(context, value, nativeCode);
        if (primitive == null && context != null && context.hasPendingException()) {
            return new JSBigInt(BigInteger.ZERO);
        }
        if (primitive instanceof JSBigInt bigInt) {
            return bigInt;
        }
        if (primitive instanceof JSString stringValue) {
            JSBigInt parsed = stringToBigInt(stringValue.value());
            if (parsed == null) {
                throw new JSSyntaxErrorException("Cannot convert " + stringValue.value() + " to a BigInt");
            }
            return parsed;
        }
        throw new JSTypeErrorException("Cannot convert " + primitive + " to a BigInt");
    }

    /**
     * ToBigInt64(value) Converts a value to BigInt, then truncates to int64 (mod 2^64). Following QuickJS
     * JS_ToBigInt64Free.
     */
    public static long toBigInt64(JSContext context, JSValue value) {
        JSBigInt bigInt = toBigInt(context, value);
        return bigInt.value().longValue(); // longValue() gives the low 64 bits
    }

    /** Resolve object and boolean inputs before applying the caller's BigInt syntax and type error policy. */
    public static JSValue toBigIntPrimitive(JSContext context, JSValue value) {
        return toBigIntPrimitive(context, value, false);
    }

    private static JSValue toBigIntPrimitive(JSContext context, JSValue value, boolean nativeCode) {
        if (value instanceof JSBigIntObject boxed) {
            return boxed.getValue();
        }
        if (value instanceof JSObject object) {
            value = toPrimitive(context, object, PreferredType.NUMBER, nativeCode);
            if (context != null && context.hasPendingException()) {
                return null;
            }
        }
        return value instanceof JSBoolean bool ? new JSBigInt(bool.value() ? 1L : 0L) : value;
    }

    /**
     * ToBoolean(argument) ES2020 7.1.2
     */
    public static JSBoolean toBoolean(JSValue value) {
        return value instanceof JSBoolean bool ? bool : JSBoolean.valueOf(JSTypeChecking.isTruthy(value));
    }

    /** ToNumber for callers performing arithmetic on the result. */
    public static double toDouble(JSContext context, JSValue value) {
        return value instanceof JSNumber number ? number.value() : toNumber(context, value).value();
    }

    /**
     * ToIndex(argument) ES2020 7.1.23 Used for typed array indices
     */
    public static long toIndex(JSContext context, JSValue value) {
        long index = toIndexOrNegative(context, value);
        if (index < 0) {
            throw new JSRangeErrorException("invalid array index");
        }
        return index;
    }

    /**
     * ToIndex for a caller that has its own error for a value out of range.
     *
     * @param context
     *            the context of the running code
     * @param value
     *            the value to convert
     * @return the index; -1 when it is negative or too large; 0 with an exception pending when the conversion failed
     */
    public static long toIndexOrNegative(JSContext context, JSValue value) {
        if (value instanceof JSUndefined) {
            return 0;
        }

        double integerIndex = toInteger(context, value);
        // Following QuickJS JS_ToIndex: saturate to int64 range then check bounds
        long v;
        if (Double.isNaN(integerIndex)) {
            v = 0;
        } else if (integerIndex < Long.MIN_VALUE) {
            v = Long.MIN_VALUE;
        } else if (integerIndex >= 0x1p63) {
            v = Long.MAX_VALUE;
        } else {
            v = (long) integerIndex;
        }
        return v < 0 || v > NumberPrototype.MAX_SAFE_INTEGER ? -1 : v;
    }

    /**
     * ToInt32 for a primitive double value. Mirrors QuickJS JS_ToInt32Free() bit-level conversion semantics.
     */
    public static int toInt32(double d) {
        int intValue = (int) d;
        if (intValue == d) {
            return intValue;
        }
        if (!Double.isFinite(d)) {
            return 0;
        }
        double integer = Math.copySign(Math.floor(Math.abs(d)), d);
        double modulo = integer % 4294967296.0d; // 2^32
        if (modulo < 0.0d) {
            modulo += 4294967296.0d;
        }
        if (modulo >= 2147483648.0d) { // 2^31
            modulo -= 4294967296.0d;
        }
        return (int) modulo;
    }

    /**
     * ToInt32(argument) ES2020 7.1.6
     */
    public static int toInt32(JSContext context, JSValue value) {
        JSNumber number = toNumber(context, value);
        return toInt32(number.value());
    }

    /**
     * ToInteger(argument) ES2020 7.1.20 (ToIntegerOrInfinity)
     */
    public static double toInteger(JSContext context, JSValue value) {
        JSNumber number = toNumber(context, value);
        double d = number.value();

        // Handle special cases
        if (Double.isNaN(d)) {
            return 0.0;
        }
        if (d == 0.0 || Double.isInfinite(d)) {
            return d;
        }

        // Truncate towards zero
        return d > 0 ? Math.floor(d) : Math.ceil(d);
    }

    /** ToString for callers that need UTF-16 text rather than a JavaScript string value. */
    public static String toJavaString(JSContext context, JSValue value) {
        return String.valueOf(stringOperand(context, value));
    }

    /**
     * ToLength(argument) ES2020 7.1.22 Converts to integer suitable for array length (0 to 2^53-1)
     */
    public static long toLength(JSContext context, JSValue value) {
        double len = toInteger(context, value);

        if (len <= 0) {
            return 0;
        }

        return (long) Math.min(len, NumberPrototype.MAX_SAFE_INTEGER);
    }

    /**
     * ToNumber(argument) ES2020 7.1.4
     */
    public static JSNumber toNumber(JSContext context, JSValue value) {
        if (value instanceof JSUndefined) {
            return JSNumber.of(Double.NaN);
        }
        if (value instanceof JSNull) {
            return JSNumber.of(0.0);
        }
        if (value instanceof JSBoolean b) {
            return JSNumber.of(b.value() ? 1.0 : 0.0);
        }
        if (value instanceof JSNumber n) {
            return n;
        }
        if (value instanceof JSString s) {
            return stringToNumber(s.value());
        }
        if (value instanceof JSBigInt) {
            // Per ES spec, ToNumber(BigInt) throws TypeError
            if (context != null) {
                context.throwTypeError("Cannot convert a BigInt value to a number");
            }
            return JSNumber.of(Double.NaN);
        }
        if (value instanceof JSSymbol) {
            if (context != null) {
                context.throwTypeError("Cannot convert a Symbol value to a number");
            }
            return JSNumber.of(Double.NaN);
        }

        // For objects, call ToPrimitive with NUMBER hint
        JSValue primitive = toPrimitive(context, value, PreferredType.NUMBER);
        if (context != null && context.hasPendingException()) {
            return JSNumber.of(Double.NaN);
        }
        if (primitive == value) {
            return JSNumber.of(Double.NaN);
        }
        return toNumber(context, primitive);
    }

    /** Coerces a numeric argument and rejects both primitive and boxed Symbol and BigInt values. */
    public static JSNumber toNumberOrNull(JSContext context, JSValue value) {
        if (value.isSymbol() || value.isSymbolObject()) {
            return context.rejectTypeError("Cannot convert a Symbol value to a number");
        }
        if (value.isBigInt() || value.isBigIntObject()) {
            return context.rejectTypeError("Cannot convert a BigInt value to a number");
        }
        JSNumber number = JSTypeConversions.toNumber(context, value);
        if (context.hasPendingException()) {
            return null;
        }
        return number;
    }

    /**
     * ToObject(argument) ES2024 7.1.18 Converts a value to an Object by auto-boxing primitives. Returns null for
     * null/undefined.
     */
    public static JSObject toObject(JSContext context, JSValue value) {
        if (value instanceof JSObject jsObj) {
            return jsObj;
        }
        if (JSTypeChecking.isNullish(value)) {
            return null;
        }
        if (value instanceof JSString str) {
            return context.createJSStringObject(str);
        }
        if (value instanceof JSNumber num) {
            return context.createJSNumberObject(num);
        }
        if (value instanceof JSBoolean bool) {
            return context.createJSBooleanObject(bool);
        }
        if (value instanceof JSBigInt bigInt) {
            return context.createJSBigIntObject(bigInt);
        }
        if (value instanceof JSSymbol sym) {
            return context.createJSSymbolObject(sym);
        }
        return null;
    }

    /**
     * ToPrimitive(input, preferredType) ES2020 7.1.1
     */
    public static JSValue toPrimitive(JSContext context, JSValue input, PreferredType hint) {
        return toPrimitive(context, input, hint, false);
    }

    private static JSValue toPrimitive(JSContext context, JSValue input, PreferredType hint, boolean nativeCode) {
        // If input is already primitive, return it
        if (isPrimitive(input)) {
            return input;
        }

        // For objects, call ToPrimitive with hint
        if (input instanceof JSObject obj) {
            // IsHTMLDDA objects emulate undefined - return undefined for ToPrimitive
            if (obj.isHTMLDDA()) {
                return JSUndefined.INSTANCE;
            }

            JSValue toPrimitiveMethod = obj.get(JSPropertyKey.SYMBOL_TO_PRIMITIVE);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            // GetMethod: undefined and null mean no method; anything else must be callable, a callable proxy included.
            if (!(toPrimitiveMethod instanceof JSUndefined) && !(toPrimitiveMethod instanceof JSNull)) {
                if (!JSTypeChecking.isCallable(toPrimitiveMethod)) {
                    context.throwTypeError(nativeCode || CallOpcodes.convertsNatively(context.getVirtualMachine())
                            ? "'" + JSCall.describeValue(toPrimitiveMethod)
                                    + "' returned for property 'Symbol(Symbol.toPrimitive)' of object '"
                                    + JSCall.describeValue(obj) + "' is not a function"
                            : JSCall.describeNotFunction(context, toPrimitiveMethod));
                    return JSUndefined.INSTANCE;
                }

                String hintString = switch (hint) {
                    case STRING -> "string";
                    case NUMBER -> "number";
                    case DEFAULT -> "default";
                };
                JSValue result = callConversion(context, obj, toPrimitiveMethod,
                        new JSValue[]{new JSString(hintString)});
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
                if (isPrimitive(result)) {
                    return result;
                }
                context.throwTypeError(CANNOT_CONVERT_TO_PRIMITIVE);
                return JSUndefined.INSTANCE;
            }

            // DEFAULT behaves like NUMBER.
            return ordinaryToPrimitive(context, obj, hint == PreferredType.STRING);
        }

        return input;
    }

    /**
     * ToPrimitive for an argument that a built-in converts in C++ although V8 has not implemented all of it there,
     * which only the error for a {@code Symbol.toPrimitive} that is not callable shows.
     *
     * @return the primitive value; undefined with an exception pending when the conversion failed
     */
    public static JSValue toPrimitiveNatively(JSContext context, JSValue input, PreferredType hint) {
        return toPrimitive(context, input, hint, true);
    }

    /**
     * ToString(argument) ES2020 7.1.17
     */
    public static JSString toString(JSContext context, JSValue value) {
        JSValue operand = stringOperand(context, value);
        if (operand instanceof JSString string) {
            return string;
        }
        return operand instanceof JSNumber number
                ? JSString.ofNumber(number.value())
                : new JSString(String.valueOf(operand));
    }

    /**
     * ToUint16(argument) ES2020 7.1.8
     */
    public static int toUint16(JSContext context, JSValue value) {
        return toInt32(context, value) & 0xFFFF;
    }

    /**
     * ToUint32(argument) ES2020 7.1.7
     */
    public static long toUint32(JSContext context, JSValue value) {
        return Integer.toUnsignedLong(toInt32(context, value));
    }

    /**
     * ToUint8Clamp for a primitive double value. Mirrors QuickJS JS_ToUint8ClampFree() semantics (ties-to-even).
     */
    public static int toUint8Clamp(double d) {
        if (Double.isNaN(d)) {
            return 0;
        }
        if (d <= 0) {
            return 0;
        }
        if (d >= 255) {
            return 255;
        }
        return (int) Math.rint(d);
    }

    /**
     * ToUint8Clamp(value) ES operation used by Uint8ClampedArray element writes.
     */
    public static int toUint8Clamp(JSContext context, JSValue value) {
        return toUint8Clamp(toDouble(context, value));
    }

    private static JSBigInt tryStringToBigInt(String value) {
        return stringToBigInt(value);
    }

    private record NumberStringCacheEntry(String source, JSNumber number) {
    }

    /**
     * Preferred type for ToPrimitive operation.
     */
    public enum PreferredType {
        DEFAULT,
        NUMBER,
        STRING
    }

    public enum RelationalComparisonResult {
        FALSE,
        TRUE,
        UNDEFINED
    }
}
