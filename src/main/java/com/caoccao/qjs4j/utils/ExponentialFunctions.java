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

import java.math.BigDecimal;
import java.math.MathContext;

/**
 * Powers and logarithms, correctly rounded: the double nearest to the exact value. ECMAScript leaves the last digits of
 * these functions open. V8 has the correctly rounded ones, where {@link Math} is off by one unit in the last place for
 * some percent of the numbers, so that {@code Math.log2(2 ** 29)} is no integer.
 * <p>
 * Up to three computations of the same value follow each other. A quick one has enough digits unless the exact value is
 * close to the middle between two doubles. Then its error could change the rounding, and one with more digits decides,
 * which computes with sums of two doubles throughout. For less than one number in ten thousand, its error is too large
 * as well, and the value is computed in decimal.
 */
public final class ExponentialFunctions {
    /** The number of digits of the decimal computation. */
    private static final MathContext DIGITS = new MathContext(70);
    /** The relative error within which the more exact power of e is right. */
    private static final double EXP_ERROR = 0x1p-74;
    /** The same for the power less one, which loses some digits to the difference. */
    private static final double EXPM1_ERROR = 0x1p-68;
    private static final BigDecimal LN_10;
    private static final BigDecimal LN_2;
    /** ln 2 in two parts. A sum of the first one's multiples and a quick logarithm's first part is exact. */
    private static final double LN_2_HIGH;
    private static final double LN_2_LOW;
    private static final DoubleDouble LN_2_PARTS;
    /** The same for the logarithms. */
    private static final double LOG_ERROR = 0x1p-80;
    /** The bits of the factor that brings a number close to one. */
    private static final int LOG_FACTOR_BITS = 8;
    /** The negated logarithms of the factors {@code i / 256}, from 128 to 256. */
    private static final double[] LOG_FACTORS_HIGH;
    private static final double[] LOG_FACTORS_LOW;
    private static final DoubleDouble LOG10_E;
    private static final DoubleDouble LOG2_E;
    /** From here on, a power of e is infinite. */
    private static final double MAX_EXPONENT = 710;
    /** Up to here, a power of e is zero. */
    private static final double MIN_EXPONENT = -746;
    /** The bits of a number after the first one that choose the factor which brings it close to one. */
    private static final int QUICK_BITS = 8;
    /** The same for a quick power of e, apart from the error of its exponent. */
    private static final double QUICK_EXP_ERROR = 0x1p-66;
    /** The relative error within which a quick logarithm is right, also after a multiplication. */
    private static final double QUICK_LOG_ERROR = 0x1.8p-68;
    /** The distance between the entries of {@link #QUICK_LOGS}. */
    private static final int QUICK_LOG_SIZE = 4;
    /**
     * For each value of these bits the factor, which is a multiple of 2**-9, and its negated logarithm in two parts.
     */
    private static final double[] QUICK_LOGS;
    /** The exponents of the powers that the quick computation covers. No such power is near the ends of the range. */
    private static final double QUICK_MAX_EXPONENT = 700;
    /** The smallest weight of a bit in the first parts of the logarithms that the quick computation adds. */
    private static final double QUICK_UNIT = 0x1p-42;
    static final int STEP_BITS = 7;
    /** ln 2 / STEPS in two parts. The first is so short that its product with a number of steps is exact. */
    private static final double STEP_HIGH = 0x1.62e42fefcp-8;
    private static final double STEP_LOW = -0x1.c610ca86c3899p-44;
    /** 2**(step / STEPS) for each step as the sum of two doubles, which follow each other. */
    private static final double[] STEP_POWERS;
    /** The powers of e are products of 2**(step / STEPS) and a power whose exponent is at most half a step. */
    private static final int STEPS = 1 << STEP_BITS;
    private static final double STEPS_PER_UNIT = 184.6649652337873;
    /** The number of digits for tables whose entries have two doubles. */
    private static final MathContext TABLE_DIGITS = new MathContext(45);
    private static final DoubleDouble THIRD;
    /** How many bits a number in the middle between two doubles has. */
    private static final int TIE_BITS = 54;
    /** Below this, the next term of the series is less than a quarter of a unit in the last place. */
    private static final double TINY = 0x1p-54;

