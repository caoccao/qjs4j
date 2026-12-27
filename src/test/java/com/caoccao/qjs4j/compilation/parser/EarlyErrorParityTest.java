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

/**
 * Programs V8 refuses are refused, with V8's messages.
 * <p>
 * Each of these parsed: a parenthesized private name before {@code in}; {@code eval} or {@code arguments} as a class
 * name; {@code yield} in a class field initializer inside a generator; a {@code var} redeclaring a destructuring catch
 * parameter; a line break before an arrow's {@code =>}; {@code ()} as an expression (it evaluated to an empty array); a
 * parenthesized arrow parameter; and, in {@code v}-mode classes, {@code &&&} and mixed set operators.
 */
public class EarlyErrorParityTest extends BaseJavetTest {
    @Test
    public void testAcceptedFormsStillParse() {
        assertStringWithJavet("""
                class C { #x = 1; static m(o) { return #x in o } }
                String(C.m(new C()))""", "typeof ((a, b) => a + b)", "typeof (() => 1)", "typeof ((...a) => a)",
                "typeof ((a,) => a)", "typeof (async x => 1)", "typeof (async (x) => 1)", "String((1, 2))",
                "typeof ((a = 1) => a)", "try {} catch (e) { var e } 'ok'", "try {} catch ({ e }) { var f } 'ok'", """
                        function* g() { class C { x = 1; [(yield 2)] = 3 } return new C().x }
                        var it = g(); String(it.next().value)""");
    }

    @Test
    public void testArrowFunctionsAndParentheses() {
        assertErrorWithJavet("()", "(...a)", "(a, ...b)", "(a,)", "1 + ()", "a = ()", "()\n=> 1", "(x)\n=> 1",
                "async x\n=> 1", "async (x)\n=> 1", "((a)) => 1", "((a), b) => 1", "debugger\n()", "function f(){}\n()",
                "class C{}\n()");
    }

    @Test
    public void testAwaitOutsideAsyncCode() {
        assertStringWithJavet(
                """
                        const codes = [
                          'await x', 'await this.o', 'await new X', 'await [1]', 'await;', 'await + 1', 'var a = await x', 'var a = await x, b', '[await x]', '(await x)', 'if (await x) ;', 'throw await x', '() => await x', 'class C { x = await y }', 'class C { await x }',
                          'class C { static { await x } }', 'a ? await x : 1', 'a = await x', 'await\\nx', 'new await x', 'var await', 'var await = 1; await x', 'await() + 1', 'await ? 1 : 2', 'let x = 1 await', 'async function f() { function g() { await x } }',
                        ];
                        const wrappers = [(code) => code, (code) => `(function () { ${code} })`, (code) => `(async function () { ${code} })`, (code) => `(function* () { ${code} })`];
                        codes.flatMap((code) => wrappers.map((wrap) => {
                          try { (0, eval)(wrap(code)); return 'none'; } catch (error) { return String(error); }
                        })).join('\\n');""");
    }

    @Test
    public void testCallsAsTargetsAndMetaProperties() {
        assertStringWithJavet(
                """
                        const codes = [
                          'f() = 5', 'f() += 1', 'f() ??= 1', 'f() &&= 1', 'f()++', '--f()', 'for (f() of [1]);', 'for (f() in { a: 1 });', "'use strict'; f() = 5", '({ ...this } = a)', '({ ...a?.b } = a)', '({ ...f() } = a)',
                          "import.source('x')", 'import.foo', 'new import.foo', 'import.', 'import.if', "import.'x'", 'import.#x', 'import.met\\u0061', '({ m() { super.#a } })', '(class { #a; m() { super.#a } })', '(class { static { function arguments() { } } })', '(class { static { class arguments { } } })'];
                        globalThis.f = () => ({});
                        globalThis.a = {};
                        codes.map((code) => {
                          try { (0, eval)(code); return 'none'; } catch (error) { return String(error); }
                        }).join('\\n');""");
    }

