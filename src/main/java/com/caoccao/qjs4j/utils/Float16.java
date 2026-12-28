/*
 * Copyright (C) 2019 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.caoccao.qjs4j.utils;

/**
 * <p>
 * The {@code FP16} class is a wrapper and a utility class to manipulate half-precision 16-bit
 * <a href="https://en.wikipedia.org/wiki/Half-precision_floating-point_format">IEEE 754</a> floating point data types
 * (also called fp16 or binary16). A half-precision float can be created from or converted to single-precision floats,
 * and is stored in a short data type.
 *
 * <p>
 * The IEEE 754 standard specifies an fp16 as having the following format:
 * </p>
 * <ul>
 * <li>Sign bit: 1 bit</li>
 * <li>Exponent width: 5 bits</li>
 * <li>Significand: 10 bits</li>
 * </ul>
 *
 * <p>
 * The format is laid out as follows:
 * </p>
 *
 * <pre>
 * 1   11111   1111111111
 * ^   --^--   -----^----
 * sign  |          |_______ significand
 *       |
 *       -- exponent
 * </pre>
 *
 * <p>
 * Half-precision floating points can be useful to save memory and/or bandwidth at the expense of range and precision
 * when compared to single-precision floating points (fp32).
 * </p>
 * <p>
 * To help you decide whether fp16 is the right storage type for you need, please refer to the table below that shows
 * the available precision throughout the range of possible values. The <em>precision</em> column indicates the step
 * size between two consecutive numbers in a specific part of the range.
 * </p>
 *
 * <table summary="Precision of fp16 across the range">
 * <tr>
 * <th>Range start</th>
 * <th>Precision</th>
 * </tr>
 * <tr>
 * <td>0</td>
 * <td>1 &frasl; 16,777,216</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 16,384</td>
 * <td>1 &frasl; 16,777,216</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 8,192</td>
 * <td>1 &frasl; 8,388,608</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 4,096</td>
 * <td>1 &frasl; 4,194,304</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 2,048</td>
 * <td>1 &frasl; 2,097,152</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 1,024</td>
 * <td>1 &frasl; 1,048,576</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 512</td>
 * <td>1 &frasl; 524,288</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 256</td>
 * <td>1 &frasl; 262,144</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 128</td>
 * <td>1 &frasl; 131,072</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 64</td>
 * <td>1 &frasl; 65,536</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 32</td>
 * <td>1 &frasl; 32,768</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 16</td>
 * <td>1 &frasl; 16,384</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 8</td>
 * <td>1 &frasl; 8,192</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 4</td>
 * <td>1 &frasl; 4,096</td>
 * </tr>
 * <tr>
 * <td>1 &frasl; 2</td>
 * <td>1 &frasl; 2,048</td>
 * </tr>
 * <tr>
 * <td>1</td>
 * <td>1 &frasl; 1,024</td>
 * </tr>
 * <tr>
 * <td>2</td>
 * <td>1 &frasl; 512</td>
 * </tr>
 * <tr>
 * <td>4</td>
 * <td>1 &frasl; 256</td>
 * </tr>
 * <tr>
 * <td>8</td>
 * <td>1 &frasl; 128</td>
 * </tr>
 * <tr>
 * <td>16</td>
 * <td>1 &frasl; 64</td>
 * </tr>
 * <tr>
 * <td>32</td>
 * <td>1 &frasl; 32</td>
 * </tr>
 * <tr>
 * <td>64</td>
 * <td>1 &frasl; 16</td>
 * </tr>
 * <tr>
 * <td>128</td>
 * <td>1 &frasl; 8</td>
 * </tr>
 * <tr>
 * <td>256</td>
 * <td>1 &frasl; 4</td>
 * </tr>
 * <tr>
 * <td>512</td>
 * <td>1 &frasl; 2</td>
 * </tr>
 * <tr>
 * <td>1,024</td>
 * <td>1</td>
 * </tr>
 * <tr>
 * <td>2,048</td>
 * <td>2</td>
 * </tr>
 * <tr>
 * <td>4,096</td>
 * <td>4</td>
 * </tr>
 * <tr>
 * <td>8,192</td>
 * <td>8</td>
 * </tr>
 * <tr>
 * <td>16,384</td>
 * <td>16</td>
 * </tr>
 * <tr>
 * <td>32,768</td>
 * <td>32</td>
 * </tr>
 * </table>
 *
 * <p>
 * This table shows that numbers higher than 1024 lose all fractional precision.
 * </p>
 */
