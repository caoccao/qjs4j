/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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
package com.caoccao.qjs4j.core.proxy;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

/** Bound functions, whose target can be a proxy of a function, and {@code instanceof} with them. */
public class BoundProxyTest extends BaseJavetTest {
    @Test
    public void testCalls() {
        assertStringWithJavet(
                """
                        const sloppy = new Proxy(function (...args) { return [typeof this, ...args].join('-'); }, {});
                        const strict = new Proxy(function () { 'use strict'; return [this, ...arguments].join('-'); }, {});
                        const trapped = new Proxy(function () {}, { apply(target, self, args) { return ['trap', self, ...args].join('-'); } });
                        [
                          sloppy.bind(5, 1)(2), sloppy.bind()(), strict.bind(5, 1).call(6, 2), strict.bind(7).bind(8, 1)(2), trapped.bind(9, 1)(2),
                          new Proxy(async function () {}, {}).bind()() instanceof Promise, [...new Proxy(function* () { yield 1; }, {}).bind()()].length
                        ].join()""",
                """
                        const { proxy, revoke } = Proxy.revocable(function () {}, {});
                        const revoked = proxy.bind();
                        revoke();
                        const messages = [];
                        for (const act of [() => revoked(), () => new revoked(), () => new (new Proxy(() => {}, {}).bind())(), () => new Proxy(class A {}, {}).bind()(), () => Function.prototype.bind.call(new Proxy({}, {}))]) {
                          try { act(); } catch (e) { messages.push(e.name); }
                        }
                        messages.join()""");
    }

    @Test
    public void testConstruction() {
        assertStringWithJavet("""
                const made = new (new Proxy(Array, {}).bind(null, 2))();
                [made.length, Object.getPrototypeOf(made) === Array.prototype, Array.isArray(made)].join()""",
                """
                        const log = [];
                        const proxy = new Proxy(class A { constructor(...args) { log.push(new.target === proxy, args.length); } }, {});
                        const bound = proxy.bind(null, 1).bind(null, 2);
                        log.push(new bound(3) instanceof proxy);
                        class Target {}
                        const trapped = new Proxy(function () {}, { construct(target, args, newTarget) { return { args: args.length, newTarget }; } });
                        log.push(new (trapped.bind(null, 1))(2).args, new (trapped.bind(null, 1))(2).newTarget === trapped,
                          Reflect.construct(trapped.bind(), [], Target).newTarget === Target);
                        log.join()""",
                """
                        const results = [];
                        const args = { Date: [0], Error: ['m'], Map: [[[1, 2]]], Object: [], Promise: [() => {}], RegExp: ['a'], Uint8Array: [2] };
                        for (const name in args) {
                          const C = globalThis[name];
                          const made = new (new Proxy(C, {}).bind(null, ...args[name]))();
                          results.push(Object.getPrototypeOf(made) === C.prototype, made instanceof C);
                        }
                        results.join()""");
    }

    @Test
    public void testInstanceOf() {
        assertStringWithJavet(
                """
                        class Even { static [Symbol.hasInstance](value) { return value % 2 === 0; } }
                        const results = [];
                        for (const C of [Even, Even.bind(), Even.bind().bind(), new Proxy(Even, {}), new Proxy(Even, {}).bind()]) {
                          results.push(2 instanceof C, 3 instanceof C, Function.prototype[Symbol.hasInstance].call(C, 2));
                        }
                        for (const C of [Array.bind(), new Proxy(Array, {}).bind(), new Proxy(Array.bind(), {})]) {
                          results.push([] instanceof Array.bind(), ({}) instanceof Array.bind(), 5 instanceof Array.bind());
                        }
                        results.join()""",
                """
                        const results = [];
                        for (const hasInstance of [
                          new Proxy(() => 'truthy', {}), new Proxy(() => 0, {}), new Proxy(function (value) { return this.tag === value; }, {}), null, undefined, 5, {},
                          new Proxy(() => { throw new RangeError('script'); }, {}), new Proxy(String.prototype.repeat.bind('x', -1), {})
                        ]) {
                          const target = { tag: 'tag', [Symbol.hasInstance]: hasInstance };
                          try { results.push('tag' instanceof target); } catch (e) { results.push(e.message); }
                        }
                        for (const target of [5, null, {}, () => {}, (() => {}).bind()]) {
                          try { results.push(({}) instanceof target); } catch (e) { results.push(e.message); }
                        }
                        results.join(';')""",
                """
                        const log = [];
                        const proxy = new Proxy(Array, { get(target, name) { log.push(String(name)); return target[name]; } });
                        const bound = proxy.bind();
                        log.length = 0;
                        log.push([] instanceof bound, [] instanceof proxy);
                        log.join()""");
    }

    @Test
    public void testLengths() {
        assertStringWithJavet(
                """
                        [2 ** 100, 2 ** 60, 5.7, 2, 1, 0, -0, -3.5, NaN, Infinity, -Infinity, '7', undefined, null, {}]
                          .map(length => Object.defineProperty(function () {}, 'length', { value: length }).bind(null, 1, 2).length).join()""");
    }

    @Test
    public void testPropertiesOfTheBoundFunction() {
        assertStringWithJavet(
                """
                        const log = [];
                        const trap = name => (target, ...args) => { log.push(name + String(args[0] === proxy ? '' : args[0])); return Reflect[name](target, ...args); };
                        const proxy = new Proxy(function named(a, b, c) {}, { get: trap('get'), getOwnPropertyDescriptor: trap('getOwnPropertyDescriptor'), getPrototypeOf: trap('getPrototypeOf') });
                        const bound = Function.prototype.bind.call(proxy, null, 1);
                        [log, bound.name, bound.length, typeof bound, 'prototype' in bound, Object.getPrototypeOf(bound) === Function.prototype].join()""",
                """
                        const failing = String.prototype.repeat.bind('x', -1);
                        const names = [];
                        for (const trap of ['get', 'getOwnPropertyDescriptor', 'getPrototypeOf']) {
                          try { Function.prototype.bind.call(new Proxy(function () {}, { [trap]: failing })); } catch (e) { names.push(e.name); }
                        }
                        names.join()""",
                """
                        [String(new Proxy(function named() {}, {})), String(new Proxy(class A {}, {})), String(function named() {}.bind())].join(';')""");
    }
}
