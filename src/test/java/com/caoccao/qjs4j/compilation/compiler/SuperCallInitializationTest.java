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

/**
 * {@code super()} adds the fields and private methods of its class to the instance, wherever in the derived constructor
 * it is called: in the constructor's own code, in an arrow function or in eval code.
 */
public class SuperCallInitializationTest extends BaseJavetTest {
    @Test
    public void testClassesInsideAndAround() {
        assertStringWithJavet("""
                (() => {
                  class Base {}
                  class Outer extends Base {
                    x = 'outer';
                    constructor() {
                      class Plain extends Base { constructor() { (() => super())(); } }
                      class Inner extends Base { y = 'inner'; constructor() { eval('super()'); } }
                      (() => super())();
                      this.classes = JSON.stringify([new Plain(), new Inner()]);
                    }
                  }
                  return JSON.stringify(new Outer());
                })()""",
                """
                        (() => {
                          class Base {}
                          class Outer extends Base {
                            x = 'outer';
                            constructor() {
                              class Inner extends Base { [super().x] = 'key'; y = 'inner'; constructor() { (() => super())(); } }
                              this.inner = JSON.stringify(new Inner());
                            }
                          }
                          return JSON.stringify(new Outer());
                        })()""",
                """
                        (() => {
                          class A { constructor() { this.a = 1; } }
                          class B extends A { b = this.a + 1; constructor() { (() => super())(); } }
                          class C extends B { c = this.b + 1; constructor() { eval('super()'); } }
                          return JSON.stringify(new C());
                        })()""", """
                        (() => {
                          const classes = [0, 1, 2].map(i => class extends Object {
                            [`key${i}`] = i;
                            #secret = i * 10;
                            #method() { return this.#secret + i; }
                            result = this.#method();
                            constructor() { (() => super())(); }
                          });
                          return JSON.stringify(classes.map(type => new type()));
                        })()""", """
                        (() => {
                          const classes = [];
                          for (let i = 0; i < 3; i++) {
                            classes.push(class extends Object { x = i; constructor() { (() => super())(); } });
                          }
                          return classes.map(type => new type().x).join();
                        })()""");
    }

    @Test
    public void testFieldsDoNotSeeTheVariablesOfTheConstructor() {
        assertStringWithJavet("""
                (() => {
                  const a = 'outer', b = 'outer';
                  class Base {
                    x = a;
                    y = () => a;
                    z = class { w = b; }.name + typeof c;
                    #p = [b];
                    constructor(a, c) { this.parameter = a; var b = this.#p; this.p = b; }
                  }
                  class Derived extends Object {
                    x = a;
                    y = () => b;
                    constructor(b) { let a = b; super(); this.local = a; }
                  }
                  const base = new Base('parameter'), derived = new Derived('parameter');
                  return [JSON.stringify(base), base.y(), JSON.stringify(derived), derived.y()].join('|');
                })()""", """
                (() => {
                  let a = 'outer';
                  class C { x = (a = 'changed', a); constructor(a) { this.a = a; } }
                  return JSON.stringify(new C('parameter')) + a;
                })()""", """
                (() => {
                  const a = 'outer';
                  class C { x = eval('a'); y = () => eval('a'); constructor(a) { this.z = eval('a'); } }
                  const instance = new C('parameter');
                  return JSON.stringify(instance) + instance.y();
                })()""", """
                (() => {
                  const a = 'outer';
                  class C { x = eval('a'); y = () => eval('a'); constructor(a) {} }
                  const instance = new C('parameter');
                  return instance.x + instance.y();
                })()""", """
                (() => {
                  const classes = [];
                  for (let i = 0; i < 2; i++) { classes.push(class { x = eval('i'); constructor(i) {} }); }
                  return classes.map(type => new type('parameter').x).join();
                })()""", """
                (() => {
                  class Name { x = Name.name; constructor(Name) { this.y = Name; } }
                  return JSON.stringify(new Name('parameter'));
                })()""", """
                (() => {
                  const a = 'outer';
                  const type = eval('class C { x = () => a; constructor(a) {} } C');
                  return new type('parameter').x();
                })()""");
    }

    @Test
    public void testInstanceOfAnotherClass() {
        assertStringWithJavet("""
                (() => {
                  const other = { q: 1 };
                  class Base { constructor() { return other; } }
                  class Derived extends Base {
                    x = 1;
                    #y = 2;
                    static has(o) { return #y in o; }
                    constructor() { (() => super())(); }
                  }
                  const instance = new Derived();
                  return [instance === other, JSON.stringify(other), Derived.has(other)].join('|');
                })()""", """
                (() => {
                  let later;
                  class Derived extends Object { x = 1; constructor() { later = () => super(); return {}; } }
                  const first = new Derived();
                  const instance = later();
                  return [JSON.stringify(first), JSON.stringify(instance), instance instanceof Derived].join('|');
                })()""", """
                (() => {
                  class List extends Array { x = this.length; constructor() { (() => super(1, 2, 3))(); } }
                  class Failure extends Error { x = this.message; constructor() { eval("super('m')"); } }
                  return [new List().x, new List().join(), new Failure().x].join('|');
                })()""", """
                (() => {
                  class Derived extends Object { x = 1; constructor(...rest) { (() => super(...rest))(); } }
                  const instance = Reflect.construct(Derived, [], Array);
                  return JSON.stringify(instance) + (instance instanceof Array);
                })()""");
    }

    @Test
    public void testStackTraceNamesTheInitializer() {
        assertStringWithJavet("""
                (() => {
                  class Derived extends Object { x = null.y; constructor() { (() => super())(); } }
                  try { new Derived(); } catch (e) { return e.stack.split('\\n')[1].trim().split(' ')[1]; }
                })()""");
    }

