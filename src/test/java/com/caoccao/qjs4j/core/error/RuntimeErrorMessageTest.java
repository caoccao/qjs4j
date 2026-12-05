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

package com.caoccao.qjs4j.core.error;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * Runtime and early errors carry V8's message text, which names the value or the expression involved; scripts and tests
 * match on it.
 */
public class RuntimeErrorMessageTest extends BaseJavetTest {
    @Test
    public void testBuiltInsReportWhatOpeningAnIterableThrew() {
        assertErrorWithJavet("new Map({ get [Symbol.iterator]() { throw new RangeError('getter'); } })",
                "new Set({ get [Symbol.iterator]() { throw new RangeError('getter'); } })",
                "Object.fromEntries({ get [Symbol.iterator]() { throw new RangeError('getter'); } })",
                "Map.groupBy({ get [Symbol.iterator]() { throw new RangeError('getter'); } }, x => x)",
                "new Intl.ListFormat().format({ get [Symbol.iterator]() { throw new RangeError('getter'); } })",
                "Math.sumPrecise({ get [Symbol.iterator]() { throw new RangeError('getter'); } })",
                "[...{ get [Symbol.iterator]() { throw new RangeError('getter'); } }]",
                "new Map({ [Symbol.iterator]() { throw new RangeError('method'); } })",
                "Object.fromEntries({ [Symbol.iterator]() { return 1; } })", "new Map(5)", "Object.fromEntries(5)",
                "Map.groupBy(5, x => x)", "new Intl.ListFormat().format(5)", "new Set({ [Symbol.iterator]: 5 })");
        assertStringWithJavet("""
                var log = [];
                Promise.all({ get [Symbol.iterator]() { throw new RangeError('getter'); } })
                  .catch(e => log.push(e.name + ': ' + e.message));
                Promise.race(5).catch(e => log.push(e.name + ': ' + e.message));
                Promise.resolve().then(() => log.join(' | '))""");
    }

    @Test
    public void testConstructorsAndConversions() {
        assertErrorWithJavet("new Proxy({}, null)", "new Proxy(1, {})", "1n + 1", "1n * 1", "BigInt('x')",
                "BigInt('1.5')", "'abc'.repeat(-1)", "'abc'.repeat(Infinity)", "(123.456).toString(1)",
                "(1n).toString(40)", "Reflect.construct(1)",
                "class A extends null { constructor() { super(); } } new A()",
                "new (class extends null { constructor() { super(); } })()",
                "Object.defineProperty({}, 'a', { get: 1 })", "Object.defineProperty({}, 'a', { set: 's' })",
                "Reflect.defineProperty({}, 'a', { get: 1 })", "Object.defineProperties({}, { a: { set: 2 } })",
                "Object.create(null, { a: { get: {} } })", "({}).__defineGetter__('a', 1)",
                "({}).__defineSetter__('a', 1)", "Object.setPrototypeOf(Object.preventExtensions({}), {})",
                "Object.setPrototypeOf(Object.preventExtensions([]), {})", "decodeURIComponent('%')",
                "decodeURI('%E0%A4%A')", "new Date(NaN).toISOString()", "new Uint8Array(-1)", "new Int8Array(-5)",
                "new Uint16Array(new ArrayBuffer(3))", "new Float64Array(new ArrayBuffer(10))",
                "new Uint16Array(new ArrayBuffer(4), 1)", "new Intl.DateTimeFormat('en', { timeZone: 'Mars/Phobos' })");
    }

    @Test
    public void testDestructuringNamesItsSource() {
        assertErrorWithJavet("var { a } = undefined", "var { a } = null", "var {} = null",
                "var obj = {}; var { a } = obj.x", "function f({ a }) {} f()", "var { a: { b } } = { a: null }",
                "let [{ x }] = [null]", "var { 'k': v } = null");
    }

    @Test
    public void testIterationNamesTheIteratedExpression() {
        assertErrorWithJavet("[...1]", "var [a] = null", "for (var x of 5) {}", "for (var x of {}) {}",
                "var o = {}; for (var x of o) {}", "var s = Symbol(); [...s]",
                "function g() { return 5; } for (var x of g()) {}", "null[Symbol.iterator]",
                "undefined[Symbol.iterator]", "var [a] = {}", "Math.max(...5)", "var a; [a] = 7");
    }

    @Test
    public void testMathSumPreciseNamesTheValueAsAnObject() {
        assertErrorWithJavet("Math.sumPrecise(5)", "Math.sumPrecise({})", "Math.sumPrecise(null)", "Math.sumPrecise()",
                "Math.sumPrecise(true)", "Math.sumPrecise(Symbol('s'))", "Math.sumPrecise(1n)",
                "Math.sumPrecise(function f() {})", "Math.sumPrecise(new (class Foo {})())",
                "Math.sumPrecise(Object.create(null))", "Math.sumPrecise({ [Symbol.iterator]: 'x' })",
                "Math.sumPrecise({ [Symbol.iterator]: {} })", "Math.sumPrecise(['a'])", "Math.sumPrecise([1, null])",
                "Math.sumPrecise(Object.assign(Object.create(null), { [Symbol.iterator]: 5 }))");
    }

    @Test
    public void testOperationsWithoutAMethodToDelegateTo() {
        assertErrorWithJavet("""
                var f = function () {};
                Object.setPrototypeOf(f, null);
                f.prototype = 5;
                ({}) instanceof f""", "Iterator.prototype[Symbol.dispose].call(undefined)",
                "Iterator.prototype[Symbol.dispose].call(null)", """
                        'use strict';
                        var o = {};
                        o[1000000000] = 1;
                        Object.freeze(o);
                        delete o[1000000000]""", """
                        'use strict';
                        var o = { 1000000000: 1 };
                        Object.seal(o);
                        delete o[1000000000]""", """
                        'use strict';
                        var a = [];
                        a[1000000000] = 1;
                        Object.freeze(a);
                        delete a[1000000000]""");
        assertStringWithJavet("""
                var o = { 1000000000: 1 };
                Object.freeze(o);
                [delete o[1000000000], o[1000000000]].join()""", """
                var a = [];
                a[4294967294] = 'last';
                [a.pop(), a.length, 4294967294 in a].join()""");
    }

    @Test
    public void testOperatorsNameTheirOperands() {
        assertErrorWithJavet("'a' in 'b'", "5 in 'b'", "'a' in 5", "Symbol() in 'x'",
                "class C { #p; static has(o) { return #p in o; } } C.has(1)", "({}) instanceof (() => {})",
                "({}) instanceof Object.assign(function () {}, { prototype: 5 })");
    }

    @Test
    public void testSyntaxErrors() {
        assertErrorWithJavet("eval('return 1')", "eval('await 1')", "eval('await x')",
                "eval('function f() { await 1 }')", "eval('class A { constructor(){} constructor(){} }')",
                "eval('`${`')", "eval('`abc')", "eval('({ get a(x) {} })')", "eval('({ set a() {} })')",
                "eval('({ set a(x, y) {} })')", "new RegExp('\\\\p{Foo}', 'u')");
        assertStringWithJavet("""
                var results = [];
                for (var src of ['await\\n1', 'await;', 'var await = 1; await - 1']) {
                  try { results.push(String(eval(src))); } catch (e) { results.push(e.name); }
                }
                results.join()""");
    }
}