    @Test
    public void testClassElementNames() {
        assertStringWithJavet(
                """
                        const codes = [
                          'class A { #constructor }', 'class A { #constructor() {} }', 'class A { get constructor() {} }', 'class A { *constructor() {} }', 'class A { async constructor() {} }', 'class A { async *constructor() {} }', 'class A { constructor = 1 }', "class A { 'constructor' = 1 }", "class A { ['constructor'] = 1 }",
                          'class A { static constructor() {} static constructor() {} }', 'class A { constructor() {} constructor() {} }', 'class A { prototype = 1 }', 'class A { prototype() {} }', 'class A { static prototype = 1 }', 'class A { static prototype() {} }', 'class A { static get prototype() {} }',
                          'class A { #a; #a }', 'class A { #a; #a() {} }', 'class A { #a() {} static #a() {} }', 'class A { get #a() {} set #a(v) {} }', 'class A { get #a() {} get #a() {} }', 'class A { get #a() {} set #a(v) {} #a }', 'class A { get #a() {} static set #a(v) {} }', 'class A { static get #a() {} static set #a(v) {} }',
                        ];
                        const wrappers = [(code) => code, (code) => `(function () { ${code} })`, (code) => `(async function () { ${code} })`, (code) => `(function* () { ${code} })`];
                        codes.flatMap((code) => wrappers.map((wrap) => {
                          try { (0, eval)(wrap(code)); return 'none'; } catch (error) { return String(error); }
                        })).join('\\n');""");
    }

    @Test
    public void testClassesAndCatchParameters() {
        assertErrorWithJavet("class C { #x; static m(o) { return (#x) in o } }", "class eval {}", "class arguments {}",
                "(class eval {})", "(class arguments {})", "function* g() { class C { x = yield } }",
                "function* g() { class C { x = () => yield } }", "try {} catch ([e]) { var e }",
                "try {} catch ({e}) { var e }", "try {} catch ([e]) { for (var e of []) {} }",
                "try {} catch ({ a: [b] }) { if (true) { var b } }");
    }

    @Test
    public void testDiagnosticsNameTheOffendingToken() {
        // An escape in a reserved word is reported where the grammar needs the keyword; a token the grammar did not
        // expect is named the way V8 names it, and so is the end of the input.
        assertErrorWithJavet("0 \\u0069n {}", "1 \\u0069nstanceof Object", "class B \\u0065xtends Object {}",
                "for (var x \\u0069n {}) ;", "do ; \\u0077hile (0)", "switch (1) { \\u0063ase 1: }",
                "async \\u0066unction f(){}", "for (var x \\u006ff []) ;", "function f(){new.\\u0074arget}",
                "function f(){ new.t\\u0061rget }", "function* g(){var yield}", "function* g(){let yield}",
                "function* g(){ var {yield} = {} }", "async () => 1 => 2", "a => 1 => 2", "a + b => 1", "(a)(b) => 1",
                "(a + b) => 1", "for x", "if x", "while x", "with x", "function f x", "({ get x {} })",
                "({ set x {} })", "({ get x( {} })", "x = {} /x/", "x = {} /", "x = (", "class A { m(", "var", "var 1",
                "var {a b} = {}", "x = `${", "x = `${a", "class A{m(){return this.#bad}}", "this.#bad",
                "class A{ #a; m(){ return this.#b } }", "class A{m(){ return #bad in this }}",
                "class A { m() { this.#u = 1; } }", "class A { m() { this.#u += 1; } }",
                "class A { m() { this.#u ??= 1; } }", "class A { m() { this.#u++; } }",
                "class A { m() { [this.#u] = [1]; } }", "class A { m() { return this?.#u; } }",
                "class A { m() { this.#u(); } }", "class A { m() { for (this.#v of []) ; } }",
                "class A { static m() { return super.#x; } }", "'use strict'; function f(a, a) {}",
                "function f(a, [a]) {}", "(a, a) => 1", "x = #y", "x = `${1 2}`", "x = 1 \"\\u0061\"", "0 \\u0065num",
                "0 \\u0079ield", "for (using of of []) ;", "var { 'a' } = {}", "let { [k] } = {}",
                "function f({ 1 }) {}", "var { 'a', b } = {}", "var { 'a' = 1 } = {}", "var { 'a' b } = {}",
                "var a \\u0062");
        assertErrorWithJavet("'use strict'; 0 \\u0079ield");
        assertIntegerWithJavet("""
                var using = 1;
                using
                x = 2;
                x + using""");
        // The forms these are close to still parse.
        assertStringWithJavet("String(async () => 1)", "String(a => b => 1)",
                "typeof function* g() { var x = yield; }");
    }