    static {
        LN_2 = decimalLog(BigDecimal.valueOf(2));
        LN_2_PARTS = DoubleDouble.of(LN_2);
        LN_10 = decimalLog(BigDecimal.TEN);
        LOG2_E = DoubleDouble.of(BigDecimal.ONE.divide(LN_2, DIGITS));
        LOG10_E = DoubleDouble.of(BigDecimal.ONE.divide(LN_10, DIGITS));
        THIRD = DoubleDouble.of(BigDecimal.ONE.divide(BigDecimal.valueOf(3), DIGITS));
        STEP_POWERS = new double[2 * STEPS];
        BigDecimal root = BigDecimal.valueOf(2);
        for (int i = 0; i < STEP_BITS; i++) {
            root = decimalSqrt(root);
        }
        BigDecimal power = BigDecimal.ONE;
        for (int step = 0; step < STEPS; step++) {
            DoubleDouble parts = DoubleDouble.of(power);
            STEP_POWERS[2 * step] = parts.high();
            STEP_POWERS[2 * step + 1] = parts.low();
            power = power.multiply(root, DIGITS);
        }
        int factors = 1 << LOG_FACTOR_BITS - 1;
        LOG_FACTORS_HIGH = new double[factors + 1];
        LOG_FACTORS_LOW = new double[factors + 1];
        BigDecimal logOfFactor = LN_2;
        for (int i = 0; i <= factors; i++) {
            DoubleDouble parts = i == factors ? new DoubleDouble(0, 0) : DoubleDouble.of(logOfFactor);
            LOG_FACTORS_HIGH[i] = parts.high();
            LOG_FACTORS_LOW[i] = parts.low();
            logOfFactor = logOfFactor.subtract(logOfRatio(factors + i));
        }
        LN_2_HIGH = Math.rint(LN_2_PARTS.high() / QUICK_UNIT) * QUICK_UNIT;
        LN_2_LOW = LN_2.subtract(new BigDecimal(LN_2_HIGH)).doubleValue();
        int intervals = 1 << QUICK_BITS;
        QUICK_LOGS = new double[intervals * QUICK_LOG_SIZE];
        for (int i = 0; i < intervals; i++) {
            // The first factor is one, so that a number near one keeps all digits of its difference from one.
            double factor = i == 0 ? 1 : Math.rint(2 * intervals / (1 + (i + 0.5) / intervals)) / (2 * intervals);
            DoubleDouble log = logParts(factor, false);
            double high = -Math.rint(log.high() / QUICK_UNIT) * QUICK_UNIT;
            int entry = i * QUICK_LOG_SIZE;
            QUICK_LOGS[entry] = factor;
            QUICK_LOGS[entry + 1] = high;
            QUICK_LOGS[entry + 2] = -(log.high() + high + log.low());
        }
    }

    private ExponentialFunctions() {
    }

    /** e**x, from the series for a small part of the exponent. */
    static BigDecimal decimalExp(BigDecimal x) {
        int halvings = Math.max(0, Math.getExponent(x.doubleValue())) + 10;
        BigDecimal part = x.divide(BigDecimal.valueOf(2).pow(halvings), DIGITS);
        BigDecimal sum = BigDecimal.ONE;
        BigDecimal term = BigDecimal.ONE;
        // The terms for zero are zero, which has no first digit to tell how small it is.
        for (int i = 1; term.signum() != 0 && term.precision() - term.scale() > -DIGITS.getPrecision(); i++) {
            term = term.multiply(part, DIGITS).divide(BigDecimal.valueOf(i), DIGITS);
            sum = sum.add(term, DIGITS);
        }
        for (int i = 0; i < halvings; i++) {
            sum = sum.multiply(sum, DIGITS);
        }
        return sum;
    }

    /** ln x, from the nearest double and Halley's method, of which each step has three times as many digits. */
    static BigDecimal decimalLog(BigDecimal x) {
        BigDecimal log = new BigDecimal(Math.log(x.doubleValue()));
        for (int i = 0; i < 2; i++) {
            BigDecimal power = decimalExp(log);
            log = log.add(x.subtract(power).multiply(BigDecimal.valueOf(2)).divide(x.add(power), DIGITS), DIGITS);
        }
        return log;
    }

