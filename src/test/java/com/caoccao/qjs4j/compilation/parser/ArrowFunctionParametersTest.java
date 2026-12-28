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
 * The parameters of an arrow function are read as an expression in parentheses until {@code =>} shows what they are.
 * They may end with a comma or a rest parameter whatever they start with, and what is not a parameter is refused.
 */
public class ArrowFunctionParametersTest extends BaseJavetTest {
    @Test
    public void testAwaitAndYieldCannotBeInParameters() {
        assertErrorWithJavet("async function f() { (a = await 1) => 0 }", "async function f() { ([a = await 1]) => 0 }",
                "async function f() { ({ a = await 1 }, ...r) => 0 }", "async function f() { ({ [await 1]: a }) => 0 }",
                "async function f() { (a, ...[b = await 1]) => 0 }", "function* g() { (a = yield) => 0 }",
                "function* g() { ([a = yield], ...r) => 0 }", "function* g() { ({ [yield]: a }) => 0 }",
                "function* g() { (...[a = yield]) => 0 }");
        // A function in a default value has an await and a yield of its own.
        assertStringWithJavet("""
                async function f() { return ([a = async () => await 1], ...r) => typeof a }
                function* g() { yield ([a = function* () { yield 1 }], ...r) => a().next().value }
                typeof f() + g().next().value([])""");
    }

    @Test
    public void testDirectiveInTheBodyReservesParameterNames() {
        assertErrorWithJavet("(implements) => { 'use strict' }", "yield => { 'use strict' }",
                "async (private) => { 'use strict' }", "async static => { 'use strict' }", "(let) => { 'use strict' }",
                "eval => { 'use strict' }", "(a, arguments) => { 'use strict' }", "(...package) => { 'use strict' }",
                "([interface]) => { 'use strict' }", "({ x: public }) => { 'use strict' }");
        // V8 blames the directive for these, as the parameters do not allow it.
        assertErrorWithJavet("({ implements }) => { 'use strict' }", "(eval = 1) => { 'use strict' }",
                "({ a }) => { 'use strict' }");
        assertErrorWithJavet("(implements, implements) => { 'use strict' }", "(eval, { eval }) => { 'use strict' }");
        assertStringWithJavet(
                """
                        Function('return [(implements) => implements, (let) => { "not strict"; return let; }, (a) => { "use strict"; return a; }]')()
                          .map(f => f(1)).join()""",
                "Function('return (implements, { yield: y = implements }) => y')()(1, {}) + ''");
    }

    @Test
    public void testEarlyErrorsAfterAPattern() {
        assertErrorWithJavet("([a], ...a) => 0", "([a, a], ...r) => 0", "({ a }, a,) => 0", "([a], ...r) => { let r }",
                "([a], b,) => { const b = 1 }", "([a], ...r) => { 'use strict' }", "([a],) => { 'use strict' }",
                "([a], ...this) => 0", "([a], ...1) => 0", "'use strict'; ([a], ...eval) => 0",
                "'use strict'; ([a], ...static) => 0");
    }

    @Test
    public void testInOperatorInTheHeadOfAForLoop() {
        assertStringWithJavet("""
                const results = [];
                for (let f = ([a = 1 in [1, 2]], ...r) => [a, r]; results.length < 1;) results.push(f([], 3));
                for (let f = ({ a } = 'x' in {}, b = 'length' in [],) => [a, b]; results.length < 2;) results.push(f());
                for (let f = (...[a = 0 in [1]]) => a; results.length < 3;) results.push(f());
                JSON.stringify(results)""");
    }

    @Test
    public void testListsThatStartWithAContextualKeyword() {
        assertStringWithJavet("""
                JSON.stringify([
                  ((async, ...r) => [async, r])(1, 2, 3),
                  ((from, b,) => [from, b])(1, 2),
                  ((of = 1, ...r) => [of, r])(),
                  ((as,) => as)(1),
                  ((get, set, ...r) => [get, set, r])(1, 2, 3)
                ])""", """
                // An indirect eval is not strict, so these are names in both modes.
                JSON.stringify((0, eval)(`[
                  ((let, ...r) => [let, r])(1, 2),
                  ((yield,) => yield)(1),
                  ((await, ...r) => [await, r])(1, 2),
                  ((static = 1, ...r) => [static, r])()
                ]`))""");
    }

