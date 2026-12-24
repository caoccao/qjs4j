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
 * Computed keys of class elements. A class evaluates each key once, in the order of its elements, as strict code of the
 * function around it. The keys of fields are kept where no script can see or change them.
 */
public class ComputedClassKeyTest extends BaseJavetTest {
    @Test
    public void testEachEvaluationOfAClassKeepsItsKeys() {
        assertStringWithJavet("""
                const classes = [];
                for (let i = 0; i < 3; i++) {
                  classes.push(class { ['field' + i] = i; static ['static' + i] = i; ['method' + i]() { return i; } });
                }
                classes.map((C, i) => [JSON.stringify(new C()), Object.keys(C), new C()['method' + i]()]).join()""", """
                const make = (key) => class { [key] = key; static [key] = key; };
                const A = make('a'), B = make('b');
                JSON.stringify([new A(), new B(), new A(), { ...A }, { ...B }])""", """
                let count = 0;
                class C { [(count++, 'k' + count)] = 1; static [(count++, 's' + count)] = 1; }
                new C(); new C();
                count + JSON.stringify(new C()) + Object.keys(C)""", """
                function* classes() { while (true) yield class { [yield 'key'] = 1; [yield 'second'] = 2; }; }
                const generator = classes();
                const made = [];
                for (let i = 0; i < 2; i++) {
                  generator.next(); generator.next('a' + i);
                  made.push(generator.next('b' + i).value);
                }
                JSON.stringify(made.map((C) => new C()))""");
    }

    @Test
    public void testKeysAreEvaluatedInTheOrderOfTheElements() {
        assertStringWithJavet("""
                const log = [];
                const key = (name) => { log.push(name); return name; };
                class C {
                  [key('field')] = log.push('field value');
                  [key('method')]() {}
                  static [key('static field')] = log.push('static value');
                  static { log.push('block'); }
                  get [key('getter')]() {}
                  [key('second field')] = 1;
                  static [key('static method')]() {}
                }
                new C();
                log.join()""", """
                const log = [];
                const key = (name) => ({ toString() { log.push(name); return name; } });
                try {
                  class C { [key('a')] = 1; [key('b')]() {} static [key('c')] = 1; [Symbol() + 1] = 1; [key('d')] = 1; }
                } catch (e) { log.push(e.name); }
                log.join()""");
    }

    @Test
    public void testKeysAreNotPropertiesOfTheClass() {
        assertStringWithJavet(
                """
                        const symbol = Symbol('s');
                        class C { ['a'] = 1; static ['b'] = 2; [symbol] = 3; static [symbol] = 4; ['c']() {} [1 + 1] = 5; static [3] = 6; }
                        [C, C.prototype, new C()].map((o) => Reflect.ownKeys(o).map(String)).join('|')
                          + Object.getOwnPropertySymbols(C).length + JSON.stringify({ ...C })
                          + JSON.stringify(Object.keys(Object.getOwnPropertyDescriptors(C)))""",
                """
                        class C { ['a'] = 1; static ['b'] = 2; }
                        for (const key of Reflect.ownKeys(C)) { Reflect.deleteProperty(C, key); }
                        JSON.stringify([new C(), Reflect.ownKeys(C)])""",
                """
                        const defined = [];
                        const Base = new Proxy(class {}, {
                          get(target, key, receiver) { defined.push('get ' + String(key)); return Reflect.get(target, key, receiver); },
                          defineProperty(target, key, descriptor) { defined.push(String(key)); return Reflect.defineProperty(target, key, descriptor); }
                        });
                        class C extends Base { ['a'] = 1; static ['b'] = 2; }
                        new C();
                        defined.join()""",
                """
                        class C { ['a'] = 1; static ['b'] = 2; }
                        Object.freeze(C);
                        [JSON.stringify(new C()), Object.isFrozen(C), JSON.stringify(Object.assign({}, C))].join()""");
    }