    /** Computed in decimal, where a value that is exactly between two doubles has to go to the even one. */
    static double decimalPow(double x, double y) {
        BigDecimal value = decimalExp(decimalLog(new BigDecimal(x)).multiply(new BigDecimal(y), DIGITS));
        double nearest = value.doubleValue();
        if (Double.isInfinite(nearest)) {
            return nearest;
        }
        double other = value.compareTo(new BigDecimal(nearest)) > 0 ? Math.nextUp(nearest) : Math.nextDown(nearest);
        if (Double.isInfinite(other)) {
            return nearest;
        }
        BigDecimal middle = new BigDecimal(nearest).add(new BigDecimal(other)).divide(BigDecimal.valueOf(2));
        // No other power is as close: the hardest ones are apart by some 2**-120 of the value.
        boolean tie = value.subtract(middle).abs().compareTo(value.movePointLeft(50)) < 0;
        return tie && (Double.doubleToRawLongBits(nearest) & 1) != 0 ? other : nearest;
    }

    /** Square root by Newton iteration, without {@code BigDecimal.sqrt}, which Android added after API 29. */
    static BigDecimal decimalSqrt(BigDecimal value) {
        BigDecimal root = new BigDecimal(Math.sqrt(value.doubleValue()), DIGITS);
        for (int i = 0; i < 4; i++) {
            root = root.add(value.divide(root, DIGITS), DIGITS).divide(BigDecimal.valueOf(2), DIGITS);
        }
        return root;
    }

    /**
     * The power of e.
     *
     * @param x
     *            the exponent
     * @return the double nearest to {@code e**x}
     */
    public static double exp(double x) {
        if (!(x > MIN_EXPONENT && x < MAX_EXPONENT)) {
            return x > 0 ? Double.POSITIVE_INFINITY : x < 0 ? 0 : x;
        }
        if (Math.abs(x) < TINY) {
            return 1;
        }
        double quick = quickPower(x, 0);
        if (!Double.isNaN(quick)) {
            return quick;
        }
        double result = scaledPower(x, 0, EXP_ERROR);
        return Double.isNaN(result) ? decimalExp(new BigDecimal(x)).doubleValue() : result;
    }

    /**
     * The power of e less one, which has all of its digits for a small exponent too.
     *
     * @param x
     *            the exponent
     * @return the double nearest to {@code e**x - 1}
     */
    public static double expm1(double x) {
        if (!(x > -38 && x < MAX_EXPONENT)) {
            return x > 0 ? Double.POSITIVE_INFINITY : x < 0 ? -1 : x;
        }
        if (Math.abs(x) < TINY) {
            return x;
        }
        int steps = steps(x);
        DoubleDouble rest = rest(x, 0, steps);
        DoubleDouble powerLessOne = powerLessOne(rest.high(), rest.low());
        int step = steps & STEPS - 1;
        double stepHigh = STEP_POWERS[2 * step];
        double stepLow = STEP_POWERS[2 * step + 1];
        int exponent = steps >> STEP_BITS;
        // 2**(step / STEPS) * (e**rest - 1) + (2**(step / STEPS) - 2**-exponent)
        DoubleDouble product = powerLessOne.multiply(stepHigh, stepLow);
        DoubleDouble difference = DoubleDouble.exactSum(stepHigh, -Math.scalb(1.0, -exponent));
        DoubleDouble sum = DoubleDouble.exactSum(difference.high(), product.high());
        double rounded = DoubleDouble.sum(sum.high(), sum.low() + (difference.low() + (product.low() + stepLow)))
                .round(EXPM1_ERROR);
        return Double.isNaN(rounded)
                ? decimalExp(new BigDecimal(x)).subtract(BigDecimal.ONE).doubleValue()
                : Math.scalb(rounded, exponent);
    }