    @Test
    public void testDotsTemplatesAndRestElements() {
        // Two dots are two DOT tokens, a template substitution needs an expression, and a rest element in an
        // assignment pattern cannot be followed by a comma.
        assertStringWithJavet(
                """
                        ['var a = { b: 1 }; a..b', 'a..', '`${}`', '`${ }`', 'var a; [...a,] = []', 'var a; [...a, `[`] = []', 'var a; [...a] = [1, 2]; a.length',
                          'var a = {}; [...a[`[`]] = [1, 2]; JSON.stringify(a)']
                          .map(code => { try { return String(eval(code)); } catch (e) { return e.name; } }).join(' | ')""");
        // A rest element in a binding pattern cannot be followed by a comma either: the parser raised a Java
        // RuntimeException, which reached the host as an engine failure.
        assertErrorWithJavet("var [...a, b] = [1, 2]", "let [...a,] = []", "for (const [...a, b] of []) ;",
                "function f([...a, b]) {}", "try {} catch ([...a, b]) {}");
    }

    @Test
    public void testEscapes() {
        assertStringWithJavet(
                """
                        const codes = [
                          "'#x'", "'#x1'", "'#u'", "'#u12'", "'#u{'", "'#u{}'", "'#u{110000}'", "'#u{FFYZ}'", "'#u{12'", "'#u{0000000041}'", "'#8'", "'use strict'; '#8'", "'use strict'; '#07'", '`#x`', '`#u`', '`#u{110000}`', '`#u{12`', '`#1`', '`#08`', '`#8`', '`#0`', '`##1`', '`a${1}#u12`',
                          '(x => x)`#1`.raw[0]', '#u0061', '#u12', '#u0020', 'a#u12', '#x61', '/#u{110000}/u'];
                        codes.map((code) => {
                          try { return String((0, eval)(code.replaceAll('#', String.fromCharCode(92)))); } catch (error) { return error instanceof SyntaxError ? String(error) : 'no syntax error'; }
                        }).join('\\n');""");
    }

    @Test
    public void testFunctionBodiesAndClassElementNames() {
        assertErrorWithJavet("function f() {", "() => {", "(a + b) => 1", "class A { static {", "x = { a() {",
                "class A { async, }", "class A { async: 1 }", "'use strict'; function eval() {}",
                "'use strict'; function arguments() {}", "(a, b)\n=> 1", "(a, (b)) => 1");
        assertStringWithJavet("String((1, 2) + 1)", "String(((1)) + 1)",
                "const async = (a, b) => a + b; String(async(1, 2))", """
                        class A { async = 1; static async; 'async'() {} }
                        [new A().async, Object.hasOwn(A, 'async')].join()""");
    }

    @Test
    public void testMisplacedDeclarations() {
        assertStringWithJavet(
                """
                        const codes = [
                          'if (1) const a = 1', 'if (1) let a', 'if (1) let [a] = [1]', 'if (1) let\\na', 'if (1) class A {}', 'if (1) function f() {}', 'if (1) async function f() {}', 'if (1) async\\nfunction f() {}', 'if (1) function* f() {}', 'if (1) ; else const a = 1', 'if (1) l: function f() {}', 'if (1) { l: function f() {} }',
                          'while (0) const a = 1', 'while (0) let a = 1', 'while (0) let\\n{}', 'while (0) let = 1', 'while (0) class A {}', 'while (0) function f() {}', 'while (0) l: function f() {}', 'do const a = 1; while (0)', 'for (;0;) function f() {}', 'for (a of []) const a = 1', 'with ({}) function f() {}', 'with ({}) let a = 1',
                          'l: const a = 1', 'l: let a = 1', 'l: class A {}', 'l: function f() {}', 'l: m: function f() {}', 'l: function* f() {}', 'l: async function f() {}', 'l: if (1) function f() {}', 'function () {}', "'use strict'; if (1) function f() {}", "'use strict'; l: function f() {}", "'use strict'; while (0) function f() {}",
                          'using a', 'using a = null', '{ using a = null }', '{ using a }', 'if (1) using a = null', 'if (1) using\\na', 'while (0) using a = null', 'l: using a = null', 'switch (1) { case 1: using a = null }', 'switch (1) { case 1: { using a = null } }', 'class A { static { using a = null } }',
                        ];
                        const wrappers = [(code) => code, (code) => `(function () { ${code} })`, (code) => `(async function () { ${code} })`, (code) => `(function* () { ${code} })`];
                        codes.flatMap((code) => wrappers.map((wrap) => {
                          try { (0, eval)(wrap(code)); return 'none'; } catch (error) { return String(error); }
                        })).join('\\n');""");
    }

