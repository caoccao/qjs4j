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

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;

/**
 * The shortest decimal that reads back as a double, and of several such decimals the closest one. That is the decimal
 * that Number::toString prints.
 * <p>
 * This is the Schubfach algorithm (Raffaello Giulietti, "The Schubfach way to render doubles"). The decimals with an
 * exponent of {@code k} have a distance of 10<sup>k</sup>. For the largest {@code k} at which this is no more than the
 * width of the rounding interval, the interval holds at least one of them, and at most one decimal with an exponent of
 * {@code k + 1}. Four candidates next to the value therefore contain the result. Multiplying the value and the two
 * bounds of the interval by a power of ten with 128 bits finds them.
 */
final class ShortestDecimal {
    private static final byte[] DIGIT_PAIRS = digitPairs();
    /** A sign, 17 digits, a decimal point, and five zeros after a leading one or an exponent of three digits. */
    static final int MAX_LENGTH = 25;
    private static final int MAX_POWER = 324;
    private static final int MIN_POWER = -292;
    private static final Power[] POWERS = new Power[MAX_POWER - MIN_POWER + 1];
    private static final int PRECISION = 52;

    private ShortestDecimal() {
    }

    private static byte[] digitPairs() {
        byte[] pairs = new byte[200];
        for (int i = 0; i < 100; i++) {
            pairs[2 * i] = (byte) ('0' + i / 10);
            pairs[2 * i + 1] = (byte) ('0' + i % 10);
        }
        return pairs;
    }

    /** The largest integer that is not above log<sub>2</sub>(10<sup>exponent</sup>). */
    private static int floorLog2Pow10(int exponent) {
        return exponent * 1741647 >> 19;
    }

    /** Lay the digits out as Number::toString prescribes. */
    private static String format(boolean negative, long digits, int exponent, boolean exponential) {
        for (int step = 8; step > 0; step >>= 1) {
            // Few values have so many zeros, so this usually costs one division per step.
            long scale = step == 8 ? 100_000_000 : step == 4 ? 10_000 : step == 2 ? 100 : 10;
            while (digits % scale == 0) {
                digits /= scale;
                exponent += step;
            }
        }
        int count = length(digits);
        // The decimal point comes after this many digits.
        int point = count + exponent;
        int start = negative ? 1 : 0;
        byte[] text = new byte[MAX_LENGTH];
        text[0] = '-';
        int end;
        if (exponential || point <= -6 || point > 21) {
            end = start + count;
            if (count > 1) {
                writeDigits(text, ++end, digits);
                text[start] = text[start + 1];
                text[start + 1] = '.';
            } else {
                text[start] = (byte) ('0' + digits);
            }
            int power = Math.abs(point - 1);
            text[end++] = 'e';
            text[end++] = (byte) (point > 0 ? '+' : '-');
            end += length(power);
            writeDigits(text, end, power);
        } else if (point <= 0) {
            end = start + 2 - point + count;
            for (int i = start; i < end - count; i++) {
                text[i] = '0';
            }
            text[start + 1] = '.';
            writeDigits(text, end, digits);
        } else if (point < count) {
            end = start + count + 1;
            writeDigits(text, end, digits);
            for (int i = start; i < start + point; i++) {
                text[i] = text[i + 1];
            }
            text[start + point] = '.';
        } else {
            end = start + point;
            writeDigits(text, start + count, digits);
            for (int i = start + count; i < end; i++) {
                text[i] = '0';
            }
        }
        return new String(text, 0, end, StandardCharsets.ISO_8859_1);
    }

    /**
     * Print a finite double other than zero.
     *
     * @param exponential
     *            whether to use exponential notation where Number::toString would not
     */
    static String format(double value, boolean exponential) {
        long bits = Double.doubleToRawLongBits(value);
        long fraction = bits & (1L << PRECISION) - 1;
        int biased = (int) (bits >>> PRECISION) & 0x7FF;
        // The value is significand * 2^binaryExponent.
        long significand = biased == 0 ? fraction : fraction | 1L << PRECISION;
        int binaryExponent = Math.max(biased, 1) - 1075;
        // The next double below a power of two is only half as far away as the one above.
        boolean narrow = fraction == 0 && biased > 1;
        int decimalExponent = binaryExponent * 1262611 - (narrow ? 524031 : 0) >> 22;
        Power power = power(-decimalExponent);
        int shift = binaryExponent + floorLog2Pow10(-decimalExponent) + 1;
        // Four times the bounds of the rounding interval and the value, in units of 10^decimalExponent. A bound belongs
        // to the
        // interval when the significand is even.
        long odd = significand & 1;
        long lower = power.multiply(4 * significand - (narrow ? 1 : 2) << shift) + odd;
        long middle = power.multiply(4 * significand << shift);
        long upper = power.multiply(4 * significand + 2 << shift) - odd;
        long digits = middle >> 2;
        long tens = digits / 10;
        boolean tensBelow = lower <= 40 * tens;
        boolean tensAbove = 40 * tens + 40 <= upper;
        if (digits >= 10 && tensBelow != tensAbove) {
            digits = tensAbove ? tens + 1 : tens;
            decimalExponent++;
        } else {
            boolean below = lower <= 4 * digits;
            boolean above = 4 * digits + 4 <= upper;
            // With both in reach, take the closer one, and the even one from halfway between them.
            long half = middle - (4 * digits + 2);
            if (below == above ? half > 0 || half == 0 && (digits & 1) != 0 : above) {
                digits++;
            }
        }
        return format(bits < 0, digits, decimalExponent, exponential);
    }

