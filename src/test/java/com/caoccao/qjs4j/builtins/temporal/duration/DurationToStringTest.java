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

package com.caoccao.qjs4j.builtins.temporal.duration;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The text of a duration, whose hours only become days when they are rounded. Compared with V8. */
public class DurationToStringTest extends BaseJavetTest {
    @Test
    public void testHoursOfADay() {
        assertStringWithJavet(
                """
                        [[0, 0, 0, 6, 24], [0, 0, 0, -6, -24], [0, 1, 0, 0, 25], [0, 0, 0, 0, 24], [0, 0, 0, 0, 0, 1440], [0, 0, 0, 1, 23, 59, 59, 999], [0, 0, 2, 0, 23, 59, 59, 999, 999, 999], [1, 2, 3, 4, 5, 6, 7, 8, 9, 10], []].map((fields) => {
                          const duration = new Temporal.Duration(...fields);
                          return [
                            duration.toString(), duration.toJSON(), duration.toString({ fractionalSecondDigits: 9 }), duration.toString({ fractionalSecondDigits: 0 }),
                            duration.toString({ fractionalSecondDigits: 2, roundingMode: 'ceil' }), duration.toString({ smallestUnit: 'milliseconds' })
                          ].join();
                        }).join('|');""");
    }
}
