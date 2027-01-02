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

package com.caoccao.qjs4j.utils;

import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Double-to-ASCII converter. Implements proper JavaScript number-to-string conversion. Based on QuickJS dtoa.c
 * implementation.
 * <p>
 * Supports JavaScript's Number.prototype methods: - toString() - free format - toFixed(fractionDigits) - fixed decimal
 * notation - toExponential(fractionDigits) - exponential notation - toPrecision(precision) - significant digits
 */
public final class DtoaConverter {

    // 10^22 is the largest exact power of ten in a double. Its odd factor 5^22 fits in 53 bits.
    private static final double[] FIXED_SCALES = {1, 10, 100, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11, 1e12, 1e13,
            1e14, 1e15, 1e16, 1e17, 1e18, 1e19, 1e20, 1e21, 1e22};
    public static final double FIXED_THRESHOLD = 1e21;

    public static final int MAX_DIGITS = 100;
    public static final int MAX_PRECISION = 100;
    /** The longest result of {@link #convert(double)}, as for {@code -0.0000012345678901234567}. */
    public static final int MAX_SHORTEST_LENGTH = ShortestDecimal.MAX_LENGTH;

    /** Append the default Number::toString spelling without an intermediate string for short decimals. */
    public static void append(StringBuilder out, double value) {
        long integer = (long) value;
        if (integer == value && Math.abs(value) <= NumberPrototype.MAX_SAFE_INTEGER) {
            out.append(integer);
        } else if (!appendFraction(out, value)) {
            out.append(formatShortest(value, false));
        }
    }

    /**
     * Below 2^30 the spacing of doubles is less than one millionth. At most one multiple of 10^-6 can round to the
     * input. If it does, dropping its trailing zeros gives the shortest decimal, and even the smallest nonzero result
     * uses fixed notation. The multiplication alone can round to an integer, so check the reverse conversion before
     * writing anything.
     */
    private static boolean appendFraction(StringBuilder out, double value) {
        final int scale = 1_000_000;
        double magnitude = Math.abs(value);
        double scaled = magnitude * scale;
        long digits = (long) scaled;
        if (magnitude >= 0x1p30 || digits != scaled || (double) digits / scale != magnitude) {
            return false;
        }
        if (value < 0) {
            out.append('-');
        }
        out.append(digits / scale).append('.');
        int rest = (int) (digits % scale);
        while (rest != 0) {
            rest *= 10;
            out.append((char) ('0' + rest / scale));
            rest %= scale;
        }
        return true;
    }

    private static void checkFractionDigits(int fractionDigits) {
        if (fractionDigits < 0 || fractionDigits > MAX_DIGITS) {
            throw new JSRangeErrorException("fractionDigits must be between 0 and " + MAX_DIGITS);
        }
    }

    /**
     * Convert a double to string using free format (automatic best representation). This is the default JavaScript
     * toString() behavior.
     */
    public static String convert(double value) {
        // A safe integer has a unique integer spelling and is always printed in fixed notation.
        // Larger integers may round-trip through a shorter decimal than their exact value.
        long integer = (long) value;
        if (integer == value && Math.abs(value) <= NumberPrototype.MAX_SAFE_INTEGER) {
            return formatInteger(integer);
        }
        return formatShortest(value, false);
    }

    /**
     * Convert a double to string with optional minus zero handling.
     *
     * @param value
     *            The value to convert
     * @param showMinusZero
     *            If true, show "-0" for negative zero
     */
    public static String convert(double value, boolean showMinusZero) {
        if (showMinusZero && Double.doubleToRawLongBits(value) == Double.doubleToRawLongBits(-0.0)) {
            return "-0";
        }
        return convert(value);
    }

    /**
     * Convert to exponential notation. Implements Number.prototype.toExponential(fractionDigits).
     *
     * @param value
     *            The value to convert
     * @param fractionDigits
     *            Number of digits after decimal point (0-100)
     * @return The formatted string in exponential notation
     * @throws IllegalArgumentException
     *             if fractionDigits is out of range
     */
    public static String convertExponentialWithFractionDigits(double value, int fractionDigits) {
        checkFractionDigits(fractionDigits);

        // Handle special values
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "Infinity" : "-Infinity";
        }