public final class Float16 {
    /**
     * Epsilon is the difference between 1.0 and the next value representable by a half-precision floating-point.
     */
    public static final short EPSILON = (short) 0x1400;
    /**
     * The offset of the exponent from the actual value.
     */
    public static final int EXPONENT_BIAS = 15;
    /**
     * The offset to shift by to obtain the exponent bits.
     */
    public static final int EXPONENT_SHIFT = 10;
    /**
     * The bitmask to AND with to obtain exponent and significand bits.
     */
    public static final int EXPONENT_SIGNIFICAND_MASK = 0x7fff;
    private static final float FP32_DENORMAL_FLOAT = Float.intBitsToFloat(Float16.FP32_DENORMAL_MAGIC);
    private static final int FP32_DENORMAL_MAGIC = 126 << 23;
    private static final int FP32_EXPONENT_BIAS = 127;
    private static final int FP32_EXPONENT_SHIFT = 23;
    private static final int FP32_QNAN_MASK = 0x400000;
    private static final int FP32_SHIFTED_EXPONENT_MASK = 0xff;
    private static final int FP32_SIGN_SHIFT = 31;
    private static final int FP32_SIGNIFICAND_MASK = 0x7fffff;
    /**
     * Smallest negative value a half-precision float may have.
     */
    public static final short LOWEST_VALUE = (short) 0xfbff;
    /**
     * Maximum exponent a finite half-precision float may have.
     */
    public static final int MAX_EXPONENT = 15;
    /**
     * Maximum positive finite value a half-precision float may have.
     */
    public static final short MAX_VALUE = (short) 0x7bff;
    /**
     * Minimum exponent a normalized half-precision float may have.
     */
    public static final int MIN_EXPONENT = -14;
    /**
     * Smallest positive normal value a half-precision float may have.
     */
    public static final short MIN_NORMAL = (short) 0x0400;
    /**
     * Smallest positive non-zero value a half-precision float may have.
     */
    public static final short MIN_VALUE = (short) 0x0001;
    /**
     * A Not-a-Number representation of a half-precision float.
     */
    public static final short NaN = (short) 0x7e00;
    /**
     * Negative infinity of type half-precision float.
     */
    public static final short NEGATIVE_INFINITY = (short) 0xfc00;
    /**
     * Negative 0 of type half-precision float.
     */
    public static final short NEGATIVE_ZERO = (short) 0x8000;
    /**
     * Positive infinity of type half-precision float.
     */
    public static final short POSITIVE_INFINITY = (short) 0x7c00;
    /**
     * Positive 0 of type half-precision float.
     */
    public static final short POSITIVE_ZERO = (short) 0x0000;
    /**
     * The bitmask to AND a number shifted by {@link #EXPONENT_SHIFT} right, to obtain exponent bits.
     */
    public static final int SHIFTED_EXPONENT_MASK = 0x1f;
    /**
     * The bitmask to AND a number with to obtain the sign bit.
     */
    public static final int SIGN_MASK = 0x8000;
    /**
     * The offset to shift by to obtain the sign bit.
     */
    public static final int SIGN_SHIFT = 15;
    /**
     * The bitmask to AND a number with to obtain significand bits.
     */
    public static final int SIGNIFICAND_MASK = 0x3ff;
    /**
     * The number of bits used to represent a half-precision float value.
     */
    public static final int SIZE = 16;

    /**
     * Hidden constructor to prevent instantiation.
     */
    private Float16() {
    }

