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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Loops that create closures, call them, keep them and share variables with them. Compared with V8. */
public class ClosureLoopTest extends BaseJavetTest {
    /** The operations of the plan of the first loop in a function that has run. */
    private Integer[] operations(String source, String... arguments) {
        ValueLoop plan = plan(source, arguments);
        assertThat(plan).as(source).isNotNull();
        assertThat(plan.skip).as(source).isZero();
        return Arrays.stream(plan.steps).map(ValueLoop.Step::opcode).toArray(Integer[]::new);
    }

    private ValueLoop plan(String source, String... arguments) {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
        JSValue[] values = new JSValue[arguments.length + 1];
        values[0] = JSNumber.of(5000);
        for (int i = 0; i < arguments.length; i++) {
            values[i + 1] = context.eval(arguments[i]);
        }
        function.call(context, JSUndefined.INSTANCE, values);
        return LoopPlans.find(function);
    }

    @Test
    public void testCallsInTheSameIteration() {
        assertStringWithJavet("""
                const make = () => { let c = 0; return () => ++c; };
                let s = 0;
                for (let i = 0; i < 3000; i++) { const f = make(), g = make(); f(); f(); s += f() * 10 + g(); }
                String(s)
                """, """
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  let v = i;
                  const o = { get: () => v, set: (x) => { v = x; } };
                  o.set(o.get() + 1);
                  s = (s + v) | 0;
                }
                String(s)
                """, """
                // One of the paths through the closure assigns the variable.
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  let c = 0;
                  const f = (y) => { if (y & 1) c = y; return c; };
                  f(i);
                  f(i + 1);
                  s = (s + c) | 0;
                }
                String(s)
                """, """
                // Both paths assign it a different number of times.
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  let v = i;
                  const f = () => ++v;
                  if (i & 1) { f(); } else { f(); f(); }
                  s = (s + f() + v) | 0;
                }
                String(s)
                """, """
                const apply = (f, x) => f(x), twice = (f) => (x) => f(f(x));
                let s = 0;
                for (let i = 0; i < 3000; i++) s = (s + apply(twice((x) => x * 2 + i), 1)) | 0;
                String(s)
                """, """
                // A closure of a closure shares the variable of the outermost function.
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  let v = i;
                  const f = () => () => ++v;
                  const g = f(), h = f();
                  s = (s + g() * h() + v) | 0;
                }
                String(s)
                """,
                """
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) { const f = () => ++i; f(); s = (s + i) | 0; } return s; };
                        [run(3000), run(3001)].join()
                        """);
    }

    @Test
    public void testCapturedInOnePath() {
        assertStringWithJavet("""
                const kept = new Array(8).fill(null);
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  let v = i;
                  if (i & 1) kept[i & 7] = () => v;
                  v = v + 3;
                  s = (s + v) | 0;
                }
                [s, kept.map((f) => f && f())].join()
                """, """
                const kept = new Array(8).fill(null), others = [0, 0, 0, 0, 0, 0, 0, 0];
                for (let i = 0; i < 3000; i++) {
                  let v = i;
                  if (i & 1) kept[i & 7] = () => ++v;
                  others[i & 7] = () => v;
                }
                [kept.map((f) => f && f()), others.map((f) => f())].join()
                """, """
                const kept = [];
                for (let i = 0; i < 3000; i++) {
                  if (i % 3 === 0) kept[i & 7] = () => i;
                  if (i % 5 === 0) continue;
                  if (i % 7 === 0) kept[i & 7] = () => -i;
                }
                kept.map((f) => f()).join()
                """, """
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  let v = i;
                  const f = () => v;
                  if (i & 1) v = 7;
                  s = (s + f()) | 0;
                }
                String(s)
                """, """
                const kept = [];
                for (let i = 0; i < 3000; i++) kept[i & 7] = i & 1 ? () => i : () => -i;
                kept.map((f) => f()).join()
                """);
    }