    /**
     * The natural logarithm.
     *
     * @param x
     *            the number
     * @return the double nearest to {@code ln x}
     */
    public static double log(double x) {
        if (!(x > 0 && x < Double.POSITIVE_INFINITY)) {
            return logOfOther(x);
        }
        double quick = quickLog(x).round(QUICK_LOG_ERROR);
        if (!Double.isNaN(quick)) {
            return quick;
        }
        double rounded = logParts(x, false).round(LOG_ERROR);
        return Double.isNaN(rounded) ? decimalLog(new BigDecimal(x)).doubleValue() : rounded;
    }

    /**
     * The logarithm to the base 10.
     *
     * @param x
     *            the number
     * @return the double nearest to it, which is an integer for a power of ten
     */
    public static double log10(double x) {
        return logToBase(x, LOG10_E, LN_10);
    }

    /**
     * The natural logarithm of one more than a number, which has all of its digits for a small number too.
     *
     * @param x
     *            the number
     * @return the double nearest to {@code ln(1 + x)}
     */
    public static double log1p(double x) {
        if (!(x > -1 && x < Double.POSITIVE_INFINITY)) {
            return logOfOther(x + 1);
        }
        if (Math.abs(x) < TINY) {
            return x;
        }
        boolean nearOne = Math.abs(x) < 0x1p-8;
        DoubleDouble sum = DoubleDouble.exactSum(1, x);
        double rest = sum.low() / sum.high();
        double quick = (nearOne ? quickLog(x, 0, 0) : quickLog(sum.high()).plus(rest)).round(QUICK_LOG_ERROR);
        if (!Double.isNaN(quick)) {
            return quick;
        }
        double rounded = (nearOne ? logParts(x, true) : logParts(sum.high(), false).plus(rest)).round(LOG_ERROR);
        return Double.isNaN(rounded) ? decimalLog(new BigDecimal(x).add(BigDecimal.ONE)).doubleValue() : rounded;
    }

    /**
     * The logarithm to the base 2.
     *
     * @param x
     *            the number
     * @return the double nearest to it, which is an integer for a power of two
     */
    public static double log2(double x) {
        return logToBase(x, LOG2_E, LN_2);
    }

    /** The logarithm of zero, a negative number, infinity or NaN. */
    private static double logOfOther(double x) {
        return x == 0 ? Double.NEGATIVE_INFINITY : x > 0 ? x : Double.NaN;
    }

    /**
     * {@code ln((number + 1) / number)} with the digits of two doubles, from the series of the inverse hyperbolic
     * tangent.
     */
    private static BigDecimal logOfRatio(int number) {
        BigDecimal divisor = BigDecimal.valueOf(2L * number + 1);
        BigDecimal square = divisor.multiply(divisor);
        BigDecimal power = BigDecimal.valueOf(2).divide(divisor, TABLE_DIGITS);
        BigDecimal sum = power;
        for (int i = 3; power.precision() - power.scale() > -TABLE_DIGITS.getPrecision(); i += 2) {
            power = power.divide(square, TABLE_DIGITS);
            sum = sum.add(power.divide(BigDecimal.valueOf(i), TABLE_DIGITS));
        }
        return sum;
    }

