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

package com.caoccao.qjs4j.core.global;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

/** Numeric prefix parsing for the global parseInt and parseFloat functions. */
public final class GlobalNumberParser {
    /** From here on, not every integer has a double of its own. */
    private static final double MAX_EXACT_INTEGER = 0x1p53;

    private GlobalNumberParser() {
    }

    private static int asciiDigitValue(char character) {
        if (character >= '0' && character <= '9') {
            return character - '0';
        }
        if (character >= 'A' && character <= 'Z') {
            return character - 'A' + 10;
        }
        if (character >= 'a' && character <= 'z') {
            return character - 'a' + 10;
        }
        return -1;
    }

    private static boolean isAsciiDigit(char character) {
        return character >= '0' && character <= '9';
    }

    private static boolean isInfinityPrefix(String string, int start) {
        return start + 8 <= string.length() && string.startsWith("Infinity", start);
    }

    public static JSValue numberConversionError(JSContext context, JSValue value) {
        if (value.isSymbol() || value.isSymbolObject()) {
            return context.throwTypeError("Cannot convert a Symbol value to a number");
        }
        if (value.isBigInt() || value.isBigIntObject()) {
            return context.throwTypeError("Cannot convert a BigInt value to a number");
        }
        return null;
    }

    public static JSValue parseFloat(String inputString) {
        int index = JSTypeConversions.skipLeadingWhitespace(inputString);
        if (index >= inputString.length()) {
            return JSNumber.of(Double.NaN);
        }

        int signIndex = index;
        if (inputString.charAt(index) == '+' || inputString.charAt(index) == '-') {
            index++;
        }
        if (isInfinityPrefix(inputString, index)) {
            boolean isNegative = inputString.charAt(signIndex) == '-';
            return JSNumber.of(isNegative ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY);
        }

        int i = skipDigits(inputString, index);
        boolean hasLeadingDigits = i != index;
        boolean hasFractionDigits = false;
        if (i < inputString.length() && inputString.charAt(i) == '.') {
            int fractionStart = i + 1;
            i = skipDigits(inputString, fractionStart);
            hasFractionDigits = i != fractionStart;
        }
        if (!hasLeadingDigits && !hasFractionDigits) {
            return JSNumber.of(Double.NaN);
        }

        if (i < inputString.length() && (inputString.charAt(i) == 'e' || inputString.charAt(i) == 'E')) {
            int exponentMarkerIndex = i;
            i++;
            if (i < inputString.length() && (inputString.charAt(i) == '+' || inputString.charAt(i) == '-')) {
                i++;
            }
            int exponentDigitsStart = i;
            i = skipDigits(inputString, i);
            if (i == exponentDigitsStart) {
                i = exponentMarkerIndex;
            }
        }

        String validNumber = inputString.substring(signIndex, i);
        return JSNumber.of(Double.parseDouble(validNumber));
    }

    public static JSValue parseInt(JSContext context, JSValue[] args, String inputString) {
        // The radix converts, and can throw, whatever the string holds.
        int radix = 0;
        if (args.length > 1 && !(args[1] instanceof JSUndefined)) {
            JSValue radixValue = args[1];
            if (radixValue instanceof JSNumber number) {
                radix = JSTypeConversions.toInt32(number.value());
            } else {
                radixValue = JSTypeConversions.toPrimitiveNatively(context, radixValue,
                        JSTypeConversions.PreferredType.NUMBER);
                JSValue error = context.hasPendingException()
                        ? context.getPendingException()
                        : numberConversionError(context, radixValue);
                if (error != null) {
                    return error;
                }
                radix = JSTypeConversions.toInt32(context, radixValue);
            }
        }

        int index = JSTypeConversions.skipLeadingWhitespace(inputString);
        if (index >= inputString.length() || radix != 0 && (radix < 2 || radix > 36)) {
            return JSNumber.of(Double.NaN);
        }

        int sign = 1;
        if (inputString.charAt(index) == '+') {
            index++;
        } else if (inputString.charAt(index) == '-') {
            sign = -1;
            index++;
        }

        boolean stripPrefix = radix == 0 || radix == 16;
        if (radix == 0) {
            radix = 10;
        }
        if (stripPrefix && index + 1 < inputString.length() && inputString.charAt(index) == '0'
                && (inputString.charAt(index + 1) == 'x' || inputString.charAt(index + 1) == 'X')) {
            index += 2;
            radix = 16;
        }

        int start = index;
        double result = 0.0;
        while (index < inputString.length()) {
            int digit = asciiDigitValue(inputString.charAt(index));
            if (digit < 0 || digit >= radix) {
                break;
            }
            result = result * radix + digit;
            index++;
        }

        if (index == start) {
            return JSNumber.of(Double.NaN);
        }
        if (result >= MAX_EXACT_INTEGER) {
            // Each digit past 2^53 rounded the sum again. The specification asks for the nearest Number in these
            // radices.
            if (radix == 10) {
                result = Double.parseDouble(inputString.substring(start, index));
            } else if (Integer.bitCount(radix) == 1) {
                result = roundBinaryDigits(inputString, start, index, radix);
            }
        }

        return JSNumber.of(sign * result);
    }

    /** The nearest double to digits whose radix is a power of two, with a tie going to the even one. */
    private static double roundBinaryDigits(String text, int start, int end, int radix) {
        int digitBits = Integer.numberOfTrailingZeros(radix);
        long leading = 0;
        int index = start;
        while (index < end && leading < 1L << Long.SIZE - 1 - digitBits) {
            leading = leading << digitBits | asciiDigitValue(text.charAt(index++));
        }
        long exponent = (long) (end - index) * digitBits;
        // The leading digits hold more bits than a double. Of the rest, only whether any is set can break a tie.
        for (; index < end; index++) {
            if (text.charAt(index) != '0') {
                leading |= 1;
                break;
            }
        }
        return Math.scalb((double) leading, (int) Math.min(exponent, 2 * Double.MAX_EXPONENT));
    }

    private static int skipDigits(String text, int start) {
        int index = start;
        while (index < text.length() && isAsciiDigit(text.charAt(index))) {
            index++;
        }
        return index;
    }
}