    @Test
    public void testChangesAfterCapture() {
        assertStringWithJavet("""
                const kept = [];
                for (let i = 0; i < 3000; i++) { let v = i; kept[i & 7] = () => v; v = i * 2; }
                kept.map((f) => f()).join()
                """, """
                const kept = [];
                for (let i = 0; i < 3000; i++) { kept[i & 7] = () => i; if (i % 5 === 0) i++; }
                kept.map((f) => f()).join()
                """, """
                const kept = [];
                for (let i = 0; i < 3000; i++) { const o = { x: i }; kept[i & 7] = () => o.x++; o.x += 5; }
                [kept.map((f) => f()), kept.map((f) => f())].join()
                """, """
                const kept = [], keep = (k, v) => { kept[k] = () => ++v; v += 100; };
                for (let i = 0; i < 3000; i++) keep(i & 7, i);
                [kept.map((f) => f()), kept.map((f) => f())].join()
                """, """
                // The parameter and the element of the arguments object are one variable in sloppy code.
                const kept = [], keep = function (k, v) { kept[k] = () => v; arguments[1] = 9; };
                for (let i = 0; i < 3000; i++) keep(i & 7, i);
                kept.map((f) => f()).join()
                """, """
                const kept = [];
                let errors = 0;
                for (let i = 0; i < 3000; i++) {
                  const f = () => v;
                  try { if (i % 100 === 50) f(); } catch (e) { errors++; }
                  let v = i;
                  kept[i & 7] = f;
                }
                [errors, kept.map((f) => f())].join()
                """, """
                const kept = [];
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  let v = i;
                  const f = (y) => (v = v + y);
                  kept[i & 7] = f;
                  s = (s + f(1)) | 0;
                }
                [s, kept.map((f) => f(1))].join()
                """);
    }

    @Test
    public void testCopyOfClosureModel() {
        JSBytecodeFunction model = (JSBytecodeFunction) context.eval("""
                ({ __proto__: { x: 40 }, make() {
                  const read = n => super.x + this.delta + n;
                  return read;
                } }).make()
                """);
        model.setEvalOrigin("outer");
        JSValue receiver = context.eval("({ delta: 1 })");
        PendingEvaluation evaluation = new PendingEvaluation() {
            @Override
            public boolean isPending() {
                return true;
            }

            @Override
            protected void onInterrupted() {
            }
        };
        evaluation.run(context.getRuntime(), () -> {
            JSBytecodeFunction copy = model.copyClosure(null, receiver);
            assertThat(copy.getPendingEvaluation()).isSameAs(evaluation);
            assertThat(copy.getEvalOrigin()).isEqualTo("outer");
            assertThat(copy.get("name").toString()).isEqualTo("read");
            assertThat(copy.get("length")).isEqualTo(JSNumber.of(1));
            assertThat(copy.call(context, JSUndefined.INSTANCE, JSNumber.of(1))).isEqualTo(JSNumber.of(42));
            copy.setEvalOrigin("inner");
            assertThat(copy.defineProperty(JSPropertyKey.NAME, new JSString("other"),
                    JSPropertyDescriptor.DataState.Configurable)).isTrue();
            assertThat(copy.get("name").toString()).isEqualTo("other");
            assertThat(copy.getEvalOrigin()).isEqualTo("inner");
        });
        assertThat(model.getPendingEvaluation()).isNull();
        assertThat(model.getEvalOrigin()).isEqualTo("outer");
        assertThat(model.get("name").toString()).isEqualTo("read");
    }

    @Test
    public void testFunctionProperties() {
        assertStringWithJavet("""
                const kept = [];
                for (let i = 0; i < 3000; i++) {
                  const first = () => i, second = function (a, b) {}, third = function own(a = 1) {};
                  kept[i & 3] = [first, second, third, { p: () => 1 }.p, async (a, b, c) => 2];
                }
                kept.map((fs) => fs.map((f) => [f.name, f.length, Object.getOwnPropertyNames(f)].join(':'))).join(' ')
                """, """
                const kept = [];
                for (let i = 0; i < 3000; i++) kept[i & 7] = function () {};
                [new Set(kept.map((f) => f.prototype)).size, kept.every((f) => f.prototype.constructor === f),
                 kept.every((f) => new f() instanceof f), Object.keys(kept[0]).length,
                 kept.every((f) => Object.getPrototypeOf(f.prototype) === Object.prototype)].join()
                """, """
                const kept = [], plain = async () => 1;
                for (let i = 0; i < 3000; i++) kept[i & 7] = async () => i;
                kept.map((f) => [Object.getPrototypeOf(f) === Object.getPrototypeOf(plain), f() instanceof Promise,
                                 'prototype' in f]).join()
                """, """
                // What a script does to one closure does not show in the others.
                const kept = [];
                for (let i = 0; i < 3000; i++) {
                  kept[i & 7] = function named() {};
                  if (i === 2994) { kept[2].x = 1; Object.defineProperty(kept[2], 'name', { value: 'other' }); }
                }
                kept.map((f) => [f.name, f.x, delete f.length, f.length]).join()
                """, """
                let s = 0, last = null;
                for (let i = 0; i < 3000; i++) {
                  const f = () => 1;
                  s += (f === last ? 1 : 0) + (f === f ? 2 : 0) + (typeof f === 'function' ? 4 : 0);
                  last = f;
                }
                String(s)
                """);
    }