    /**
     * ln x for a positive finite number. It is multiplied by a factor of few bits that makes it almost a power of two,
     * whose logarithm is in a table. What is left comes from the series of {@code ln(1 + x)}, whose first four terms
     * are computed in two parts.
     * <p>
     * All of it is in one method on purpose. The JVM does not inline a method of more than 325 bytes, so the code of
     * callers for all of the functions of {@code Math} stays small enough to be inlined itself.
     *
     * @param x
     *            the number, or the exact {@code x - 1} when it is less than 2**-8
     * @param nearOne
     *            whether it is {@code x - 1}
     */
    private static DoubleDouble logParts(double x, boolean nearOne) {
        int exponent = 0;
        int index = LOG_FACTORS_HIGH.length - 1;
        if (!nearOne) {
            exponent = Math.getExponent(x);
            if (exponent < Double.MIN_EXPONENT) {
                // A subnormal number has fewer bits.
                x *= 0x1p54;
                exponent = Math.getExponent(x) - 54;
            }
            x = Double.longBitsToDouble(Double.doubleToRawLongBits(x) & 0xf_ffff_ffff_ffffL | 0x3ff0_0000_0000_0000L);
            int factor = (int) (0x1p8 / x + 0.5);
            index = factor - (1 << LOG_FACTOR_BITS - 1);
            // Exact: the product has 61 bits at most, and the difference has lost the first eight.
            x = FusedMath.fma(x, factor * 0x1p-8, -1);
        }
        double higherTerms = 1.0 / 5 - x * (1.0 / 6 - x * (1.0 / 7
                - x * (1.0 / 8 - x * (1.0 / 9 - x * (1.0 / 10 - x * (1.0 / 11 - x * (1.0 / 12 - x * (1.0 / 13))))))));
        double square = x * x;
        DoubleDouble term = DoubleDouble.sum(-0.25, x * higherTerms).multiply(x, 0);
        term = DoubleDouble.sum(THIRD.high(), term.high()).plus(THIRD.low() + term.low()).multiply(x, 0);
        term = DoubleDouble.sum(-0.5, term.high()).plus(term.low()).multiply(square, FusedMath.fma(x, x, -square));
        DoubleDouble log = DoubleDouble.sum(x, term.high()).plus(term.low());
        if (exponent == 0 && index == LOG_FACTORS_HIGH.length - 1) {
            return log;
        }
        double exponentHigh = exponent * LN_2_PARTS.high();
        double exponentLow = FusedMath.fma(exponent, LN_2_PARTS.high(), -exponentHigh) + exponent * LN_2_PARTS.low();
        DoubleDouble sum = DoubleDouble.exactSum(exponentHigh, LOG_FACTORS_HIGH[index]);
        DoubleDouble total = DoubleDouble.exactSum(sum.high(), log.high());
        return DoubleDouble.sum(total.high(),
                total.low() + (sum.low() + (exponentLow + LOG_FACTORS_LOW[index] + log.low())));
    }

    private static double logToBase(double x, DoubleDouble inverse, BigDecimal logOfBase) {
        if (!(x > 0 && x < Double.POSITIVE_INFINITY)) {
            return logOfOther(x);
        }
        double quick = quickLog(x).multiply(inverse.high(), inverse.low()).round(QUICK_LOG_ERROR);
        if (!Double.isNaN(quick)) {
            return quick;
        }
        double rounded = logParts(x, false).multiply(inverse.high(), inverse.low()).round(LOG_ERROR);
        return Double.isNaN(rounded) ? decimalLog(new BigDecimal(x)).divide(logOfBase, DIGITS).doubleValue() : rounded;
    }

    /**
     * A number to the power of another.
     *
     * @param x
     *            the base
     * @param y
     *            the exponent
     * @return the double nearest to {@code x**y}, or what {@link Math#pow} has for zero, infinity and NaN
     */
    public static double pow(double x, double y) {
        if (y == 2) {
            return x * x;
        }
        double base = Math.abs(x);
        double absoluteExponent = Math.abs(y);
        if (!(base > 0 && base < Double.POSITIVE_INFINITY && absoluteExponent > 0
                && absoluteExponent < Double.POSITIVE_INFINITY)) {
            // The JVM has no quick way for a zero, which is common. A negative one can have a negative power.
            return y > 0 && Double.doubleToRawLongBits(x) == 0 ? 0 : Math.pow(x, y);
        }
        boolean negative = false;
        if (x < 0) {
            if (y != Math.rint(y)) {
                return Double.NaN;
            }
            negative = absoluteExponent < 0x1p53 && ((long) y & 1) != 0;
        }
        double result = powerOfPositive(base, y);
        return negative ? -result : result;
    }

    /** {@code e**(high + low)} for {@code high + low = steps * ln(2) / STEPS + restHigh + restLow}, without 2**n. */
    static DoubleDouble power(int steps, double restHigh, double restLow) {
        DoubleDouble powerLessOne = powerLessOne(restHigh, restLow);
        int step = steps & STEPS - 1;
        double powerHigh = STEP_POWERS[2 * step];
        double powerLow = STEP_POWERS[2 * step + 1];
        DoubleDouble product = powerLessOne.multiply(powerHigh, powerLow);
        DoubleDouble sum = DoubleDouble.sum(powerHigh, product.high());
        return DoubleDouble.sum(sum.high(), sum.low() + (product.low() + powerLow));
    }

