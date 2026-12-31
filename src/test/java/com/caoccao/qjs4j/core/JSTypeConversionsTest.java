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

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Random;
import java.util.SplittableRandom;
import java.util.stream.DoubleStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class JSTypeConversionsTest {
    /** The low 32 bits of the integer part, however large the number is. */
    @Test
    public void testNumberToInt32() {
        double[] edges = {0, -0.0, 0.5, -0.5, 1, 0x7FFF_FFFF, 0x8000_0000L, 0xFFFF_FFFFL, 0x1p32, 0x1p32 + 1, 0x1p53,
                0x1p53 + 2, 0x1p62, 0x1p63, Math.nextDown(0x1p63), Math.nextUp(0x1p63), 0x1.8p83, 0x1.fffffffffffffp83,
                0x1p84, 0x1.fffffffffffffp84, 0x1p85, 1e300, Double.MAX_VALUE, Double.MIN_VALUE};
        SplittableRandom random = new SplittableRandom(7);
        DoubleStream numbers = DoubleStream.concat(Arrays.stream(edges),
                random.doubles(20_000, -1, 1).map(value -> Math.scalb(value, random.nextInt(100))));
        numbers.flatMap(value -> DoubleStream.of(value, -value, value + 0.5))
                .forEach(value -> assertThat(JSTypeConversions.toInt32(value)).as(Double.toString(value))
                        .isEqualTo(new BigDecimal(value).toBigInteger().intValue()));
        assertThat(JSTypeConversions.toInt32(Double.NaN)).isZero();
        assertThat(JSTypeConversions.toInt32(Double.POSITIVE_INFINITY)).isZero();
        assertThat(JSTypeConversions.toInt32(Double.NEGATIVE_INFINITY)).isZero();
    }

    @Test
    public void testRepeatedStringToNumberConversion() {
        JSString source = new JSString("17.0000000000000000000000000000000000000000000000000000001");
        assertThat(JSTypeConversions.toNumber(null, source).value()).isEqualTo(17);
        assertThat(JSTypeConversions.toNumber(null, source).value()).isEqualTo(17);
    }

    /** Short decimals have a way of their own, which gives the same numbers. */
    @Test
    public void testShortDecimals() {
        Random random = new Random(3);
        for (int i = 0; i < 20000; i++) {
            StringBuilder text = new StringBuilder(random.nextInt(4) == 0 ? "-" : "");
            for (int j = random.nextInt(9); j > 0; j--) {
                text.append((char) ('0' + random.nextInt(10)));
            }
            if (random.nextBoolean()) {
                text.append('.');
                for (int j = random.nextInt(8); j > 0; j--) {
                    text.append((char) ('0' + random.nextInt(10)));
                }
            }
            double parsed = JSTypeConversions.parseShortDecimal(text.toString());
            if (text.length() > 15 || text.chars().noneMatch(Character::isDigit)) {
                assertThat(parsed).as(text.toString()).isNaN();
            } else {
                assertThat(Double.doubleToRawLongBits(parsed)).as(text.toString())
                        .isEqualTo(Double.doubleToRawLongBits(Double.parseDouble(text.toString())));
            }
        }
        for (String text : new String[]{"", "-", ".", "-.", "+1", "1e3", " 1", "1 ", "0x1", "1.2.3", "--1", "1_0",
                "\u0661", "Infinity", "1234567890123456"}) {
            assertThat(JSTypeConversions.parseShortDecimal(text)).as(text).isNaN();
        }
    }
}