    @Test
    public void testLoopForms() {
        assertStringWithJavet("""
                const kept = [], list = Array.from({ length: 3000 }, (_, i) => i * 2);
                for (const v of list) kept[v & 7] = () => v;
                kept.map((f) => f()).join()
                """, """
                const kept = [], map = new Map(Array.from({ length: 3000 }, (_, i) => [i, i * 3]));
                for (const [k, v] of map) kept[k & 7] = () => k + v;
                kept.map((f) => f()).join()
                """, """
                const kept = [];
                let i = 0;
                while (i < 3000) { const v = i; kept[i & 7] = () => i * 10000 + v; i++; }
                kept.map((f) => f()).join()
                """, """
                const kept = [];
                for (var i = 0; i < 3000; i++) { var c = i * 2; kept[i & 7] = () => i + c; }
                kept.map((f) => f()).join()
                """, """
                const kept = [];
                for (let i = 0; i < 1000; i++) { for (let j = 0; j < 3; j++) kept[(i + j) & 7] = () => i * 10 + j; }
                kept.map((f) => f()).join()
                """,
                """
                        // The body of the inner loop is there once for each argument.
                        const kept = [];
                        const put = (i, ...values) => {
                          for (let k = 0; k < values.length; k++) { let v; kept[(i + k) & 7] = () => i * 10 + v + k; v = values[k]; }
                        };
                        for (let i = 0; i < 3000; i++) put(i, 5, 6);
                        kept.map((f) => f()).join()
                        """,
                """
                        const run = (n) => {
                          const kept = [];
                          let c = 0;
                          for (let i = 0; i < n; i++) { const f = () => ++c; f(); kept[i & 7] = f; }
                          return [c, kept.map((f) => f()), c];
                        };
                        [run(3000), run(2999), run(5)].join(' ')
                        """);
    }

    @Test
    public void testOutlivesTheIteration() {
        // The interpreter creates a closure where the plan does not cover it, with the variable of the next iteration.
        // The plan has to leave that variable to the closure when it goes on.
        assertStringWithJavet("""
                const kept = [];
                let s = 0;
                for (let i = 0; i < 5000; i % 100 === 50 && kept.push({ get() { return i; } }), i++) s += i;
                [s, kept.map((o) => o.get())].join()
                """, """
                const kept = [];
                let s = 0;
                for (let i = 0; i < 5000; i % 100 === 50 && kept.push(() => i), i++) s += i;
                [s, kept.map((f) => f())].join()
                """, """
                const kept = [];
                let s = 0;
                for (let i = 0; i < 5000; i % 1000 === 50 && kept.push({ up() { return ++i; } }), i++) {
                  s += i;
                  if (i % 1000 === 51) s += kept[kept.length - 1].up() * 1000;
                }
                [s, kept.map((o) => o.up())].join()
                """, """
                // The break leaves the inner loop without the end of its iteration.
                const kept = [];
                let s = 0;
                for (let k = 0; k < 5000; k++) {
                  for (const x of [k]) { if (k % 100 === 50) kept.push({ get() { return x; } }); s += x; break; }
                }
                [s, kept.map((o) => o.get())].join()
                """, """
                let s = 0;
                for (let i = 0; i < 5000; s = (s + (() => i * 2)()) | 0, i++) s = (s + i) | 0;
                String(s)
                """, """
                const kept = [];
                for (let i = 0; (kept[i & 7] = () => i, i < 5000); i++);
                kept.map((f) => f()).join()
                """, """
                let s = 0;
                for (let i = 0, f = () => i; i < 5000; i++) s += f();
                String(s)
                """);
    }