    /** {@code e**(high + low) - 1} for an exponent of half a step at most: two terms of the series in two parts. */
    private static DoubleDouble powerLessOne(double high, double low) {
        double square = high * high;
        double half = square / 2;
        double halfLow = FusedMath.fma(high, high, -square) / 2;
        double higherTerms = square * high
                * (1.0 / 6 + high * (1.0 / 24 + high * (1.0 / 120 + high * (1.0 / 720 + high * (1.0 / 5040)))));
        DoubleDouble sum = DoubleDouble.sum(high, half);
        return DoubleDouble.sum(sum.high(), sum.low() + (halfLow + (low + low * high) + higherTerms));
    }

    private static double powerOfPositive(double x, double y) {
        if (y == 0.5) {
            return Math.sqrt(x);
        }
        if (y == -1) {
            return 1 / x;
        }
        DoubleDouble log = quickLog(x);
        double high = log.high() * y;
        double quick = quickPower(high, FusedMath.fma(log.high(), y, -high) + log.low() * y);
        if (!Double.isNaN(quick)) {
            return quick;
        }
        log = logParts(x, false);
        if (Math.abs(log.high() * y) >= -MIN_EXPONENT) {
            return log.high() > 0 == y > 0 ? Double.POSITIVE_INFINITY : 0;
        }
        DoubleDouble exponent = log.multiply(y, 0);
        if (Math.abs(exponent.high()) < 0x1p-60) {
            return 1;
        }
        double result = scaledPower(exponent.high(), exponent.low(), EXP_ERROR);
        return Double.isNaN(result) ? powNearTie(x, y) : result;
    }

    /**
     * A power that is close to the middle between two doubles. Most of these are exactly there, which only the powers
     * of numbers with few digits can be, such as {@code 9.25 ** 3}: those are computed exactly.
     */
    private static double powNearTie(double x, double y) {
        double base = x;
        double exponent = y;
        while (exponent != Math.rint(exponent)) {
            double root = Math.sqrt(base);
            if (FusedMath.fma(root, root, -base) != 0) {
                return decimalPow(x, y);
            }
            base = root;
            exponent *= 2;
        }
        int baseExponent = Math.getExponent(base);
        if (exponent > 1 && exponent < TIE_BITS && baseExponent >= Double.MIN_EXPONENT) {
            long digits = Double.doubleToRawLongBits(base) & 0xf_ffff_ffff_ffffL | 1L << 52;
            int zeros = Long.numberOfTrailingZeros(digits);
            digits >>>= zeros;
            long power = digits;
            int count = (int) exponent;
            for (int i = 1; i < count && power >>> TIE_BITS == 0; i++) {
                power = Math.multiplyHigh(power, digits) == 0 ? power * digits : -1;
            }
            int powerExponent = (baseExponent - 52 + zeros) * count;
            if (power >>> TIE_BITS == 0 && powerExponent >= Double.MIN_EXPONENT) {
                return Math.scalb((double) power, powerExponent);
            }
        }
        return decimalPow(x, y);
    }

    /**
     * ln x for a positive finite number, within {@link #QUICK_LOG_ERROR}. The rest is small, but need not be less than
     * half a unit in the last place.
     */
    private static DoubleDouble quickLog(double x) {
        int exponent = -Double.MAX_EXPONENT;
        if (x < Double.MIN_NORMAL) {
            // A subnormal number has fewer bits.
            x *= 0x1p54;
            exponent -= 54;
        }
        long bits = Double.doubleToRawLongBits(x);
        int entry = ((int) (bits >>> 52 - QUICK_BITS) & (1 << QUICK_BITS) - 1) * QUICK_LOG_SIZE;
        double fraction = Double.longBitsToDouble(bits & 0xf_ffff_ffff_ffffL | 0x3ff0_0000_0000_0000L);
        // Exact, and at most 2**-8: the product has 62 bits at most, and the difference has lost the first ones.
        return quickLog(FusedMath.fma(fraction, QUICK_LOGS[entry], -1), exponent + (int) (bits >>> 52), entry);
    }