    @Test
    public void testModuleDiagnosticsNameTheOffendingToken() {
        moduleMode = true;
        assertErrorWithJavet("import a \\u0066rom 'x'", "import * \\u0061s ns from 'x'",
                "import { a \\u0061s b } from 'x'", "const a = 1; export { a \\u0061s b }",
                "export * \\u0061s x from 'y'", "import a from 'x' 1", "import { a from 'x'", "import a fro 'x'",
                "import a \\u0066ro 'x'");
    }

    @Test
    public void testPatternTargets() {
        assertStringWithJavet(
                """
                        const codes = [
                          'let [1] = x', "let ['a'] = x", 'let [this] = x', 'let [this.a] = x', 'let [new A] = x', 'let [-a] = x', 'let [(a)] = x', 'let [super] = x', 'let { a: 1 } = x', 'let { a: this.b } = x', 'let [await b] = x', 'let { a: await b } = x', 'let [yield] = x', 'let { #x: x } = y', '({ #x: 1 })', 'function f([1]) {}', 'function f({ a: 1 }) {}',
                          'try {} catch ([1]) {}', 'for (let [1] of []) ;', 'let [...1] = x', 'let [...this.a] = x', 'let { ...1 } = x', 'let [a,] = [1]', 'let { a: } = x', 'let [...] = x', '([1]) => 1', '([this.a]) => 1', '({ a: this.b = 1 }) => 1', '(a.b) => 1', '[a?.b.c] = [1]', '[(a?.b).c] = [1]', 'for (a?.b of []) ;', 'for (a?.b.c in {}) ;',
                          '({ set a(...b) {} })', 'class A { set a(...b) {} }', '({ set a() {} })', '({ set a(b, ...c) {} })', '({ get a(b) {} })', 'function* g(a = yield) {}', '({ *g(a = yield 1) {} })'];
                        const wrappers = [(code) => code, (code) => `(function () { ${code} })`, (code) => `(async function () { ${code} })`, (code) => `(function* () { ${code} })`];
                        codes.flatMap((code) => wrappers.map((wrap) => {
                          try { (0, eval)(wrap(code)); return 'none'; } catch (error) { return error instanceof SyntaxError ? String(error) : 'no syntax error'; }
                        })).join('\\n');""");
    }

    @Test
    public void testPrivateNamesBeginOnlyABrandCheck() {
        // A private name can begin a relational operand followed by `in`, parenthesized or not; anywhere else it is an
        // error. A blanket check on `(#` once rejected the valid parenthesized forms.
        assertStringWithJavet("""
                class C {
                  #x;
                  static m(o) {
                    return [
                      (#x in o),
                      ((#x in o)),
                      (#x in o) && 1,
                      (1, #x in o),
                      (#x in o, 2),
                      (#x in o in o),
                      (a => #x in a)(o),
                      #x in o ? 'y' : 'n',
                      [#x in o][0],
                      { a: #x in o }.a,
                      !(#x in o),
                    ].join();
                  }
                }
                [C.m(new C()), C.m({})].join(' | ')""");
        assertErrorWithJavet("class C { #x; static m(o) { return ((#x)) in o } }",
                "class C { #x; static m(o) { return #x } }", "class C { #x; static m(o) { return (#x) } }",
                "class C { #x; static m(o) { return (#x + 1) } }", "class C { #x; static m(o) { return (#x, 1) } }",
                "class C { #x; static m(o) { return (#x.y) } }", "class C { #x; static m(o) { return 1 + #x in o } }",
                "class C { #x; static m(o) { return a < #x in o } }",
                "class C { #x; static m(o) { return #x in #x in o } }",
                "class C { #x; static m(o) { for (#x in o); } }");
        // Outside every class the name is undeclared. V8's message ("Private field '#x' must be declared in an
        // enclosing class") is not qjs4j's, so only the error type is compared.
        assertStringWithJavet("try { eval('function f(o) { return #x in o }'); 'none' } catch (e) { e.name }");
    }

