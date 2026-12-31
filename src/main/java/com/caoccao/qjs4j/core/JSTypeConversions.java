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
    /** A double holds every integer with so many digits, and so does it hold this power of ten. */
    private static final int MAX_EXACT_DIGITS = 15;
    private static final JSPropertyKey[] NUMBER_METHODS = {JSPropertyKey.VALUE_OF, JSPropertyKey.TO_STRING};
    /**
     * The last string converted to a number and its value. Not volatile: the entry is an immutable record, whose final
     * fields every thread sees fully constructed, and a stale or missed entry only costs a reparse.
     */
    private static NumberStringCacheEntry numberStringCacheEntry;
    private static final double[] POWERS_OF_TEN = {1, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11, 1e12,
            1e13, 1e14, 1e15};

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
            JSValue xPrimitive = toPrimitive(context, x, PreferredType.DEFAULT);
            if (context.hasPendingException()) {
                return false;
            }
            return abstractEquals(context, xPrimitive, y);
        }
        if (isPrimitive(x) && !isPrimitive(y)) {
            JSValue yPrimitive = toPrimitive(context, y, PreferredType.DEFAULT);
            if (context.hasPendingException()) {
                return false;
            }
            return abstractEquals(context, x, yPrimitive);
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

    public static boolean hasDecimalDigits(String string, int index) {
        int length = string.length();
        boolean hasIntegerDigits = false;
        while (index < length && Ascii.isDigit(string.charAt(index))) {
            hasIntegerDigits = true;
            index++;
        }

        boolean hasFractionDigits = false;
        if (index < length && string.charAt(index) == '.') {
            index++;
            while (index < length && Ascii.isDigit(string.charAt(index))) {
                hasFractionDigits = true;
                index++;
            }
        }

        if (!hasIntegerDigits && !hasFractionDigits) {
            return false;
        }

        if (index < length && (string.charAt(index) == 'e' || string.charAt(index) == 'E')) {
            index++;
            if (index < length && (string.charAt(index) == '+' || string.charAt(index) == '-')) {
                index++;
            }
            int exponentStart = index;
            while (index < length && Ascii.isDigit(string.charAt(index))) {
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
    public static boolean isEcmaWhitespace(char character) {
        if (character <= 0x20) {
            return character == ' ' || character == '\t' || character == '\n' || character == '\r' || character == '\f'
                    || character == '\u000B';
        }
        return character == '\u00A0' || character == '\u1680' || (character >= '\u2000' && character <= '\u200A')
                || character == '\u2028' || character == '\u2029' || character == '\u202F' || character == '\u205F'
                || character == '\u3000' || character == '\uFEFF';
    }

    /**
     * Check if a value is primitive.
     */
    public static boolean isPrimitive(JSValue value) {
        return JSTypeChecking.isNullish(value) || value instanceof JSBoolean || value instanceof JSNumber
                || value instanceof JSString || value instanceof JSSymbol || value instanceof JSBigInt;
    }

    /** Strict equality of two values of which the first is neither a number nor a string. */
    private static boolean isSameOther(JSValue x, JSValue y) {
        // Different types
        if (x.getClass() != y.getClass()) {
            return false;
        }

        // Undefined and null
        if (JSTypeChecking.isNullish(x)) {
            return true;
        }

        // Booleans
        if (x instanceof JSBoolean xBoolean && y instanceof JSBoolean yBoolean) {
            return xBoolean == yBoolean;
        }

        // BigInts
        if (x instanceof JSBigInt xBigInt && y instanceof JSBigInt yBigInt) {
            return xBigInt.value().equals(yBigInt.value());
        }

        // Objects (reference equality)
        return x == y;
    }

    private static boolean isValidBigIntDigits(String digits, int radix) {
        for (int i = 0; i < digits.length(); i++) {
            char character = digits.charAt(i);
            boolean valid = switch (radix) {
                case 2 -> character == '0' || character == '1';
                case 8 -> character >= '0' && character <= '7';
                case 10 -> character >= '0' && character <= '9';
                case 16 -> (character >= '0' && character <= '9') || (character >= 'a' && character <= 'f')
                        || (character >= 'A' && character <= 'F');
                default -> false;
            };
            if (!valid) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidDecimalNumberString(String string) {
        int index = 0;
        int length = string.length();

        if (index < length && (string.charAt(index) == '+' || string.charAt(index) == '-')) {
            index++;
        }
        if (index >= length) {
            return false;
        }

        return hasDecimalDigits(string, index);
    }

    public static RelationalComparisonResult lessThanResult(JSContext context, JSValue x, JSValue y) {
        return lessThanResult(context, x, y, true);
    }

    public static RelationalComparisonResult lessThanResult(JSContext context, JSValue x, JSValue y,
            boolean leftFirst) {
        JSValue xPrimitive;
        JSValue yPrimitive;
        if (leftFirst) {
            xPrimitive = toPrimitive(context, x, PreferredType.NUMBER);
            if (context.hasPendingException()) {
                return RelationalComparisonResult.UNDEFINED;
            }
            yPrimitive = toPrimitive(context, y, PreferredType.NUMBER);
        } else {
            yPrimitive = toPrimitive(context, y, PreferredType.NUMBER);
            if (context.hasPendingException()) {
                return RelationalComparisonResult.UNDEFINED;
            }
            xPrimitive = toPrimitive(context, x, PreferredType.NUMBER);
        }
        if (context.hasPendingException()) {
            return RelationalComparisonResult.UNDEFINED;
        }

        if (xPrimitive instanceof JSString xString && yPrimitive instanceof JSString yString) {
            return xString.value().compareTo(yString.value()) < 0
                    ? RelationalComparisonResult.TRUE
                    : RelationalComparisonResult.FALSE;
        }

        if (xPrimitive instanceof JSBigInt xBigInt) {
            if (yPrimitive instanceof JSString yString) {
                JSBigInt yBigInt = tryStringToBigInt(yString.value());
                if (yBigInt == null) {
                    return RelationalComparisonResult.UNDEFINED;
                }
                return xBigInt.value().compareTo(yBigInt.value()) < 0
                        ? RelationalComparisonResult.TRUE
                        : RelationalComparisonResult.FALSE;
            }
            if (yPrimitive instanceof JSBigInt yBigInt) {
                return xBigInt.value().compareTo(yBigInt.value()) < 0
                        ? RelationalComparisonResult.TRUE
                        : RelationalComparisonResult.FALSE;
            }
            double numberY = toDouble(context, yPrimitive);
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

        if (yPrimitive instanceof JSBigInt yBigInt) {
            if (xPrimitive instanceof JSString xString) {
                JSBigInt xBigInt = tryStringToBigInt(xString.value());
                if (xBigInt == null) {
                    return RelationalComparisonResult.UNDEFINED;
                }
                return xBigInt.value().compareTo(yBigInt.value()) < 0
                        ? RelationalComparisonResult.TRUE
                        : RelationalComparisonResult.FALSE;
            }
            double numberX = toDouble(context, xPrimitive);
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

        double numberX = toDouble(context, xPrimitive);
        if (context.hasPendingException()) {
            return RelationalComparisonResult.UNDEFINED;
        }
        double numberY = toDouble(context, yPrimitive);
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

    /**
     * Parse a decimal number whose digits a double holds exactly, which most texts of numbers are. The division by a
     * power of ten rounds only once then, so the result is the closest one.
     *
     * @return the number, or NaN for any other text
     */
    static double parseShortDecimal(String string) {
        int length = string.length();
        if (length == 0 || length > MAX_EXACT_DIGITS) {
            return Double.NaN;
        }
        boolean negative = string.charAt(0) == '-';
        long digits = 0;
        int point = -1;
        for (int i = negative ? 1 : 0; i < length; i++) {
            int digit = string.charAt(i) - '0';
            if (digit >= 0 && digit <= 9) {
                digits = digits * 10 + digit;
            } else if (digit == '.' - '0' && point < 0) {
                point = i;
            } else {
                return Double.NaN;
            }
        }
        if (length - (negative ? 1 : 0) - (point < 0 ? 0 : 1) == 0) {
            return Double.NaN;
        }
        double value = point < 0 ? digits : digits / POWERS_OF_TEN[length - 1 - point];
        return negative ? -value : value;
    }

    private static JSNumber parseStringToNumber(String string) {
        // Trim whitespace using ES spec whitespace definition (includes U+00A0, U+2007, U+202F, etc.)
        string = stripEcmaWhitespace(string);

        if (string.isEmpty()) {
            return JSNumber.of(0.0);
        }

        // Handle special values
        if (string.equals("Infinity") || string.equals("+Infinity")) {
            return JSNumber.of(Double.POSITIVE_INFINITY);
        }
        if (string.equals("-Infinity")) {
            return JSNumber.of(Double.NEGATIVE_INFINITY);
        }

        // Handle hex numbers (0x / 0X)
        if (string.startsWith("0x") || string.startsWith("0X")) {
            return parseRadixLiteral(string.substring(2), 16);
        }

        // Handle binary numbers (0b / 0B) - ES2015
        if (string.startsWith("0b") || string.startsWith("0B")) {
            return parseRadixLiteral(string.substring(2), 2);
        }

        // Handle octal numbers (0o / 0O) - ES2015
        if (string.startsWith("0o") || string.startsWith("0O")) {
            return parseRadixLiteral(string.substring(2), 8);
        }

        // Handle legacy octal (e.g., "010" is NOT octal in ToNumber, it's decimal 10)
        // Per ES spec, ToNumber does not support legacy octal - only 0o/0O prefix.

        if (!isValidDecimalNumberString(string)) {
            return JSNumber.of(Double.NaN);
        }
        return JSNumber.of(Double.parseDouble(string));
    }

    /** ECMA-262 SameValueZero, used by includes and keyed collections. */
    public static boolean sameValueZero(JSValue left, JSValue right) {
        if (left == right) {
            return true;
        }
        if (left instanceof JSNumber leftNumber && right instanceof JSNumber rightNumber) {
            return leftNumber.value() == rightNumber.value()
                    || Double.isNaN(leftNumber.value()) && Double.isNaN(rightNumber.value());
        }
        return strictEquals(left, right);
    }

    public static int skipLeadingWhitespace(String string) {
        int index = 0;
        while (index < string.length() && isEcmaWhitespace(string.charAt(index))) {
            index++;
        }
        return index;
    }

    /**
     * Strict Equality Comparison (===). ES2020 7.2.15
     */
    public static boolean strictEquals(JSValue x, JSValue y) {
        // IEEE 754 equality also handles NaN and the two signs of zero.
        if (x instanceof JSNumber xNumber) {
            return y instanceof JSNumber yNumber && xNumber.value() == yNumber.value();
        }

        // Strings
        if (x instanceof JSString xString) {
            return y instanceof JSString yString && xString.hasSameText(yString);
        }

        return isSameOther(x, y);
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
    private static JSNumber stringToNumber(String string) {
        double decimal = parseShortDecimal(string);
        if (!Double.isNaN(decimal)) {
            return JSNumber.of(decimal);
        }
        NumberStringCacheEntry cachedEntry = numberStringCacheEntry;
        if (cachedEntry != null && cachedEntry.source().equals(string)) {
            return cachedEntry.number();
        }

        JSNumber number = parseStringToNumber(string);
        // Keep the cache bounded to one modest string. Numeric conversion is pure, so sharing the
        // most recent result between contexts is safe; the length guard prevents one conversion
        // from retaining an arbitrarily large source string for the life of the class loader.
        if (string.length() <= MAX_CACHED_NUMBER_STRING_LENGTH) {
            numberStringCacheEntry = new NumberStringCacheEntry(string, number);
        }
        return number;
    }

    /**
     * Strip leading and trailing ECMAScript whitespace from a string.
     */
    private static String stripEcmaWhitespace(String string) {
        int start = skipLeadingWhitespace(string);
        int end = string.length();
        while (end > start && isEcmaWhitespace(string.charAt(end - 1))) {
            end--;
        }
        return (start == 0 && end == string.length()) ? string : string.substring(start, end);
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
        return value instanceof JSBoolean booleanValue ? new JSBigInt(booleanValue.value() ? 1L : 0L) : value;
    }

    /**
     * ToBoolean(argument) ES2020 7.1.2
     */
    public static JSBoolean toBoolean(JSValue value) {
        return value instanceof JSBoolean booleanValue
                ? booleanValue
                : JSBoolean.valueOf(JSTypeChecking.isTruthy(value));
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
        long index;
        if (Double.isNaN(integerIndex)) {
            index = 0;
        } else if (integerIndex < Long.MIN_VALUE) {
            index = Long.MIN_VALUE;
        } else if (integerIndex >= 0x1p63) {
            index = Long.MAX_VALUE;
        } else {
            index = (long) integerIndex;
        }
        return index < 0 || index > NumberPrototype.MAX_SAFE_INTEGER ? -1 : index;
    }

    /**
     * ToInt32 for a primitive double value. Mirrors QuickJS JS_ToInt32Free() bit-level conversion semantics.
     */
    public static int toInt32(double value) {
        int intValue = (int) value;
        if (intValue == value) {
            return intValue;
        }
        // The low bits of the integer are the result. A remainder would be a call into the JVM.
        long longValue = (long) value;
        if (longValue != Long.MAX_VALUE && longValue != Long.MIN_VALUE) {
            return (int) longValue;
        }
        // The number is an integer, or infinite. All of its low bits are zeros if the last one that it stores is above.
        long bits = Double.doubleToRawLongBits(value);
        int shift = Math.getExponent(value) - 52;
        int low = shift < Integer.SIZE ? (int) ((bits & 0xF_FFFF_FFFF_FFFFL | 0x10_0000_0000_0000L) << shift) : 0;
        return bits < 0 ? -low : low;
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
        double doubleValue = number.value();

        // Handle special cases
        if (Double.isNaN(doubleValue)) {
            return 0.0;
        }
        if (doubleValue == 0.0 || Double.isInfinite(doubleValue)) {
            return doubleValue;
        }

        // Truncate towards zero
        return doubleValue > 0 ? Math.floor(doubleValue) : Math.ceil(doubleValue);
    }

    /** ToString for callers that need UTF-16 text rather than a JavaScript string value. */
    public static String toJavaString(JSContext context, JSValue value) {
        return String.valueOf(stringOperand(context, value));
    }

    /**
     * ToLength(argument) ES2020 7.1.22 Converts to integer suitable for array length (0 to 2^53-1)
     */
    public static long toLength(JSContext context, JSValue value) {
        double length = toInteger(context, value);

        if (length <= 0) {
            return 0;
        }

        return (long) Math.min(length, NumberPrototype.MAX_SAFE_INTEGER);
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
        if (value instanceof JSBoolean booleanValue) {
            return JSNumber.of(booleanValue.value() ? 1.0 : 0.0);
        }
        if (value instanceof JSNumber number) {
            return number;
        }
        if (value instanceof JSString string) {
            return stringToNumber(string.value());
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
        if (value instanceof JSObject jsObject) {
            return jsObject;
        }
        if (JSTypeChecking.isNullish(value)) {
            return null;
        }
        if (value instanceof JSString string) {
            return context.createJSStringObject(string);
        }
        if (value instanceof JSNumber number) {
            return context.createJSNumberObject(number);
        }
        if (value instanceof JSBoolean booleanValue) {
            return context.createJSBooleanObject(booleanValue);
        }
        if (value instanceof JSBigInt bigInt) {
            return context.createJSBigIntObject(bigInt);
        }
        if (value instanceof JSSymbol symbol) {
            return context.createJSSymbolObject(symbol);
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
        if (input instanceof JSObject object) {
            // IsHTMLDDA objects emulate undefined - return undefined for ToPrimitive
            if (object.isHTMLDDA()) {
                return JSUndefined.INSTANCE;
            }

            JSValue toPrimitiveMethod = object.get(JSPropertyKey.SYMBOL_TO_PRIMITIVE);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            // GetMethod: undefined and null mean no method; anything else must be callable, a callable proxy included.
            if (!(toPrimitiveMethod instanceof JSUndefined) && !(toPrimitiveMethod instanceof JSNull)) {
                if (!JSTypeChecking.isCallable(toPrimitiveMethod)) {
                    context.throwTypeError(nativeCode || CallOpcodes.convertsNatively(context.getVirtualMachine())
                            ? "'" + JSCall.describeValue(toPrimitiveMethod)
                                    + "' returned for property 'Symbol(Symbol.toPrimitive)' of object '"
                                    + JSCall.describeValue(object) + "' is not a function"
                            : JSCall.describeNotFunction(context, toPrimitiveMethod));
                    return JSUndefined.INSTANCE;
                }

                String hintString = switch (hint) {
                    case STRING -> "string";
                    case NUMBER -> "number";
                    case DEFAULT -> "default";
                };
                JSValue result = callConversion(context, object, toPrimitiveMethod,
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
            return ordinaryToPrimitive(context, object, hint == PreferredType.STRING);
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
    public static int toUint8Clamp(double value) {
        if (Double.isNaN(value)) {
            return 0;
        }
        if (value <= 0) {
            return 0;
        }
        if (value >= 255) {
            return 255;
        }
        return (int) Math.rint(value);
    }

    /**
     * ToUint8Clamp(value) ES operation used by Uint8ClampedArray element writes.
     */
    public static int toUint8Clamp(JSContext context, JSValue value) {
        return toUint8Clamp(toDouble(context, value));
    }

    /** What {@link #toNumber} gives for a string or a number, or {@link JSArray#HOLE} for any other value. */
    public static double toUnboxedNumber(JSValue value) {
        if (value instanceof JSString string) {
            double decimal = parseShortDecimal(string.value());
            return Double.isNaN(decimal) ? stringToNumber(string.value()).value() : decimal;
        }
        return value instanceof JSNumber number ? number.value() : JSArray.HOLE;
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
