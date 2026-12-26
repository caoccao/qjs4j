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
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** A call of a proxy without a trap is a call of its target, whatever kind of function that is. */
public class ProxyCallTest extends BaseJavetTest {
    @Test
    public void testAsyncFunctionsAndGenerators() {
        assertBooleanWithJavet("""
                new Proxy(async function () { return 1; }, {})() instanceof Promise""");
        assertStringWithJavet("""
                [...new Proxy(function* (...args) { yield* args; }, {})(1, 2)].join()""", """
                [...new Proxy(new Proxy(function* () { yield typeof this; }, {}), {}).call(5)].join()""", """
                String(new Proxy(async function* () { yield 1; }, {})())""");
    }

    @Test
    public void testClasses() {
        assertStringWithJavet(
                """
                        class A {}
                        const messages = [];
                        for (const act of [
                          () => new Proxy(A, {})(), () => new Proxy(new Proxy(A, {}), {})(), () => new Proxy(A, {})(...[1]), () => new Proxy(Map, {})()
                        ]) {
                          try { act(); messages.push('called'); } catch (e) { messages.push(e.message); }
                        }
                        messages.join(';')""",
                """
                        class A { x = 1; constructor() { this.target = new.target.name; } }
                        class B extends new Proxy(A, {}) { y = 2; }
                        JSON.stringify([new B(), new (new Proxy(A, {}))()])""");
    }

    @Test
    public void testErrorsBelongToTheRealmOfTheConstructor() {
        try (JSRuntime runtime = new JSRuntime();
                JSContext caller = runtime.createContext();
                JSContext owner = runtime.createContext()) {
            caller.getGlobalObject().set("other", owner.getGlobalObject());
            // A built-in constructor runs in its own realm, however it is reached. V8 has the same for vm contexts.
            assertThat(caller
                    .eval("""
                            const badArguments = {
                              Array: [-1], ArrayBuffer: [-1], DataView: [1], Date: [Symbol()], Error: [Symbol()], Map: [1], Promise: [1], RegExp: ['('],
                              Uint8Array: [-1]
                            };
                            const wrong = [];
                            for (const [mine, theirs] of [[globalThis, other], [other, globalThis]]) {
                              for (const name in badArguments) {
                                const C = theirs[name];
                                const args = badArguments[name];
                                const ways = {
                                  proxy: () => new (new Proxy(C, {}))(...args), proxyOfOne: () => new (new Proxy(C, {}))(args[0]),
                                  reflect: () => mine.Reflect.construct(C, args), subclass: () => new (class extends C { constructor() { super(...args); } })(),
                                  subclassOfProxy: () => new (class extends new Proxy(C, {}) {})(...args)
                                };
                                for (const way in ways) {
                                  try { ways[way](); wrong.push(name + way); } catch (e) { if (!(e instanceof theirs.Error)) { wrong.push(name + way); } }
                                }
                                const made = new (new Proxy(C, {}))(...(name === 'DataView' ? [new ArrayBuffer(1)] : name === 'Promise' ? [() => {}] : []));
                                if (Object.getPrototypeOf(made) !== C.prototype) { wrong.push(name); }
                              }
                            }
                            wrong.join()""")
                    .toString()).isEmpty();
        }
    }

    @Test
    public void testErrorsOfConstructTraps() {
        // The script catches what a trap throws, a native one included.
        assertStringWithJavet(
                """
                        const results = [];
                        for (const construct of [String.prototype.repeat.bind('x', -1), class K {}, () => 1, () => Symbol('s')]) {
                          const proxy = new Proxy(function () {}, { construct });
                          try { new proxy(); } catch (e) { results.push(e.message); }
                          try { new proxy(...[1]); } catch (e) { results.push(e.message); }
                        }
                        results.join(';')""");
    }

    @Test
    public void testErrorsReadThePrototypeBeforeTheMessage() {
        assertStringWithJavet(
                """
                        const log = [];
                        const handler = { get(target, name) { log.push(name); return target[name]; } };
                        const text = name => ({ toString() { log.push(name); return name; } });
                        const options = { get cause() { log.push('cause'); return 1; } };
                        for (const C of [Error, RangeError]) {
                          log.push(new (new Proxy(C, handler))(text('call'), options).message);
                          log.push(Reflect.construct(C, [text('reflect'), options], new Proxy(C, handler)).message);
                          log.push(Reflect.construct(new Proxy(C, handler), [text('both'), options]).message);
                          try {
                            Reflect.construct(C, [text('unused')], new Proxy(C, { get() { throw new TypeError('prototype'); } }));
                          } catch (e) { log.push(e.message); }
                        }
                        new (new Proxy(AggregateError, handler))([], text('aggregate'));
                        new (new Proxy(SuppressedError, handler))(1, 2, text('suppressed'));
                        log.join()""");
    }

    @Test
    public void testNamesOfWhatCannotBeCalled() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy({}, {});
                        const arrow = new Proxy(() => {}, {});
                        const messages = [];
                        for (const act of [() => proxy(), () => proxy(...[1]), () => new proxy(), () => new arrow(), () => new arrow(...[1])]) {
                          try { act(); } catch (e) { messages.push(e.message); }
                        }
                        messages.join(';')""");
    }

    @Test
    public void testReceivers() {
        assertStringWithJavet(
                """
                        const sloppy = new Proxy(function () { return this === globalThis ? 'global' : typeof this; }, {});
                        const strict = new Proxy(function () { 'use strict'; return this === null ? 'null' : typeof this; }, {});
                        const results = [];
                        for (const proxy of [sloppy, strict]) {
                          results.push(proxy(), proxy(...[]), proxy.call(null), proxy.call(1), proxy.call('s'), ({ proxy }).proxy());
                        }
                        results.join()""");
    }
}