    @Test
    public void testPlans() {
        // The function comes into being only where something needs the object.
        assertThat(operations("(n, h) => { for (let i = 0; i < n; i++) h[i & 7] = () => i; }", "[]"))
                .containsOnlyOnce(GeneralValueLoop.CREATE).doesNotContain(ValueLoop.CALL);
        assertThat(operations("(n, l, h) => { for (const i of l) h[i & 7] = () => i; }",
                "Array.from({ length: 3000 }, (_, i) => i)", "[]")).containsOnlyOnce(GeneralValueLoop.CREATE);
        assertThat(operations("""
                (n) => {
                  const make = () => { let c = 0; return () => ++c; };
                  let s = 0;
                  for (let i = 0; i < n; i++) { const f = make(); f(); s += f(); }
                  return s;
                }
                """)).doesNotContain(GeneralValueLoop.CREATE, ValueLoop.CALL);
        assertThat(operations("""
                (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    let v = i;
                    const o = { get: () => v, set: (x) => { v = x; } };
                    o.set(o.get() + 1);
                    s = (s + v) | 0;
                  }
                  return s;
                }
                """)).doesNotContain(GeneralValueLoop.CREATE, ValueLoop.CALL);
        // A scope that is entered again has another variable, and so has the next iteration.
        assertThat(operations("""
                (n, h) => {
                  const put = (i, ...values) => {
                    for (let k = 0; k < values.length; k++) { let v = values[k]; h[(i + k) & 7] = () => v; }
                  };
                  for (let i = 0; i < n; i++) put(i, 5, 6);
                }
                """, "[]")).contains(GeneralValueLoop.CREATE);
        // The variable of a closure that exists stays as it is, so another path of the loop needs the interpreter.
        ValueLoop plan = plan("""
                (n, h) => { for (let i = 0; i < n; i++) { let v = i; h[i & 7] = () => v; if (i & 1) v = 0; } }
                """, "[]");
        assertThat(plan == null || plan.skip > 0
                || Arrays.stream(plan.steps).anyMatch(step -> step.opcode() == BranchingValueLoop.EXIT)).isTrue();
    }

    @Test
    public void testRealms() {
        try (JSRuntime runtime = new JSRuntime();
                JSContext first = runtime.createContext();
                JSContext second = runtime.createContext()) {
            JSBytecodeFunction outer = (JSBytecodeFunction) first
                    .eval("""
                            (() => (n) => { const h = []; for (let i = 0; i < n; i++) h[i & 7] = function () { return i; }; return h; })
                            """);
            JSBytecodeFunction foreign = new JSBytecodeFunction(second, outer.getBytecode(), "", 0, JSValue.NO_ARGS,
                    null, false, false, false, false, false, "");
            JSFunction own = (JSFunction) outer.call(first, JSUndefined.INSTANCE);
            JSFunction shared = (JSFunction) foreign.call(second, JSUndefined.INSTANCE);
            for (int i = 0; i < 2; i++) {
                for (JSContext realm : new JSContext[]{first, second}) {
                    JSArray kept = (JSArray) (realm == first ? own : shared).call(realm, JSUndefined.INSTANCE,
                            JSNumber.of(3000));
                    JSFunction last = (JSFunction) kept.get(7);
                    assertThat(last.getPrototype()).isSameAs(((JSObject) realm.eval("Function.prototype")));
                    assertThat(((JSObject) last.get(JSPropertyKey.PROTOTYPE)).getPrototype())
                            .isSameAs(realm.getObjectPrototype());
                    assertThat(last.getRealmContext()).isSameAs(realm);
                    assertThat(last.call(realm, JSUndefined.INSTANCE).toString()).isEqualTo("2999");
                }
            }
        }
    }

