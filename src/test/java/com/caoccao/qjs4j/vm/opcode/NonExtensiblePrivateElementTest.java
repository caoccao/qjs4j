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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Private fields, methods and accessors of objects that are not extensible. They are not properties, so V8 adds them to
 * such an object, and they are neither listed as its keys nor changed by freezing it. With
 * {@link JSRuntimeOptions#setNonExtensibleAppliesToPrivate(boolean)} adding one is a {@code TypeError}.
 */
public class NonExtensiblePrivateElementTest extends BaseJavetTest {
    @Test
    public void testConstructorsThatPreventExtensions() {
        assertStringWithJavet("""
                class Base { constructor() { Object.freeze(this); } }
                class Counter extends Base { #n = 1; next() { return ++this.#n; } }
                const counter = new Counter();
                [counter.next(), counter.next(), Object.isFrozen(counter)].join()""", """
                class C { #a = (Object.preventExtensions(this), 'a'); #b = 'b'; read() { return this.#a + this.#b; } }
                new C().read()""", """
                class C {
                  static { Object.freeze(C); }
                  static #field = 1;
                  static #method() { return 2; }
                  static read() { return [++C.#field, C.#method()].join(); }
                }
                C.read()""", """
                class Base { constructor(i) { this.i = i; if (i % 2) Object.freeze(this); } }
                class C extends Base { #x; constructor(i) { super(i); this.#x = i; } next() { return ++this.#x; } }
                (function () {
                  let sum = 0;
                  for (let i = 0; i < 100000; i++) { sum += new C(i).next(); }
                  return String(sum);
                })()""");
    }

    @Test
    public void testElementsAreAddedOnlyOnce() {
        assertStringWithJavet("""
                class Return { constructor(object) { return object; } }
                class Field extends Return { #x = 1; static has(object) { return #x in object; } }
                class Method extends Return { #m() {} }
                class Accessor extends Return { get #a() { return 1; } set #a(value) {} }
                const names = [];
                for (const C of [Field, Method, Accessor]) {
                  const object = Object.freeze({});
                  names.push(new C(object) === object);
                  try { new C(object); } catch (e) { names.push(e.name); }
                }
                names.join() + Field.has(Object.freeze({}))""");
    }

    @Test
    public void testEveryKindOfObject() {
        assertStringWithJavet("""
                class Return { constructor(object) { return object; } }
                class P extends Return {
                  #x = 1;
                  #m() { return this.#x; }
                  get #a() { return this.#x; }
                  set #a(value) { this.#x = value; }
                  static use(object) { object.#a += 4; object.#x++; return object.#m() + object.#a; }
                }
                const make = {
                  plain: () => ({ q: 1 }), array: () => [1, 2], holes: () => [1, , 3], match: () => /a(b)/.exec('ab'),
                  sloppyArguments: () => (function () { return arguments; })(1, 2), date: () => new Date(0),
                  strictArguments: () => (function () { 'use strict'; return arguments; })(1, 2),
                  number: () => new Number(1), map: () => new Map([[1, 2]]), regExp: () => /x/g,
                  normal: () => function f() {}, arrow: () => () => 1, bound: () => (function () {}).bind(1),
                  constructor: () => class K { static z = 1; }, empty: () => new Uint8Array(0),
                  generator: () => (function* () {})(), result: () => [1][Symbol.iterator]().next(),
                  proxy: () => new Proxy({ q: 1 }, {}), arrayProxy: () => new Proxy([1], {}),
                  noPrototype: () => Object.create(null), accessor: () => ({ get w() { return 3; }, 5: 1, 1: 2 })
                };
                const lines = [];
                for (const kind in make) {
                  for (const level of ['preventExtensions', 'seal', 'freeze']) {
                    for (const early of [true, false]) {
                      const object = make[kind]();
                      if (early) { new P(object); }
                      Object[level](object);
                      if (!early) { new P(object); }
                      lines.push([kind, level, early, P.use(object), Object.isExtensible(object),
                        Object.isSealed(object), Object.isFrozen(object), Reflect.ownKeys(object).map(String),
                        Object.keys(object), Object.getOwnPropertySymbols(object).length].join());
                    }
                  }
                }
                lines.join('\\n')""");
    }

    @Test
    public void testIteratorResultsKeepTheirProperties() {
        // The result of an iterator helper stores its two properties when something else is added to it.
        assertStringWithJavet("""
                class Return { constructor(object) { return object; } }
                class P extends Return { #x = 1; static read(object) { return object.#x; } }
                const result = Object.preventExtensions([7].values().map(value => value).next());
                new P(result);
                result.value++;
                JSON.stringify([result, P.read(result), Object.isFrozen(Object.freeze(result)), P.read(result)])""", """
                class Return { constructor(object) { return object; } }
                class P extends Return { #x = 1; #m() { return 2; } static read(o) { return o.#x + o.#m(); } }
                const result = [7].values().filter(value => value).next();
                new P(result);
                result.extra = 3;
                JSON.stringify([result, P.read(result)])""");
    }

    @Test
    public void testPrivateNamesAreNotKeysOfArrays() {
        assertStringWithJavet("""
                class Stack extends Array {
                  #pushes = 0;
                  add(value) { this.#pushes++; this[this.length] = value; return this; }
                  count() { return ++this.#pushes; }
                }
                const stack = new Stack().add(4).add(5);
                const before = Reflect.ownKeys(stack).join();
                Object.freeze(stack);
                [before, stack.count(), Object.isFrozen(stack), Object.getOwnPropertySymbols(stack).length,
                  Reflect.ownKeys(Object.getOwnPropertyDescriptors(stack))].join(';')""");
    }

    @Test
    public void testProxiesDoNotSeePrivateFields() {
        assertStringWithJavet("""
                class Return { constructor(object) { return object; } }
                class P extends Return { #x = 1; static next(object) { return ++object.#x; } }
                const traps = [];
                const handler = new Proxy({}, { get(target, name) { traps.push(name); } });
                const proxy = new Proxy(Object.freeze({}), handler);
                const { proxy: revoked, revoke } = Proxy.revocable({}, handler);
                revoke();
                new P(proxy);
                new P(revoked);
                [P.next(proxy), P.next(revoked), traps.length].join()""");
    }

    @Test
    public void testPublicFieldsAreStillRejected() {
        assertStringWithJavet("""
                class Base { constructor() { Object.preventExtensions(this); } }
                class C extends Base { #hidden = 1; shown = 2; }
                try { new C(); } catch (e) { e.name; }""");
    }

    @Test
    public void testTheOptionRejectsPrivateElements() {
        assertThat(new JSRuntimeOptions().isNonExtensibleAppliesToPrivate()).isFalse();
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setNonExtensibleAppliesToPrivate(true));
                JSContext rejecting = runtime.createContext()) {
            assertThat(runtime.getOptions().isNonExtensibleAppliesToPrivate()).isTrue();
            // V8 has the same rule behind --js-nonextensible-applies-to-private. It exempts proxies.
            assertThat(rejecting.eval("""
                    class Return { constructor(object) { return object; } }
                    class Field extends Return { #x = 1; static next(object) { return ++object.#x; } }
                    class Method extends Return { #m() {} }
                    class Accessor extends Return { get #a() { return 1; } }
                    const results = [];
                    for (const C of [Field, Method, Accessor]) {
                      new C(new Proxy(Object.freeze({}), { isExtensible() { throw 'trap'; } }));
                      try { new C(Object.freeze({})); } catch (e) { results.push(e.name + ': ' + e.message); }
                    }
                    const object = {};
                    new Field(object);
                    Object.freeze(object);
                    results.push(Field.next(object));
                    results.join('; ')""").toString())
                    .isEqualTo("TypeError: Cannot define property #x, object is not extensible; "
                            + "TypeError: Cannot define property #m, object is not extensible; "
                            + "TypeError: Cannot define property #a, object is not extensible; 2");
        }
    }
}
