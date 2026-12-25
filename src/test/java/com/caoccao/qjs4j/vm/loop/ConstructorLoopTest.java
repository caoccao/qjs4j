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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Loops that create objects with classes, constructor functions and built-in constructors. Compared with V8. */
public class ConstructorLoopTest extends BaseJavetTest {
    /** The last function that a test has run for its plan. */
    private JSBytecodeFunction last;

    /** Whether a loop has a plan after it has run, although the plan can wait for its next attempt. */
    private boolean hasPlan(String source, String... arguments) {
        ValueLoop plan = plan(source, arguments);
        for (int i = 0; i < 2 * ValueLoop.RETRY_INTERVALS && plan == null; i++) {
            plan = plan(last);
        }
        return plan != null;
    }

    /** The operations of the plan of the first loop in a function that has run. */
    private Integer[] operations(String source, String... arguments) {
        ValueLoop plan = plan(source, arguments);
        assertThat(plan).as(source).isNotNull();
        assertThat(plan.skip).as(source).isZero();
        return Arrays.stream(plan.steps).map(ValueLoop.Step::op).toArray(Integer[]::new);
    }

    private ValueLoop plan(String source, String... arguments) {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
        JSValue[] values = new JSValue[arguments.length + 1];
        values[0] = JSNumber.of(5000);
        for (int i = 0; i < arguments.length; i++) {
            values[i + 1] = context.eval(arguments[i]);
        }
        function.call(context, JSUndefined.INSTANCE, values);
        last = function;
        return plan(function);
    }

    @Test
    public void testArrowFunctionsAndThis() {
        assertStringWithJavet(
                """
                        (() => {
                          // The arrow function captures this and a variable with the same object, which does not exist yet.
                          class A {
                            constructor(x) { this.x = x; }
                            same() { const self = this; const f = () => self === this; return f() ? 1 : 0; }
                            write(k) { const self = this; const f = (v) => { self.x = v; return this.x; }; return f(k); }
                            pair(other) { return () => [this, other]; }
                          }
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = new A(i); s += o.same() * 10000 + o.write(-i); kept[i & 7] = o.pair(o); }
                          return [s, kept.map((f) => { const [a, b] = f(); return a === b && a.x < 0; })].join();
                        })()
                        """,
                """
                        (() => {
                          const m = function (k) { const all = [this, k]; const f = () => { all[0].x += 1; return this.x; }; return f() + all[0].x; };
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = { x: i, m }; s += o.m(2) + o.x; }
                          return String(s);
                        })()
                        """,
                """
                        (() => {
                          const kept = [], calls = [];
                          class A { constructor(x) { this.x = x; kept[x & 7] = this; calls[x & 7] = () => [new.target, this]; } }
                          class B extends A {}
                          for (let i = 0; i < 3000; i++) { new A(i); new B(i + 4); }
                          return calls.map((f, k) => [f()[0].name, f()[1] === kept[k]]).join();
                        })()
                        """,
                """
                        (() => {
                          // The arrow functions use neither this nor new.target.
                          class A { constructor(x) { this.up = () => ++x; this.x = x; this.get = () => (() => x)(); } }
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = new A(i); o.up(); s += o.up() + o.get() + o.x; kept[i & 7] = o; }
                          return [s, kept.map((o) => o.up() + o.get())].join();
                        })()
                        """,
                """
                        (() => {
                          // The object exists already when the arrow function calls super() once more.
                          const calls = [];
                          class A { constructor(x) { this.x = x; } }
                          class B extends A { constructor(x) { super(x); calls[x & 7] = () => super(x); } }
                          for (let i = 0; i < 3000; i++) new B(i);
                          return calls.map((f) => { try { f(); return 'none'; } catch (e) { return e.name; } }).join();
                        })()
                        """);
    }