    @Test
    public void testReceivers() {
        assertStringWithJavet("""
                const kept = [], o = { x: 3, run(n) { for (let i = 0; i < n; i++) kept[i & 7] = () => this.x + i; } };
                o.run(3000);
                kept.map((f) => f()).join()
                """, """
                // The name of the property is one that the global object has as well.
                var x = 1000000;
                const kept = [], o = { x: 3, make(i) { return () => this.x * 100 + i; } };
                let s = 0;
                for (let i = 0; i < 3000; i++) { const f = o.make(i); s = (s + f()) | 0; kept[i & 7] = f; }
                [s, kept.map((f) => f())].join()
                """,
                """
                        const kept = [], os = [1, 2, 3, 4].map((x) => ({ x, make(i) { return () => () => this.x * 100000 + i; } }));
                        let s = 0;
                        for (let i = 0; i < 3000; i++) { const f = os[i & 3].make(i); s = (s + f()()) | 0; kept[i & 7] = f(); }
                        [s, kept.map((f) => f())].join()
                        """,
                """
                        const kept = [];
                        for (let i = 0; i < 3000; i++) kept[i & 7] = function () { return [typeof this, i]; };
                        kept.map((f) => f.call(7)).join()
                        """,
                """
                        'use strict';
                        const kept = [], run = function (n) {
                          for (let i = 0; i < n; i++) kept[i & 7] = () => [new.target === run, arguments.length, typeof this, i];
                        };
                        new run(3000);
                        const constructed = kept.map((f) => f()).join();
                        run(3000);
                        [constructed, kept.map((f) => f())].join(' ')
                        """,
                """
                        class A { constructor() { this.x = 5; } get() { return 7; } }
                        class B extends A {
                          constructor(n) {
                            const kept = [];
                            for (let i = 0; i < n; i++) kept[i & 7] = () => this.x + super.get() + i;
                            super();
                            this.kept = kept;
                          }
                        }
                        new B(3000).kept.map((f) => f()).join()
                        """);
    }

    @Test
    public void testSelfReferences() {
        assertStringWithJavet("""
                let s = 0;
                for (let i = 0; i < 3000; i++) { let f = null; const g = () => f; f = g; s += f() === g ? 1 : 0; }
                String(s)
                """, """
                const kept = [];
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  const f = function me(y) { return y === 0 ? me : i; };
                  s += f(0) === f ? 1 : 0;
                  kept[i & 7] = f;
                }
                [s, kept.map((f) => [f(1), f(0) === f])].join()
                """, """
                const kept = [];
                for (let i = 0; i < 3000; i++) { const o = { x: i, f: null }; o.f = () => o.x; kept[i & 7] = o.f; }
                kept.map((f) => f()).join()
                """, """
                const kept = [];
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  s = (s + g(1)) | 0;
                  function g(y) { return y + i; }
                  kept[i & 7] = g;
                }
                [s, kept.map((f) => f(3))].join()
                """);
    }

    @Test
    public void testSharedVariables() {
        assertStringWithJavet("""
                const up = [], now = [];
                for (let i = 0; i < 3000; i++) { let v = i; up[i & 7] = () => ++v; now[i & 7] = () => v; }
                [up.map((f) => f()), now.map((f) => f()), up.map((f) => f()), now.map((f) => f())].join()
                """, """
                // The second closure finds the variable in another place of the first one.
                const kept = [];
                for (let i = 0; i < 3000; i++) {
                  let v = i, w = 5;
                  kept[i & 7] = [() => v * 10 + w, (y) => (w += y), () => w];
                }
                kept.map(([a, b, c]) => [a(), b(1), a(), c()]).join()
                """, """
                const kept = [];
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  let v = i;
                  const f = () => v, g = () => v + 1;
                  kept[i & 7] = f;
                  s = (s + g() + f()) | 0;
                  kept[(i + 3) & 7] = g;
                }
                [s, kept.map((f) => f())].join()
                """, """
                const run = (n) => {
                  const kept = [];
                  let c = 0;
                  for (let i = 0; i < n; i++) { kept[i & 7] = () => c; c += 2; }
                  return [kept.map((f) => f()), ++c, kept.map((f) => f())];
                };
                [run(3000), run(6)].join(' ')
                """, """
                const kept = [];
                for (let i = 0; i < 3000; i++) {
                  { let v = i; kept[i & 7] = () => v; }
                  { let w = i * 2; kept[(i + 1) & 7] = () => w; }
                }
                kept.map((f) => f()).join()
                """);
    }
}