    /**
     * {@code exponent * ln(2) - ln(factor) + ln(1 + x)} for a small x. Only the first two terms of the series need more
     * digits than a double has. The sum of the logarithms is either zero or larger than x.
     *
     * @param entry
     *            where {@link #QUICK_LOGS} has the factor
     */
    private static DoubleDouble quickLog(double x, int exponent, int entry) {
        double square = x * x;
        double half = square / 2;
        double higherTerms = FusedMath.fma(square,
                FusedMath.fma(square, FusedMath.fma(square, 1.0 / 9, FusedMath.fma(x, -1.0 / 8, 1.0 / 7)),
                        FusedMath.fma(x, -1.0 / 6, 1.0 / 5)),
                FusedMath.fma(x, -1.0 / 4, 1.0 / 3));
        double rest = FusedMath.fma(x * square, higherTerms, FusedMath.fma(x, x, -square) * -0.5);
        double logs = FusedMath.fma(exponent, LN_2_HIGH, QUICK_LOGS[entry + 1]);
        double sum = logs + x;
        double high = sum - half;
        return new DoubleDouble(high, logs - sum + x + (sum - high - half)
                + (FusedMath.fma(exponent, LN_2_LOW, QUICK_LOGS[entry + 2]) + rest));
    }

    /**
     * {@code e**(high + low)} rounded, or NaN when the error could change it or the power is not covered. The exponent
     * can have the relative error of a {@linkplain #quickLog quick logarithm}.
     */
    private static double quickPower(double high, double low) {
        if (!(Math.abs(high) < QUICK_MAX_EXPONENT)) {
            return Double.NaN;
        }
        double steps = Math.rint(high * STEPS_PER_UNIT);
        // Exact, because the product has 53 bits at most and is close to the exponent.
        double reduced = FusedMath.fma(steps, -STEP_HIGH, high);
        low = FusedMath.fma(steps, -STEP_LOW, low);
        double rest = reduced + low;
        low += reduced - rest;
        double square = rest * rest;
        double higherTerms = FusedMath.fma(square,
                FusedMath.fma(square, FusedMath.fma(rest, 1.0 / 720, 1.0 / 120), FusedMath.fma(rest, 1.0 / 24, 1.0 / 6))
                        * rest,
                square / 2);
        int allSteps = (int) steps;
        int step = allSteps & STEPS - 1;
        double power = STEP_POWERS[2 * step];
        double powerLow = STEP_POWERS[2 * step + 1];
        double product = power * rest;
        double sum = power + product;
        double tail = power - sum + product + (FusedMath.fma(power, rest, -product)
                + FusedMath.fma(power, higherTerms + low, FusedMath.fma(powerLow, rest, powerLow)));
        double error = sum * (QUICK_EXP_ERROR + Math.abs(high) * QUICK_LOG_ERROR);
        double rounded = sum + (tail + error);
        return rounded == sum + (tail - error)
                ? rounded * Double.longBitsToDouble((long) (allSteps >> STEP_BITS) + Double.MAX_EXPONENT << 52)
                : Double.NaN;
    }

    /** What is left of {@code high + low} without a number of steps. */
    static DoubleDouble rest(double high, double low, int steps) {
        return DoubleDouble.exactSum(high - steps * STEP_HIGH, low - steps * STEP_LOW);
    }

    /** {@code e**(high + low)} rounded, or NaN when the error could change it. */
    private static double scaledPower(double high, double low, double maxError) {
        int steps = steps(high);
        DoubleDouble rest = rest(high, low, steps);
        int exponent = steps >> STEP_BITS;
        DoubleDouble power = power(steps, rest.high(), rest.low());
        if (exponent > Double.MIN_EXPONENT || exponent == Double.MIN_EXPONENT && power.high() >= 1) {
            return Math.scalb(power.round(maxError), exponent);
        }
        // The result is subnormal, so it has to be rounded to a multiple of the least double. That is the weight of
        // the last bit of a sum with this larger number.
        double shift = Math.scalb(1.0, Double.MIN_EXPONENT - exponent);
        double rounded = DoubleDouble.sum(shift, power.high()).plus(power.low()).round(maxError / shift * power.high());
        return Math.scalb(rounded - shift, exponent);
    }

    static int steps(double x) {
        return (int) Math.rint(x * STEPS_PER_UNIT);
    }
}