    @Test
    public void testRegExpEarlyErrorsAndCaseFolding() {
        assertErrorWithJavet("new RegExp('[a&&&b]', 'v')", "new RegExp('[a&&b&&]', 'v')", "new RegExp('[&&a]', 'v')",
                "new RegExp('[a&&&]', 'v')", "new RegExp('[a!!b]', 'v')", "new RegExp('[a&&b--c]', 'v')",
                "new RegExp('[ab&&c]', 'v')", "new RegExp('[a-z--b]', 'v')", "new RegExp('[(]', 'v')",
                "new RegExp('a', 'zz')", "new RegExp('(')", "/[(]/v");
        assertBooleanWithJavet("/[İ]/iu.test('i')", "/İ/iu.test('i')", "/[ı]/iu.test('i')", "/[ı]/iu.test('I')",
                "/[i]/iu.test('İ')", "/[I]/iu.test('ı')", "/[İ]/iu.test('İ')", "/[^İ]/iu.test('i')",
                "/[ſ]/iu.test('S')", "/K/iu.test('\\u212A')", "/[]/v.test('a')", "/[^]/v.test('a')",
                "/[\\q{abc|d}--d]/v.test('abc')", "/[[a-z]--[aeiou]]/v.test('e')", "/[[a-z]&&[aeiou]]/v.test('e')",
                "/[a&&b&&c]/v.test('a')", "/[a--b--c]/v.test('a')", "/[a-c]/v.test('b')");
    }

    @Test
    public void testSuper() {
        assertStringWithJavet(
                """
                        const codes = [
                          'class A extends Object { constructor() { new super() } }', 'class A extends Object { constructor() { new super()() } }', 'class A extends Object { constructor() { super(); new super.x() } }', 'class A extends Object { constructor() { super } }', 'class A { m() { super?.x } }', '({ m() { super?.[0] } })', '({ m() { new super.x } })',
                          'super?.x', 'super()', 'super.x', 'new super()', 'class A { constructor() { super() } }', 'class A { static { super() } }', 'class A extends Object { x = super() }',
                        ];
                        const wrappers = [(code) => code, (code) => `(function () { ${code} })`, (code) => `(async function () { ${code} })`, (code) => `(function* () { ${code} })`];
                        codes.flatMap((code) => wrappers.map((wrap) => {
                          try { (0, eval)(wrap(code)); return 'none'; } catch (error) { return String(error); }
                        })).join('\\n');""");
    }

    @Test
    public void testSuperInNestedFunctions() {
        // Only methods and class initializers have a super class, and an arrow function shares the one around it.
        assertStringWithJavet(
                """
                        const codes = ['super.x', "super['x']", 'super.x()', 'new super.x', 'super()', 'super.#p', 'super?.x', 'typeof super.x'];
                        const functions = [(code) => `(function () { ${code} })`, (code) => `(function (a = ${code}) { })`, (code) => `(function* () { ${code} })`, (code) => `(async function () { ${code} })`, (code) => `(() => { ${code} })`, (code) => `((a = ${code}) => a)`, (code) => `({ m() { ${code} } })`, (code) => `({ f: function () { ${code} } })`, (code) => `(class { constructor() { ${code} } })`, (code) => `(class { x = ${code} })`, (code) => `(class { [${code}]() { } })`, (code) => `(class extends (${code}) { })`];
                        const wrappers = [(code) => `({ m() { ${code} } })`, (code) => `(class extends Object { constructor() { ${code} } })`, (code) => `(class { static { ${code} } })`, (code) => `(class { x = ${code} })`, (code) => `(function () { ${code} })`];
                        codes.flatMap((code) => functions.flatMap((inner) => wrappers.map((outer) => {
                          try { (0, eval)(outer(inner(code))); return 'none'; } catch (error) { return error instanceof SyntaxError ? String(error) : 'none'; }
                        }))).join('\\n');""");
    }

    @Test
    public void testTargetsAfterOptionalChains() {
        // Parentheses end an optional chain, so what follows them can be assigned.
        assertStringWithJavet(
                """
                        const codes = ['(a?.b).c = 5', '(a?.b).c += 5', '(a?.b).c++', '--(a?.b).c', '(a?.b)["c"] = 6', '[(a?.b).c] = [7]', '(a?.f()).b = 8', '(a?.f)().b = 9', '(a?.b) = 1', 'a?.b = 1', 'a?.b.c = 1', 'a?.b.c++', 'a?.f().b = 1', '(a?.b)++', 'a?.["b"] = 1', '((a?.b)).c = 1', 'delete (a?.b).c'];
                        codes.map((code) => {
                          const a = { b: { c: 1 }, f() { return this ?? a; } };
                          try { return JSON.stringify([eval(code), a]); } catch (error) { return String(error); }
                        }).join('\\n');""");
    }

