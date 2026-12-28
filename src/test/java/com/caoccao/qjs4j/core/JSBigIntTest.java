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

import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class JSBigIntTest {
    @Test
    void testArithmeticAcrossCompactAndLargeValues() {
        BigInteger[] values = {BigInteger.ONE.shiftLeft(127).negate(), BigInteger.valueOf(Long.MIN_VALUE),
                BigInteger.valueOf(Integer.MIN_VALUE - 1L), BigInteger.valueOf(Integer.MIN_VALUE),
                BigInteger.valueOf(-46341), BigInteger.ONE.negate(), BigInteger.ZERO, BigInteger.ONE,
                BigInteger.valueOf(46341), BigInteger.valueOf(Integer.MAX_VALUE),
                BigInteger.valueOf(Integer.MAX_VALUE + 1L), BigInteger.valueOf(Long.MAX_VALUE),
                BigInteger.ONE.shiftLeft(127)};
        for (BigInteger x : values) {
            for (BigInteger y : values) {
                JSBigInt left = new JSBigInt(x);
                JSBigInt right = new JSBigInt(y.toString());
                assertThat(left.add(right).value()).as("%s + %s", x, y).isEqualTo(x.add(y));
                assertThat(left.subtract(right).value()).as("%s - %s", x, y).isEqualTo(x.subtract(y));
                assertThat(left.multiply(right).value()).as("%s * %s", x, y).isEqualTo(x.multiply(y));
                assertThat(left.and(right).value()).isEqualTo(x.and(y));
                assertThat(left.or(right).value()).isEqualTo(x.or(y));
                assertThat(left.xor(right).value()).isEqualTo(x.xor(y));
                if (y.signum() != 0) {
                    assertThat(left.divide(right).value()).as("%s / %s", x, y).isEqualTo(x.divide(y));
                    assertThat(left.remainder(right).value()).as("%s %% %s", x, y).isEqualTo(x.remainder(y));
                }
            }
        }
    }

    @Test
    void testConcurrentFirstReadReturnsTheSameJavaValue() throws Exception {
        JSBigInt[] values = new JSBigInt[4096];
        for (int i = 0; i < values.length; i++) {
            values[i] = new JSBigInt(10000L + i);
        }
        CyclicBarrier readers = new CyclicBarrier(2);
        Callable<BigInteger[]> read = () -> {
            BigInteger[] results = new BigInteger[values.length];
            for (int i = 0; i < values.length; i++) {
                if (i % 32 == 0) {
                    readers.await(10, TimeUnit.SECONDS);
                }
                results[i] = values[i].value();
            }
            return results;
        };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<BigInteger[]> other = executor.submit(read);
            BigInteger[] first = read.call();
            BigInteger[] second = other.get(10, TimeUnit.SECONDS);
            for (int i = 0; i < values.length; i++) {
                assertThat(second[i]).isSameAs(first[i]);
                assertThat(values[i].toJavaObject()).isSameAs(first[i]);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void testJavaBigIntValuesAcrossIntBoundaries() {
        for (long value : new long[]{Long.MIN_VALUE, (long) Integer.MIN_VALUE - 1, Integer.MIN_VALUE, 0,
                Integer.MAX_VALUE, (long) Integer.MAX_VALUE + 1, Long.MAX_VALUE}) {
            BigInteger expected = BigInteger.valueOf(value);
            JSBigInt fromLong = new JSBigInt(value);
            JSBigInt fromInteger = new JSBigInt(expected);
            assertThat(fromLong).isEqualTo(fromInteger);
            assertThat(fromLong.hashCode()).isEqualTo(expected.hashCode());
            assertThat(fromLong.toJavaObject()).isEqualTo(expected);
            assertThat(fromInteger.value()).isSameAs(expected);
        }
    }
}
