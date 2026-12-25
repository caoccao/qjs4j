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
import org.junit.jupiter.api.Test;

/**
 * Whether a slash divides or starts a regular expression depends on whether an operand belongs there, in a template's
 * substitution as anywhere else. Compared with V8.
 */
public class SlashTest extends BaseJavetTest {
    @Test
    public void testASlashAfterAPropertyNamedLikeAKeywordDivides() {
        assertStringWithJavet(
                """
                        const o = { case: 8, default: 7, delete: 6, if: 5, new: 4, return: 3, throw: 2, typeof: 1, void: 9 };
                        const g = 1;
                        o.void /= 3;
                        [
                          o.return / 2, o.typeof / 2 / 1, o.case / o.new / o.if, o?.delete / 2, o.default / 2, o.throw /2/ g, o.void
                        ].join();""",
                """
                        class A { static return = 3; #new = 8; static x = this.return / 2; y = this.#new / 2 / 1 }
                        [A.x, new A().y].join();""");
    }

    @Test
    public void testASlashInAnOperandsPlaceStartsARegularExpression() {
        assertStringWithJavet(
                """
                        (function () {
                          const list = [];
                          if (1) /=[/]'/.exec("=/'").forEach((match) => list.push(match));
                          { }
                          /[`]/.test('`') && list.push(typeof /a/, /b/.source, ...[/c/.source]);
                          switch ('a') { case /a/.source: list.push('case'); default: /d/.test('d') && list.push('default'); }
                          for (const key of /e/.source) /f/.test('f') && list.push(key);
                          do /g/.test('g') && list.push('do'); while (/h/ && 0)
                          list.push((() => /i/.source)(), new /j/.constructor('k').source, !/l/.test('l'), 1 ? /m/.source : /n/);
                          return /o/.source + list.join();
                        })();""",
                """
                        const [first] = function* () { yield /a/.source; yield
                        /b/.source; }();
                        class A extends /c/.constructor { }
                        first + new A('d').source;""");
    }

    @Test
    public void testCommentsInASubstitution() {
        assertStringWithJavet("""
                const a = 6, b = 2;
                `${a /* } */ / b} ${a // }
                / b} ${/* ` */ a / b} ${a /* ${ */ / /* } */ b}`;""", """
                '' + `${1 <!-- }
                } ${2
                --> }
                }`;""");
        assertErrorWithJavet("`${1 // }`;", "`${/* a */}`;", "`${}`;", "`${ `;", "`${1`;", "`${1}", "`${", "`${1 2}`;",
                "`${1;}`;", "`${)}`;");
    }

    @Test
    public void testDivisionInASubstitution() {
        assertStringWithJavet(
                """
                        let i = 1;
                        const o = { return: 3 }, list = [9];
                        [
                          `${i++ / 2}`, `${i-- / 2}`, `${o.return / 2}`, `${list[0] / 2}`, `${(i) / 2}`, `${{} / 1}`, `${this / 1}`,
                          `${i++ / 2} ${3 / 4}/`, `${`${i / 2}` / 2}`, `${function () { } / 1}`, `${'}' / 1}`, `${/}/ / 1}`
                        ].join();""");
    }

    @Test
    public void testNestedTemplates() {
        assertStringWithJavet("""
                `a${`b${`c${{ d: '}' }.d}e`}f${((x) => { return `${x}}`; })('g')}`}h`;""", """
                const tag = (text, ...values) => text.raw.join('|') + values.join('|');
                tag`a${tag`b${1}c`}d${`}`}\\${${{ e: 1 }.e}`;""", """
                `${`${`${`${`${1 / 2}` / 2}` / 2}` / 2}` / 2}`;""");
    }

    @Test
    public void testRegularExpressionsInASubstitution() {
        assertStringWithJavet("""
                [
                  `${/[/}]/.source}`, `${/[`]/.source}`, `${/}/.test('}')}`, `${typeof /}/}`, `${/`/g.flags}`,
                  `${((a) => { return /}/ })(1)}`, `${((a) => { if (a) /}/.test(a); return 1; })(1)}`,
                  `${(() => { { } /`/.test(1); return 2; })()}`, `${[/}/, /`/].length}`, `${/=}/.source}`
                ].join();""");
    }
}
