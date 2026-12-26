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

import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The engine adds nothing to the scope of a module that its code can see or collide with, whatever names the module
 * declares and whatever its file is called, and a default export is the value of its whole expression, however many
 * lines that spans.
 */
public class JSModuleGeneratedBindingTest extends ModuleFileTest {

    @Test
    public void testADefaultExportEndedByAutomaticSemicolonInsertionEvaluates() throws IOException {
        // No semicolon: where the expression ends is what ASI says, which is a grammar question.
        assertThat(evaluateModuleResult("default-asi.mjs", "export default 1 + 2\nglobalThis.result = 'ok';\n"))
                .isEqualTo("ok");
    }

    @Test
    public void testADefaultExportFollowedByCodeOnTheSameLineKeepsThatCode() throws IOException {
        assertThat(evaluateModuleResult("default-trailing.mjs", "export default 1 + 2; globalThis.result = 'ok';\n"))
                .isEqualTo("ok");
    }

    @Test
    public void testADefaultExportOfAConditionalSpanningLinesEvaluates() throws IOException {
        assertThat(evaluateModuleResult("default-conditional.mjs",
                "export default true\n  ? 'yes'\n  : 'no';\nglobalThis.result = 'ok';\n")).isEqualTo("ok");
    }

    @Test
    public void testADefaultExportOfAMemberChainSpanningLinesIsTheValueExported() throws IOException {
        writeModule("default-member.mjs", "export default [1, 2]\n  .map(x => x * 2)\n  .join('-');\n");
        assertThat(evaluateModuleResult("default-member-main.mjs",
                "import chained from './default-member.mjs';\nglobalThis.result = chained;\n")).isEqualTo("2-4");
    }

    @Test
    public void testADefaultExportOfARegularExpressionWithADelimiterEvaluates() throws IOException {
        // The review's reproduction. The delimiter count had no notion of a regular expression, so
        // the escaped `(` opened a depth the rest of the module was swallowed into — and the lexer
        // read the `/` after `default` as division, so the module did not even tokenise.
        assertThat(evaluateModuleResult("default-regexp.mjs", "export default /\\(/;\nglobalThis.result = 'ok';\n"))
                .isEqualTo("ok");
    }

    @Test
    public void testADefaultExportOfARegularExpressionWithAQuoteEvaluates() throws IOException {
        assertThat(
                evaluateModuleResult("default-regexp-quote.mjs", "export default /\"/;\nglobalThis.result = 'ok';\n"))
                .isEqualTo("ok");
    }

    @Test
    public void testADefaultExportOfATaggedTemplateSpanningLinesEvaluates() throws IOException {
        assertThat(evaluateModuleResult("default-tagged-template.mjs", "const tag = (strings) => strings.raw[0];\n"
                + "export default tag`first\nsecond`;\n" + "globalThis.result = 'ok';\n")).isEqualTo("ok");
    }

    @Test
    public void testADefaultExportWithACommentAfterAnOperatorEvaluates() throws IOException {
        assertThat(evaluateModuleResult("default-comment.mjs",
                "export default 1 + // the second term is on the next line\n  2;\n" + "globalThis.result = 'ok';\n"))
                .isEqualTo("ok");
    }

    @Test
    public void testADefaultExportWithAnOperatorContinuationIsTheValueExported() throws IOException {
        // The review's reproduction: balanced delimiters do not mark the end of an expression, so
        // `export default 1 +` was taken as the whole of it.
        writeModule("default-operator.mjs", "export default 40 +\n  2;\n");
        assertThat(evaluateModuleResult("default-operator-main.mjs",
                "import answer from './default-operator.mjs';\nglobalThis.result = answer;\n")).isEqualTo("42");
    }

    @Test
    public void testAModuleDeclaringSeveralGeneratedNamesKeepsAllOfThem() throws IOException {
        assertThat(evaluateModuleResult("collide-many.mjs",
                "const __qjs4jDefaultExport$0 = 'a';\n" + "const __qjs4jDefaultExport$1 = 'b';\n"
                        + "const __qjs4jModuleExports = 'c';\n" + "export default 'generated';\n"
                        + "export const v = 1;\n"
                        + "globalThis.result = [__qjs4jDefaultExport$0, __qjs4jDefaultExport$1, "
                        + "__qjs4jModuleExports].join(',');\n"))
                .isEqualTo("a,b,c");
    }

    @Test
    public void testAModuleDeclaringTheGeneratedDefaultNameKeepsItsOwnValue() throws IOException {
        assertThat(evaluateModuleResult("collide-default.mjs", "const __qjs4jDefaultExport$0 = 7;\n"
                + "export default 9;\n" + "globalThis.result = __qjs4jDefaultExport$0;\n")).isEqualTo("7");
    }

