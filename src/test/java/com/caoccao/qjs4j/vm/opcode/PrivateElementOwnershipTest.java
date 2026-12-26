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

import org.junit.jupiter.api.Test;

/**
 * A private element belongs to one object. Nothing inherits it, no proxy trap sees it, and the functions of private
 * methods and accessors belong to the class: {@code super} in them starts at the prototype of the class, whatever
 * object a constructor adds them to.
 */
public class PrivateElementOwnershipTest extends BaseJavetTest {
    @Test
    public void testInFindsOnlyElementsOfTheObjectItself() {
        assertStringWithJavet(
                """
                        class C {
                          #field = 1;
                          #method() {}
                          get #getter() { return 1; }
                          set #setter(value) {}
                          static #own = 1;
                          static has(o) { return [#field in o, #method in o, #getter in o, #setter in o, #own in o].map(Number).join(''); }
                        }
                        class Sub extends C {}
                        const c = new C();
                        [c, new Sub(), Object.create(c), Object.create(Object.create(c)), C.prototype, C, Sub, {}, [], () => {}]
                          .map(C.has).join()""",
                """
                        class C { #x = 1; static has(o) { return #x in o; } }
                        const results = [];
                        for (const value of [1, 'text', true, null, undefined, 5n, Symbol('s')]) {
                          try { results.push(C.has(value)); } catch (e) { results.push(e.name); }
                        }
                        results.join()""",
                """
                        class Outer {
                          #x = 1;
                          inner() { return class { #x = 2; static has(o) { return #x in o; } }; }
                          static has(o) { return #x in o; }
                        }
                        const Inner = new Outer().inner(), Other = new Outer().inner();
                        [Inner.has(new Inner()), Inner.has(new Other()), Inner.has(new Outer()), Outer.has(new Inner())].join()""",
                """
                        class C {
                          #a = [#a in this, #b in this].join(); #b = [#a in this, #b in this].join();
                          read() { return this.#a + '|' + this.#b; }
                          direct(o) { return eval('#a in o') + '|' + (() => #a in o)(); }
                        }
                        const c = new C();
                        [c.read(), c.direct(c), c.direct(Object.create(c))].join()""", """
                        class C {
                          #x = 1;
                          static count(objects) {
                            let found = 0;
                            for (let i = 0; i < 300000; i++) { if (#x in objects[i % objects.length]) found++; }
                            return found;
                          }
                        }
                        String(C.count([new C(), Object.create(new C()), {}]))""");
    }

    @Test
    public void testProxiesDoNotSeePrivateElements() {
        assertStringWithJavet("""
                class Return { constructor(object) { return object; } }
                class C extends Return {
                  #field = 1;
                  #method() { return 'm' + typeof this; }
                  get #accessor() { return 'g'; }
                  set #accessor(value) {}
                  static has(o) { return [#field in o, #method in o, #accessor in o].join(); }
                  static use(o) { o.#accessor = 1; return o.#field + o.#method() + o.#accessor; }
                }
                const traps = [];
                const handler = new Proxy({}, { get(target, name) { traps.push(name); } });
                const { proxy: revoked, revoke } = Proxy.revocable({}, handler);
                revoke();
                const results = [];
                for (const object of [new Proxy({}, handler), new Proxy(function () {}, handler), revoked,
                    new Proxy(new Proxy({}, handler), handler), Object.create(new Proxy({}, handler))]) {
                  results.push(C.has(object));
                  new C(object);
                  results.push(C.has(object), C.use(object), C.has(new Proxy(object, handler)));
                }
                results.join('|') + traps.join()""", """
                class Return { constructor(object) { return object; } }
                class C extends Return { #method() { return 'called'; } static call(o) { return o.#method(); } }
                const throwing = new Proxy({}, { getPrototypeOf() { throw new Error('trap'); } });
                C.call(new C(throwing))""");
    }

    @Test
    public void testSuperInPrivateMethodsStartsAtTheClass() {
        assertStringWithJavet(
                """
                        class Return { constructor(object) { return object; } get name() { return 'Return'; } }
                        class C extends Return {
                          get name() { return 'C'; }
                          #method() { return super.name; }
                          get #accessor() { return super.name; }
                          set #accessor(value) { value.push(super.name); }
                          *#generator() { yield super.name; }
                          #arrow() { return (() => super.name)(); }
                          #direct() { return eval('super.name'); }
                          static read(o) {
                            const set = [];
                            o.#accessor = set;
                            return [o.#method(), o.#accessor, set, ...o.#generator(), o.#arrow(), o.#direct()].join();
                          }
                        }
                        const objects = [{}, Object.create({ name: 'own prototype' }), Object.create(null), function named() {}, [],
                          new Proxy({}, {}), new Proxy(function () {}, {}), Object.create(C.prototype)];
                        objects.map((o) => C.read(new C(o))).join('|')""",
                """
                        class Base { who() { return 'base'; } static who() { return 'static base'; } }
                        class Middle extends Base {
                          #call() { return super.who(); }
                          call() { return this.#call(); }
                          who() { return 'middle'; }
                          static #own() { return super.who(); }
                          static call() { return Middle.#own(); }
                        }
                        class Derived extends Middle { who() { return 'derived'; } }
                        [new Middle().call(), new Derived().call(), Middle.call()].join()""", """
                        class C { #read() { return super.value; } read() { return this.#read(); } }
                        const c = new C();
                        Object.setPrototypeOf(C.prototype, { value: 'moved' });
                        const before = c.read();
                        Object.setPrototypeOf(c, { value: 'of the instance' });
                        before + C.prototype.read.call(c)""");
    }

    @Test
    public void testTheFunctionsAreSharedAndNamed() {
        assertStringWithJavet("""
                class C {
                  #method(a, b) {}
                  *#generator() {}
                  async #async() {}
                  static #own() {}
                  same(other) { return this.#method === other.#method; }
                  describe() {
                    return [this.#method, this.#generator, this.#async, C.#own]
                      .map((f) => [f.name, f.length, Object.getOwnPropertyNames(f)].join(':')).join('|');
                  }
                }
                new C().same(new C()) + new C().describe()""", """
                class C {
                  get #accessor() { return new Error('here').stack.includes('get #accessor'); }
                  read() { return this.#accessor; }
                }
                String(new C().read())""");
    }
}
