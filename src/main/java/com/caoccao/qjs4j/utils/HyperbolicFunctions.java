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
    /** Below this, the next term of the series is less than half a unit in the last place. */
    private static final double TINY = 0x1p-27;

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
        int steps = ExponentialFunctions.steps(absolute);
        double rounded = powers(absolute, steps, 1).round(MAX_ERROR);
        return Double.isNaN(rounded)
                ? decimalCosh(x)
                : Math.scalb(rounded, (steps >> ExponentialFunctions.STEP_BITS) - 1);
    }

    static double decimalCosh(double x) {
        BigDecimal power = ExponentialFunctions.decimalExp(new BigDecimal(x));
        return power.add(BigDecimal.ONE.divide(power, DIGITS)).divide(BigDecimal.valueOf(2), DIGITS).doubleValue();
    }

    static double decimalSinh(double x) {
        BigDecimal power = ExponentialFunctions.decimalExp(new BigDecimal(x));
        return power.subtract(BigDecimal.ONE.divide(power, DIGITS)).divide(BigDecimal.valueOf(2), DIGITS).doubleValue();
    }

    static double decimalTanh(double x) {
        BigDecimal square = ExponentialFunctions.decimalExp(new BigDecimal(x)).pow(2, DIGITS);
        return square.subtract(BigDecimal.ONE).divide(square.add(BigDecimal.ONE), DIGITS).doubleValue();
    }

    /** {@code (e**x + sign * e**-x) / 2**(steps >> STEP_BITS)} for a positive x. */
    private static DoubleDouble powers(double x, int steps, int sign) {
        DoubleDouble rest = ExponentialFunctions.rest(x, 0, steps);
        DoubleDouble power = ExponentialFunctions.power(steps, rest.high(), rest.low());
        DoubleDouble inverse = ExponentialFunctions.power(-steps, -rest.high(), -rest.low());
        double scale = sign * Math.scalb(1.0,
                (-steps >> ExponentialFunctions.STEP_BITS) - (steps >> ExponentialFunctions.STEP_BITS));
        double inverseHigh = inverse.high() * scale;
        double sum = power.high() + inverseHigh;
        return DoubleDouble.sum(sum, power.high() - sum + inverseHigh + (power.low() + inverse.low() * scale));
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
            rounded = smallSinh(absolute).round(MAX_ERROR);
        } else {
            int steps = ExponentialFunctions.steps(absolute);
            rounded = Math.scalb(powers(absolute, steps, -1).round(MAX_ERROR),
                    (steps >> ExponentialFunctions.STEP_BITS) - 1);
        }
        return Double.isNaN(rounded) ? decimalSinh(x) : Math.copySign(rounded, x);
    }

    /** The sine of a small positive number, from its series. */
    private static DoubleDouble smallSinh(double x) {
        double square = x * x;
        double squareLow = FusedMath.fma(x, x, -square);
        double sixth = square * SIXTH_HIGH;
        double sixthLow = FusedMath.fma(square, SIXTH_HIGH, -sixth) + (square * SIXTH_LOW + squareLow * SIXTH_HIGH);
        double higherTerms = square * square * (1.0 / 120 + square * (1.0 / 5040 + square * (1.0 / 362880
                + square * (1.0 / 39916800 + square * (1.0 / 6227020800L + square * (1.0 / 1307674368000L))))));
        double product = x * sixth;
        double productLow = FusedMath.fma(x, sixth, -product) + x * (sixthLow + higherTerms);
        double sum = x + product;
        return DoubleDouble.sum(sum, x - sum + product + productLow);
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
        int steps = ExponentialFunctions.steps(absolute);
        DoubleDouble cosine = powers(absolute, steps, 1);
        DoubleDouble sine;
        if (absolute < MIN_POWER_DIFFERENCE) {
            DoubleDouble half = smallSinh(absolute);
            sine = new DoubleDouble(2 * half.high(), 2 * half.low());
        } else {
            sine = powers(absolute, steps, -1);
        }
        double quotient = sine.high() / cosine.high();
        double rest = FusedMath.fma(-quotient, cosine.high(), sine.high()) + (sine.low() - quotient * cosine.low());
        double rounded = new DoubleDouble(quotient, rest / cosine.high()).round(MAX_ERROR);
        return Double.isNaN(rounded) ? decimalTanh(x) : Math.copySign(rounded, x);
    }
}