    @Test
    public void testAModuleDeclaringTheGeneratedExportsNameKeepsItsOwnValue() throws IOException {
        assertThat(evaluateModuleResult("collide-exports.mjs", "const __qjs4jModuleExports = 'mine';\n"
                + "export const v = 1;\n" + "globalThis.result = __qjs4jModuleExports;\n")).isEqualTo("mine");
    }

    @Test
    public void testAModuleDeclaringTheGeneratedNamesWithUnicodeEscapesKeepsThem() throws IOException {
        // `\u005f` is `_`.
        assertThat(evaluateModuleResult("collide-escaped.mjs", "const \\u005f_qjs4jDefaultExport$0 = 7;\n"
                + "const \\u005f_qjs4jModuleExports = 'mine';\n" + "export default 9;\n" + "export const v = 1;\n"
                + "globalThis.result = [\\u005f_qjs4jDefaultExport$0, " + "\\u005f_qjs4jModuleExports].join(',');\n"))
                .isEqualTo("7,mine");
    }

    @Test
    public void testAModuleDeclaringTheGeneratedNameWithAnEscapedDollarKeepsIt() throws IOException {
        // The escape is in the middle of the name rather than at its start.
        assertThat(evaluateModuleResult("collide-escaped-dollar.mjs", "const __qjs4jDefaultExport\\u00240 = 5;\n"
                + "export default 9;\n" + "globalThis.result = __qjs4jDefaultExport\\u00240;\n")).isEqualTo("5");
    }

    @Test
    public void testAModuleWhoseFileNameHashesToTheMostNegativeIntegerEvaluates() throws IOException {
        // Math.abs(Integer.MIN_VALUE) is negative, so a name made of this hash code would have a minus sign.
        assertThat("polygenelubricants".hashCode()).isEqualTo(Integer.MIN_VALUE);
        assertThat(evaluateModuleResult("polygenelubricants", "export const v = 1;\nglobalThis.result = v;\n"))
                .isEqualTo("1");
    }

    @Test
    public void testAMultiLineDefaultExportIsStillTheValueThatIsExported() throws IOException {
        // Not just "it parses": the value that spans the lines is the one the module exports.
        writeModule("multiline-value.mjs", "export default (\n  40\n  + 2\n);\n");
        assertThat(evaluateModuleResult("multiline-value-main.mjs",
                "import answer from './multiline-value.mjs';\nglobalThis.result = answer;\n")).isEqualTo("42");
    }

    @Test
    public void testAnArrayDefaultExportSpanningLinesEvaluates() throws IOException {
        assertThat(evaluateModuleResult("multiline-array.mjs",
                "export default [\n  1,\n  2\n];\nglobalThis.result = 'ok';\n")).isEqualTo("ok");
    }

    @Test
    public void testAnArrowDefaultExportSpanningLinesEvaluates() throws IOException {
        assertThat(evaluateModuleResult("multiline-arrow.mjs",
                "export default (\n  x\n) => x + 1;\nglobalThis.result = 'ok';\n")).isEqualTo("ok");
    }

    @Test
    public void testAnInvalidDefaultExportIsReportedInsideTheCallersOwnSource() throws IOException {
        // When the module really is invalid, the position must be one the caller can find.
        String entrySource = "export default (\n  1 +\n);\nglobalThis.result = 'ok';\n";
        Path entry = writeModule("default-invalid.mjs", entrySource);
        JSException failure = moduleFailure(entry, entrySource);
        assertThat(failure.getMessage()).startsWith("SyntaxError");
        SourceLocation location = failure.getSourceLocation();
        assertThat(location).isNotNull();
        assertThat(location.offset()).as("the offset is a position in the source the caller passed").isBetween(0,
                entrySource.length());
        assertThat(location.line()).isBetween(1, 4);
    }

    @Test
    public void testAnObjectDefaultExportSpanningLinesEvaluates() throws IOException {
        assertThat(evaluateModuleResult("multiline-object.mjs",
                "export default {\n  a: 1,\n  b: 2\n};\nglobalThis.result = 'ok';\n")).isEqualTo("ok");
    }

    @Test
    public void testAParenthesisedDefaultExportSpanningLinesEvaluates() throws IOException {
        assertThat(
                evaluateModuleResult("multiline-paren.mjs", "export default (\n  1 + 2\n);\nglobalThis.result = 1;\n"))
                .isEqualTo("1");
    }

    @Test
    public void testASingleLineDefaultExportStillWorks() throws IOException {
        assertThat(
                evaluateModuleResult("single-line-default.mjs", "export default 1 + 2;\nglobalThis.result = 'ok';\n"))
                .isEqualTo("ok");
    }
}
