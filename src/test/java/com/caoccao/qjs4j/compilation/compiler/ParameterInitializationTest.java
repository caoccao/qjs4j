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
package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * The parameters of a function are initialized one after another: a default value and a pattern see the parameters
 * before them, the names of their patterns included, and reading one that comes later is a ReferenceError. Compared
 * with V8.
 */
public class ParameterInitializationTest extends BaseJavetTest {
    @Test
    public void testADefaultValueSeesTheNamesOfEarlierPatterns() {
        assertStringWithJavet("""
                function f({ a, b }, c = a + b) { return [a, b, c].join(); }
                f({ a: 1, b: 2 });""", """
                function f([a, [b]], { c = a + b, d = c * 2 } = {}, [e = d] = []) { return [a, b, c, d, e].join(); }
                f([1, [2]]);""", """
                const f = ({ x: { a } = { a: 5 } }, b = a, { [`k${b}`]: c }) => [a, b, c].join();
                f({}, undefined, { k5: 'computed' });""", """
                function f({ a, ...others }, count = Object.keys(others).length) { return [a, count].join(); }
                f({ a: 1, b: 2, c: 3 });""", """
                function f({ a }, b = (a = 7, 1)) { return [a, b].join(); }
                f({ a: 1 });""");
    }

    @Test
    public void testAnEarlierParameterCannotReadALaterOne() {
        assertStringWithJavet("""
                var b = 'outer';
                function f({ a = b }, b) { return a; }
                try { f({}, 1); } catch (e) { e.name + ': ' + e.message; }""", """
                var r = 'outer';
                function f(a = r, ...r) { return a; }
                try { f(); } catch (e) { e.name + ': ' + e.message; }""", """
                function f([a = typeof b], { b }) { return a; }
                try { f([], { b: 1 }); } catch (e) { e.name + ': ' + e.message; }""", """
                function f({ [b]: a }, b) { return a; }
                try { f({}, 1); } catch (e) { e.name + ': ' + e.message; }""", """
                function f(a = (b = 1), { b }) { return a; }
                try { f(undefined, {}); } catch (e) { e.name + ': ' + e.message; }""", """
                function f({ a = eval('b') }, b) { return a; }
                try { f({}, 1); } catch (e) { e.name + ': ' + e.message; }""", """
                function f(...[a = b, b]) { return a; }
                try { f(undefined, 1); } catch (e) { e.name + ': ' + e.message; }""", """
                function f({ a = a }) { return a; }
                try { f({}); } catch (e) { e.name + ': ' + e.message; }""");
        assertStringWithJavet("""
                function f({ a, b = a }, c) { return [a, b, c].join(); }
                [f({ a: 1 }, 2), f({ a: 1, b: undefined }, 3), f({ a: 1, b: null })].join('|');""");
    }

    @Test
    public void testClosuresOfTheParameterListShareTheParameters() {
        assertStringWithJavet("""
                function f(read = () => [a, rest.length].join(), { a }, ...rest) {
                  var inList = read();
                  a = 'changed';
                  return [inList, read()].join('|');
                }
                f(undefined, { a: 1 }, 2, 3);""", """
                function f({ a }, read = () => a) { var a = 'of the body'; return [a, read()].join(); }
                f({ a: 'parameter' });""",
                """
                        function f({ a }, read = () => eval('a')) { var a; var before = a; a = 2; return [before, read()].join(); }
                        f({ a: 1 });""");
    }

    @Test
    public void testEveryKindOfFunctionInitializesItsParametersInOrder() {
        assertStringWithJavet("""
                class C { constructor({ a }, b = a) { this.v = a + b; } static m([a], b = a) { return a + b; }
                  set s({ a, b = a }) { this.v = a + b; } }
                const c = new C({ a: 2 });
                const constructed = c.v;
                c.s = { a: 5 };
                [constructed, C.m([3]), c.v].join();""", """
                function* g({ a }, b = a) { yield a + b; }
                const o = { async *m([a], b = a) { yield a + b; }, get({ a }, b = a) { return a + b; } };
                [g({ a: 1 }).next().value, o.get({ a: 4 }), typeof o.m([1]).next].join();""", """
                class P { constructor(...values) { this.values = values; } }
                class Q extends P { constructor({ a }, b = a, ...[c = b]) { super(a, b, c); } }
                new Q({ a: 1 }).values.join();""");
    }

    @Test
    public void testExpressionsRunInTheOrderOfTheList() {
        assertStringWithJavet("""
                var log = [];
                function f({ [(log.push('key'), 'x')]: a }, b = log.push('default'), { y: c = log.push('inner') },
                    ...[d = log.push('rest')]) { log.push('body'); return log.join(); }
                f({ x: 1 }, undefined, {});""", """
                var log = [];
                function f({ get }, b = log.push('default'), { c }) {}
                try { f({ get get() { log.push('getter'); } }, undefined, null); } catch (e) { log.push(e.name); }
                log.join();""", """
                var log = [];
                function f([a], b = log.push('never')) {}
                try { f(null); } catch (e) { log.push(e.name); }
                log.join();""");
    }

    @Test
    public void testHotFunctionsKeepTheOrder() {
        assertStringWithJavet("""
                function f({ a, b }, c = a + b) { return a * b + c; }
                function g([a, b = a], ...[c = b]) { return a + b + c; }
                let sum = 0;
                for (let i = 0; i < 20000; i++) { sum += f({ a: i, b: 1 }) + g([i]) + g([i, 2], 3); }
                String(sum);""", """
                function f({ a = b }, b) { return a; }
                let caught = 0, sum = 0;
                for (let i = 0; i < 5000; i++) {
                  try { sum += f(i % 2 ? { a: i } : {}, 1); } catch (e) { caught += e instanceof ReferenceError; }
                }
                [caught, sum].join();""");
    }
}