    @Test
    public void testKeysAreStrictCodeInGeneratorsAndAsyncFunctions() {
        // The keys are not strict until they run: only the running code can tell what an assignment does.
        assertStringWithJavet("""
                function* keys(frozen) {
                  try { class C { [frozen.a = yield 'suspended']() {} } } catch (e) { yield e.name; }
                  try { class C { [(yield 'again', undeclared = 1)] = 1 } } catch (e) { yield e.name; }
                  try { class C extends (yield 'heritage', undeclared = 1, Object) {} } catch (e) { yield e.name; }
                  try { class C { static [(yield 'delete', delete frozen.a)] = 1 } } catch (e) { yield e.name; }
                }
                [...keys(Object.freeze({ a: 1 }))].join() + typeof undeclared""",
                """
                        (async function (frozen) {
                          const log = [];
                          for (const make of [
                            async () => class { [frozen.a = await 'k']() {} },
                            async function () { return class { [(await 1, undeclared = 1)] = 1; }; },
                            async function () { return class extends (await 1, undeclared = 1, Object) {}; },
                            async function () { for await (const C of (async function* () { yield class { [frozen.a = yield 1]() {} }; })()) {} }
                          ]) { try { await make(); log.push('none'); } catch (e) { log.push(e.name); } }
                          return log.join() + typeof undeclared;
                        })(Object.freeze({ a: 1 }))""");
    }

    @Test
    public void testStrictCodeEndsWithTheClass() {
        // Sloppy code creates a global for an undeclared name, also after an exception or a return left a class.
        assertStringWithJavet(
                """
                        (function () {
                          const log = [];
                          const sloppy = () => { try { return new Function('undeclared = 1; delete globalThis.undeclared; return 1')(); } catch { return 0; } };
                          for (let i = 0; i < 4; i++) {
                            try { class C { [i % 2 ? undeclared = 1 : 'k']() {} } log.push('defined'); } catch (e) { log.push(e.name); }
                            try { undeclared = 1; log.push(delete globalThis.undeclared); } catch (e) { log.push(e.name); }
                          }
                          return log.join() + sloppy();
                        })()""",
                """
                        function* around(log) {
                          try { class C { [yield 'key']() {} } } catch (e) { log.push(e); } finally {
                            try { undeclared = 1; log.push(delete globalThis.undeclared); } catch (e) { log.push(e.name); }
                            yield 'finally';
                            try { undeclared = 1; log.push(delete globalThis.undeclared); } catch (e) { log.push(e.name); }
                          }
                        }
                        const log = [];
                        for (const leave of ['next', 'throw', 'return']) {
                          const generator = around(log);
                          generator.next();
                          log.push(JSON.stringify([generator[leave]('v'), generator.next()]));
                        }
                        log.join()""",
                """
                        function* suspended() { class C { [yield 'key']() {} } }
                        (function () {
                          suspended().next();
                          try { undeclared = 1; return String(delete globalThis.undeclared); } catch (e) { return e.name; }
                        })()""",
                """
                        (function () {
                          const log = [];
                          const assign = () => { try { undeclared = 1; log.push(delete globalThis.undeclared); } catch (e) { log.push(e.name); } };
                          class C { [(assign(), 'a')]() {} static x = assign(); }
                          class D extends C { [class { [(assign(), 'b')]() {} }.name + 'c']() {} }
                          assign();
                          return log.join() + Reflect.ownKeys(D.prototype);
                        })()""");
    }

    @Test
    public void testThePrivateNamesOfTheClass() {
        assertStringWithJavet("""
                class C {
                  #x = 1;
                  [#x in {} ? 'yes' : 'no']() {}
                  [(() => { try { return ({}).#x; } catch (e) { return e.name; } })()] = 1;
                }
                [Reflect.ownKeys(C.prototype), Reflect.ownKeys(new C())].join()""", """
                class Other { #y = 1; static read(o) { return o.#y; } }
                let has;
                class C { #x = 1; [[Other, has = (o) => #x in o].length]() {} }
                [has(new C()), has(new Other()), Other.read(new Other())].join()""", """
                const make = (other) => {
                  let has;
                  class C { #x = 1; [[other, has = (o) => #x in o].length] = 1; }
                  return [C, has];
                };
                const [A, inA] = make(null);
                const [B, inB] = make(A);
                [inA(new A()), inA(new B()), inB(new A()), inB(new B())].join()""",
                """
                        class Outer {
                          #x = 'outer';
                          shadowed() { let found; const outer = this; class Inner { #x = 1; [(found = #x in outer, 'k')]() {} } return found; }
                          heritage() { class Inner extends (this.#x, Object) { #x = 'inner'; read() { return this.#x; } } return new Inner().read(); }
                        }
                        [new Outer().shadowed(), new Outer().heritage()].join()""");
    }
}
