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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** Untagged template literals convert and concatenate their substitutions as V8 does. */
public class TemplateLiteralCompilerTest extends BaseJavetTest {
    @Test
    public void testConversionErrorPosition() {
        assertStringWithJavet(
                """
                        function first(o) {
                          const a = 1;
                          return `a${a}
                            ${o}b`;
                        }
                        function second(o) {
                          return `${1}${o}
                           ${o}`;
                        }
                        function third(o) {
                          const text = 'q' + `a${1}b${
                            o}`;
                          return text;
                        }
                        const position = (f) => {
                          try { f(Symbol('q')); } catch (e) { return /(?:first|second|third)[^\\n]*?:(\\d+:\\d+)/.exec(e.stack)[1]; }
                        };
                        [position(first), position(second), position(third)].join()
                        """);
    }

    @Test
    public void testConversionErrors() {
        assertErrorWithJavet("`${Symbol('q')}`", "`a${Symbol('q')}`", "`${Symbol('q')}b`", "`a${Symbol('q')}b`",
                "`${{ [Symbol.toPrimitive]: () => Symbol('q') }}`", "`${{ [Symbol.toPrimitive]: () => ({}) }}`",
                "`${{ toString: null, valueOf: null }}b`", "`a${{ toString() { throw new RangeError('own'); } }}`");
    }

    @Test
    public void testConversionOrder() {
        assertStringWithJavet(
                """
                        const log = [];
                        const o = (name) => ({
                          toString() { log.push('string ' + name); return name; },
                          valueOf() { log.push('value ' + name); return name; },
                        });
                        const text = `${(log.push('first'), o('a'))}-${(log.push('second'), o('b'))}${(log.push('third'), o('c'))}`;
                        [text, ...log].join()
                        """,
                """
                        const hints = [];
                        const o = { [Symbol.toPrimitive](hint) { hints.push(hint); return hint; } };
                        [`${o}`, `a${o}`, `${o}b`, `${o}${o}`, `${`${o}`}`, ...hints].join()
                        """,
                """
                        let log = '';
                        try { `${{ toString() { log += 'a'; throw new Error('stop'); } }}${log += 'b'}`; } catch (e) { log += e.message; }
                        log
                        """);
    }

    @Test
    public void testIgnoresAReplacedConcat() {
        assertStringWithJavet("""
                const concat = String.prototype.concat;
                String.prototype.concat = () => 'replaced';
                try { `a${1}b${2}` + `${3}` + 'c'.concat('d'); } finally { String.prototype.concat = concat; }
                """, """
                const concat = String.prototype.concat;
                delete String.prototype.concat;
                try { `a${1}b${2}`; } finally { String.prototype.concat = concat; }
                """);
    }

    @Test
    public void testSubstitutionsOfEveryKind() {
        assertStringWithJavet("``", "`a`", "`${''}`", "`${1}`", "`${1}${2}`", "`${1}a${2}`", "`a${1}${2}`",
                "`${1 + 2}${'x' + 1}${-0}${1e21}${.1}${5n}`", "`${null}${undefined}${true}${typeof 1}${!0}${void 0}`",
                "`${[1, [2, 3]]}${/a+/g}${() => 1}`", "`${'5' - 2}${2 ** 3}${1 < 2}${1 && [2]}${null ?? [3]}`",
                "`${`${1}a`}${`b${`c${2}`}`}`", "`\\u{1F600}${'\\uD83D'}${'\\uDE00'}`", """
                        let i = 5;
                        `${i++}${++i}${i--}${i}${i = 7}${(1, 2)}${i ? 'yes' : 'no'}`
                        """, """
                        function* parts() { return `${yield 1}-${yield 2}`; }
                        const g = parts();
                        [g.next().value, g.next('a').value, g.next({ toString: () => 'b' }).value].join()
                        """,
                """
                        const out = [];
                        for (const x of ['a', 1, 0.5, null, [1, 2], { toString: () => 'o' }]) out.push(`${x}:${x}`, `<${x}>`, `${x}`);
                        out.join()
                        """,
                """
                        const o = { a: 1 };
                        const k = 'b';
                        o[`${k}${1}`] = 2;
                        class C { [`${k}2`]() { return `${this.constructor.name}`; } static [`s${k}`] = 3; }
                        [Object.keys(o).join(), new C().b2(), C.sb].join()
                        """);
    }
}