    /**
     * Returns the smallest half-precision float value toward negative infinity greater than or equal to the specified
     * half-precision float value. Special values are handled in the following ways:
     * <ul>
     * <li>If the specified half-precision float is NaN, the result is NaN</li>
     * <li>If the specified half-precision float is infinity (negative or positive), the result is infinity (with the
     * same sign)</li>
     * <li>If the specified half-precision float is zero (negative or positive), the result is zero (with the same
     * sign)</li>
     * </ul>
     *
     * @param half
     *            A half-precision float value
     * @return The smallest half-precision float value toward negative infinity greater than or equal to the specified
     *         half-precision float value
     */
    public static short ceil(short half) {
        return roundDirected(half, true);
    }

    /**
     * <p>
     * Compares the two specified half-precision float values. The following conditions apply during the comparison:
     * </p>
     *
     * <ul>
     * <li>{@link #NaN} is considered by this method to be equal to itself and greater than all other half-precision
     * float values (including {@code #POSITIVE_INFINITY})</li>
     * <li>{@link #POSITIVE_ZERO} is considered by this method to be greater than {@link #NEGATIVE_ZERO}.</li>
     * </ul>
     *
     * @param x
     *            The first half-precision float value to compare.
     * @param y
     *            The second half-precision float value to compare
     * @return The value {@code 0} if {@code x} is numerically equal to {@code y}, a value less than {@code 0} if
     *         {@code x} is numerically less than {@code y}, and a value greater than {@code 0} if {@code x} is
     *         numerically greater than {@code y}
     */
    public static int compare(short x, short y) {
        if (less(x, y)) {
            return -1;
        }
        if (greater(x, y)) {
            return 1;
        }
        // Collapse NaNs, akin to halfToIntBits(), but we want to keep
        // (signed) short value types to preserve the ordering of -0.0
        // and +0.0
        short xBits = isNaN(x) ? NaN : x;
        short yBits = isNaN(y) ? NaN : y;
        return (xBits == yBits ? 0 : (xBits < yBits ? -1 : 1));
    }

    /**
     * Returns true if the two half-precision float values are equal. If either of the values is NaN, the result is
     * false. {@link #POSITIVE_ZERO} and {@link #NEGATIVE_ZERO} are considered equal.
     *
     * @param x
     *            The first half-precision value
     * @param y
     *            The second half-precision value
     * @return True if x is equal to y, false otherwise
     */
    public static boolean equals(short x, short y) {
        if (isNaN(x)) {
            return false;
        }
        if (isNaN(y)) {
            return false;
        }
        return x == y || ((x | y) & EXPONENT_SIGNIFICAND_MASK) == 0;
    }

    private static short extremum(short x, short y, boolean maximum) {
        if (isNaN(x) || isNaN(y)) {
            return NaN;
        }
        if (((x | y) & EXPONENT_SIGNIFICAND_MASK) == 0) {
            return (short) (maximum ? x & y : x | y);
        }
        return (maximum ? orderedValue(x) > orderedValue(y) : orderedValue(x) < orderedValue(y)) ? x : y;
    }

    /**
     * Returns the largest half-precision float value toward positive infinity less than or equal to the specified
     * half-precision float value. Special values are handled in the following ways:
     * <ul>
     * <li>If the specified half-precision float is NaN, the result is NaN</li>
     * <li>If the specified half-precision float is infinity (negative or positive), the result is infinity (with the
     * same sign)</li>
     * <li>If the specified half-precision float is zero (negative or positive), the result is zero (with the same
     * sign)</li>
     * </ul>
     *
     * @param half
     *            A half-precision float value
     * @return The largest half-precision float value toward positive infinity less than or equal to the specified
     *         half-precision float value
     */
    public static short floor(short half) {
        return roundDirected(half, false);
    }

    /**
     * Returns true if the first half-precision float value is greater (larger toward positive infinity) than the second
     * half-precision float value. If either of the values is NaN, the result is false.
     *
     * @param x
     *            The first half-precision value
     * @param y
     *            The second half-precision value
     * @return True if x is greater than y, false otherwise
     */
    public static boolean greater(short x, short y) {
        return !isNaN(x) && !isNaN(y) && orderedValue(x) > orderedValue(y);
    }

