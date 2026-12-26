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
 * {@code async} in an expression: the start of an async function, of an async arrow function, or a variable that is
 * called like any other. Compared with V8.
 */
public class AsyncFunctionExpressionTest extends BaseJavetTest {
    @Test
    public void testALineBreakAfterAsync() {
        assertStringWithJavet(
                """
                        var async = 5, name = (code) => eval(code).constructor.name;
                        [name('async a => 1'), name('async\\na => 1'), name('async (a) => 1'), name('async\\nfunction f() { } f')].join();""");
    }

    @Test
    public void testAnAsyncFunctionIsAnOperandLikeAnyOther() {
        assertStringWithJavet("""
                [
                  typeof (async function () { } || 1), async function () { } && 5, async function () { } ? 1 : 2,
                  (async function () { } + 1).length, async function () { } instanceof Function,
                  async function n() { } === 1, async function n() { }.name, async function n() { }['a', 'name'],
                  async function n() { }.x = 5, async function n() { }.x ??= 6, async function n() { }.x++,
                  `${async function n() { }.name}`, typeof async function () { }
                ].join();""", """
                let name;
                try { new async function () { }; } catch (error) { name = error.name; }
                try { class A extends async function () { } { } } catch (error) { name += error.name; }
                name;""");
        assertErrorWithJavet("(async function n() { } = 1);", "(async function n() { } => 1);",
                "(async function n() { }?.x = 1);");
    }

    @Test
    public void testArgumentsOfAFunctionNamedAsync() {
        assertStringWithJavet(
                """
                        var async = (...list) => list.map((item) => typeof item == 'function' ? item() : item).join();
                        var a = 1, b = [2, 3], g = 1;
                        [
                          async(), async(a, ), async(...b, a, ...b), async(...b, ), async(...b = [4]), async(a = 5, (a)), async({ a }.a),
                          async(1, () => { if (1) /'/.test('x'); return 2 }), async(`)${`)`}`), async((1) / 2 / g),
                          async(async(1), async => 3, (x) => 4, 5), async(() => { { } /[(]/.test('x'); }), async(a ? 1 : 2, 'a' in {}),
                          async
                          (6), async(7)[0], async`8`
                        ].join(' | ');""");
        assertErrorWithJavet("async({ a = 1 });", "async(, );", "async(1;", "async(1", "async(await 1);",
                "async(a)\n=> 1;", "async\n(a) => 1;", "(async)(a) => 1;", "async?.(a) => 1;", "1 + async (a) => 1;",
                "typeof async (a) => 1;", "async.f(a) => 1;", "async({ a = 1 }).b = 1;",
                "class A extends async({ a = 1 }) { }", "async({ a = 1 })(1 2);");
    }

    @Test
    public void testAwaitInTheParametersOfAnAsyncArrowFunction() {
        // The functions in the default values have an await of their own.
        assertStringWithJavet(
                """
                        const list = [
                          async (x = () => await) => 0, async (x = function (await) { }) => 0, async (x = { await: 1 }.await) => 0,
                          async (x = function await() { }) => 0, async (x = async () => await 1) => 0, async ({ await: x }) => 0,
                          async (x = class { await = await }) => 0, async (x = function () { return async (y) => await y; }) => 0
                        ];
                        const await = 1;
                        const async = (...values) => values.join();
                        list.length + async(await, { await }.await, (await) => 0, await => 0) + (async () => await 2)();""");
        assertErrorWithJavet("async (await) => 0;", "async (x = await) => 0;", "async ([x = await]) => 0;",
                "async ({ await }) => 0;", "async ({ await = 1 }) => 0;", "async (...await) => 0;", "async await => 0;",
                "async (x = (await) => 0) => 0;", "async (x = await => 0) => 0;", "async (x = async(await)) => 0;",
                "async (x = await, y = async (z) => 0) => 0;", "async (x = await, y = async(z)) => 0;",
                "async (x = `${await}`) => 0;", "async (x = class { [await] = 1 }) => 0;", "async (\\u0061wait) => 0;",
                "async function f() { async (x = await 1) => 0; }", "class A { static { async (x = await) => 0; } }");
    }

    @Test
    public void testParametersOfAnAsyncArrowFunction() {
        assertStringWithJavet(
                """
                        const results = [];
                        const show = (...values) => results.push(JSON.stringify(values));
                        async () => show();
                        (async (a, b = a / 2, { c, d = c } = { c: b }, ...[e, f = 5]) => show(a, b, c, d, e, f))(4, undefined, undefined, 6);
                        (async (a, ) => show(a))(1);
                        (async ({ a = 1 }, [b = 2]) => { show(a, b); })({}, []);
                        (async (x = () => { if (1) /[(]/.test('x'); return 7; }) => show(x()))();
                        (async (x = `${`)`}${1 / 2})`) => show(x))();
                        (async (async) => show(async))(8);
                        for (let f = async (a = 'x' in {}) => show(a); results.length < 7;) f();
                        results.push((async (a, b) => 0).length, (async (a, b) => { }).toString());
                        results.join(' | ');""");
        assertErrorWithJavet("async (a, a) => 0;", "async ((a)) => 0;", "async ([(a)]) => 0;", "async (a.b) => 0;",
                "async (1) => 0;", "async (...a, b) => 0;", "async (...a, ) => 0;", "async (...a = 1) => 0;",
                "async (a) => { let a; };", "async (a = 1) => { 'use strict'; };", "'use strict'; async (eval) => 0;",
                "async (this) => 0;", "async (a)\n=> 0;", "function* g() { async (a = yield) => 0; }",
                "async (a) => { } (1);", "async (a) => { } || 1;", "class A { x = async (a = arguments) => 0; }");
    }
}
