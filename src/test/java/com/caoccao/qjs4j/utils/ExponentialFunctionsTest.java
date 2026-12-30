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

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.SplittableRandom;
import java.util.function.DoubleUnaryOperator;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Powers and logarithms give the double nearest to the exact value, as V8 does. Except for {@code pow}, where V8 calls
 * the C library of the platform: near the middle between two doubles its result depends on the platform, so such powers
 * are compared with exact numbers here.
 */
public class ExponentialFunctionsTest extends BaseJavetTest {
    private static final BigDecimal LN_10 = ExponentialFunctions.decimalLog(BigDecimal.TEN);
    private static final BigDecimal LN_2 = ExponentialFunctions.decimalLog(BigDecimal.valueOf(2));

    @Test
    public void testConstants() {
        assertStringWithJavet("""
                [Math.E, Math.LN10, Math.LN2, Math.LOG10E, Math.LOG2E, Math.PI, Math.SQRT1_2, Math.SQRT2].join()""");
    }

    @Test
    public void testExactPowers() {
        // Among them are powers in the middle between two doubles, such as 3 ** 34 and 191 ** 7, which go to the even
        // one.
        int ties = 0;
        for (int base = 2; base < 400; base++) {
            for (int exponent = 1; exponent < 60; exponent++) {
                BigDecimal exact = BigDecimal.valueOf(base).pow(exponent);
                double nearest = exact.doubleValue();
                assertThat(ExponentialFunctions.pow(base, exponent)).as("%s ** %s", base, exponent).isEqualTo(nearest);
                BigDecimal other = new BigDecimal(
                        exact.compareTo(new BigDecimal(nearest)) > 0 ? Math.nextUp(nearest) : Math.nextDown(nearest));
                if (new BigDecimal(nearest).add(other).compareTo(exact.multiply(BigDecimal.valueOf(2))) == 0) {
                    ties++;
                }
                assertThat(ExponentialFunctions.pow(base, -exponent)).as("%s ** -%s", base, exponent)
                        .isEqualTo(BigDecimal.ONE.divide(exact, new MathContext(60)).doubleValue());
            }
        }
        assertThat(ties).isGreaterThan(20);
        assertThat(ExponentialFunctions.pow(191, 7)).isEqualTo(9273284218074432.0);
        assertThat(ExponentialFunctions.pow(-3, 33)).isEqualTo(-5559060566555523.0);
        assertThat(ExponentialFunctions.pow(6.25, 1.5)).isEqualTo(15.625);
        // Fractions, and exponents for which the base has to be a square.
        for (int i = 1; i < 3000; i++) {
            double x = i * 9.25;
            BigDecimal exact = new BigDecimal(x);
            assertThat(ExponentialFunctions.pow(x, 3)).as("%s ** 3", x).isEqualTo(exact.pow(3).doubleValue());
            assertThat(ExponentialFunctions.pow(x * x, 2.5)).as("%s ** 2.5", x * x)
                    .isEqualTo(exact.pow(5).doubleValue());
            assertThat(ExponentialFunctions.pow(x * 0x1p-350, 3)).as("%s ** 3", x * 0x1p-350)
                    .isEqualTo(new BigDecimal(x * 0x1p-350).pow(3).doubleValue());
        }
    }

