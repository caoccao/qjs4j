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

/** The lists of {@code var}, {@code let} and {@code const} declarations, and where {@code let} begins one. */
public class VariableDeclarationTest extends BaseJavetTest {
    @Test
    public void testAConstantNeedsAnInitializer() {
        assertErrorWithJavet("const a;", "const a = 1, b;", "for (const a; ;) break;", "for (const a = 1, b; ;) break;",
                "for (const a, b of []) ;", "for (const a, b in {}) ;");
        assertStringWithJavet("""
                const texts = [];
                for (const a of [1, 2]) texts.push(a);
                for (const a in { b: 0 }) texts.push(a);
                for (const a = 3; ;) { texts.push(a); break; }
                texts.join();""");
    }

    @Test
    public void testALexicalListDeclaresANameOnce() {
        assertErrorWithJavet("for (let a, a; ;) break;", "for (let a, b, a; ;) break;",
                "for (const a = 0, a = 1; ;) break;", "for (let a, [b, a] = []; ;) break;",
                "for (let { a, b: a } = {}; ;) break;", "for (using a = null, a = null; ;) break;",
                "for (let a, \\u0061; ;) break;", "for (let a, a of []) ;", "for (const a, a in {}) ;",
                "async function f() { for (await using a = null, a = null; ;) break; }",
                "function f() { for (let a, a; ;) break; }", "let a, b, a;", "let a, a = ;", "{ const a = 1, a = 2; }");
        assertStringWithJavet("""
                const texts = [];
                for (var a = 1, a = 2; a < 4; a++) texts.push(a);
                for (let a = 1, b = a; a < 3; a++) { let a = 'inner' + b; texts.push(a); }
                for (let a of [a => a]) texts.push(typeof a);
                texts.join();""");
    }

    @Test
    public void testALineBreakAfterLetDoesNotEndADeclaration() {
        assertStringWithJavet("""
                let
                x = 5;
                typeof x + x + Object.hasOwn(globalThis, 'x');""", """
                let
                { a, b } = { a: 1, b: 2 };
                a + ',' + b;""", """
                let result = 'none';
                switch (1) {
                  case 1:
                    let
                    { a } = { a: 3 };
                    result = 'a' + a;
                }
                result + typeof a;""", """
                (function () {
                  let
                  y = 6
                  , z = 7;
                  return y + ',' + z;
                })();""");
        assertErrorWithJavet("let\n{}", "let\n{ 0 }", "{ let\n{} }", "let\na, a;", "let\nlet;");
    }

    @Test
    public void testAListNeedsItsCommasAndNames() {
        assertErrorWithJavet("var , b;", "var , ;", "var ;", "var a, , b;", "var a,;", "var a, b,;", "const , a = 1;",
                "const a = 1, , b = 2;", "let a, , b;", "let a,;", "for (var , a; ;) break;",
                "for (var a, , b; ;) break;", "for (var , a of []) ;", "for (var a, in {}) ;", "{ var , b; }",
                "function f() { var , b; }");
        assertStringWithJavet("""
                var a = 1, b
                , c = 3;
                [a, b, c].join();""", """
                const texts = [];
                for (let i = 0, j = 5, k; i < j; i++, j--) texts.push(i + j);
                texts.join();""");
    }

    @Test
    public void testAPatternNeedsAnInitializer() {
        assertErrorWithJavet("let {};", "let [];", "let { a };", "let [a];", "let { a }, b;", "let b, { a };",
                "let { a } = {}, [b];", "var {};", "var [a];", "const {};", "const { a };", "for (let {}; ;) break;",
                "for (var []; ;) break;", "for (const { a }; ;) break;", "for (let i = 0, {}; ;) break;", "{ let {}; }",
                "function f() { let {}; }", "class A { static { let []; } }");
        assertStringWithJavet("""
                let {} = 0, [] = '', { length } = 'abc';
                String(length);""", """
                const texts = [];
                for (let { length } of ['a', 'bc']) texts.push(length);
                for (const [first] in { xy: 0, z: 0 }) texts.push(first);
                for (var {} of [1, 2]) texts.push('empty');
                for (let { a } = { a: 1 }; a < 3; a++) texts.push(a);
                texts.join();""");
    }

    @Test
    public void testLetIsAVariableWhereNoDeclarationCanBe() {
        assertStringWithJavet("""
                var let = 1, texts = [];
                if (0) let
                texts.push('after if');
                if (0) let
                { texts.push('block'); }
                do let
                while (0)
                label: let
                yield: texts.push('label');
                texts.join() + let;""", """
                var let = 1, a = 2;
                let , a;
                (let, a) + '';""", """
                var let = 1, text = '';
                let
                debugger;
                let
                with ({ a: 'of with' }) text = a;
                text + let;""");
        assertErrorWithJavet("if (0) let\n[a] = [];", "if (0) let {}", "while (0) let a;", "if (0) let [a] = [];",
                "let\nenum", "let\nd\\u0065bugger");
    }
}