    @Test
    public void testBuiltInConstructors() {
        assertStringWithJavet("""
                (() => {
                  let s = 0;
                  const kept = [];
                  for (let i = 0; i < 3000; i++) {
                    const d = new Date(i * 86400000 + 0.7);
                    s += d.getUTCDay() + d.getTime() % 7 + d.getUTCMonth();
                    kept[i & 7] = d;
                  }
                  return [s, kept.map((d) => d.toISOString()), new Set(kept).size,
                   kept.every((d) => Object.getPrototypeOf(d) === Date.prototype)].join();
                })()
                """,
                """
                        (() => {
                          const inputs = [0, -1.5, NaN, 8.64e15, 8.64e15 + 1, null, undefined, true, '2020-02-03T04:05:06Z', 'x', '', new Date(77)];
                          const kept = [];
                          for (let i = 0; i < 3000; i++) { const k = i % inputs.length; kept[k] = new Date(inputs[k]); }
                          return kept.map((d) => d.getTime()).join();
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          for (let i = 0; i < 3000; i++) kept[i & 7] = new Date(2000 + (i & 31), i % 13).getTime();
                          return kept.join();
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          for (let i = 0; i < 3000; i++) {
                            kept[i % 9] = [new Array(i & 3), new Array('q'), new Array(i, null), new Map(), new Set(null), new WeakMap(),
                                           new Number(i & 1), new String('ab'), new Boolean(i & 1), new RegExp('a' + (i & 3), 'g')];
                          }
                          return kept.map((all) => all.map((o) => [Object.prototype.toString.call(o), o.length, o.size, o.source, o.flags,
                                   o.valueOf() === o, Object.getOwnPropertyNames(o)].join(':'))).join(' ');
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) {
                            const m = new Map(), t = new Set();
                            m.set('k', i); m.set(i & 3, t); t.add(i); t.add(i & 7);
                            if (i & 1) s += m.size + t.size;
                            kept[i & 7] = m;
                          }
                          return [s, kept.map((m) => [...m.get(3) ?? m.get(1) ?? m.get(2) ?? m.get(0)] + ':' + m.get('k'))].join();
                        })()
                        """,
                """
                        (() => {
                          const errors = {};
                          let s = 0;
                          for (let i = 0; i < 3000; i++) {
                            try {
                              s += new Array(i % 100 === 50 ? -1 : 2).length;
                              s += new Date(i % 100 === 60 ? NaN : i).toISOString().length;
                              s += new RegExp(i % 100 === 70 ? '(' : 'a').source.length;
                              s += new Date(i % 100 === 80 ? 1n : i).getTime();
                              s += new Map(i % 100 === 90 ? 5 : null).size;
                            } catch (e) { errors[e.name] = (errors[e.name] ?? 0) + 1; }
                          }
                          return s + JSON.stringify(errors);
                        })()
                        """,
                """
                        (() => {
                          // Taking the characters of a string or converting an object runs script.
                          const kept = [], log = [];
                          const source = { valueOf() { log.push('v'); return 5; } };
                          for (let i = 0; i < 200; i++) {
                            kept[0] = new Set('abca'); kept[1] = new Date(source); kept[2] = new Number(source); kept[3] = new Set([i, 1]);
                          }
                          return [log.length, kept[0].size, kept[1].getTime(), kept[2].valueOf(), [...kept[3]]].join();
                        })()
                        """,
                """
                        (() => {
                          // Converting the month changes a variable that the loop reads.
                          let s = 0, c = 0;
                          const month = { valueOf() { c++; return 1; } };
                          for (let i = 0; i < 3000; i++) s += new Date(2000, month).getMonth() + c;
                          return String(s);
                        })()
                        """,
                """
                        (() => {
                          const start = Date.now(), kept = [];
                          let s = 0, before = new Date(0);
                          for (let i = 0; i < 3000; i++) {
                            const now = new Date();
                            s += (now >= before ? 1 : 0) + (now.getTime() >= start ? 1 : 0) + (now === before ? 100 : 0);
                            before = now;
                            kept[i & 7] = now;
                          }
                          return [s, new Set(kept).size, kept.every((d) => d.getTime() <= Date.now())].join();
                        })()
                        """,
                """
                        (() => {
                          class Day extends Date { day() { return this.getUTCDay(); } }
                          let s = 0;
                          for (let i = 0; i < 3000; i++) s += new Day(i * 86400000).day();
                          return String(s);
                        })()
                        """);
    }

    @Test
    public void testBuiltInsThatChange() {
        assertStringWithJavet("""
                (() => {
                  const original = Date.prototype.getTime;
                  let s = 0;
                  for (let i = 0; i < 6000; i++) {
                    s = (s + new Date(i).getTime()) | 0;
                    if (i === 4000) Date.prototype.getTime = function () { return 1; };
                  }
                  Date.prototype.getTime = original;
                  return String(s);
                })()
                """, """
                (() => {
                  const original = Date;
                  let s = 0;
                  for (let i = 0; i < 6000; i++) {
                    s = (s + new Date(i).getTime()) | 0;
                    if (i === 4000) Date = class { constructor(t) { this.t = t; } getTime() { return 2; } };
                  }
                  Date = original;
                  return String(s);
                })()
                """,
                """
                        const run = (Type, n) => { const h = []; for (let i = 0; i < n; i++) h[i & 3] = new Type(i & 7); return h; };
                        [Date, Array, Number, String, Date, class { constructor(a) { this.a = a; } }]
                          .map((Type) => run(Type, 2000).map((o) => [Object.getPrototypeOf(o) === Type.prototype, o.length, JSON.stringify(o)]))
                          .join(' ')
                        """);
    }

