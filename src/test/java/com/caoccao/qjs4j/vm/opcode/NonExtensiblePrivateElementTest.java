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
                names.join() + Field.has(Object.freeze({}))""", """
                class Return { constructor(object) { return object; } }
                class Field extends Return { #x = 1; }
                const object = new Field({});
                try { new Field(object); } catch (e) { e.message; }""");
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
    public void testTheOptionAsksOnceForAllPrivateMethods() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setNonExtensibleAppliesToPrivate(true));
                JSContext rejecting = runtime.createContext()) {
            // An object gets either all of a class's private methods or none of them. Each field asks for itself.
            assertThat(rejecting
                    .eval("""
                            class Return { constructor(object) { return object; } }
                            class Methods extends Return { #a() {} #b() {} static has(o) { return [#a in o, #b in o].join(''); } }
                            class Pair extends Return { get #a() { return 1; } set #a(value) {} static has(o) { return #a in o; } }
                            class Arrow extends Return {
                              constructor(object) { (() => super(object))(); }
                              #a() {} set #b(value) {} #c() {}
                              static has(o) { return [#a in o, #b in o, #c in o].join(''); }
                            }
                            class Mixed extends Return { #x = 1; #a() {} #b() {} static has(o) { return [#x in o, #a in o, #b in o].join(''); } }
                            const results = [];
                            for (const C of [Methods, Pair, Arrow, Mixed]) {
                              for (const answer of [
                                target => Reflect.isExtensible(target),
                                (target, calls) => { if (calls === 2) { throw 'second'; } return true; },
                                () => { throw 'first'; }
                              ]) {
                                let calls = 0;
                                const proxy = new Proxy({}, { isExtensible: target => answer(target, ++calls) });
                                let error = '';
                                try { new C(proxy); } catch (e) { error = e; }
                                results.push(C.name + calls + error + C.has(proxy));
                              }
                            }
                            const proxy = new Proxy({}, { isExtensible: new Proxy(Reflect.isExtensible, {}) });
                            new Methods(proxy);
                            results.push(Methods.has(proxy));
                            results.join()""")
                    .toString())
                    .isEqualTo("Methods1truetrue,Methods1truetrue,Methods1firstfalsefalse,"
                            + "Pair1true,Pair1true,Pair1firstfalse,"
                            + "Arrow1truetruetrue,Arrow1truetruetrue,Arrow1firstfalsefalsefalse,"
                            + "Mixed2truetruetrue,Mixed2secondfalsetruetrue,Mixed1firstfalsefalsefalse,truetrue");
        }
    }

    @Test
    public void testTheOptionAsksProxies() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setNonExtensibleAppliesToPrivate(true));
                JSContext rejecting = runtime.createContext()) {
            // A proxy answers through its trap, before the object is searched for the element.
            assertThat(rejecting.eval("""
                    class Return { constructor(object) { return object; } }
                    class Field extends Return { #x = 1; static has(object) { return #x in object; } }
                    class Method extends Return { #m() {} }
                    class Accessor extends Return { get #a() { return 1; } }
                    const results = [];
                    for (const C of [Field, Method, Accessor]) {
                      const attempt = (target, isExtensible) => {
                        let calls = 0;
                        const proxy = new Proxy(target, isExtensible && {
                          isExtensible(target) { calls++; return isExtensible(target, proxy); }
                        } || {});
                        try { new C(proxy); results.push(calls); } catch (e) { results.push(calls + (e.name ?? e)); }
                        return proxy;
                      };
                      attempt({});
                      attempt(Object.freeze({}));
                      attempt({}, Reflect.isExtensible);
                      attempt(Object.freeze({}), Reflect.isExtensible);
                      attempt({}, () => false);
                      attempt({}, () => { throw 'trap'; });
                      const { proxy, revoke } = Proxy.revocable({}, {});
                      revoke();
                      try { new C(proxy); } catch (e) { results.push(e.name); }
                      let nested = false;
                      attempt({}, (target, proxy) => {
                        if (!nested) { nested = true; new C(proxy); }
                        return true;
                      });
                    }
                    const twice = new Proxy({}, {});
                    new Field(twice);
                    try { new Field(twice); } catch (e) { results.push(e.message); }
                    Object.preventExtensions(twice);
                    try { new Field(twice); } catch (e) { results.push(e.message); }
                    results.push(Field.has(twice));
                    results.join()""").toString())
                    .isEqualTo("0,0TypeError,1,1TypeError,1TypeError,1trap,TypeError,2TypeError,".repeat(3)
                            + "Cannot initialize #x twice on the same object,"
                            + "Cannot define property #x, object is not extensible,true");
        }
    }

    @Test
    public void testTheOptionRejectsPrivateElements() {
        assertThat(new JSRuntimeOptions().isNonExtensibleAppliesToPrivate()).isFalse();
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setNonExtensibleAppliesToPrivate(true));
                JSContext rejecting = runtime.createContext()) {
            assertThat(runtime.getOptions().isNonExtensibleAppliesToPrivate()).isTrue();
            // V8 has the same rule behind --js-nonextensible-applies-to-private.
            assertThat(rejecting.eval("""
                    class Return { constructor(object) { return object; } }
                    class Field extends Return { #x = 1; static next(object) { return ++object.#x; } }
                    class Method extends Return { #m() {} }
                    class Accessor extends Return { get #a() { return 1; } }
                    const results = [];
                    for (const C of [Field, Method, Accessor]) {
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