        return formatExponential(value, fractionDigits);
    }

    /**
     * Convert to exponential notation with automatic precision. Implements Number.prototype.toExponential() with no
     * arguments. Uses the minimum number of significant digits to uniquely represent the value.
     *
     * @param value
     *            The value to convert
     * @return The formatted string in exponential notation
     */
    public static String convertExponentialWithoutFractionDigits(double value) {
        return formatShortest(value, true);
    }

    /**
     * Convert to fixed-point notation. Implements Number.prototype.toFixed(fractionDigits).
     *
     * @param value
     *            The value to convert
     * @param fractionDigits
     *            Number of digits after decimal point (0-100)
     * @return The formatted string in fixed notation
     * @throws JSRangeErrorException
     *             if fractionDigits is out of range
     */
    public static String convertFixed(double value, int fractionDigits) {
        checkFractionDigits(fractionDigits);

        double magnitude = Math.abs(value);
        if (fractionDigits < FIXED_SCALES.length) {
            double scale = FIXED_SCALES[fractionDigits];
            double scaled = magnitude * scale;
            // Below 2^52 every half-integer is representable. Rounding the product to double can land
            // on the midpoint but cannot cross it. In that case recover the exact side with a single
            // fused operation, rounding a true tie away from zero.
            if (scaled < 0x1.0p52) {
                long rounded = (long) scaled;
                double midpoint = rounded + 0.5;
                if (scaled > midpoint || (scaled == midpoint && Math.fma(magnitude, scale, -midpoint) >= 0)) {
                    rounded++;
                }
                return formatFixed(rounded, fractionDigits, value < 0);
            }
        }
        if (!Double.isFinite(value) || magnitude >= FIXED_THRESHOLD) {
            return convert(value);
        }
        // Round the exact binary value, including any error in the original decimal input.
        BigDecimal decimal = new BigDecimal(value).setScale(fractionDigits, RoundingMode.HALF_UP);
        String result = decimal.toPlainString();
        return value < 0 && decimal.signum() == 0 ? "-" + result : result;
    }

    /**
     * Convert a double to string with specified radix (2-36). Uses QuickJS-compatible dtoa algorithm for exact
     * JavaScript compatibility.
     *
     * @param value
     *            The value to convert
     * @param radix
     *            The radix (base) to use for conversion (2-36)
     * @return The string representation in the specified radix
     */
    public static String convertToRadix(double value, int radix) {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "Infinity" : "-Infinity";
        }
        long integer = (long) value;
        if (integer == value && Math.abs(value) <= NumberPrototype.MAX_SAFE_INTEGER) {
            return Long.toString(integer, radix);
        }
        return doubleToRadixString(value, radix);
    }

    /**
     * Convert with specified precision (significant digits). Implements Number.prototype.toPrecision(precision).
     *
     * @param value
     *            The value to convert
     * @param precision
     *            Number of significant digits (1-100)
     * @return The formatted string
     * @throws IllegalArgumentException
     *             if precision is out of range
     */
    public static String convertWithPrecision(double value, int precision) {
        if (precision < 1 || precision > MAX_DIGITS) {
            throw new JSRangeErrorException("precision must be between 1 and " + MAX_DIGITS);
        }

        // Handle special values
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "Infinity" : "-Infinity";
        }

        // Handle zero specially
        if (value == 0.0) {
            StringBuilder result = new StringBuilder("0");
            if (precision > 1) {
                result.append(".");
                for (int i = 1; i < precision; i++) {
                    result.append("0");
                }
            }
            return result.toString();
        }

        // Calculate the exponent (position of the most significant digit)
        int exponent = (int) Math.floor(Math.log10(Math.abs(value)));

        // Use exponential notation if exponent < -6 or exponent >= precision
        if (exponent < -6 || exponent >= precision) {
            // Use exponential notation with (precision - 1) fractional digits
            return formatExponential(value, precision - 1);
        } else {
            // Use fixed notation
            // Round to precision significant digits
            BigDecimal decimal = new BigDecimal(value);
            MathContext mathContext = new MathContext(precision, RoundingMode.HALF_UP);
            decimal = decimal.round(mathContext);

            // Format with exactly precision significant digits
            String string = decimal.toPlainString();

            // Count significant digits and add trailing zeros if needed
            return formatFixedPrecision(string, precision);
        }
    }

    /**
     * A port of V8's {@code DoubleToRadixCString}: fraction digits only up to the precision of the input, rounded half
     * to even with carry, and integer digits beyond 2<sup>53</sup> written as zeros.
     * <p>
     * The QuickJS algorithm this replaces printed {@code (1/3).toString(36)} as {@code 0.bzzzzzzzzzxk} where V8 prints
     * {@code 0.c}, and {@code (1e21).toString(36)} as {@code 5v1j4f4ds7a000} where V8 prints {@code 5v1j4f4ds7c000}.
     *
     * @param value
     *            a finite, non-zero value
     * @param radix
     *            the radix, 2 to 36
     * @return the digits
     */
    private static String doubleToRadixString(double value, int radix) {
        final String chars = "0123456789abcdefghijklmnopqrstuvwxyz";
        boolean negative = value < 0;
        if (negative) {
            value = -value;
        }
        // Split the value into an integer part and a fractional part.
        double integer = Math.floor(value);
        double fraction = value - integer;
        // Fraction digits are computed only up to the input's precision.
        double delta = Math.max(0.5 * (Math.nextUp(value) - value), Double.MIN_VALUE);
        StringBuilder fractionDigits = new StringBuilder();
        if (fraction >= delta) {
            do {
                // Shift up by one digit.
                fraction *= radix;
                delta *= radix;
                int digit = (int) fraction;
                fractionDigits.append(chars.charAt(digit));
                fraction -= digit;
                // Round to even.
                if (fraction > 0.5 || (fraction == 0.5 && (digit & 1) != 0)) {
                    if (fraction + delta > 1) {
                        // Back-trace the digits already written in case of a carry.
                        while (true) {
                            int last = fractionDigits.length() - 1;
                            if (last < 0) {
                                // Carry over into the integer part.
                                integer += 1;
                                break;
                            }
                            char character = fractionDigits.charAt(last);
                            int lastDigit = character > '9' ? character - 'a' + 10 : character - '0';
                            fractionDigits.setLength(last);
                            if (lastDigit + 1 < radix) {
                                fractionDigits.append(chars.charAt(lastDigit + 1));
                                break;
                            }
                        }
                        break;
                    }
                }
            } while (fraction >= delta);
        }
        // Integer digits; the ones a double cannot represent are written as zeros.
        StringBuilder integerDigits = new StringBuilder();
        while (Math.getExponent(integer / radix) > 52) {
            integer /= radix;
            integerDigits.append('0');
        }
        do {
            double remainder = integer % radix;
            integerDigits.append(chars.charAt((int) remainder));
            integer = (integer - remainder) / radix;
        } while (integer > 0);
        StringBuilder result = new StringBuilder(integerDigits.length() + fractionDigits.length() + 2);
        if (negative) {
            result.append('-');
        }
        result.append(integerDigits.reverse());
        if (!fractionDigits.isEmpty()) {
            result.append('.').append(fractionDigits);
        }
        return result.toString();
    }

    /**
     * Format a value in exponential notation.
     */
    private static String formatExponential(double value, int fractionDigits) {
        if (value == 0.0) {
            // Special case for zero
            StringBuilder builder = new StringBuilder("0");
            if (fractionDigits > 0) {
                builder.append('.');
                for (int i = 0; i < fractionDigits; i++) {
                    builder.append('0');
                }
            }
            builder.append("e+0");
            return builder.toString();
        }

        // Use BigDecimal to preserve the exact binary representation of the double
        // Note: Use new BigDecimal(value) instead of BigDecimal.valueOf(value)
        // to preserve the exact binary representation, matching JavaScript behavior.
        BigDecimal decimal = new BigDecimal(value);

        // Calculate the exponent
        int exponent = decimal.precision() - decimal.scale() - 1;

        // Shift to get mantissa with proper decimal places
        BigDecimal mantissa = decimal.scaleByPowerOfTen(-exponent);

        // Round to the desired number of fraction digits
        mantissa = mantissa.setScale(fractionDigits, RoundingMode.HALF_UP);

        // After rounding, mantissa may have carried (e.g., 9.999 -> 10.0).
        // Renormalize: if mantissa >= 10, divide by 10 and increment exponent.
        if (mantissa.abs().compareTo(BigDecimal.TEN) >= 0) {
            mantissa = mantissa.movePointLeft(1).setScale(fractionDigits, RoundingMode.HALF_UP);
            exponent++;
        }

        // Format the result - keep the exact precision as specified by fractionDigits
        String mantissaString = mantissa.toPlainString();

        String result = mantissaString + 'e' + (exponent >= 0 ? '+' : "") + exponent;

        return result;
    }

    private static String formatFixed(long rounded, int fractionDigits, boolean negative) {
        if (fractionDigits == 0) {
            if (negative && rounded == 0) {
                return "-0";
            }
            return formatInteger(negative ? -rounded : rounded);
        }
        return ShortestDecimal.formatFixed(negative, rounded, fractionDigits);
    }

    /**
     * Format a string to have exactly precision significant digits in fixed notation.
     */
    private static String formatFixedPrecision(String string, int precision) {
        // Remove sign for processing
        boolean negative = string.startsWith("-");
        if (negative) {
            string = string.substring(1);
        }

        // Remove decimal point for counting
        String digits = string.replace(".", "");

        // Count leading zeros if any (for numbers like 0.001)
        int leadingZeros = 0;
        for (int i = 0; i < digits.length(); i++) {
            if (digits.charAt(i) != '0') {
                break;
            }
            leadingZeros++;
        }

        // Significant digits are all non-leading-zero digits
        int significantDigits = digits.length() - leadingZeros;

        // Add trailing zeros if we need more significant digits
        int zerosToAdd = precision - significantDigits;
        if (zerosToAdd > 0) {
            StringBuilder result = new StringBuilder(string);
            if (!string.contains(".")) {
                result.append(".");
            }
            for (int i = 0; i < zerosToAdd; i++) {
                result.append("0");
            }
            string = result.toString();
        }

        return negative ? "-" + string : string;
    }

    private static String formatInteger(long integer) {
        return integer == 0 ? "0" : Long.toString(integer);
    }

    private static String formatShortest(double value, boolean exponential) {
        // Handle special values
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "Infinity" : "-Infinity";
        }
        if (value == 0.0) {
            return exponential ? "0e+0" : "0";
        }

        return ShortestDecimal.format(value, exponential);
    }

    /**
     * Get the base-10 exponent of a value.
     */
    private static int getExponent(double value) {
        if (value == 0.0) {
            return 0;
        }
        return (int) Math.floor(Math.log10(Math.abs(value)));
    }
}