    /**
     * Returns true if the first half-precision float value is greater (larger toward positive infinity) than or equal
     * to the second half-precision float value. If either of the values is NaN, the result is false.
     *
     * @param x
     *            The first half-precision value
     * @param y
     *            The second half-precision value
     * @return True if x is greater than y, false otherwise
     */
    public static boolean greaterEquals(short x, short y) {
        return !isNaN(x) && !isNaN(y) && orderedValue(x) >= orderedValue(y);
    }

    /**
     * Returns true if the specified half-precision float value represents infinity, false otherwise.
     *
     * @param half
     *            A half-precision float value
     * @return True if the value is positive infinity or negative infinity, false otherwise
     */
    public static boolean isInfinite(short half) {
        return (half & EXPONENT_SIGNIFICAND_MASK) == POSITIVE_INFINITY;
    }

    /**
     * Returns true if the specified half-precision float value represents a Not-a-Number, false otherwise.
     *
     * @param half
     *            A half-precision float value
     * @return True if the value is a NaN, false otherwise
     */
    public static boolean isNaN(short half) {
        return (half & EXPONENT_SIGNIFICAND_MASK) > POSITIVE_INFINITY;
    }

    /**
     * Returns true if the specified half-precision float value is normalized (does not have a subnormal
     * representation). If the specified value is {@link #POSITIVE_INFINITY}, {@link #NEGATIVE_INFINITY},
     * {@link #POSITIVE_ZERO}, {@link #NEGATIVE_ZERO}, NaN or any subnormal number, this method returns false.
     *
     * @param half
     *            A half-precision float value
     * @return True if the value is normalized, false otherwise
     */
    public static boolean isNormalized(short half) {
        return (half & POSITIVE_INFINITY) != 0 && (half & POSITIVE_INFINITY) != POSITIVE_INFINITY;
    }

    /**
     * Returns true if the first half-precision float value is less (smaller toward negative infinity) than the second
     * half-precision float value. If either of the values is NaN, the result is false.
     *
     * @param x
     *            The first half-precision value
     * @param y
     *            The second half-precision value
     * @return True if x is less than y, false otherwise
     */
    public static boolean less(short x, short y) {
        return !isNaN(x) && !isNaN(y) && orderedValue(x) < orderedValue(y);
    }

    /**
     * Returns true if the first half-precision float value is less (smaller toward negative infinity) than or equal to
     * the second half-precision float value. If either of the values is NaN, the result is false.
     *
     * @param x
     *            The first half-precision value
     * @param y
     *            The second half-precision value
     * @return True if x is less than or equal to y, false otherwise
     */
    public static boolean lessEquals(short x, short y) {
        return !isNaN(x) && !isNaN(y) && orderedValue(x) <= orderedValue(y);
    }

    /**
     * Returns the larger of two half-precision float values (the value closest to positive infinity). Special values
     * are handled in the following ways:
     * <ul>
     * <li>If either value is NaN, the result is NaN</li>
     * <li>{@link #POSITIVE_ZERO} is greater than {@link #NEGATIVE_ZERO}</li>
     * </ul>
     *
     * @param x
     *            The first half-precision value
     * @param y
     *            The second half-precision value
     * @return The larger of the two specified half-precision values
     */
    public static short max(short x, short y) {
        return extremum(x, y, true);
    }

    /**
     * Returns the smaller of two half-precision float values (the value closest to negative infinity). Special values
     * are handled in the following ways:
     * <ul>
     * <li>If either value is NaN, the result is NaN</li>
     * <li>{@link #NEGATIVE_ZERO} is smaller than {@link #POSITIVE_ZERO}</li>
     * </ul>
     *
     * @param x
     *            The first half-precision value
     * @param y
     *            The second half-precision value
     * @return The smaller of the two specified half-precision values
     */
    public static short min(short x, short y) {
        return extremum(x, y, false);
    }

    private static int orderedValue(short value) {
        return value < 0 ? -(value & EXPONENT_SIGNIFICAND_MASK) : value;
    }

    private static short quietNaN(short value) {
        return isNaN(value) ? (short) (value | NaN) : value;
    }

