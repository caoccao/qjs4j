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

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Code in a template literal's substitution is parsed with its position in the script, and the lexer counts the lines a
 * template spans: a function defined in a substitution knows its own source text, and an error's stack frame reports
 * the line and column where it was created, before and after a multi-line template. Compared with V8.
 */
public class TemplateSubstitutionPositionTest extends BaseJavetTest {
    @Test
    public void testArrowBodiesEndAtTheirLastToken() {
        // A concise body that ends in a string, a template, an escape sequence, a BigInt or a regular expression ends
        // at its closing delimiter, inside a template substitution and outside one.
        assertStringWithJavet("""
                var abc = 1;
                JSON.stringify([
                  `${(() => 'xyz').toString()}`,
                  (() => 'xyz').toString(),
                  (() => 'a\\x41B').toString(),
                  (() => "q").toString(),
                  (() => `t${1}u`).toString(),
                  `${(() => `in`).toString()}`,
                  (() => /re\\/[/]/g).toString(),
                  (() => \\u0061bc).toString(),
                  (() => 1_000n).toString(),
                  (() => '').toString(),
                  (async () => 'aA').toString(),
                  `${(a = 'p') => a}`
                ])""");
    }

    @Test
    public void testErrorPositionsAroundTemplates() {
        assertStringWithJavet("""
                function where(error) {
                  return error.stack.split('\\n')[1].match(/:(\\d+:\\d+)\\)?$/)[1];
                }
                function afterTemplate() {
                  var text = `one
                two
                three`; return where(new Error('after'));
                }
                function insideSubstitution() {
                  return `first line
                ${
                    where(new Error('inside'))}`;
                }
                function nestedTemplate() {
                  return `a ${ `b
                ${ where(new Error('nested')) }` }`;
                }
                [afterTemplate(), insideSubstitution().split('\\n')[1], nestedTemplate().split('\\n')[1]].join()""");
    }

    @Test
    public void testFunctionsInSubstitutionsKnowTheirSource() {
        assertStringWithJavet("""
                var shown = `${function first(a) { return a + 1; }} and ${(b) => b * 2}`;
                var nested = `${`inner ${class Point { constructor(x) { this.x = x; } }}`}`;
                function outer() {
                  return `line one
                  ${function second() { return 'two'; }}`;
                }
                [shown, nested, outer().trim(), `${function () {}}`.length].join(' | ')""");
    }

    @Test
    public void testLocationAfterCountsLineTerminators() {
        SourceLocation start = new SourceLocation(3, 5, 40);
        assertThat(Lexer.locationAfter("ab", 0, 2, start)).isEqualTo(new SourceLocation(3, 7, 42));
        assertThat(Lexer.locationAfter("a\nb", 0, 3, start)).isEqualTo(new SourceLocation(4, 2, 43));
        assertThat(Lexer.locationAfter("a\r\nb\rc\u2028d\u2029e", 0, 10, start))
                .isEqualTo(new SourceLocation(7, 2, 50));
        assertThat(Lexer.locationAfter("a\r", 0, 2, start)).isEqualTo(new SourceLocation(4, 1, 42));
        assertThat(Lexer.locationAfter("xyz", 1, 1, start)).isEqualTo(start);
    }
}
