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
package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The name that an anonymous function or class gets from where it is, which a class has while its static parts run. */
public class AnonymousFunctionNameTest extends BaseJavetTest {
    @Test
    public void testClassesThatAreNotNamed() {
        assertStringWithJavet("""
                (() => {
                  const names = [], add = value => names.push('[' + value.n + ']');
                  let a, o = {};
                  (a) = class { static n = this.name; }; add(a);
                  [(a) = class { static n = this.name; }] = []; add(a);
                  o.a = class { static n = this.name; }; add(o.a);
                  a = (0, class { static n = this.name; }); add(a);
                  a = [class { static n = this.name; }][0]; add(a);
                  a = 1 && class { static n = this.name; }; add(a);
                  a = class B { static n = this.name; }; add(a);
                  add(class { static n = this.name; });
                  return names.join();
                })()""",
                """
                        (() => {
                          // The name is that of the class itself, not of one inside its heritage, its keys or its fields.
                          let a = class extends (class { static p = '[' + this.name + ']'; }) {
                            static [(class { static k = '<' + this.name + '>'; }).k] = 1;
                            static n = [class { static n = '(' + this.name + ')'; }][0].n + this.name + this.p + Object.keys(this).join();
                          };
                          return a.n;
                        })()""");
    }

    @Test
    public void testClassInADestructuringDefault() {
        assertStringWithJavet("""
                (() => {
                  var { a = class { static n = this.name; } } = {};
                  let { x: b = class { static { this.n = this.name; } } } = {};
                  const [c = class { static n = this.name; }] = [];
                  var [{ d = class { static n = this.name; } } = {}] = [];
                  let e, f, g;
                  ({ e = class { static n = this.name; } } = {});
                  ({ x: f = class { static n = this.name; } } = {});
                  [g = class { static n = this.name; }] = [];
                  for (const [h = class { static n = this.name; }] of [[]]) { a.h = h.n; }
                  for ([g.i = class { static n = '[' + this.name + ']'; }] of [[]]);
                  try { throw {}; } catch ({ j = class { static n = this.name; } }) { a.j = j.n; }
                  return [a.n, b.n, c.n, d.n, e.n, f.n, g.n, a.h, g.i.n, a.j].join();
                })()""",
                """
                        (() => {
                          const names = [];
                          (function (a = class { static n = this.name; }, { b = class { static n = this.name; } } = {}) {
                            names.push(a.n, b.n);
                          })();
                          ((a = class { static n = this.name; }, ...[b = class { static n = this.name; }]) => names.push(a.n, b.n))();
                          return names.join();
                        })()""");
    }

    @Test
    public void testClassInAField() {
        assertStringWithJavet(
                """
                        (() => {
                          const key = 'computed', symbol = Symbol('symbol');
                          class A {
                            a = class { static n = this.name; };
                            'b c' = class { static n = this.name; };
                            1e3 = class { static n = this.name; };
                            2n = class { static n = this.name; };
                            #d = class { static n = this.name; };
                            [key] = class { static n = this.name; };
                            [symbol] = class { static n = this.name; };
                            static a = class { static n = this.name; };
                            static 'b c' = class { static { this.n = this.name; } };
                            static .5 = class { static n = this.name; };
                            static #e = class { static n = this.name; };
                            static [key + 2] = class { static n = this.name; };
                            static [symbol] = class { static n = this.name; };
                            static [Symbol()] = class { static n = '[' + this.name + ']'; };
                            static names() { return [this.a, this['b c'], this[.5], this.#e, this.computed2, ...Object.getOwnPropertySymbols(this).map(s => this[s])]; }
                            names() { return [this.a, this['b c'], this[1000], this[2], this.#d, this.computed, this[symbol]]; }
                          }
                          return [...A.names(), ...new A().names()].map(value => value.n).join('|');
                        })()""",
                """
                        (() => {
                          const symbol = Symbol('symbol'), object = {
                            a: class { static n = this.name; }, 'b c': class { static n = this.name; }, 1e3: class { static n = this.name; }, 1e21: class { static n = this.name; },
                            ['d' + 1]: class { static n = this.name; }, [symbol]: class { static n = this.name; }, __proto__: class { static n = '[' + this.name + ']'; }
                          };
                          return [object.a.n, object['b c'].n, object[1000].n, object[1e21].n, object.d1.n, object[symbol].n, Object.getPrototypeOf(object).n].join('|');
                        })()""");
    }

    @Test
    public void testEveryAssignment() {
        assertStringWithJavet("""
                (() => {
                  var a = class { static n = this.name; }, b, c, d = 1, async, of;
                  b ??= class { static n = this.name; };
                  c ||= class { static n = this.name; };
                  d &&= class { static n = this.name; };
                  async = class { static n = this.name; };
                  of = class { static n = this.name; };
                  with ({ e: 1 }) { e = class { static n = this.name; }; var e2 = e.n; }
                  for (var f = class { static n = this.name; } in {});
                  return [a, b, c, d, async, of, f].map(value => value.n).concat(e2).join();
                })()""", """
                (() => {
                  var let, static;
                  let = class { static n = this.name; };
                  static = () => 1;
                  return let.n + static.name;
                })()""", """
                (() => {
                  const names = [];
                  const a = 1;
                  try { a = class { static { names.push(this.name); } }; } catch (error) { names.push(error.message); }
                  (function b() { b = class { static { names.push(this.name); } }; names.push(typeof b, b.name); })();
                  return names.join();
                })()""");
    }

    @Test
    public void testHeritage() {
        assertErrorWithJavet("class A extends undefined {}", "(class extends undefined {})",
                "({ ['a' + 1]: class extends undefined {} })", "class A extends 5 {}", "class A extends (() => 1) {}",
                "const F = function () {}; F.prototype = 3; class A extends F {}");
        assertStringWithJavet(
                """
                        (() => {
                          const F = function () {};
                          F.prototype = null;
                          const object = { ['a' + 1]: class extends F { static n = this.name; }, ['b' + 1]: class extends null { static n = this.name; } };
                          return [object.a1.n, object.b1.n, Object.getPrototypeOf(object.a1) === F, Object.getPrototypeOf(object.b1.prototype)].join();
                        })()""");
    }

    @Test
    public void testOwnNameOfTheClass() {
        assertStringWithJavet("""
                (() => {
                  const names = [];
                  var { a = class { static name = 'own'; static n = this.name; } } = {};
                  var { b = class { static name() {} static n = typeof this.name; } } = {};
                  var { c = class { static get name() { return 'got'; } static n = this.name; } } = {};
                  var { d = class { static x = delete this.name; static n = this.name; } } = {};
                  var { e = class { static n = Object.getOwnPropertyNames(this).join('-'); } } = {};
                  var { f = class { static n = JSON.stringify(Object.getOwnPropertyDescriptor(this, 'name')); } } = {};
                  return [a.n, b.n, c.n, d.n, e.n, f.n].join('|');
                })()""", """
                (() => {
                  var { a = class {} } = {};
                  class B { static x = class {}; }
                  const messages = [];
                  for (const value of [a, B.x, { 'c d': class {} }['c d']]) {
                    try { value(); } catch (error) { messages.push(error.message); }
                  }
                  return messages.join('|');
                })()""");
    }
}