    @Test
    public void testListsThatStartWithAPattern() {
        assertStringWithJavet("""
                JSON.stringify([
                  (([a, b] = [1, 2], ...r) => [a, b, r])(),
                  (([a, b] = [1, 2], ...r) => [a, b, r])([3, 4], 5, 6),
                  (([a], ...r) => [a, r])([1], 2, 3),
                  (({ a }, ...r) => [a, r])({ a: 1 }, 2),
                  (({ a } = {}, ...r) => [a, r])(),
                  (([], ...r) => r)([], 1),
                  (({}, ...r) => r)(1, 2),
                  (([a], ...[b, ...c]) => [a, b, c])([1], 2, 3, 4),
                  (([a], ...{ length, 0: b }) => [a, length, b])([1], 2, 3),
                  (([a],) => a)([1]),
                  (({ a }, b,) => [a, b])({ a: 1 }, 2),
                  (([a] = [1], b = 2,) => [a, b])()
                ])""", """
                JSON.stringify([
                  (([a, b] = [1, 2], ...r) => 0).length,
                  (([a], b, ...r) => 0).length,
                  (([a],) => 0).length,
                  String(([a, b] = [1, 2], ...r) => 0)
                ])""", """
                const nested = ([a = ([b], ...s) => [b, s]], ...r) => ([c], ...t) => [a([1], 2), r, c, t];
                JSON.stringify(nested([], 3)([4], 5))""", """
                class C { x = ([a = this], ...r) => a === this && r.length; }
                [new C().x([], 1, 2), true ? ([a], ...r) => a : 0, `${(([a], ...r) => a + r)([1], 2)}`].join()""");
        assertErrorWithJavet("([a], ...r)", "([a],)", "([a], ...r) + 1", "([a], ...r)\n=> 0", "([a],)\n=> 0",
                "([a], ...r, b) => 0", "([a], ...r,) => 0", "([a], ...r = 1) => 0", "([a],, b) => 0", "([a], ...) => 0",
                "(a, ...r, b) => 0", "(...r,) => 0", "(...r = 1) => 0");
    }

    @Test
    public void testParametersCannotBeParenthesized() {
        assertErrorWithJavet("((a)) => 0", "((a), ...r) => 0", "((a),) => 0", "(a, (b), ...r) => 0", "((a, b)) => 0",
                "((a, b), ...r) => 0", "(([a]), ...r) => 0", "((a) = 1) => 0", "([(a)]) => 0", "([(a) = 1], ...r) => 0",
                "([...(a)]) => 0", "({ a: (b) }) => 0", "({ a: (b = 1) }, ...r) => 0", "({ ...(a) }) => 0");
        assertStringWithJavet(
                """
                        JSON.stringify((([a = (1)], b = (2, 3), { [('c')]: c }, ...r) => [a, b, c, r])([], undefined, { c: 4 }))""");
    }

    @Test
    public void testPropertyNamesInParameters() {
        assertStringWithJavet(
                """
                        JSON.stringify((({ null: a, true: b, 1n: c, 0x2: d, 'e f': e, [`g`]: g }, ...r) => [a, b, c, d, e, g, r])(
                          { null: 1, true: 2, 1: 3, 2: 4, 'e f': 5, g: 6 }, 7))""",
                """
                        JSON.stringify([
                          (({ get = 1, set = 2 }) => [get, set])({ set: 3 }),
                          (({ get = 1 }, ...r) => [get, r])({}, 4)
                        ])""", """
                        let get, set;
                        ({ get = 1, set = 2 } = { get: 3 });
                        JSON.stringify([get, set, { get a() { return 4 } }.a, { get: 5, set() {} }.get])""");
        assertErrorWithJavet("({ get = 1 })", "({ get a = 1 })");
    }

    @Test
    public void testRestElementsAreLast() {
        assertErrorWithJavet("([...a,]) => 0", "([...a, b]) => 0", "([...a,], ...r) => 0", "({ ...a, }) => 0",
                "({ ...a, b }) => 0", "({ ...a, }, ...r) => 0", "({ ...{ a } }) => 0", "({ ...[a] }, ...r) => 0",
                "let a; [...a, ] = []", "let a; [...a, /* ] */] = []", "let a; [...a,,] = []",
                "let a, b; [...a, b] = []", "let a; [[...a,]] = [[]]", "let a; ({ ...a, } = {})",
                "let a, b; ({ ...a, b } = {})", "let a; for ([...a,] of []) ;", "let a; for ({ ...a, } of []) ;");
        // A comma belongs to the rest element only if it follows it in the same pattern.
        assertStringWithJavet("""
                let a, b, c;
                [a = `,]`, ...b] = [undefined, 1];
                [c = /,]/.source, ...b[[...'0',]]] = [undefined, 2];
                JSON.stringify([a, b, c])""", """
                JSON.stringify([
                  (([a = `,]`, ...b]) => [a, b])([undefined, 1]),
                  (([a = [...'12',], ...b], ...r) => [a, b, r])([], 1),
                  (({ a = { ...{ b: 1 }, }, ...c }) => [a, c])({ c: 2 })
                ])""", """
                const a = [1], o = { b: 2 };
                JSON.stringify([[...a, 3], [...a,], { ...o, c: 4 }, { ...o, }, Math.max(...a, ...a,)])""");
    }

    @Test
    public void testWhatIsNoParameterList() {
        assertErrorWithJavet("[a] => 0", "[] => 0", "0, { a } => 0", "0, {} => 0", "this => 0", "1 + (a, ...r) => 0",
                "function f() { new.target => 0 }", "(this) => 0", "(this, a) => 0", "([this], ...r) => 0",
                "function f() { (new.target, a) => 0 }", "(1, ...r) => 0", "(a.b, ...r) => 0", "([a()], ...r) => 0",
                "({ a: 1 }, ...r) => 0", "({ a() {} }, ...r) => 0", "({ get a() { return 1 } }, ...r) => 0",
                "([a], b += 1) => 0", "([a], b => 1) => 0", "(a + b, ...r) => 0", "(function () {},) => 0");
    }
}
