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
package com.caoccao.qjs4j.builtins.text;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Strings from many parts, which are copied into a buffer or stay parts of a rope. */
public class StringResultBuilderTest extends BaseJavetTest {
    @Test
    public void testIntegers() {
        assertStringWithJavet(
                "[0, -0, 7, -7, 10, 1024, -1024, 2147483647, -2147483648, 2147483648, 0.5, -1e21, NaN, Infinity].join()",
                "Array.from({ length: 3000 }, (_, i) => (i * 7919 - 5000) * (i % 3 ? 1 : -1)).join('')");
    }

    /** The lengths around those at which the buffer is flushed or a part is not copied. */
    @Test
    public void testLengths() {
        StringBuilder expected = new StringBuilder();
        StringResultBuilder result = new StringResultBuilder(context, 0);
        int count = 0;
        for (int length : new int[]{0, 1, 15, 16, 17, 1023, 1024, 1025, 3000, 1023, 1023, 1023, 1023, 1, 4095, 4096,
                4097, 1022, 1, 1000, 1000, 1000, 1000, 95, 1, 1}) {
            String part = String.valueOf((char) ('a' + count++ % 26)).repeat(length);
            result.append("<" + part + ">", 1, 1 + length);
            expected.append(part);
            assertThat(result.tryAppend(-length)).isTrue();
            expected.append(-length);
            assertThat(result.length()).isEqualTo(expected.length());
        }
        assertThat(result.build().value()).isEqualTo(expected.toString());
    }

    @Test
    public void testReplacements() {
        assertStringWithJavet(
                """
                        const log = [], hash = (text) => { let h = 0; for (let i = 0; i < text.length; i++) h = Math.imul(h, 31) + text.charCodeAt(i) | 0; return h; };
                        for (const size of [1, 100, 1023, 1024, 1025, 5000]) {
                          const text = ('x'.repeat(size) + ',').repeat(5), part = 'yz'.repeat(size);
                          for (const result of [text.replace(/,/g, part), text.replace(/,/g, () => part), text.replaceAll(',', part),
                              text.replaceAll(',', '$&$&'), text.replace(',', part), text.replace(/x+/, '[$&]'), text.split(',').join(part)]) {
                            log.push(result.length, hash(result));
                          }
                        }
                        log.join()""");
    }
}
