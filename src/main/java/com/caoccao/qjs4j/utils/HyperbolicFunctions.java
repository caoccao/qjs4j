/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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
 * The hyperbolic functions, correctly rounded: the double nearest to the exact value. ECMAScript leaves the last digits
 * of these functions open, and V8 has the correctly rounded ones, where {@link Math} is off by one unit in the last
 * place for about one number in ten.
 * <p>
 * A quick computation gives the value as the sum of two doubles, with an error of less than 2**-65 of it. When that
 * could change the rounding, for one number in some thousands, the value is computed in decimal.
 */
public final class HyperbolicFunctions {
    /** The number of digits of the decimal computation. */
    private static final MathContext DIGITS = new MathContext(50);
    /** The relative error within which a quick result has to round to the same double. */
    private static final double MAX_ERROR = 0x1p-64;
    /** From here on, even half of e**x is infinite. */
    private static final double MAX_EXPONENT = 711;
    /** Below this, the two powers of a sine are so close that their difference loses digits. */
    private static final double MIN_POWER_DIFFERENCE = 0.25;
    private static final double SIXTH_HIGH = 0x1.5555555555555p-3;
    private static final double SIXTH_LOW = 0x1.5555555555555p-57;
    private static final int STEP_BITS = 7;
    /** ln 2 / STEPS in two parts. The first is so short that its product with a number of steps is exact. */
    private static final double STEP_HIGH = 0x1.62e42fefcp-8;
    private static final double STEP_LOW = -0x1.c610ca86c3899p-44;
    /** 2**(step / STEPS) as the sums of two doubles. */
    private static final double[] STEP_POWERS_HIGH;
    private static final double[] STEP_POWERS_LOW;
    /** The powers of e are products of 2**(step / STEPS) and a power whose exponent is at most half a step. */
    private static final int STEPS = 128;
    private static final double STEPS_PER_UNIT = 184.6649652337873;
    /** Below this, the next term of the series is less than half a unit in the last place. */
    private static final double TINY = 0x1p-27;

    static {
        STEP_POWERS_HIGH = new double[STEPS];
        STEP_POWERS_LOW = new double[STEPS];
        BigDecimal root = BigDecimal.valueOf(2);
        for (int i = 0; i < STEP_BITS; i++) {
            root = root.sqrt(DIGITS);
        }
        BigDecimal power = BigDecimal.ONE;
        for (int step = 0; step < STEPS; step++) {
            STEP_POWERS_HIGH[step] = power.doubleValue();
            STEP_POWERS_LOW[step] = power.subtract(new BigDecimal(STEP_POWERS_HIGH[step])).doubleValue();
            power = power.multiply(root, DIGITS);
        }
    }

    private HyperbolicFunctions() {
    }

    /**
     * The hyperbolic cosine, {@code (e**x + e**-x) / 2}.
     *
     * @param x
     *            the number
     * @return the double nearest to it
     */
    public static double cosh(double x) {
        double absolute = Math.abs(x);
        if (!(absolute >= TINY && absolute < MAX_EXPONENT)) {
            return absolute < TINY ? 1 : absolute * Double.POSITIVE_INFINITY;
        }
        int steps = steps(absolute);
        double rounded = powers(absolute, steps, 1).round();
        return Double.isNaN(rounded) ? decimalCosh(x) : Math.scalb(rounded, (steps >> STEP_BITS) - 1);
    }

    static double decimalCosh(double x) {
        BigDecimal power = decimalPower(x);
        return power.add(BigDecimal.ONE.divide(power, DIGITS)).divide(BigDecimal.valueOf(2), DIGITS).doubleValue();
    }