    @Test
    public void testHardNumbers() {
        // The exact values are so close to the middle between two doubles that a small mistake in the quick
        // computation,
        // or in its estimate of its own error, shows in the result.
        for (double x : new double[]{1.003854395030834, 1.0038113359317105, 1.0038624710579473, 1.0038839865498004,
                1.0011707781156953, 0.9985568079558399, 1.0035972043771049, 1.0036831544657316}) {
            assertNearest("log", x, ExponentialFunctions::log, ExponentialFunctions::decimalLog);
        }
        for (double x : new double[]{1.0038851775693851, 1.003875893252896, 1.0038890584829836, 0.9979467748476833,
                1.0038473781561856, 1.0024419522349126}) {
            assertNearest("log2", x, ExponentialFunctions::log2,
                    value -> ExponentialFunctions.decimalLog(value).divide(LN_2, MathContext.DECIMAL128));
        }
        for (double x : new double[]{1.0038756272665947, 1.0038920113438452, 1.0039039450213183, 1.0031011062780277,
                0.9985231600776486, 1.0033184742297039}) {
            assertNearest("log10", x, ExponentialFunctions::log10,
                    value -> ExponentialFunctions.decimalLog(value).divide(LN_10, MathContext.DECIMAL128));
        }
        for (double x : new double[]{0.003034185152500868, 0.0023577429819852114, 0.0029940109234303236,
                0.0029529398307204247, 0.0038690289948135614}) {
            assertNearest("log1p", x, ExponentialFunctions::log1p,
                    value -> ExponentialFunctions.decimalLog(value.add(BigDecimal.ONE)));
        }
        for (double x : new double[]{-0.04024006426334381, -0.0034149684943258762}) {
            assertNearest("exp", x, ExponentialFunctions::exp, ExponentialFunctions::decimalExp);
        }
        double[][] powers = {{0.3257313668727875, 0.04139643907546997}, {4.515861511230469, 0.016141602769494057},
                {0.8742711544036865, -0.06597266346216202}, {0.9271640777587891, 0.18462280929088593},
                {1.3205235004425049, -0.010123271495103836}, {1.0081329345703125, -1.5801753997802734}};
        for (double[] power : powers) {
            assertThat(ExponentialFunctions.pow(power[0], power[1])).as("%s ** %s", power[0], power[1])
                    .isEqualTo(ExponentialFunctions.decimalPow(power[0], power[1]));
        }
    }

    @Test
    public void testIntegerLogarithms() {
        for (int exponent = -1074; exponent < 1024; exponent++) {
            assertThat(ExponentialFunctions.log2(Math.scalb(1.0, exponent))).isEqualTo(exponent);
        }
        for (int exponent = 0; exponent <= 22; exponent++) {
            assertThat(ExponentialFunctions.log10(Double.parseDouble("1e" + exponent))).isEqualTo(exponent);
        }
        assertIntegerWithJavet("Math.log2(2 ** 29)", "Math.log2(8)", "Math.log2(2 ** -1074)", "Math.log10(1000)",
                "Math.log10(1e15)");
        assertBooleanWithJavet("""
                Array.from({ length: 2098 }, (_, i) => i - 1074).every(i => Math.log2(2 ** i) === i)""");
    }

    @Test
    public void testLastDigits() {
        // Math.pow, Math.log and others of Java give another last digit for some of these.
        assertStringWithJavet(
                "[Math.pow(2, 1.5), 2 ** 1.5, 2 ** -0.5, 3 ** 1.5, 10 ** 0.1, 1.1 ** 10, 7 ** (1 / 3)].join()",
                "(() => { let x = 2; x **= 1.5; return String(x); })()",
                "(() => { let s = 0; for (let i = 2; i < 100; i++) s += i ** 1.5; return String(s); })()",
                "[Math.log(3), Math.log(10), Math.log10(3), Math.log2(3), Math.log1p(0.1), Math.exp(1), Math.expm1(0.1)].join()");
    }

    @Test
    public void testPowersOfOtherNumbers() {
        SplittableRandom random = new SplittableRandom(3);
        for (int i = 0; i < 3000; i++) {
            double base = i % 3 == 0
                    ? random.nextDouble() * 10
                    : i % 3 == 1
                            ? 1 + random.nextDouble() * 1e-3
                            : Math.scalb(1 + random.nextDouble(), random.nextInt(-1074, 1024));
            double exponent = (random.nextDouble() - 0.5) * (i % 2 == 0 ? 10 : 700);
            assertThat(ExponentialFunctions.pow(base, exponent)).as("%s ** %s", base, exponent)
                    .isEqualTo(ExponentialFunctions.decimalPow(base, exponent));
        }
    }