    @Test
    public void testSuperInTheConstructorsParameters() {
        assertStringWithJavet("""
                (() => {
                  class A extends Object { x = 1; constructor(a = super(), b = this.x) { this.b = b; } }
                  class B extends Object { #x = 1; constructor({ a = super() } = {}) { this.b = this.#x; } }
                  return JSON.stringify([new A(), new B()]);
                })()""");
    }

    @Test
    public void testTemporariesInAFieldNextToEvalCode() {
        assertStringWithJavet("""
                (() => {
                  class Derived extends Object {
                    x = [{ a: this.y } = { a: 1 }, eval('2')];
                    z = new (class { #p = eval('3'); get() { return this.#p; } })().get();
                    constructor() { super(); eval(''); }
                  }
                  class Implicit { x = [{ a: this.y } = { a: 1 }, eval('2')]; }
                  class Static { static x = [{ a: this.y } = { a: 1 }, eval('2')]; }
                  return JSON.stringify([new Derived(), new Implicit(), Static.x, Static.y]);
                })()""");
    }

    @Test
    public void testWhatTheInitializersSee() {
        assertStringWithJavet("""
                (() => {
                  let count = 0;
                  class Base { method() { return 'base'; } }
                  class Derived extends Base {
                    a = super.method();
                    b = new.target;
                    c = eval('typeof new.target');
                    d = eval('typeof this.a');
                    e = () => this;
                    f = function () {};
                    g = Derived.name;
                    ['h' + count++] = 1;
                    constructor() { (() => super())(); }
                  }
                  const instance = new Derived();
                  return [instance.a, instance.b, instance.c, instance.d, instance.e() === instance, instance.f.name,
                    instance.g, Object.keys(instance).pop()].join('|');
                })()""", """
                (() => {
                  class Derived extends Object {
                    #value = 1;
                    get #accessor() { return this.#value; }
                    set #accessor(value) { this.#value = value * 2; }
                    #method() { return this.#accessor; }
                    increment() { this.#accessor++; return this.#method(); }
                    constructor() { eval('super()'); }
                  }
                  const instance = new Derived();
                  return [instance.increment(), instance.increment()].join('|');
                })()""", """
                (() => {
                  class Derived extends Object {
                    x = (() => { throw new Error('field'); })();
                    constructor() { try { (() => super())(); } catch (e) { this.caught = e.message; } }
                  }
                  return JSON.stringify(new Derived());
                })()""");
    }

    @Test
    public void testWhereSuperIsCalled() {
        assertStringWithJavet("""
                (() => {
                  class Base { constructor() { this.base = 1; } }
                  const define = {
                    arrow: () => class extends Base { x = this.base + 1; constructor() { (() => super())(); } },
                    nestedArrow: () => class extends Base { x = 1; constructor() { (() => () => super())()(); } },
                    evalCode: () => class extends Base { x = 1; constructor() { eval('super()'); } },
                    evalInArrow: () => class extends Base { x = 1; constructor() { (() => eval('super()'))(); } },
                    arrowInEval: () => class extends Base { x = 1; constructor() { eval('(() => super())()'); } },
                    evalInEval: () => class extends Base { x = 1; constructor() { eval("eval('super()')"); } },
                    arrowFromEval: () => class extends Base { x = 1; constructor() { eval('() => super()')(); } },
                    parameter: () => class extends Base { x = 1; constructor(a = (() => super())()) {} },
                    arrowParameter: () => class extends Base { x = 1; constructor() { ((a = super()) => a)(); } },
                    pattern: () => class extends Base { x = 1; constructor() { (({ a = super() }) => a)({}); } },
                    ownCode: () => class extends Base { x = 1; constructor() { super(); } },
                    implicit: () => class extends Base { x = 1; },
                  };
                  return Object.keys(define).map(key => key + JSON.stringify(new (define[key]())())).join('|');
                })()""", """
                (() => {
                  class Derived extends Object {
                    static log = [];
                    x = Derived.log.push('field');
                    constructor(own) { if (own) { super(); } else { (() => super())(); } }
                  }
                  return JSON.stringify([new Derived(true), new Derived(false), Derived.log]);
                })()""", """
                (() => {
                  const log = [];
                  class Derived extends Object {
                    x = log.push('field');
                    constructor() { (() => super())(); try { eval('super()'); } catch (e) { log.push(e.message); } }
                  }
                  return JSON.stringify([new Derived(), log]);
                })()""", """
                (() => {
                  const tags = [];
                  class Derived extends Object {
                    x = (strings => tags.push(strings))`tag`;
                    constructor(own) { own ? super() : (() => super())(); }
                  }
                  new Derived(true);
                  new Derived(false);
                  return String(tags[0] === tags[1]);
                })()""");
        // An async arrow function returns the instance later than the constructor, which has its own object by then.
        assertStringWithJavet("""
                (async () => {
                  let promise;
                  class Derived extends Object {
                    x = 1;
                    constructor() { promise = (async () => { await null; return super(); })(); return {}; }
                  }
                  new Derived();
                  return JSON.stringify(await promise);
                })()""");
    }

    @Test
    public void testWithObjectAroundTheClass() {
        assertStringWithJavet("""
                (function (object) {
                  let type;
                  with (object) {
                    type = class extends Object { x = a; y = eval('a'); constructor() { (() => super())(); } };
                  }
                  object.a = 2;
                  return JSON.stringify(new type());
                })({ a: 1 })""");
    }
}