    /** e**x, from the series for a small part of the exponent. */
    private static BigDecimal decimalPower(double x) {
        int halvings = Math.max(0, Math.getExponent(x)) + 10;
        BigDecimal part = new BigDecimal(x).divide(BigDecimal.valueOf(2).pow(halvings), DIGITS);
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

    static double decimalSinh(double x) {
        BigDecimal power = decimalPower(x);
        return power.subtract(BigDecimal.ONE.divide(power, DIGITS)).divide(BigDecimal.valueOf(2), DIGITS).doubleValue();
    }

    static double decimalTanh(double x) {
        BigDecimal square = decimalPower(x).pow(2, DIGITS);
        return square.subtract(BigDecimal.ONE).divide(square.add(BigDecimal.ONE), DIGITS).doubleValue();
    }

    /** {@code e**x / 2**(steps >> STEP_BITS)} for {@code x = steps * ln(2) / STEPS + high + low}. */
    private static DoubleDouble power(int steps, double high, double low) {
        double higherTerms = low + high * high
                * (1.0 / 2 + high * (1.0 / 6 + high * (1.0 / 24 + high * (1.0 / 120 + high * (1.0 / 720)))));
        int step = steps & STEPS - 1;
        double powerHigh = STEP_POWERS_HIGH[step];
        double powerLow = STEP_POWERS_LOW[step];
        double product = powerHigh * high;
        double productLow = Math.fma(powerHigh, high, -product);
        double sum = powerHigh + product;
        return DoubleDouble.sum(sum,
                powerHigh - sum + product + (productLow + (powerLow + powerLow * high + powerHigh * higherTerms)));
    }

    /** {@code (e**x + sign * e**-x) / 2**(steps >> STEP_BITS)} for a positive x. */
    private static DoubleDouble powers(double x, int steps, int sign) {
        double high = x - steps * STEP_HIGH;
        double low = -steps * STEP_LOW;
        double rest = high + low;
        double restLow = high - rest + low;
        DoubleDouble power = power(steps, rest, restLow);
        DoubleDouble inverse = power(-steps, -rest, -restLow);
        double scale = sign * Math.scalb(1.0, (-steps >> STEP_BITS) - (steps >> STEP_BITS));
        double inverseHigh = inverse.high * scale;
        double sum = power.high + inverseHigh;
        return DoubleDouble.sum(sum, power.high - sum + inverseHigh + (power.low + inverse.low * scale));
    }

    /**
     * The hyperbolic sine, {@code (e**x - e**-x) / 2}.
     *
     * @param x
     *            the number
     * @return the double nearest to it
     */
    public static double sinh(double x) {
        double absolute = Math.abs(x);
        if (!(absolute >= TINY && absolute < MAX_EXPONENT)) {
            return absolute < TINY ? x : x * Double.POSITIVE_INFINITY;
        }
        double rounded;
        if (absolute < MIN_POWER_DIFFERENCE) {
            rounded = smallSinh(absolute).round();
        } else {
            int steps = steps(absolute);
            rounded = Math.scalb(powers(absolute, steps, -1).round(), (steps >> STEP_BITS) - 1);
        }
        return Double.isNaN(rounded) ? decimalSinh(x) : Math.copySign(rounded, x);
    }

    /** The sine of a small positive number, from its series. */
    private static DoubleDouble smallSinh(double x) {
        double square = x * x;
        double squareLow = Math.fma(x, x, -square);
        double sixth = square * SIXTH_HIGH;
        double sixthLow = Math.fma(square, SIXTH_HIGH, -sixth) + (square * SIXTH_LOW + squareLow * SIXTH_HIGH);
        double higherTerms = square * square * (1.0 / 120 + square * (1.0 / 5040 + square * (1.0 / 362880
                + square * (1.0 / 39916800 + square * (1.0 / 6227020800L + square * (1.0 / 1307674368000L))))));
        double product = x * sixth;
        double productLow = Math.fma(x, sixth, -product) + x * (sixthLow + higherTerms);
        double sum = x + product;
        return DoubleDouble.sum(sum, x - sum + product + productLow);
    }

    private static int steps(double x) {
        return (int) Math.rint(x * STEPS_PER_UNIT);
    }

    /**
     * The hyperbolic tangent, {@code (e**x - e**-x) / (e**x + e**-x)}.
     *
     * @param x
     *            the number
     * @return the double nearest to it
     */
    public static double tanh(double x) {
        double absolute = Math.abs(x);
        if (!(absolute >= TINY && absolute < 20)) {
            return absolute >= 20 ? Math.copySign(1, x) : x;
        }
        int steps = steps(absolute);
        DoubleDouble cosine = powers(absolute, steps, 1);
        DoubleDouble sine;
        if (absolute < MIN_POWER_DIFFERENCE) {
            DoubleDouble half = smallSinh(absolute);
            sine = new DoubleDouble(2 * half.high, 2 * half.low);
        } else {
            sine = powers(absolute, steps, -1);
        }
        double quotient = sine.high / cosine.high;
        double rest = Math.fma(-quotient, cosine.high, sine.high) + (sine.low - quotient * cosine.low);
        double rounded = new DoubleDouble(quotient, rest / cosine.high).round();
        return Double.isNaN(rounded) ? decimalTanh(x) : Math.copySign(rounded, x);
    }

    /** A number as the sum of the nearest double and the rest. */
    private record DoubleDouble(double high, double low) {
        /** The nearest double, or NaN when the error could change it. */
        double round() {
            double error = high * MAX_ERROR;
            double rounded = high + (low + error);
            return rounded == high + (low - error) ? rounded : Double.NaN;
        }

        /** The sum of a number and a smaller one. */
        static DoubleDouble sum(double large, double small) {
            double sum = large + small;
            return new DoubleDouble(sum, large - sum + small);
        }
    }
}
