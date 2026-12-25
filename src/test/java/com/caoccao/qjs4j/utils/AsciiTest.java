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
package com.caoccao.qjs4j.utils;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class AsciiTest {
    @Test
    public void testDigits() {
        assertThat(Ascii.digit('7', 8)).isEqualTo(7);
        assertThat(Ascii.digit('8', 8)).isEqualTo(-1);
        assertThat(Ascii.digit('f', 16)).isEqualTo(15);
        assertThat(Ascii.digit('F', 16)).isEqualTo(15);
        assertThat(Ascii.digit('z', 36)).isEqualTo(35);
        assertThat(Ascii.digit('\uFF13', 10)).isEqualTo(-1);
        assertThat(Ascii.digit('\uFF46', 16)).isEqualTo(-1);
    }

    @Test
    public void testLettersAndDigitsOfOtherScripts() {
        StringBuilder accepted = new StringBuilder();
        for (int ch = 0; ch <= Character.MAX_VALUE; ch++) {
            assertThat(Ascii.isLetterOrDigit(ch)).isEqualTo(Ascii.isLetter(ch) || Ascii.isDigit(ch));
            if (Ascii.isLetterOrDigit(ch)) {
                accepted.append((char) ch);
            }
        }
        assertThat(accepted.toString()).isEqualTo("0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz");
        assertThat("0123456789".chars()).allMatch(Ascii::isDigit).noneMatch(Ascii::isLetter);
    }

    @Test
    public void testLowerCase() {
        assertThat(Ascii.toLowerCase("Asia/TOKYO-19_@[`{")).isEqualTo("asia/tokyo-19_@[`{");
        assertThat(Ascii.toLowerCase("\u212A\u0130\u00C9")).isEqualTo("\u212A\u0130\u00C9");
    }
}