    /**
     * Returns the closest integral half-precision float value to the specified half-precision float value. Special
     * values are handled in the following ways:
     * <ul>
     * <li>If the specified half-precision float is NaN, the result is NaN</li>
     * <li>If the specified half-precision float is infinity (negative or positive), the result is infinity (with the
     * same sign)</li>
     * <li>If the specified half-precision float is zero (negative or positive), the result is zero (with the same
     * sign)</li>
     * </ul>
     *
     * @param half
     *            A half-precision float value
     * @return The value of the specified half-precision float rounded to the nearest half-precision float value
     */
    public static short rint(short half) {
        int bits = half & 0xffff;
        int abs = bits & EXPONENT_SIGNIFICAND_MASK;
        int result = bits;
        if (abs < 0x3c00) {
            result &= SIGN_MASK;
            if (abs > 0x3800) {
                result |= 0x3c00;
            }
        } else if (abs < 0x6400) {
            int roundedBits = 25 - (abs >> 10);
            int mask = (1 << roundedBits) - 1;
            result += ((1 << (roundedBits - 1)) - (~(abs >> roundedBits) & 1));
            result &= ~mask;
        }
        return quietNaN((short) result);
    }

    private static short roundDirected(short value, boolean up) {
        int bits = value & 0xffff;
        int magnitude = bits & EXPONENT_SIGNIFICAND_MASK;
        boolean awayFromZero = (value >= 0) == up;
        if (magnitude < 0x3c00) {
            return (short) ((bits & SIGN_MASK) | (awayFromZero && magnitude != 0 ? 0x3c00 : 0));
        }
        if (magnitude < 0x6400) {
            int fractionMask = (1 << (25 - (magnitude >> 10))) - 1;
            return (short) ((bits + (awayFromZero ? fractionMask : 0)) & ~fractionMask);
        }
        return quietNaN(value);
    }

    /**
     * <p>
     * Converts the specified half-precision float value into a single-precision float value. The following special
     * cases are handled:
     * </p>
     * <ul>
     * <li>If the input is {@link #NaN}, the returned value is {@link Float#NaN}</li>
     * <li>If the input is {@link #POSITIVE_INFINITY} or {@link #NEGATIVE_INFINITY}, the returned value is respectively
     * {@link Float#POSITIVE_INFINITY} or {@link Float#NEGATIVE_INFINITY}</li>
     * <li>If the input is 0 (positive or negative), the returned value is +/-0.0f</li>
     * <li>Otherwise, the returned value is a normalized single-precision float value</li>
     * </ul>
     *
     * @param half
     *            The half-precision float value to convert to single-precision
     * @return A normalized single-precision float value
     */
    public static float toFloat(short half) {
        int bits = half & 0xffff;
        int sign = bits & SIGN_MASK;
        int exponent = (bits >>> EXPONENT_SHIFT) & SHIFTED_EXPONENT_MASK;
        int significand = (bits) & SIGNIFICAND_MASK;
        int outputExponent = 0;
        int outputSignificand = 0;
        if (exponent == 0) { // Denormal or 0
            if (significand != 0) {
                // Convert denorm fp16 into normalized fp32
                float result = Float.intBitsToFloat(FP32_DENORMAL_MAGIC + significand);
                result -= FP32_DENORMAL_FLOAT;
                return sign == 0 ? result : -result;
            }
        } else {
            outputSignificand = significand << 13;
            if (exponent == 0x1f) { // Infinite or NaN
                outputExponent = 0xff;
                if (outputSignificand != 0) { // SNaNs are quieted
                    outputSignificand |= FP32_QNAN_MASK;
                }
            } else {
                outputExponent = exponent - EXPONENT_BIAS + FP32_EXPONENT_BIAS;
            }
        }
        int resultBits = (sign << 16) | (outputExponent << FP32_EXPONENT_SHIFT) | outputSignificand;
        return Float.intBitsToFloat(resultBits);
    }