    @Test
    public void testCarriedInstances() {
        assertStringWithJavet(
                """
                        (() => {
                          class V { constructor(x, y) { this.x = x; this.y = y; } plus(o) { return new V(this.x + o.x, this.y + o.y); } }
                          let p = new V(0, 0);
                          const d = new V(1, 2);
                          for (let i = 0; i < 6000; i++) p = p.plus(d);
                          return [p.x, p.y, p instanceof V, Object.keys(p)].join();
                        })()
                        """,
                """
                        (() => {
                          // The method belongs to another class for a part of the loop.
                          class V { constructor(x) { this.x = x; } next(k) { return k % 1000 === 999 ? new W(this.x + 1) : new V(this.x + 1); } }
                          class W extends V { next(k) { return k % 1000 === 500 ? new V(this.x + 7) : new W(this.x + 2); } }
                          let p = new V(0);
                          for (let i = 0; i < 6000; i++) p = p.next(i);
                          return [p.x, p.constructor.name].join();
                        })()
                        """,
                """
                        (() => {
                          class V { constructor(x) { this.x = x; } next() { return new V(this.x + 1); } }
                          let p = new V(0);
                          for (let i = 0; i < 6000; i++) {
                            p = p.next();
                            if (i === 4000) V.prototype.next = function () { return new V(this.x - 1); };
                          }
                          return String(p.x);
                        })()
                        """, """
                        (() => {
                          class Node { constructor(value, next) { this.value = value; this.next = next; } }
                          let list = null;
                          for (let i = 0; i < 3000; i++) list = new Node(i, list);
                          let s = 0, k = 0;
                          for (let node = list; node !== null; node = node.next) s += node.value * (++k & 3);
                          return [s, k].join();
                        })()
                        """, """
                        (() => {
                          const make = (c) => ({ x: 0, up(k) { c += k; this.x = c; return this; } });
                          let p = make(1), q = make(100);
                          for (let i = 0; i < 6000; i++) { p.up(i & 3); const t = p; p = q; q = t; }
                          return [p.x, q.x].join();
                        })()
                        """);
    }

    @Test
    public void testClassesThatChange() {
        assertStringWithJavet("""
                (() => {
                  class A { constructor(x) { this.x = x; } m() { return this.x; } }
                  class B { constructor(x) { this.y = x; } m() { return this.y * 2; } }
                  let K = A, s = 0;
                  const kept = [];
                  for (let i = 0; i < 6000; i++) {
                    const o = new K(i);
                    s = (s + o.m()) | 0;
                    kept[i & 7] = o;
                    if (i === 4000) K = B;
                  }
                  return [s, JSON.stringify(kept)].join();
                })()
                """, """
                (() => {
                  function F(x) { this.x = x; }
                  F.prototype.m = function () { return this.x; };
                  let s = 0;
                  const kept = [];
                  for (let i = 0; i < 6000; i++) {
                    const o = new F(i);
                    s = (s + o.m()) | 0;
                    kept[i % 3000 >> 9] = Object.getPrototypeOf(o) === F.prototype;
                    if (i === 4000) F.prototype = { m() { return 1; } };
                  }
                  return [s, kept].join();
                })()
                """, """
                (() => {
                  function F(x) { this.x = x; }
                  const a = { m() { return this.x; } }, b = { m() { return -1; } };
                  let s = 0;
                  for (let i = 0; i < 3000; i++) { F.prototype = i & 1 ? a : b; s += new F(i).m(); }
                  return String(s);
                })()
                """, """
                (() => {
                  class A { constructor(x) { this.x = x; } }
                  class B { constructor(x) { this.x = x * 3; } }
                  class C extends A { constructor(x) { super(x); this.y = 1; } }
                  let s = 0;
                  for (let i = 0; i < 6000; i++) {
                    const o = new C(i);
                    s = (s + o.x + o.y) | 0;
                    if (i === 4000) Object.setPrototypeOf(C, B);
                  }
                  return String(s);
                })()
                """, """
                (() => {
                  class A { constructor(x) { this.x = x; } }
                  let s = 0, calls = 0;
                  for (let i = 0; i < 6000; i++) {
                    const o = new A(i);
                    s = (s + (o.x ?? 0)) | 0;
                    if (i === 4000) Object.defineProperty(A.prototype, 'x', { set(v) { calls++; } });
                  }
                  return [s, calls].join();
                })()
                """, """
                (() => {
                  class A { constructor(x) { this.x = x; } }
                  let s = 0;
                  for (let i = 0; i < 6000; i++) {
                    const o = new A(i);
                    s = (s + (o.extra ?? 1)) | 0;
                    if (i === 4000) Object.prototype.extra = 5;
                  }
                  delete Object.prototype.extra;
                  return String(s);
                })()
                """);
    }

