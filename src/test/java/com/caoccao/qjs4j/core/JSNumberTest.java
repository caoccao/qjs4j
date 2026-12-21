/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

import static org.assertj.core.api.Assertions.assertThat;

public class JSNumberTest {
    @Test
    public void testDoubleBoxing() {
        for (int i : new int[]{-2048, -1, 0, 1, 2048}) {
            assertThat(JSNumber.of((double) i)).isSameAs(JSNumber.of(i));
        }
        for (double value : new double[]{-0.0, 0.0, -2049, 2049, 0.5, -0.5, Double.MIN_VALUE, Double.MAX_VALUE,
                Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE + 1.0, Integer.MIN_VALUE - 1.0,
                Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NaN,
                Double.longBitsToDouble(0x7ff8000000000031L)}) {
            assertThat(Double.doubleToRawLongBits(JSNumber.of(value).value()))
                    .isEqualTo(Double.doubleToRawLongBits(value));
        }
    }
}
