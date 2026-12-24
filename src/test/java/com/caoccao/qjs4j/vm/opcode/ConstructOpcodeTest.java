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
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class ConstructOpcodeTest extends BaseJavetTest {
    @Test
    public void testBoundAndSpreadConstruction() {
        assertStringWithJavet("""
                class A { constructor(...values) { this.values = values.join(''); this.target = new.target.name; } }
                class B extends A { constructor(a, b) { super(a, ...[b, 3], 4); } }
                const Bound = B.bind(null, 1), log = [];
                for (let i = 0; i < 3; i++) {
                  const list = [new Bound(2), new Bound(), new B(...[5, 6, 7]), Reflect.construct(Bound, [8]),
                    Reflect.construct(Bound, [9], A)];
                  log.push(JSON.stringify(list), list.map((o) => o instanceof B).join());
                }
                log.join()
                """);
    }

    @Test
    public void testErrorsOfAnotherRealm() {
        try (JSContext other = context.getRuntime().createContext()) {
            other.eval("""
                    class Base { constructor(x) { if (x > 1) throw new TypeError('base ' + x); this.x = x; } }
                    class Leaf extends Base { constructor(x) { super(x); if (x > 0) return 1; } }
                    function Bare() { this.proto = Object.getPrototypeOf(Object(1)) === Number.prototype; }
                    Bare.prototype = null;
                    """);
            for (String name : new String[]{"Base", "Leaf", "Bare", "TypeError"}) {
                context.getGlobalObject().set(JSPropertyKey.fromString("Foreign" + name), other.eval(name));
            }
            assertThat(context
                    .eval("""
                            class Local extends ForeignLeaf { constructor(x) { super(x); this.local = true; } }
                            const outcome = (f) => {
                              try { return JSON.stringify(f()); } catch (e) {
                                return (e instanceof ForeignTypeError ? 'foreign ' : e instanceof TypeError ? 'own ' : '') + e.message;
                              }
                            };
                            const log = [];
                            for (let i = 0; i < 3; i++) {
                              log.push(outcome(() => new ForeignLeaf(0)), outcome(() => new Local(0)), outcome(() => new Local(2)),
                                outcome(() => new ForeignBare()));
                            }
                            [new Set(log).size, ...log.slice(0, 4)].join('|')
                            """)
                    .toString()).isEqualTo("4|{\"x\":0}|{\"x\":0,\"local\":true}|foreign base 2|{\"proto\":true}");
        }
    }

    @Test
    public void testNativeCallsInsideAConstruction() {
        // Only the native constructor itself is being constructed, not what script calls while it runs.
        assertStringWithJavet(
                """
                        const log = [];
                        const note = (tag) => {
                          let refused = 'no error';
                          try { Reflect.apply(Map, undefined, []); } catch (e) { refused = e.name; }
                          log.push(tag, Object.getPrototypeOf(Object()) === Object.prototype, typeof Object(5).valueOf(), refused);
                        };
                        class A { constructor() { note('class'); } }
                        class B extends A { constructor() { super(); note('derived'); } }
                        class C extends B { }
                        class D extends Map { constructor(...a) { super(...a); note('native'); } }
                        class E extends Error { constructor(m) { super(m); } }
                        function F() { note('function'); }
                        function* entries() { note('generator'); yield [1, 2]; }
                        const callee = new Proxy(function () { return new.target ? 'constructed' : 'called'; }, {}).bind(null);
                        new A(); new B(); new C(); new D([[1, 2]]); new F(); new (F.bind(null))(); Reflect.construct(F, [], D);
                        new Promise(() => { note('executor'); log.push(callee()); });
                        new Set({ [Symbol.iterator]() { note('iterator'); return [][Symbol.iterator](); } });
                        new Map({ get [Symbol.iterator]() { note('getter'); return () => entries(); } });
                        new Map(entries()); new D(entries());
                        const suspended = entries();
                        new Promise(() => { log.push(suspended.next().value.length); });
                        new Error({ toString() { note('message'); return ''; } });
                        new E({ toString() { note('subclass'); log.push(callee()); return ''; } });
                        log.join()
                        """);
    }

    @Test
    public void testNewTargetInAsyncArrows() {
        context.eval("""
                globalThis.seen = [];
                function F() {
                  (async () => seen.push(new.target === F))();
                  (async () => { await 1; seen.push(new.target === F, (() => new.target === F)()); })();
                }
                new F();
                (async function () { seen.push(new.target === undefined); })();
                """);
        context.processMicrotasks();
        assertThat(context.eval("seen.join()").toString()).isEqualTo("true,true,true,true");
    }

    @Test
    public void testOperandStackReplacedByAPrototypeLookup() {
        // The trap needs more operands than the stack has room for, while the arguments of the call wait on it.
        assertThat(context.eval("""
                class A { constructor(a, b, c) { this.sum = [a, b, c].join(); } }
                class B extends A { constructor(v) { super(v, v, 'w'); } }
                const deep = (n) => n === 0 ? 0 : [1, 2, deep(n - 1)].length;
                const target = new Proxy(A, { get(t, key) { deep(3000); return t[key]; } });
                Reflect.construct(B, ['v'], target).sum + Reflect.construct(A, ['x', 'y', 'z'], target).sum
                """).toString()).isEqualTo("v,v,wx,y,z");
    }

    @Test
    public void testPrototypeLookup() {
        assertStringWithJavet("""
                const log = [], base = Object.prototype;
                class A { constructor(x) { log.push('body' + x); this.x = x; } }
                class B extends A { constructor(x) { log.push('before'); super(x); log.push('after'); } }
                const target = new Proxy(B, {
                  get(t, key, receiver) { log.push('get ' + String(key)); return Reflect.get(t, key, receiver); },
                });
                const failing = new Proxy(B, { get() { throw new RangeError('no prototype'); } });
                for (let i = 0; i < 3; i++) {
                  log.push(Reflect.construct(B, [i], target) instanceof B);
                  log.push(Reflect.construct(A, [i, i, i], target).x);
                  try { Reflect.construct(B, [i], failing); } catch (e) { log.push(e.message); }
                }
                function F() { return 5; }
                F.prototype = 1;
                log.push(Object.getPrototypeOf(new F()) === base, new F() instanceof Object);
                log.join()
                """);
    }

    @Test
    public void testReturnedValues() {
        assertStringWithJavet(
                """
                        const values = [undefined, null, 1, 'text', true, Symbol.iterator, { own: 1 }, [2], () => 3];
                        class Base { constructor(v) { this.x = 1; return v; } }
                        class Leaf extends Base { constructor(v, w) { super(v); this.y = 2; return w; } }
                        class Never extends Base { constructor(v) { if (v !== 1) super(v); } }
                        class Early extends Base { constructor(v) { return v; } }
                        function F(v) { this.x = 1; return v; }
                        const log = [];
                        const attempt = (f) => {
                          try { const o = f(); log.push(typeof o + Object.keys(o)); } catch (e) { log.push(e.name + e.message); }
                        };
                        for (const v of values) {
                          attempt(() => new Base(v));
                          attempt(() => new Leaf(undefined, v));
                          attempt(() => new Leaf(v));
                          attempt(() => new Never(v));
                          attempt(() => new Early(v));
                          attempt(() => new F(v));
                        }
                        log.join('|')
                        """);
    }

    @Test
    public void testSuperBindsTheConstructorAroundIt() {
        assertStringWithJavet("""
                const log = [], attempt = (f) => { try { return f(); } catch (e) { return e.name; } };
                class A {}
                class Calls extends A { constructor(f) { f(); super(); this.calls = 1; } }
                class Outer extends A { constructor() { new Calls(() => super()); this.outer = 1; } }
                class Twice extends A { constructor() { eval('(() => super())(); super()'); } }
                class Nested extends A {
                  constructor() {
                    const init = (n) => { if (n) init(n - 1); else super(); };
                    init(3);
                    log.push(attempt(() => init(0)), attempt(() => super()));
                  }
                }
                class Async extends A { constructor() { (async () => { super(); this.x = new.target === Async; })(); } }
                class ByCallback extends A { constructor() { [1].forEach(() => { super(); }); this.y = 1; } }
                for (const K of [Outer, Twice, Nested, Async, ByCallback]) {
                  log.push(attempt(() => { const o = new K(); return JSON.stringify(o) + (o instanceof K); }));
                }
                log.join()
                """);
    }

    @Test
    public void testSuperConstructorNames() {
        assertStringWithJavet("""
                class A {}
                class Explicit extends A { constructor() { super(); } }
                class Spread extends A { constructor(...a) { super(...a); } }
                class Implicit extends A {}
                const log = [];
                for (const K of [Explicit, Spread, Implicit]) {
                  for (const parent of [parseInt, Function.prototype, (() => () => 1)(), { a: 1 }, Math.max]) {
                    Object.setPrototypeOf(K, parent);
                    try { new K(); } catch (e) { log.push(e.name + e.message); }
                  }
                }
                log.join('|')
                """);
    }

    @Test
    public void testThisBeforeAndAfterSuper() {
        assertStringWithJavet(
                """
                        const log = [], attempt = (f) => { try { return String(f()); } catch (e) { return e.name; } };
                        class A { constructor(x) { this.x = x; } }
                        class Direct extends A {
                          constructor(x) {
                            log.push(attempt(() => this), attempt(() => eval('this.x')), attempt(() => super.x));
                            try { this.early = 1; } catch (e) { log.push(e.name); }
                            super(x);
                            this.late = this.x;
                            log.push(this.late, attempt(() => super()), this.x);
                          }
                        }
                        class ByArrow extends A {
                          constructor(x) {
                            const read = () => this.x, init = (v) => super(v);
                            log.push(attempt(read), init(x).x, read(), this.x, attempt(() => init(9)), eval('this.x'));
                            (() => { this.nested = (() => this.x + 1)(); })();
                          }
                        }
                        class ByEval extends A {
                          constructor(x) {
                            const read = () => this.x;
                            log.push(attempt(read), eval('super(x); this.x'), this.x, read(), attempt(() => eval('super(1)')));
                          }
                        }
                        class Missing extends A { constructor() { log.push(attempt(() => this)); } }
                        for (let i = 0; i < 3; i++) {
                          log.push(JSON.stringify([new Direct(i), new ByArrow(i), new ByEval(i)]), attempt(() => new Missing()));
                        }
                        log.join()
                        """);
    }
}