    @Test
    public void testUnexpectedTokens() {
        assertStringWithJavet(
                """
                        const codes = [
                          '({ a, = } = c)', '({ a, / b })', '({ : a })', '({ ; a })', '({ class })', '({ enum })', '({ a class })', '({ async a: 1 })', '({ * get a() {} })', '({ [a] })', "({ 'a' })", '({ a b })', 'class @ {}', 'a @ b', '({ @ : a })', 'new . x', 'new .', '1 debugger', 'x with (a) {}',
                          'var { if a } = b', 'var { if } = b', 'var { a b } = c', "var { 'a' } = b", 'var { in, a } = b', 'let { ...a, b } = c', 'let { ...a class } = c', 'let [...a, b] = c', 'let [...a class] = c', 'a ** b ** import c', 'import c', 'x = import', 'import()', 'import(a, b, c)', 'new import(a)', 'new import.meta',
                          '-a ** b', 'a ** !b ** c', '(-a) ** b', 'a || b ?? c', 'a ?? b || c', 'a && b ?? c', 'a ?? b && c', '(a && b) ?? c', 'a.', 'a.1', "a.'b'", 'a?.', 'a?.1', 'for (;;', 'if (', '`${', '`${a', '`${a b}`'];
                        const wrappers = [(code) => code, (code) => `(function () { ${code} })`, (code) => `(async function () { ${code} })`];
                        codes.flatMap((code) => wrappers.map((wrap) => {
                          try { (0, eval)(wrap(code)); return 'none'; } catch (error) { return error instanceof SyntaxError ? String(error) : 'no syntax error'; }
                        })).join('\\n');""");
    }

    @Test
    public void testUpdateTargets() {
        assertStringWithJavet(
                """
                        const codes = [
                          '1++', '++1', 'this++', '++this', '(a, b)++', '((a))++', '++(a.b)', 'a?.b++', '++a?.b', '[a]++', '({ a })++', '`a`++', 'a`b`++', 'a+b++', '(a + b)++', '-a++', '(-a)++', '++-a', '++a++', '(a = b)++', '(a ? b : c)++', 'f()++', '++f()', 'f()()++', 'new F++', 'new F.x++', 'new F().x++', '(() => {})++',
                          '(class {})++', 'null++', '1n++', '/x/++', "'x'++", 'async++', 'let++', 'eval++', "'use strict'; eval++", "'use strict'; ++arguments", "'use strict'; (eval)++", "'use strict'; let++", 'yield++', '({ m() { super.x++ } })', 'class A { #b; m() { this.#b++ } }', 'class A { #b; m() { this?.#b++ } }', 'function f() { new.target++ }',
                        ];
                        const wrappers = [(code) => code, (code) => `(function () { ${code} })`, (code) => `(async function () { ${code} })`, (code) => `(function* () { ${code} })`];
                        codes.flatMap((code) => wrappers.map((wrap) => {
                          try { (0, eval)(wrap(code)); return 'none'; } catch (error) { return String(error); }
                        })).join('\\n');""");
    }

    @Test
    public void testYieldAndAwaitInArrowFunctions() {
        // An arrow function is not part of the generator, the async function or the parameters around it.
        assertStringWithJavet(
                """
                        const codes = ['yield 1', 'yield', 'await 1', 'await', 'yield: 1', 'await: 1', 'var yield', 'let await', 'function yield() { }', 'class yield { }', 'class { [yield] = 1 }', 'for await (var x of y);'];
                        const arrows = [(code) => `(() => { ${code} })`, (code) => `(async () => { ${code} })`, (code) => `(() => (${code}))`, (code) => `(async () => (${code}))`, (code) => `((a = ${code}) => a)`, (code) => code];
                        const wrappers = [(code) => `(function* () { ${code} })`, (code) => `(async function () { ${code} })`, (code) => `(async function* () { ${code} })`, (code) => `(function* (a = ${code}) { })`, (code) => `(async function (a = ${code}) { })`, (code) => `(async (a = ${code}) => a)`, (code) => `'use strict'; (function* () { ${code} })`, (code) => `(class { static { ${code} } })`];
                        const results = codes.flatMap((code) => arrows.flatMap((arrow) => wrappers.map((wrap) => {
                          try { (0, eval)(wrap(arrow(code))); return 'none'; } catch (error) { return error instanceof SyntaxError ? String(error) : 'none'; }
                        })));
                        const values = [
                          (function* () { var f = () => { var yield = 5; return yield; }; return f(); })().next().value, (function* (a = () => typeof yield) { return a(); })().next().value, (function* () { return (() => { yield: 1; return 2; })(); })().next().value,
                          typeof (async (a = async () => await 3) => a())().then, (function* (a = async () => await 3) { yield typeof a(); })().next().value, (function* () { return (() => function* () { yield 1; })()().next().value; })().next().value];
                        [...results, ...values].join('\\n');""");
    }
}
