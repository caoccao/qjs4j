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

package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Where an {@code export default} expression ends is a grammar question, which neither balanced brackets nor the end of
 * a line answers: {@code export default 1 +} goes on in the next line, and the parenthesis in {@code /\(/} opens
 * nothing.
 */
public class JSModuleDefaultExportExtentTest extends BaseJavetTest {
    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        moduleMode = true;
    }

    @Test
    public void testADefaultExportEndedByAutomaticSemicolonInsertion() {
        assertModuleResultWithJavet("export default 1 +\n  2\nglobalThis.result = String('ok');");
    }

    @Test
    public void testADefaultExportOfAConditionalSpanningLines() {
        assertModuleResultWithJavet("export default true\n  ? 'yes'\n  : 'no';\nglobalThis.result = String('ok');");
    }

    @Test
    public void testADefaultExportOfAMemberAndCallChainSpanningLines() {
        assertModuleResultWithJavet(
                "export default [1, 2]\n  .map(x => x * 2)\n  .join('-');\nglobalThis.result = String('ok');");
    }

    @Test
    public void testADefaultExportOfARegularExpressionContainingAClassDelimiter() {
        assertModuleResultWithJavet("export default /[/]/;\nglobalThis.result = String('ok');");
    }

    @Test
    public void testADefaultExportOfARegularExpressionContainingAnEscapedDelimiter() {
        // The review's reproduction.
        assertModuleResultWithJavet("export default /\\(/;\nglobalThis.result = String('ok');");
    }

    @Test
    public void testADefaultExportOfARegularExpressionContainingAQuote() {
        assertModuleResultWithJavet("export default /\"/;\nglobalThis.result = String('ok');");
    }

    @Test
    public void testADefaultExportOfATaggedTemplateSpanningLines() {
        assertModuleResultWithJavet("""
                const tag = (strings) => strings.raw[0];
                export default tag`first
                second`;
                globalThis.result = String('ok');""");
    }

    @Test
    public void testADefaultExportWithACommentAfterAnOperator() {
        assertModuleResultWithJavet(
                "export default 1 + // the second term is on the next line\n  2;\nglobalThis.result = String('ok');");
    }

    @Test
    public void testADefaultExportWithAnOperatorContinuation() {
        // The review's reproduction.
        assertModuleResultWithJavet("export default 1 +\n  2;\nglobalThis.result = String('ok');");
    }

    @Test
    public void testCodeAfterADefaultExportOnTheSameLineStillRuns() {
        assertModuleResultWithJavet(
                "export default 1 + 2; globalThis.__probe = 'ran'; globalThis.result = String(globalThis.__probe);");
    }

    @Test
    public void testDefaultAsAPropertyNameIsStillDivision() {
        // Teaching the lexer that `/` after `default` opens a regular expression must not break the
        // one other place the keyword can precede a `/`: as a property name, where it is division.
        // Script rather than module source, because a module with no declarations has no completion
        // value to compare.
        moduleMode = false;
        assertStringWithJavet("String(({ default: 8 }).default / 2);",
                "var o = { default: 8 }; String(o?.default / 4);");
    }
}
