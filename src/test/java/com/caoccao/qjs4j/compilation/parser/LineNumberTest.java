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
package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The lines and columns of stack traces after each kind of line break, wherever it is. Compared with V8. */
public class LineNumberTest extends BaseJavetTest {
    @Test
    public void testLineBreaksInComments() {
        assertStringWithJavet("/*\r\n * Licence\r\n */\r\n/:\\d+:\\d+/.exec(new Error().stack)[0];",
                "/*\n * Licence\n */\n/:\\d+:\\d+/.exec(new Error().stack)[0];",
                "/*\r * Licence\r */\r/:\\d+:\\d+/.exec(new Error().stack)[0];",
                "/*\u2028 * Licence\u2029 */\u2028/:\\d+:\\d+/.exec(new Error().stack)[0];",
                "/* a\r\n\r\n\n\r b */ /:\\d+:\\d+/.exec(new Error().stack)[0];",
                "// a\r\n// b\r\n/:\\d+:\\d+/.exec(new Error().stack)[0];",
                "`${/*\r\n*/ 1}`; /:\\d+:\\d+/.exec(new Error().stack)[0];");
    }

    @Test
    public void testLineBreaksInStrings() {
        assertStringWithJavet("'a\\\r\nb'; /:\\d+:\\d+/.exec(new Error().stack)[0];",
                "'a\\\n\\\n\\\rb'; /:\\d+:\\d+/.exec(new Error().stack)[0];",
                "'a\\\u2028b'; /:\\d+:\\d+/.exec(new Error().stack)[0];",
                "'a\u2028b\u2029'; /:\\d+:\\d+/.exec(new Error().stack)[0];");
    }

    @Test
    public void testLineBreaksInTemplates() {
        assertStringWithJavet("`a\r\nb`; /:\\d+:\\d+/.exec(new Error().stack)[0];",
                "`\r\n${1}\r\n`; /:\\d+:\\d+/.exec(new Error().stack)[0];",
                "`\\\r\n${\r\n1\r\n}\r\n${2}\\\n`; /:\\d+:\\d+/.exec(new Error().stack)[0];",
                "`a\r\n${/:\\d+:\\d+/.exec(new Error().stack)[0]}\r\n`.trim();",
                "`a\r\n${`b\r\n${/:\\d+:\\d+/.exec(new Error().stack)[0]}`}\r\n`.trim();",
                "`a\u2028b\u2029c\rd\ne`; /:\\d+:\\d+/.exec(new Error().stack)[0];");
    }
}
