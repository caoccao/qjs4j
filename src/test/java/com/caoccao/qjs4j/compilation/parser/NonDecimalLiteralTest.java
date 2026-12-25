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

package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.BaseTest;
import org.junit.jupiter.api.Test;

class NonDecimalLiteralTest extends BaseTest {
    @Test
    void acceptsNumbersBeyondSignedLongRange() {
        double twoToThe63 = Math.scalb(1.0, 63);
        assertEvalNumber("0x8000000000000000", twoToThe63);
        assertEvalNumber("0b1000000000000000000000000000000000000000000000000000000000000000", twoToThe63);
        assertEvalNumber("0o1000000000000000000000", twoToThe63);
    }

    @Test
    void roundsLargeNumbersAndPreservesBigInts() {
        assertEvalNumber("0x8000_0000_0000_0400", 0x1.0p63);
        assertEvalNumber("0x8000_0000_0000_0401", Math.nextUp(0x1.0p63));
        assertEvalNumber("0x10000000000000000", 0x1.0p64);
        assertEvalString("String(0x8000000000000401n)", "9223372036854776833");
    }
}