    @Test
    public void testConstructorResults() {
        assertStringWithJavet("""
                (() => {
                  class A { constructor(x) { this.x = x; if (x % 10 === 3) return { x: -1, other: true }; } }
                  let s = 0, others = 0;
                  for (let i = 0; i < 3000; i++) { const o = new A(i); s += o.x; others += o.other ? 1 : 0; }
                  return [s, others].join();
                })()
                """, """
                (() => {
                  function F(x) { this.x = x; return 7; }
                  function G(x) { this.x = x; return [x]; }
                  class H { constructor(x) { this.x = x; return; } }
                  const kept = [];
                  for (let i = 0; i < 3000; i++) kept[i & 3] = [new F(i), new G(i), new H(i)];
                  return JSON.stringify(kept);
                })()
                """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } }
                          class B extends A { constructor(x) { super(x); if (x % 100 === 50) return 1; } }
                          let errors = 0, s = 0;
                          for (let i = 0; i < 3000; i++) { try { s += new B(i).x; } catch (e) { errors += e instanceof TypeError; } }
                          return [s, errors].join();
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x) { if (x % 100 === 50) throw new RangeError(String(x)); this.x = x; } }
                          let errors = 0, s = 0;
                          for (let i = 0; i < 3000; i++) { try { s += new A(i).x; } catch (e) { errors += Number(e.message); } }
                          return [s, errors].join();
                        })()
                        """,
                """
                        (() => {
                          class A {}
                          class B extends A { constructor(x) { if (x % 100 !== 50) super(); if (x > 2) this.x = x; } }
                          let errors = 0, s = 0;
                          for (let i = 0; i < 3000; i++) { try { s += new B(i).x ?? 0; } catch (e) { errors += e instanceof ReferenceError; } }
                          return [s, errors].join();
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } }
                          class B extends A { constructor(x) { super(x); if (x % 100 === 50) super(x + 1); } }
                          let errors = 0, s = 0;
                          for (let i = 0; i < 3000; i++) { try { s += new B(i).x; } catch (e) { errors += e instanceof ReferenceError; } }
                          return [s, errors].join();
                        })()
                        """,
                """
                        (() => {
                          // One of the paths has called super() before.
                          class A { constructor(x) { this.x = x; } }
                          class B extends A { constructor(x) { if (x % 100 === 50) super(1); super(x); } }
                          class C extends A { constructor(x) { switch (x & 63) { case 5: super(1); case 6: super(2); break; default: super(3); } } }
                          class D extends A { constructor(x) { if (x & 1) super(x); else super(-x); this.y = 1; } }
                          let errors = 0, s = 0;
                          for (let i = 0; i < 6000; i++) { try { s += new B(i).x; } catch (e) { errors += e instanceof ReferenceError; } }
                          for (let i = 0; i < 6000; i++) { try { s += new C(i).x; } catch (e) { errors += e instanceof ReferenceError; } }
                          for (let i = 0; i < 6000; i++) { const o = new D(i); s += o.x * o.y; }
                          return [s, errors].join();
                        })()
                        """,
                """
                        (() => {
                          class A { constructor() { this.target = new.target.name; } }
                          class B extends A {}
                          const kept = [];
                          for (let i = 0; i < 3000; i++) kept[i & 3] = [new A(), new B()];
                          return JSON.stringify(kept);
                        })()
                        """, """
                        (() => {
                          class A { constructor() { this.same = new.target === A; } }
                          class B extends A {}
                          function F() { this.known = new.target !== undefined; }
                          const kept = [];
                          for (let i = 0; i < 3000; i++) kept[i & 3] = [new A(), new B(), new F()];
                          return JSON.stringify(kept);
                        })()
                        """);
    }

    @Test
    public void testDifferentObjectsOnPaths() {
        assertStringWithJavet(
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } }
                          let s = 0;
                          const kept = [];
                          for (let i = 0; i < 3000; i++) { const o = i & 1 ? new A(i) : null; if (o !== null) s += o.x; kept[i & 7] = o; }
                          return [s, JSON.stringify(kept)].join();
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x, y) { this.x = x; if (y & 1) this.y = y; } }
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = new A(i, i); s += o.y ?? 1; kept[i & 7] = o; }
                          return [s, JSON.stringify(kept)].join();
                        })()
                        """, """
                        (() => {
                          // The constructor goes on with one of two layouts.
                          class A { constructor(x) { if (x & 1) this.y = x; this.x = x; } }
                          const kept = [];
                          for (let i = 0; i < 3000; i++) kept[i & 7] = new A(i);
                          return JSON.stringify(kept);
                        })()
                        """, """
                        (() => {
                          class A { constructor(x) { this.x = x; } }
                          class B { constructor(x) { this.x = -x; this.z = 1; } }
                          const other = { x: 7 }, kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) {
                            const o = i % 3 === 0 ? new A(i) : i % 3 === 1 ? new B(i) : other;
                            if (o !== other) o.x += 1;
                            s += o.x;
                            kept[i % 9] = o;
                          }
                          return [s, JSON.stringify(kept), kept.map((o) => o.constructor.name)].join();
                        })()
                        """,
                """
                        (() => {
                          // Two variables mean the same object on both paths, which another path does not have.
                          class A { constructor(x) { this.x = x; } }
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) {
                            const a = new A(i), b = new A(-i);
                            let p = a, q = b;
                            if (i & 1) { q = p; } else if (i & 2) { p = null; }
                            q.x += 5;
                            s += a.x * 3 + b.x + (p === q ? 1000 : 0) + (p === null ? 1 : p.x);
                            kept[i & 7] = [a, b, p, q];
                          }
                          return [s, JSON.stringify(kept), kept.map(([a, b, p, q]) => [p === a, q === a, q === b])].join();
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) {
                            let list;
                            if (i & 1) { list = [i, 1]; } else { list = [i]; }
                            s += list.length;
                            kept[i & 7] = i % 3 ? { list } : { list, more: { list } };
                          }
                          return [s, JSON.stringify(kept)].join();
                        })()
                        """,
                """
                        (() => {
                          const wrap = (v, k) => { let r; for (let j = 0; j < 3; j++) { if (j === k) r = { v }; else if (j > k) r.v++; } return r; };
                          let s = 0;
                          for (let i = 0; i < 3000; i++) s += wrap(i, i % 3).v;
                          return String(s);
                        })()
                        """);
        // Each path creates its own object, and none does so for a variable that nothing reads any more.
        assertThat(Arrays.stream(operations("""
                (n, h) => { for (let i = 0; i < n; i++) h[i & 7] = i & 1 ? { x: i } : { y: i }; }
                """, "[]")).filter(op -> op == GeneralValueLoop.CREATE)).hasSize(2);
        assertThat(operations("""
                (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i & 1) { const o = { x: i }; s += o.x; } else { const o = { y: i, z: 1 }; s += o.z; }
                    s |= 0;
                  }
                  return s;
                }
                """)).doesNotContain(GeneralValueLoop.CREATE);
    }

    @Test
    public void testEscapes() {
        assertStringWithJavet("""
                (() => {
                  class A { constructor(x) { this.x = x; this.get = () => this.x; } }
                  const kept = [];
                  for (let i = 0; i < 3000; i++) { const o = new A(i); o.x += 1; kept[i & 7] = o; }
                  return kept.map((o) => o.get()).join();
                })()
                """, """
                (() => {
                  let last = null, same = 0;
                  class A { constructor(x) { last = this; this.x = x; } self() { return this === last; } }
                  for (let i = 0; i < 3000; i++) { const o = new A(i); same += o === last && o.self() ? 1 : 0; }
                  return [same, last.x].join();
                })()
                """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; Object.freeze(this); } set(v) { this.x = v; return this; } }
                          let errors = 0, s = 0;
                          for (let i = 0; i < 1000; i++) { const o = new A(i); try { o.set(5); } catch (e) { errors++; } s += o.x; }
                          return [s, errors].join();
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } keep(list) { list[this.x & 7] = this; return this; } }
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = new A(i).keep(kept); o.x = -i; s += kept[i & 7].x; }
                          return [s, JSON.stringify(kept)].join();
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } }
                          const kept = [];
                          for (let i = 0; i < 3000; i++) { const a = new A(i), b = new A(a); a.x = b; kept[i & 7] = b; }
                          return kept.every((b) => b.x.x === b && b instanceof A) + '';
                        })()
                        """);
    }

    @Test
    public void testInheritance() {
        assertStringWithJavet(
                """
                        (() => {
                          class A { a = 1; constructor(x) { this.x = x; } sum() { return this.x + this.a; } }
                          class B extends A { b = this.x; constructor(x, y) { super(x * 2); this.y = y; } sum() { return this.x + this.b + this.y; } }
                          class C extends B {}
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = new C(i, 3); s = (s + o.sum()) | 0; kept[i & 7] = o; }
                          return [s, JSON.stringify(kept), kept.every((o) => Object.getPrototypeOf(o) === C.prototype)].join();
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x = 5, y = x) { this.x = x; this.y = y; } }
                          class B extends A {}
                          class C extends A { constructor(...all) { super(...all); } }
                          const kept = [];
                          for (let i = 0; i < 3000; i++) kept[i & 3] = [new A(), new A(i), new B(undefined, i), new C(i, 2)];
                          return JSON.stringify(kept);
                        })()
                        """,
                """
                        (() => {
                          // A setter, a constant and a method of the class keep the assignment from adding a property.
                          class A { constructor(x) { this.s = x; this.m = x; this.g = x; } set s(v) { this.t = v * 2; } m() {} get g() { return 9; } }
                          const kept = [];
                          for (let i = 0; i < 3000; i++) { try { kept[i & 3] = new A(i); } catch (e) { kept[i & 3] = e.name; } }
                          return JSON.stringify(kept);
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } }
                          A.prototype.kind = 'a';
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = new A(i); s += o.kind.length + (o.missing === undefined ? 1 : 0); }
                          return String(s);
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } get twice() { return this.x * 2; } static of(x) { return new this(x); } }
                          let s = 0;
                          for (let i = 0; i < 3000; i++) s += new A(i).twice + A.of(i).x;
                          return String(s);
                        })()
                        """,
                """
                        const make = (k) => class { constructor(x) { this.x = x + k; } };
                        const run = (Type, n) => { let s = 0; for (let i = 0; i < n; i++) s += new Type(i).x; return s; };
                        [run(make(1), 3000), run(make(2), 3000), run(make(3), 5)].join()
                        """);
    }

    @Test
    public void testMethodsOfNewInstances() {
        assertStringWithJavet(
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } clamp(m) { if (this.x > m) this.x = m; return this; } get() { return this.x; } }
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = new A(i); const p = o.clamp(100); s += o.get() + p.x + (o === p ? 1 : 0); }
                          return String(s);
                        })()
                        """,
                """
                        (() => {
                          // Both names of the object lead to the same properties after the paths have met.
                          class A { constructor(x) { this.x = x; this.y = 0; } mark(k) { if (k & 1) { this.y = 1; } else { this.x = -1; } } }
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = new A(i), same = o; o.mark(i); s += same.x * 3 + same.y; kept[i & 7] = same; }
                          return [s, JSON.stringify(kept)].join();
                        })()
                        """,
                """
                        (() => {
                          // One of the paths gives the object a second name.
                          class A { constructor(x) { this.x = x; } }
                          let s = 0;
                          for (let i = 0; i < 3000; i++) {
                            const o = new A(i), p = new A(1);
                            let q;
                            if (i & 1) { q = o; o.x = 10; } else { q = p; o.x = 20; }
                            q.x = 500;
                            s += o.x * 2 + p.x;
                          }
                          return String(s);
                        })()
                        """, """
                        (() => {
                          // The same two paths meet twice, and only some of the iterations get to the first point.
                          class A { constructor(x) { this.x = x; } }
                          let s = 0;
                          for (let i = 0; i < 3000; i++) {
                            const o = new A(i);
                            out: {
                              if (i & 1) { o.x = 10; if (i & 2) break out; } else { o.x = 20; if (i & 2) break out; }
                              s += o.x;
                              continue;
                            }
                            s += o.x * 10;
                          }
                          return String(s);
                        })()
                        """, """
                        (() => {
                          const seven = function () { return 7; };
                          class A { m = seven; m() { return 1; } }
                          let s = 0;
                          for (let i = 0; i < 3000; i++) s += new A().m();
                          return String(s);
                        })()
                        """, """
                        (() => {
                          // Some of the receivers are strings, for which sloppy code sees a wrapper.
                          const kind = function (k) { return typeof this === 'object' ? k : -100000; };
                          String.prototype.kind = kind;
                          const all = [{ kind }, 'text'];
                          let s = 0;
                          for (let i = 0; i < 6000; i++) { const p = all[i % 1000 < 500 ? 0 : 1]; s += p.kind(i); }
                          delete String.prototype.kind;
                          return String(s);
                        })()
                        """, """
                        (() => {
                          // Sloppy code has the wrapper of a string as its receiver.
                          const kind = function (k) { return typeof this === 'object' ? k : -100000; };
                          String.prototype.kind = kind;
                          let p = { kind }, s = 0;
                          for (let i = 0; i < 6000; i++) { s += p.kind(i); p = i % 1000 < 500 ? { kind } : 'text'; }
                          delete String.prototype.kind;
                          return String(s);
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } swap(o) { const t = this.x; this.x = o.x; o.x = t; return o; } }
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const a = new A(i), b = new A(1); const c = a.swap(b); s += a.x + b.x * 2 + (c === b ? 1 : 0); }
                          return String(s);
                        })()
                        """,
                """
                        (() => {
                          const add = function (k) { this.x += k; return () => this.x; };
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = { x: i, add }; const f = o.add(2); o.x++; s += f(); }
                          return String(s);
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } add(k) { return k === 0 ? this : new A(this.x + k).add(0); } }
                          let s = 0;
                          for (let i = 0; i < 3000; i++) s += new A(i).add(3).add(4).x;
                          return String(s);
                        })()
                        """,
                """
                        (() => {
                          class A { constructor(x) { this.x = x; } toString() { return 'A' + this.x; } }
                          let s = 0;
                          for (let i = 0; i < 3000; i++) s += `${new A(i)}`.length + ('' + new A(i)).length + String(new A(i)).length;
                          return String(s);
                        })()
                        """);
    }

    @Test
    public void testPlans() {
        String point = """
                (() => { class P { constructor(x, y) { this.x = x; this.y = y; } sum() { return this.x + this.y; }
                                   plus(o) { return new P(this.x + o.x, this.y + o.y); } }
                         class Q extends P { #z; constructor(x, y, z) { super(x, y); this.#z = z; } sum() { return this.x + this.#z; } }
                         return { P, Q }; })()
                """;
        // The object comes into being only where something needs it.
        assertThat(operations("(n, { P }, h) => { for (let i = 0; i < n; i++) h[i & 7] = new P(i, 1); }", point, "[]"))
                .containsOnlyOnce(GeneralValueLoop.CREATE).doesNotContain(ValueLoop.CALL);
        assertThat(
                operations("(n, { Q }, h) => { for (let i = 0; i < n; i++) h[i & 7] = new Q(i, 1, 2); }", point, "[]"))
                .containsOnlyOnce(GeneralValueLoop.CREATE).doesNotContain(ValueLoop.CALL);
        for (String type : new String[]{"new P(i, 1)", "new Q(i, 1, 2)", "new P(i, 1).plus(new P(2, 3))"}) {
            assertThat(operations(
                    "(n, { P, Q }) => { let s = 0; for (let i = 0; i < n; i++) s += " + type + ".sum(); return s; }",
                    point)).doesNotContain(GeneralValueLoop.CREATE, ValueLoop.CALL, ValueLoop.FIELD);
        }
        // The method of an object that each iteration replaces is looked up again, and has to stay the same.
        assertThat(operations(
                "(n, { P }) => { let p = new P(0, 0); for (let i = 0; i < n; i++) p = p.plus(p); return p; }", point))
                .containsOnlyOnce(GeneralValueLoop.CREATE).containsOnlyOnce(ValueLoop.CALL);
        // The constructor and the method are a step each.
        Integer[] date = operations(
                "(n) => { let s = 0; for (let i = 0; i < n; i++) s += new Date(i).getUTCDay(); return s; }");
        assertThat(Arrays.stream(date).filter(op -> op == ValueLoop.CALL)).hasSize(2);
        assertThat(operations("(n, h) => { for (let i = 0; i < n; i++) h[i & 7] = new Map(); }", "[]"))
                .containsOnlyOnce(ValueLoop.CALL);
        // Taking the elements of a collection can run script, and an error records the stack.
        for (String source : new String[]{"new Set([i])", "new Date({})", "new Error('x')", "new Proxy({}, {})"}) {
            assertThat(hasPlan("(n, h) => { for (let i = 0; i < n; i++) h[i & 7] = " + source + "; }", "[]")).as(source)
                    .isFalse();
        }
        // An arrow function that does not use this lets the constructor go on with an object that does not exist yet.
        assertThat(Arrays
                .stream(operations("(n, A, h) => { for (let i = 0; i < n; i++) h[i & 7] = new A(i); }",
                        "(class { constructor(x) { this.get = () => x; this.x = x; } })", "[]"))
                .filter(op -> op == GeneralValueLoop.CREATE)).hasSize(2);
        // Each object has a closure of its own as a method, and only the other path reads what it has captured.
        assertThat(operations("""
                (n, p) => { let s = 0; for (let i = 0; i < n; i++) { s += p.get(); p = p.next; } return s; }
                """, """
                (() => {
                  const node = (x) => { let hits = 0; return { x, get() { return this.x < 0 ? ++hits : this.x; } }; };
                  const a = node(1), b = node(2);
                  a.next = b;
                  b.next = a;
                  return a;
                })()
                """)).contains(ValueLoop.CALL);
    }

    @Test
    public void testPrivateFields() {
        assertStringWithJavet(
                """
                        (() => {
                          class A { #v = 1; #w; constructor(v) { this.#w = v; } up() { return ++this.#v + this.#w; } same(o) { return o.#w === this.#w; } }
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) {
                            const o = new A(i), p = new A(i);
                            o.up();
                            s += o.up() * 10 + (o.same(p) ? 1 : 0) + (o.same(kept[i & 7] ?? p) ? 100 : 0);
                            kept[i & 7] = o;
                          }
                          return [s, kept.map((o) => o.up()), Object.getOwnPropertyNames(kept[0]).length].join();
                        })()
                        """,
                """
                        (() => {
                          // Each evaluation of the class has fields of its own.
                          const make = () => class { #v; constructor(v) { this.#v = v; } static read(o) { return o.#v; } };
                          const A = make(), B = make();
                          let s = 0, errors = 0;
                          for (let i = 0; i < 3000; i++) {
                            s += A.read(new A(i)) + B.read(new B(1));
                            if (i % 100 === 50) try { A.read(new B(1)); } catch (e) { errors++; }
                          }
                          return [s, errors].join();
                        })()
                        """,
                """
                        (() => {
                          class A { #v = 1; static put(o) { o.#v = 2; return 1; } static has(o) { return #v in o; } }
                          class B { constructor(x) { this.x = x; } }
                          let s = 0, errors = 0;
                          for (let i = 0; i < 1000; i++) {
                            s += A.put(new A());
                            if (i % 100 === 50) try { s += A.put(new B(i)); } catch (e) { errors += e instanceof TypeError; }
                          }
                          return [s, errors, A.has({ ...new A() })].join();
                        })()
                        """,
                """
                        (() => {
                          class Same { constructor(o) { return o; } }
                          class Mark extends Same { #m = 1; static has(o) { return #m in o; } }
                          class B { constructor(x) { this.x = x; } }
                          let errors = 0, s = 0;
                          const kept = [];
                          for (let i = 0; i < 1000; i++) {
                            const o = new B(i);
                            new Mark(o);
                            if (i % 100 === 50) try { new Mark(o); } catch (e) { errors += e instanceof TypeError; }
                            kept[i & 7] = o;
                          }
                          return [errors, kept.every(Mark.has), kept.some((o) => Mark.has({ ...o })), Object.getOwnPropertySymbols(kept[0]).length,
                           JSON.stringify(kept)].join();
                        })()
                        """,
                """
                        (() => {
                          class Same { constructor(o) { return o; } }
                          class Mark extends Same { #m = 1; }
                          let errors = 0;
                          for (let i = 0; i < 3000; i++) {
                            const o = { x: i };
                            new Mark(o);
                            if (i % 100 === 50) try { new Mark(o); } catch (e) { errors++; }
                          }
                          return String(errors);
                        })()
                        """, """
                        (() => {
                          class A { #x = 2; constructor(a) { this.a = a; } }
                          class B extends A { #x = 3; b = 4; get() { return this.#x + this.a + this.b; } }
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 3000; i++) { const o = new B(i); s += o.get(); kept[i & 7] = o; }
                          return [s, JSON.stringify(kept), kept[3].get()].join();
                        })()
                        """);
    }

    @Test
    public void testRealms() {
        try (JSRuntime runtime = new JSRuntime();
                JSContext first = runtime.createContext();
                JSContext second = runtime.createContext()) {
            JSBytecodeFunction outer = (JSBytecodeFunction) first.eval("""
                    (() => (n) => {
                      const h = [];
                      for (let i = 0; i < n; i++) { h[i & 3] = i & 1 ? new Date(i) : new Map(); }
                      return h;
                    })
                    """);
            JSBytecodeFunction foreign = new JSBytecodeFunction(second, outer.getBytecode(), "", 0, JSValue.NO_ARGS,
                    null, false, false, false, false, false, "");
            JSFunction own = (JSFunction) outer.call(first, JSUndefined.INSTANCE);
            JSFunction shared = (JSFunction) foreign.call(second, JSUndefined.INSTANCE);
            for (int i = 0; i < 2; i++) {
                for (JSContext realm : new JSContext[]{first, second}) {
                    JSArray kept = (JSArray) (realm == first ? own : shared).call(realm, JSUndefined.INSTANCE,
                            JSNumber.of(3000));
                    assertThat(((JSObject) kept.get(3)).getPrototype()).isSameAs(realm.eval("Date.prototype"));
                    assertThat(((JSObject) kept.get(2)).getPrototype()).isSameAs(realm.eval("Map.prototype"));
                }
            }
            // A constructor of another realm runs with the globals of that realm.
            JSFunction sum = (JSFunction) first.eval("""
                    var offset = 5;
                    (function (n, Type) { let s = 0; for (let i = 0; i < n; i++) s += new Type(i).x; return s; })
                    """);
            second.eval("var offset = 1000");
            for (JSContext realm : new JSContext[]{first, second, first}) {
                JSValue type = realm.eval("(class { constructor(x) { this.x = offset; } })");
                assertThat(sum.call(first, JSUndefined.INSTANCE, JSNumber.of(3000), type).toString())
                        .isEqualTo(realm == first ? "15000" : "3000000");
            }
            // It creates objects of that realm.
            JSFunction loop = (JSFunction) first.eval("""
                    (function (n, Type) { const h = []; for (let i = 0; i < n; i++) h[i & 3] = new Type(i); return h; })
                    """);
            for (JSContext realm : new JSContext[]{first, second, first}) {
                for (String type : new String[]{"Date", "(class A { constructor(x) { this.x = { x }; } })"}) {
                    JSObject constructor = (JSObject) realm.eval(type);
                    JSArray kept = (JSArray) loop.call(first, JSUndefined.INSTANCE, JSNumber.of(3000), constructor);
                    JSObject last = (JSObject) kept.get(3);
                    assertThat(last.getPrototype()).isSameAs(constructor.get(JSPropertyKey.PROTOTYPE));
                    if (last.get(JSPropertyKey.fromString("x")) instanceof JSObject value) {
                        assertThat(value.getPrototype()).isSameAs(realm.getObjectPrototype());
                    }
                }
            }
        }
    }

    private static ValueLoop plan(JSBytecodeFunction function) {
        Bytecode code = function.getBytecode();
        FunctionCaches caches = function.getTemplate().getCaches();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                int header = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                if (caches.sampleLoop(header, pc) instanceof NumericLoop.General loop) {
                    return loop.values;
                }
                CallLoop loop = caches.getCallLoop(header, pc);
                return loop == null ? null : loop.values;
            }
        }
        throw new AssertionError("No loop");
    }
}