    /**
     * Converts a double value to half-precision using round-to-nearest-even.
     * <p>
     * We first compute the float-based conversion, then correct with adjacent half candidates using the original double
     * value. This preserves double-precision tie behavior required by TypedArray conversions.
     */
    public static short toHalf(double number) {
        long magnitude = Double.doubleToRawLongBits(number);
        int sign = (int) (magnitude >>> 63);
        magnitude &= 0x7fffffffffffffffL;

        int value;
        if (magnitude > 0x7ff0000000000000L) {
            // Use V8's quiet NaN encoding, also used by the float overload.
            value = NaN;
        } else if (magnitude < 0x3f10000000000000L) {
            // Subnormal fp16 or zero.
            if (magnitude <= 0x3e60000000000000L) {
                value = 0x0000;
            } else {
                int shift = 1051 - (int) (magnitude >>> 52);
                magnitude = (1L << 52) | (magnitude & ((1L << 52) - 1));
                long addend = ((magnitude >>> shift) & 1L) + ((1L << (shift - 1)) - 1);
                value = (int) ((magnitude + addend) >>> shift);
            }
        } else {
            // Normal fp16 or infinity.
            magnitude -= 0x3f00000000000000L;
            long addend = ((magnitude >>> (52 - 10)) & 1L) + ((1L << (52 - 11)) - 1);
            value = (int) ((magnitude + addend) >>> (52 - 10));
            if (value > 0x7c00) {
                value = 0x7c00;
            }
        }
        return (short) (value | (sign << 15));
    }

    /**
     * <p>
     * Converts the specified single-precision float value into a half-precision float value. The following special
     * cases are handled:
     * </p>
     * <ul>
     * <li>If the input is NaN (see {@link Float#isNaN(float)}), the returned value is {@link #NaN}</li>
     * <li>If the input is {@link Float#POSITIVE_INFINITY} or {@link Float#NEGATIVE_INFINITY}, the returned value is
     * respectively {@link #POSITIVE_INFINITY} or {@link #NEGATIVE_INFINITY}</li>
     * <li>If the input is 0 (positive or negative), the returned value is {@link #POSITIVE_ZERO} or
     * {@link #NEGATIVE_ZERO}</li>
     * <li>If the input is a less than {@link #MIN_VALUE}, the returned value is flushed to {@link #POSITIVE_ZERO} or
     * {@link #NEGATIVE_ZERO}</li>
     * <li>If the input is a less than {@link #MIN_NORMAL}, the returned value is a denorm half-precision float</li>
     * <li>Otherwise, the returned value is rounded to the nearest representable half-precision float value</li>
     * </ul>
     *
     * @param number
     *            The single-precision float value to convert to half-precision
     * @return A half-precision float value
     */
    public static short toHalf(float number) {
        int bits = Float.floatToRawIntBits(number);
        int sign = (bits >>> FP32_SIGN_SHIFT);
        int exponent = (bits >>> FP32_EXPONENT_SHIFT) & FP32_SHIFTED_EXPONENT_MASK;
        int significand = (bits) & FP32_SIGNIFICAND_MASK;
        int outputExponent = 0;
        int outputSignificand = 0;
        if (exponent == 0xff) { // Infinite or NaN
            outputExponent = 0x1f;
            outputSignificand = significand != 0 ? 0x200 : 0;
        } else {
            exponent = exponent - FP32_EXPONENT_BIAS + EXPONENT_BIAS;
            if (exponent >= 0x1f) { // Overflow
                outputExponent = 0x1f;
            } else if (exponent <= 0) { // Underflow
                if (exponent < -10) {
                    // The absolute fp32 value is less than MIN_VALUE, flush to +/-0
                } else {
                    // The fp32 value is a normalized float less than MIN_NORMAL,
                    // we convert to a denorm fp16
                    significand = significand | 0x800000;
                    int shift = 14 - exponent;
                    outputSignificand = significand >> shift;
                    int lowBits = significand & ((1 << shift) - 1);
                    int halfway = 1 << (shift - 1);
                    // if above halfway or exactly halfway and outputSignificand is odd
                    if (lowBits + (outputSignificand & 1) > halfway) {
                        // Round to nearest even
                        // Can overflow into exponent bit, which surprisingly is OK.
                        // This increment relies on the +outputSignificand in the return statement below
                        outputSignificand++;
                    }
                }
            } else {
                outputExponent = exponent;
                outputSignificand = significand >> 13;
                // if above halfway or exactly halfway and outputSignificand is odd
                if ((significand & 0x1fff) + (outputSignificand & 0x1) > 0x1000) {
                    // Round to nearest even
                    // Can overflow into exponent bit, which surprisingly is OK.
                    // This increment relies on the +outputSignificand in the return statement below
                    outputSignificand++;
                }
            }
        }
        // The outputSignificand is added here as the +1 increments for outputSignificand above can
        // cause an overflow in the exponent bit which is OK.
        return (short) ((sign << SIGN_SHIFT) | (outputExponent << EXPONENT_SHIFT) + outputSignificand);
    }

