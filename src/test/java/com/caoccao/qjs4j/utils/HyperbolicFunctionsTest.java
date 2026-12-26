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

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The hyperbolic functions give the double nearest to the exact value, as V8 does.
 */
public class HyperbolicFunctionsTest extends BaseJavetTest {
    @Test
    public void testDecimalComputationOfTinyNumbers() {
        // The series ends for zero too, all of whose terms are zero.
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            for (double x : new double[]{0, -0.0, Double.MIN_VALUE, -Double.MIN_VALUE, 0x1p-1000}) {
                assertThat(HyperbolicFunctions.decimalCosh(x)).as("cosh %s", x).isEqualTo(1);
                assertThat(HyperbolicFunctions.decimalSinh(x)).as("sinh %s", x).isCloseTo(x, within(0x1p-160));
                assertThat(HyperbolicFunctions.decimalTanh(x)).as("tanh %s", x).isCloseTo(x, within(0x1p-160));
            }
        });
    }

    @Test
    public void testNumbersNearTheMiddleBetweenTwoDoubles() {
        // The quick computation alone would round each of these to the other double.
        assertThat(HyperbolicFunctions.cosh(15.312792952237942)).isEqualTo(2234763.0704830033);
        assertThat(HyperbolicFunctions.cosh(0.7551556392209022)).isEqualTo(1.2989400786313499);
        assertThat(HyperbolicFunctions.cosh(32.5005361355752)).isEqualTo(6.512886456789193E13);
        assertThat(HyperbolicFunctions.cosh(11.595280689049105)).isEqualTo(54292.07292268091);
        assertThat(HyperbolicFunctions.sinh(0.24126048646485287)).isEqualTo(0.24360780052522749);
        assertThat(HyperbolicFunctions.sinh(0.21149620815413073)).isEqualTo(0.21307646531813815);
        assertThat(HyperbolicFunctions.sinh(0.23105960819884785)).isEqualTo(0.2331210927810726);
        assertThat(HyperbolicFunctions.sinh(0.24518399339558528)).isEqualTo(0.24764793484596345);
        assertThat(HyperbolicFunctions.tanh(0.8256052544556951)).isEqualTo(0.6781091741044571);
        assertThat(HyperbolicFunctions.tanh(0.04697344397118286)).isEqualTo(0.04693892539947722);
        assertThat(HyperbolicFunctions.tanh(0.19635636540442647)).isEqualTo(0.193871126183024);
        assertThat(HyperbolicFunctions.tanh(0.1335600195789084)).isEqualTo(0.13277148524952165);
        assertStringWithJavet(
                """
                        [15.312792952237942, 0.7551556392209022, 32.5005361355752,
                          11.595280689049105, 0.24126048646485287, 0.21149620815413073, 0.23105960819884785, 0.24518399339558528,
                          0.8256052544556951, 0.04697344397118286, 0.19635636540442647, 0.1335600195789084]
                          .map(x => [Math.cosh(x), Math.sinh(-x), Math.tanh(x)].join()).join(';')""");
    }

    @Test
    public void testRandomNumbers() {
        SplittableRandom random = new SplittableRandom(1);
        for (int i = 0; i < 2000; i++) {
            double x = (random.nextDouble() * 2 - 1) * (i % 4 == 0 ? 710 : i % 4 == 1 ? 21 : i % 4 == 2 ? 1 : 0.01);
            assertThat(HyperbolicFunctions.cosh(x)).as("cosh %s", x).isEqualTo(HyperbolicFunctions.decimalCosh(x));
            assertThat(HyperbolicFunctions.sinh(x)).as("sinh %s", x).isEqualTo(HyperbolicFunctions.decimalSinh(x));
            assertThat(HyperbolicFunctions.tanh(x)).as("tanh %s", x).isEqualTo(HyperbolicFunctions.decimalTanh(x));
        }
        assertStringWithJavet("""
                let seed = 1;
                const next = () => (seed = seed * 48271 % 2147483647) / 2147483647;
                const lines = [];
                for (let i = 0; i < 3000; i++) {
                  const x = (next() * 2 - 1) * [711, 22, 1, 0.3, 1e-5, 1e-8][i % 6];
                  lines.push([x, Math.sinh(x), Math.cosh(x), Math.tanh(x)].join());
                }
                lines.join('\\n')""");
    }

    @Test
    public void testSpecialNumbers() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const x of [0, 5e-324, 2 ** -1022, 2 ** -28, 2 ** -27, 2 ** -27 * (1 + 2 ** -52), 0.25, 0.2499999999999999, 0.5, 1,
                          19.06154746539849, 19.061547465398498, 20, 22, 40, 709.78, 710, 710.4758600739439, 710.475860073944, 711, 1e4, 1e308,
                          Infinity, NaN]) {
                          for (const y of [x, -x]) {
                            const values = [Math.sinh(y), Math.cosh(y), Math.tanh(y)];
                            lines.push([y, ...values.map(value => Object.is(value, -0) ? '-0' : value)].join());
                          }
                        }
                        lines.join('\\n')""");
    }
}