    /**
     * Print a decimal with a fixed number of digits after the point, and one digit in front of it at least. A number
     * below one takes no path of its own: loops over small numbers would otherwise make HotSpot compile them again.
     *
     * @param digits
     *            the decimal without its point, not negative
     * @param fractionDigits
     *            how many of the digits come after the point, at least one
     */
    static String formatFixed(boolean negative, long digits, int fractionDigits) {
        byte[] text = new byte[(negative ? 2 : 1) + Math.max(length(digits), fractionDigits + 1)];
        int end = text.length;
        int left = fractionDigits;
        for (; left > 1; left -= 2) {
            long rest = digits / 100;
            end = writePair(text, end, (int) (digits - rest * 100));
            digits = rest;
        }
        if (left == 1) {
            long rest = digits / 10;
            text[--end] = (byte) ('0' + (digits - rest * 10));
            digits = rest;
        }
        text[--end] = '.';
        writeDigits(text, end, digits);
        if (negative) {
            text[0] = '-';
        }
        return new String(text, StandardCharsets.ISO_8859_1);
    }

    private static int length(long digits) {
        int length = 1;
        for (long limit = 10; length < 18 && digits >= limit; limit *= 10) {
            length++;
        }
        return length;
    }

    /** A script seldom prints numbers of all magnitudes, so compute each power when a number first needs it. */
    private static Power power(int exponent) {
        Power power = POWERS[exponent - MIN_POWER];
        if (power == null) {
            power = Power.of(exponent);
            POWERS[exponent - MIN_POWER] = power;
        }
        return power;
    }

    /** Write the digits of a number so that they end in front of a position. */
    private static void writeDigits(byte[] text, int end, long digits) {
        while (digits >= 100) {
            long rest = digits / 100;
            end = writePair(text, end, (int) (digits - rest * 100));
            digits = rest;
        }
        if (digits >= 10) {
            writePair(text, end, (int) digits);
        } else {
            text[end - 1] = (byte) ('0' + digits);
        }
    }

    private static int writePair(byte[] text, int end, int pair) {
        text[end - 1] = DIGIT_PAIRS[2 * pair + 1];
        text[end - 2] = DIGIT_PAIRS[2 * pair];
        return end - 2;
    }

    /**
     * The first 128 bits of a power of ten, plus one in the last place. Threads can share an instance without
     * synchronization, because its fields are final.
     */
    private record Power(long high, long low) {
        /**
         * Multiply by a number with up to 63 bits and keep the first 64 bits of the product. The last bit is also set
         * when the product has a fraction. The error of the power is too small to reach the second bit of the fraction.
         */
        long multiply(long factor) {
            long low = this.high * factor;
            long sum = low + multiplyHigh(this.low, factor);
            long high = multiplyHigh(this.high, factor) + (Long.compareUnsigned(sum, low) < 0 ? 1 : 0);
            return high | (Long.compareUnsigned(sum, 1) > 0 ? 1 : 0);
        }

        /** The upper half of a product of an unsigned number and one that is not negative. */
        private static long multiplyHigh(long unsigned, long factor) {
            long xHigh = unsigned >>> 32;
            long xLow = unsigned & 0xFFFF_FFFFL;
            long yHigh = factor >>> 32;
            long yLow = factor & 0xFFFF_FFFFL;
            long lowProduct = xLow * yLow;
            long cross1 = xHigh * yLow;
            long cross2 = xLow * yHigh;
            long middle = (lowProduct >>> 32) + (cross1 & 0xFFFF_FFFFL) + (cross2 & 0xFFFF_FFFFL);
            return xHigh * yHigh + (cross1 >>> 32) + (cross2 >>> 32) + (middle >>> 32);
        }

        static Power of(int exponent) {
            BigInteger power = BigInteger.TEN.pow(Math.abs(exponent));
            int length = power.bitLength();
            BigInteger bits = exponent < 0
                    ? BigInteger.ONE.shiftLeft(127 + length).divide(power)
                    : power.shiftLeft(Math.max(128 - length, 0)).shiftRight(Math.max(length - 128, 0));
            bits = bits.add(BigInteger.ONE);
            return new Power(bits.shiftRight(64).longValue(), bits.longValue());
        }
    }
}