    /**
     * <p>
     * Returns a hexadecimal string representation of the specified half-precision float value. If the value is a NaN,
     * the result is <code>"NaN"</code>, otherwise the result follows this format:
     * </p>
     * <ul>
     * <li>If the sign is positive, no sign character appears in the result</li>
     * <li>If the sign is negative, the first character is <code>'-'</code></li>
     * <li>If the value is inifinity, the string is <code>"Infinity"</code></li>
     * <li>If the value is 0, the string is <code>"0x0.0p0"</code></li>
     * <li>If the value has a normalized representation, the exponent and significand are represented in the string in
     * two fields. The significand starts with <code>"0x1."</code> followed by its lowercase hexadecimal representation.
     * Trailing zeroes are removed unless all digits are 0, then a single zero is used. The significand representation
     * is followed by the exponent, represented by <code>"p"</code>, itself followed by a decimal string of the unbiased
     * exponent</li>
     * <li>If the value has a subnormal representation, the significand starts with <code>"0x0."</code> followed by its
     * lowercase hexadecimal representation. Trailing zeroes are removed unless all digits are 0, then a single zero is
     * used. The significand representation is followed by the exponent, represented by <code>"p-14"</code></li>
     * </ul>
     *
     * @param half
     *            A half-precision float value
     * @return A hexadecimal string representation of the specified value
     */
    public static String toHexString(short half) {
        StringBuilder result = new StringBuilder();
        int bits = half & 0xffff;
        int sign = (bits >>> SIGN_SHIFT);
        int exponent = (bits >>> EXPONENT_SHIFT) & SHIFTED_EXPONENT_MASK;
        int significandBits = (bits) & SIGNIFICAND_MASK;
        if (exponent == 0x1f) { // Infinite or NaN
            if (significandBits == 0) {
                if (sign != 0) {
                    result.append('-');
                }
                result.append("Infinity");
            } else {
                result.append("NaN");
            }
        } else {
            if (sign == 1) {
                result.append('-');
            }
            if (exponent == 0) {
                if (significandBits == 0) {
                    result.append("0x0.0p0");
                } else {
                    result.append("0x0.");
                    String significand = Integer.toHexString(significandBits);
                    result.append(significand.replaceFirst("0{2,}$", ""));
                    result.append("p-14");
                }
            } else {
                result.append("0x1.");
                String significand = Integer.toHexString(significandBits);
                result.append(significand.replaceFirst("0{2,}$", ""));
                result.append('p');
                result.append(exponent - EXPONENT_BIAS);
            }
        }
        return result.toString();
    }

    /**
     * Returns the truncated half-precision float value of the specified half-precision float value. Special values are
     * handled in the following ways:
     * <ul>
     * <li>If the specified half-precision float is NaN, the result is NaN</li>
     * <li>If the specified half-precision float is infinity (negative or positive), the result is infinity (with the
     * same sign)</li>
     * <li>If the specified half-precision float is zero (negative or positive), the result is zero (with the same
     * sign)</li>
     * </ul>
     *
     * @param half
     *            A half-precision float value
     * @return The truncated half-precision float value of the specified half-precision float value
     */
    public static short trunc(short half) {
        int bits = half & 0xffff;
        int abs = bits & EXPONENT_SIGNIFICAND_MASK;
        int result = bits;
        if (abs < 0x3c00) {
            result &= SIGN_MASK;
        } else if (abs < 0x6400) {
            abs = 25 - (abs >> 10);
            int mask = (1 << abs) - 1;
            result &= ~mask;
        }
        return (short) result;
    }
}