    @Test
    public void testRandomNumbers() {
        SplittableRandom random = new SplittableRandom(1);
        for (int i = 0; i < 1500; i++) {
            double x = switch (i % 5) {
                case 0 -> (random.nextDouble() - 0.5) * 1490;
                case 1 -> (random.nextDouble() - 0.5) * 4;
                case 2 -> (random.nextDouble() - 0.5) * Math.scalb(1.0, -random.nextInt(70));
                case 3 -> -745.2 + random.nextDouble() * 40;
                default -> (random.nextDouble() - 0.5) * 0x1p-8;
            };
            assertNearest("exp", x, ExponentialFunctions::exp, ExponentialFunctions::decimalExp);
            assertNearest("expm1", x, ExponentialFunctions::expm1,
                    value -> ExponentialFunctions.decimalExp(value).subtract(BigDecimal.ONE));
            double positive = switch (i % 4) {
                case 0 -> random.nextDouble() * 100;
                case 1 -> 1 + (random.nextDouble() - 0.5) * Math.scalb(1.0, -random.nextInt(52));
                case 2 -> Double.longBitsToDouble(random.nextLong(Double.doubleToRawLongBits(Double.MAX_VALUE)) + 1);
                default -> Double.MIN_VALUE * (1 + random.nextInt(1000));
            };
            assertNearest("log", positive, ExponentialFunctions::log, ExponentialFunctions::decimalLog);
            assertNearest("log2", positive, ExponentialFunctions::log2,
                    value -> ExponentialFunctions.decimalLog(value).divide(LN_2, MathContext.DECIMAL128));
            assertNearest("log10", positive, ExponentialFunctions::log10,
                    value -> ExponentialFunctions.decimalLog(value).divide(LN_10, MathContext.DECIMAL128));
            double above = random.nextBoolean()
                    ? positive
                    : -random.nextDouble() * Math.scalb(1.0, -random.nextInt(60));
            // The decimal logarithm has too few digits for the sum with a tiny number, whose logarithm is itself.
            assertNearest("log1p", above, ExponentialFunctions::log1p,
                    value -> Math.abs(above) < 0x1p-60
                            ? value
                            : ExponentialFunctions.decimalLog(value.add(BigDecimal.ONE)));
        }
    }

    @Test
    public void testRandomNumbersInV8() {
        assertStringWithJavet(
                """
                        let seed = 1;
                        const next = () => (seed = seed * 48271 % 2147483647) / 2147483647;
                        const lines = [];
                        for (let i = 0; i < 6000; i++) {
                          const x = (next() * 2 - 1) * [745, 22, 1, 0.3, 1e-5, 1e-17][i % 6];
                          const y = [next() * 100, 1 + (next() - 0.5) * 2 ** -(i % 50), 2 ** Math.floor(next() * 2000 - 1000) * (1 + next()), 2 ** (i % 50 - 20) * (1 + next() * 2 ** -18)][i % 4];
                          lines.push([x, Math.exp(x), Math.expm1(x), Math.log1p(x), Math.asinh(x), Math.atanh(x)].join());
                          lines.push([y, Math.log(y), Math.log2(y), Math.log10(y), Math.log1p(y), Math.asinh(y), Math.acosh(y)].join());
                        }
                        lines.join('\\n')""");
    }

    @Test
    public void testSpecialNumbers() {
        assertStringWithJavet(
                """
                        const values = [0, 5e-324, 2 ** -1022, 2 ** -54, 2 ** -53, 2 ** -28, 2 ** -8, 0.5, 1 - 2 ** -53, 1, 1 + 2 ** -52, 2, 3, 2 ** 28,
                          37.4, 37.5, 38, 709.7, 709.78271289338397, 709.782712893384, 710, 744, 745.13, 745.14, 746, 1e10, 1.7976931348623157e308,
                          Infinity, NaN];
                        const text = value => Object.is(value, -0) ? '-0' : String(value);
                        values.flatMap(value => [value, -value]).map(x => [x, Math.exp(x), Math.expm1(x), Math.log(x), Math.log2(x), Math.log10(x),
                          Math.log1p(x), Math.asinh(x), Math.acosh(x), Math.atanh(x)].map(text).join()).join('\\n')""",
                """
                        const text = value => Object.is(value, -0) ? '-0' : String(value);
                        const values = [0, 5e-324, 0.5, 1, 1 + 2 ** -52, 1.5, 2, 3, 1023, 1024, 1074, 1075, 1076, 2 ** 53, 2 ** 53 + 2,
                          1.7976931348623157e308, Infinity, NaN];
                        const signed = values.flatMap(value => [value, -value]);
                        signed.map(x => signed.map(y => text(x ** y)).join()).join('\\n')""");
    }

    private static void assertNearest(String name, double x, DoubleUnaryOperator function,
            UnaryOperator<BigDecimal> exact) {
        assertThat(function.applyAsDouble(x)).as("%s %s", name, x)
                .isEqualTo(exact.apply(new BigDecimal(x)).doubleValue());
    }
}
