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

package com.caoccao.qjs4j.core.function;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNativeFunction;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;

public class RandomNumbersTest extends BaseTest {
    private static final BigInteger MASK = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);

    @Test
    public void testDistribution() {
        RandomNumbers numbers = new RandomNumbers();
        int count = 1_000_000;
        int[] buckets = new int[16];
        int[] pairs = new int[16];
        double sum = 0;
        double previous = numbers.getAsDouble();
        for (int i = 0; i < count; i++) {
            double number = numbers.getAsDouble();
            assertThat(number >= 0 && number < 1).isTrue();
            sum += number;
            buckets[(int) (number * 16)]++;
            pairs[(int) (previous * 4) * 4 + (int) (number * 4)]++;
            previous = number;
        }
        assertThat(sum / count).isBetween(0.497, 0.503);
        // Some ten standard deviations from the expected count.
        for (int i = 0; i < 16; i++) {
            assertThat(buckets[i]).isBetween(count / 16 - 2_500, count / 16 + 2_500);
            assertThat(pairs[i]).isBetween(count / 16 - 2_500, count / 16 + 2_500);
        }
    }

    @Test
    public void testGeneratorOfEachRealm() {
        try (JSContext other = context.getRuntime().createContext()) {
            assertThat(generatorOf(context)).isInstanceOf(RandomNumbers.class).isSameAs(generatorOf(context))
                    .isNotSameAs(generatorOf(other));
            assertThat(context.eval("Math.random()").toString()).isNotEqualTo(other.eval("Math.random()").toString());
        }
    }

    @Test
    public void testRestoredState() {
        RandomNumbers numbers = new RandomNumbers();
        numbers.getAsDouble();
        long first = numbers.getFirst();
        long second = numbers.getSecond();
        double[] drawn = {numbers.getAsDouble(), numbers.getAsDouble(), numbers.getAsDouble()};
        numbers.restore(first, second);
        assertThat(new double[]{numbers.getAsDouble(), numbers.getAsDouble(), numbers.getAsDouble()}).isEqualTo(drawn);
        // From a state of zeros, the generator would only give zeros.
        RandomNumbers zeros = new RandomNumbers(0, 0);
        assertThat(zeros.getAsDouble() + zeros.getAsDouble() + zeros.getAsDouble() + zeros.getAsDouble()).isPositive();
    }

    @Test
    public void testSequence() {
        // xorshift128+ in exact integers.
        BigInteger first = BigInteger.valueOf(0x123456789ABCDEFL);
        BigInteger second = BigInteger.valueOf(0x7EDCBA9876543210L);
        RandomNumbers numbers = new RandomNumbers(first.longValue(), second.longValue());
        for (int i = 0; i < 1_000; i++) {
            BigInteger next = first.xor(first.shiftLeft(23).and(MASK));
            next = next.xor(next.shiftRight(17)).xor(second).xor(second.shiftRight(26));
            first = second;
            second = next;
            double expected = first.add(second).and(MASK).shiftRight(11).doubleValue() / (1L << 53);
            assertThat(numbers.getAsDouble()).isEqualTo(expected);
            assertThat(numbers.getFirst()).isEqualTo(first.longValue());
            assertThat(numbers.getSecond()).isEqualTo(second.longValue());
        }
    }

    /** The generator behind the {@code Math.random} of a realm. */
    private static Object generatorOf(JSContext context) {
        JSNativeFunction function = (JSNativeFunction) context.eval("Math.random");
        assertThat(function.getPureCallback(context)).isNull();
        return function.getPureCallback(context, JSNativeCallback.Contract.DRAWING).numberFunction().operation();
    }
}
