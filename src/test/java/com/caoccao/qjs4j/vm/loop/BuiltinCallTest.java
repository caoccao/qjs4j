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
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Calls that go through a built-in function to one of the script, such as a callback of {@code find} or a bound
 * function. The plan of the loop around the call contains both. Compared with V8.
 */
public class BuiltinCallTest extends BaseJavetTest {
    /** Compare scripts with V8, and make sure that a plan of their function {@code run} has completed batches. */
    private void assertNests(String... scripts) {
        assertStringWithJavet(scripts);
        for (String script : scripts) {
            LoopPlans.requireNest(createRuntime(), script);
        }
    }

    /** Compare scripts with V8, and make sure that the loop of their function {@code run} has a plan that does well. */
    private void assertPlans(String... scripts) {
        assertStringWithJavet(scripts);
        for (String script : scripts) {
            try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
                context.eval(script);
                ValueLoop plan = LoopPlans.findLast((JSBytecodeFunction) context.eval("run"));
                assertThat(plan).as(script).isNotNull();
                assertThat(plan.skip).as(script).isZero();
                assertThat(plan.compiled).as(script).isNotNull();
            }
        }
    }

    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }

    /** One call can find several built-ins, and give them any number of arguments. */
    @Test
    public void testCallSites() {
        assertNests("""
                const list = [1, 2, 3], other = [1, 2, 3];
                list.check = list.some;
                other.check = other.every;
                const check = (x, f) => x.check(f);
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (check(list, (x) => x > 2)) s++;
                    if (check(other, (x) => x > 2)) s += 10;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const list = [1, 2, 3], add = (x, y) => x + y;
                const sum = (...rest) => list.reduce(...rest);
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += sum(add) + sum(add, 100);
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** A copy has the values from before the stores that follow it. */
    @Test
    public void testCopiesBeforeStores() {
        assertStringWithJavet("""
                const run = (n) => {
                  const p = { x: 0, y: 0 }, list = [1, 2, 3];
                  let wrong = 0;
                  for (let i = 0; i < n; i++) {
                    list.forEach((k) => {
                      const old = p.x, before = { ...p };
                      p.x = (old + k) & 63;
                      if (before.x !== old) wrong++;
                    });
                  }
                  return wrong + ':' + p.x;
                };
                [run(300), run(3000), run(9000)].join()
                """, """
                const run = (n) => {
                  const p = { x: 0, y: 0 }, names = ['x', 'y'];
                  let wrong = 0;
                  for (let i = 0; i < n; i++) {
                    const old = p.x, before = [{ ...p }, i];
                    p[names[i & 1]] = (i + 1) & 63;
                    if (before[0].x !== old) wrong++;
                  }
                  return wrong + ':' + p.x;
                };
                [run(300), run(3000), run(9000)].join()
                """, """
                const run = (n) => {
                  const p = { x: 0, y: 0, z: 1 }, list = [1, 2, 3, 4];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const { x, ...rest } = p;
                    list[i & 3] = i & 7;
                    p.y = (p.y + list[(i + 1) & 3]) & 63;
                    p.z ^= 1;
                    s = (s * 3 + rest.y + rest.z * 7) & 65535;
                  }
                  return s + ':' + JSON.stringify(p);
                };
                [run(300), run(3000), run(9000)].join()
                """, """
                const run = (n) => {
                  const p = { x: 0, y: 0 }, list = [1, 2];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list.forEach((k) => {
                      const c = { ...p, a: (p.x = (p.x + k) & 63), ...p };
                      s += c.x * 3 + c.a;
                    });
                  }
                  return s;
                };
                [run(300), run(3000), run(9000)].join()
                """);
    }

    /** A loop has got its element before the target of the assignment stores into the list. */
    @Test
    public void testElementsBeforeStores() {
        assertStringWithJavet("""
                const list = [1, 2, 3], out = [0];
                let c = 0;
                const sum = () => {
                  let t = 0;
                  for (out[(list[1] = c = c + 1 & 63, 0)] of list) t = t * 3 + out[0];
                  return t;
                };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s + sum()) & 65535;
                  return s;
                };
                [run(300), run(3000), run(9000)].join()
                """);
    }

    /** A new array has its elements in the order of the script, whichever way they get there. */
    @Test
    public void testElementsInOrder() {
        assertStringWithJavet("""
                const run = (n) => {
                  const kept = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const out = [0];
                    out[1] = i & 7;
                    out.push(2);
                    kept[i & 3] = out;
                    for (let j = 0; j < 2; j++) s += out[j + 1];
                    s += out.length;
                  }
                  return s + kept.join();
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** A call through {@code call}, {@code apply} or a bound function is a call of the function behind it. */
    @Test
    public void testForwarding() {
        assertStringWithJavet("""
                function Base(x) { this.x = x; }
                function Derived(x, y) { Base.call(this, x); this.y = y; }
                const add = function (a, b) { return this.k + a + (b || 0); };
                const passOn = function () { return add.apply(this, arguments); };
                const bound = add.bind({ k: 100 }, 5), twice = bound.bind(null, 1);
                const run = (n) => {
                  const box = { k: 1 };
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const d = new Derived(i & 7, 2);
                    s += d.x + d.y + add.call(box, i, 1) + add.apply(box, [i & 3]) + passOn.call(box, 1, 2);
                    s += bound(i & 1) + twice() + (function (x) { return x; }).call(null, i & 1);
                    s += Math.max(...[3, i & 7, 5]) + Math.min.apply(null, [4, i & 7]);
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """,
                """
                        class Button { constructor(k) { this.k = k; this.press = this.press.bind(this); } press(x) { return this.k * x; } }
                        const run = (n) => {
                          const list = [new Button(1), new Button(2), new Button(3)];
                          let s = 0;
                          for (let i = 0; i < n; i++) s += list[i % 3].press(i & 7) + [1, 2].map(list[i % 3].press)[1];
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const f = (x) => x + 1, g = function () { return typeof this; };
                        const run = (n) => { let s = ''; for (let i = 0; i < n; i++) { const r = f.call(null, i) + g.call(i & 1 ? 'text' : undefined); if (i > n - 3) s += r; } return s; };
                        const first = [run(900), run(900)];
                        f.call = () => 'own';
                        const second = run(900);
                        delete f.call;
                        const { call } = Function.prototype;
                        Function.prototype.call = function (o, x) { return 'replaced'; };
                        const third = run(900);
                        Function.prototype.call = call;
                        [first, second, third, run(900)].join()
                        """);
    }

    /** An array inherits what a script has just stored into another one. */
    @Test
    public void testInheritedElements() {
        assertStringWithJavet(
                """
                        const pairs = Array.from({ length: 6000 }, () => { const base = []; return { base, list: Object.setPrototypeOf([], base) }; });
                        const run = (from, to) => {
                          let s = 0;
                          for (let i = from; i < to; i++) {
                            const { base, list } = pairs[i];
                            base[0] = 7;
                            if (list[0] !== 7) s++;
                          }
                          return s;
                        };
                        [run(0, 300), run(300, 3000), run(3000, 6000)].join()
                        """,
                """
                        const pairs = Array.from({ length: 6000 }, () => { const base = []; return { base, list: Object.setPrototypeOf([], Object.create(base)) }; });
                        const run = (from, to) => {
                          let s = 0;
                          for (let i = from; i < to; i++) {
                            const { base, list } = pairs[i];
                            base.push(7);
                            if (list[0] !== 7) s++;
                          }
                          return s;
                        };
                        [run(0, 300), run(300, 3000), run(3000, 6000)].join()
                        """,
                """
                        const pairs = Array.from({ length: 6000 }, () => { const base = []; return { base, list: Object.setPrototypeOf([, 1], base) }; });
                        const run = (from, to) => {
                          let s = 0;
                          for (let i = from; i < to; i++) {
                            const { base, list } = pairs[i];
                            base[0] = 4;
                            if (!list.includes(4)) s++;
                          }
                          return s;
                        };
                        [run(0, 300), run(300, 3000), run(3000, 6000)].join()
                        """);
    }

    /**
     * An interrupt ends a batch between two iterations as far as anybody can tell, whatever the callback has stored.
     */
    @Test
    public void testInterrupts() {
        try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
            context.eval("""
                    const out = [], sums = { n: 0 };
                    const run = (n) => {
                      const list = [1, 2, 3];
                      for (let i = 0; i < n; i++) list.forEach((x) => { out.push(x); sums.n += x; });
                      return out.length;
                    };
                    run(300); run(3000);
                    """);
            JSBytecodeFunction run = (JSBytecodeFunction) context.eval("run");
            JSArray out = (JSArray) context.eval("out");
            for (int budget = 200; budget < 6000; budget += 333) {
                out.setLength(0);
                context.eval("sums.n = 0");
                context.getVirtualMachine().interruptCounter = budget;
                runtime.requestInterrupt();
                assertThatThrownBy(() -> run.call(context, JSUndefined.INSTANCE, JSNumber.of(100000)))
                        .isInstanceOf(JSTerminationException.class);
                runtime.clearInterrupt();
                long length = out.getLength();
                assertThat(length).isLessThan(100000);
                assertThat(((JSNumber) context.eval("out.reduce((a, x) => a + x, 0)")).value())
                        .isEqualTo(((JSNumber) context.eval("sums.n")).value());
                assertThat(context.eval("out.every((x, i) => x === i % 3 + 1)").toString()).isEqualTo("true");
            }
        }
    }

    /** A loop in a function goes through a list of values that is no array yet. */
    @Test
    public void testListsOfValues() {
        assertNests("""
                const walk = (a, b) => {
                  let r = 0;
                  for (const x of [a, b, 3]) {
                    let j = 0;
                    while (j < x) j++;
                    r += j;
                  }
                  return r;
                };
                const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s += walk(i & 3, i & 1); return s; };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** Past its end, an array has nothing, which does not end a plan. */
    @Test
    public void testMissingElements() {
        assertNests("""
                const run = (n) => {
                  const list = [1, 2, 3], words = ['a', 'b'];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    let k = 0, x;
                    while ((x = list[k++]) !== undefined) s += x;
                    s += (list[i & 7] ?? 10) + (words[i & 3] || 'none').length;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** An array can inherit an element past its end, and has nothing in a hole. */
    @Test
    public void testMissingElementsElsewhere() {
        assertStringWithJavet(
                """
                        const run = (list, n) => { let s = 0; for (let i = 0; i < n; i++) s += list[3] === undefined ? 1 : 100; return s; };
                        const list = [1, 2], first = [run(list, 900), run(list, 900)];
                        Array.prototype[3] = 7;
                        const second = run(list, 900);
                        delete Array.prototype[3];
                        [first, second, run(list, 900), run([1, , 3, , 5], 900), run('ab', 900)].join()
                        """);
    }

    /** Objects with and without a prototype can have the same properties, and any of them can come first. */
    @Test
    public void testMissingPropertiesWithoutPrototype() {
        assertStringWithJavet("""
                const count = (o, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s += o.toString === undefined ? 1 : 2;
                    s += o.missing === undefined ? 4 : 8;
                  }
                  return s;
                };
                const ordinary = {}, bare = Object.create(null);
                [ordinary, bare, ordinary, bare, bare, { missing: 1 }, bare].map((o) => count(o, 900)).join()
                """);
    }

    /** A new array gets its elements in order and once, also when the interpreter takes over in between. */
    @Test
    public void testNewArrays() {
        assertNests("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const out = [];
                    for (let j = 0; j < 3; j++) {
                      out.push(j);
                      if (i % 41 === 40 && j === 1) s += JSON.parse('[7, 8]').length;
                    }
                    s += out.length * 10 + out[1];
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** Entries that a batch has added are gone when the interpreter repeats the call. */
    @Test
    public void testNewEntries() {
        assertStringWithJavet("""
                const run = (n) => {
                  const list = [1, 2, 3], seen = new Set(), counts = new Map();
                  let added = 0, errors = 0;
                  for (let i = 0; i < n; i++) {
                    try {
                      list.forEach((x) => {
                        const k = i * 4 + x;
                        if (!seen.has(k)) { seen.add(k); added++; }
                        if (!counts.has(k)) { counts.set(k, x); added += 10; }
                        if (x === 3 && i % 41 === 40) throw new Error('stop');
                      });
                    } catch (e) { errors++; }
                    if (seen.size > 500) { seen.clear(); counts.clear(); }
                  }
                  return added + ':' + errors;
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** Holes, subclasses, other species and methods that a script has replaced need the interpreter. */
    @Test
    public void testOtherArrays() {
        assertStringWithJavet(
                """
                        class List extends Array { sum() { return this.reduce((a, x) => a + x, 0); } }
                        const run = (n) => {
                          const holes = [1, , 3], list = List.of(1, 2, 3), plain = [1, 2, 3];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            let visits = 0;
                            holes.forEach((x) => { visits++; });
                            s += visits + holes.map((x) => x).length + (holes.find((x) => x === undefined) === undefined ? 5 : 6);
                            s += (list.map((x) => x) instanceof List ? 1000 : 0) + list.sum() + plain.map((x) => x + i).length;
                          }
                          return s;
                        };
                        [run(300), run(900), run(900)].join()
                        """,
                """
                        const run = (list, n) => { let s = 0; for (let i = 0; i < n; i++) s += list.map((x) => x + 1)[1] + (list.find((x) => x > 1) || 0); return s; };
                        const list = [1, 2, 3], first = [run(list, 900), run(list, 900)];
                        const { map, find } = Array.prototype;
                        Array.prototype.find = function (f) { return 50; };
                        const second = run(list, 900);
                        Array.prototype.find = find;
                        list.map = function (f) { return map.call(this, f).reverse(); };
                        const third = run(list, 900);
                        delete list.map;
                        list.constructor = { [Symbol.species]: class { constructor(n) { this.n = n; } } };
                        const fourth = run(list, 900);
                        [first, second, third, fourth, run([1, 2, 3], 900)].join()
                        """);
    }

    /** Parameters with defaults and patterns take objects that never come into being. */
    @Test
    public void testParameters() {
        assertPlans(
                """
                        const area = ({ w = 1, h = 2 } = {}, scale = w * 2, { unit: { x } = { x: 3 } } = {}) => w * h * scale + x;
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) s += area() + area({ w: i & 7 }) + area({ h: 5 }, 1) + area(undefined, 2, { unit: { x: i & 1 } });
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const tag = (parts, ...values) => parts.length * 10 + values[0] + (parts === tag.last ? 1 : 0);
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s += tag`ab${i & 3}c`; return s; };
                        [run(300), run(1500), run(1500)].join()
                        """);
    }

    /** Polls find each loop of a nest, whatever number of jumps an iteration makes. */
    @Test
    public void testPolls() {
        assertStringWithJavet("""
                const run = (n) => {
                  const o = { a: 1, b: 2, c: 3 }, r = { a: 0, b: 0, c: 0 };
                  for (let i = 0; i < n; i++) for (const k in o) r[k] += o[k];
                  return JSON.stringify(r);
                };
                [run(300), run(1500), run(1500)].join()
                """);
        try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
            JSBytecodeFunction nested = (JSBytecodeFunction) context
                    .eval("(n) => { for (let i = 0; i < n; i++) for (let j = 0; j < 3; j++); }");
            JSBytecodeFunction single = (JSBytecodeFunction) context.eval("(n) => { for (let i = 0; i < n; i++); }");
            assertThat(Interpreter.BACKWARD_JUMPS_PER_POLL % 4).isZero();
            assertThat(nested.getTemplate().getCaches().getPollWithoutPlan() % 4).isNotZero();
            assertThat(single.getTemplate().getCaches().getPollWithoutPlan())
                    .isEqualTo(Interpreter.BACKWARD_JUMPS_PER_POLL);
        }
    }

    /** Built-ins that only look at an object see the stores before the call. */
    @Test
    public void testQueries() {
        assertStringWithJavet(
                """
                        const run = (n) => {
                          const list = [1, 2, 3, 4], names = ['a', 'zz', 'c'], o = { a: 1, c: undefined };
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            list[i & 3] = i % 6;
                            if (list.includes(0)) s++;
                            s += list.indexOf(i % 6) + list.lastIndexOf(2, -2) * 3 + list.at(-1) + (list.at(9) === undefined ? 1 : 0);
                            if (Array.isArray(i & 1 ? list : o)) s += 2;
                            if (o.hasOwnProperty(names[i % 3])) s += 3;
                            if (Object.hasOwn(o, names[(i + 1) % 3])) s += 4;
                            if (names[i % 3] < names[(i + 1) % 3]) s += 5;
                            if (names[i % 3] >= 'c') s += 6;
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const run = (n, list, o) => { let s = 0; for (let i = 0; i < n; i++) { s += (list.includes(undefined) ? 1 : 0) + (list.at(1) === undefined ? 2 : 0) + (Object.hasOwn(o, 'x') ? 4 : 0) + (Array.isArray(o) ? 8 : 0); } return s; };
                        const proxy = new Proxy([], { getOwnPropertyDescriptor() { return { value: 1, configurable: true }; }, get() { return 1; } });
                        [run(900, [1, 2], { x: 1 }), run(900, [1, , 2], []), run(900, [1, 2], proxy), run(900, { includes: () => true, at: () => 1 }, 'x')].join()
                        """);
    }

    /** An iteration can read an array that it has just stored into. */
    @Test
    public void testReadsAfterStores() {
        assertNests("""
                const run = (n) => {
                  const list = [0, 1, 2, 3, 4, 5, 6, 7];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list[i & 7] = i;
                    s = (s + list[(i + 3) & 7]) | 0;
                  }
                  return s + ':' + list;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const run = (n) => {
                  const list = [5, 3, 8, 1, 9, 2], bytes = new Uint8Array(6), view = new Uint8Array(bytes.buffer, 1);
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const j = i % 6, k = (i * 7 + 1) % 6, t = list[j];
                    list[j] = list[k];
                    list[k] = t;
                    bytes[j] = i;
                    s = (s + list[0] * 10 + view[k % 5]) | 0;
                  }
                  return s + ':' + list + bytes;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const run = (n) => {
                  const heap = [];
                  const push = (v) => {
                    heap.push(v);
                    let i = heap.length - 1;
                    while (i > 0) {
                      const p = (i - 1) >> 1;
                      if (heap[p] <= heap[i]) break;
                      const t = heap[p];
                      heap[p] = heap[i];
                      heap[i] = t;
                      i = p;
                    }
                  };
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (heap.length > 200) heap.length = 0;
                    push((i * 7919) & 1023);
                    s = (s + heap[0]) | 0;
                  }
                  return s + ':' + heap;
                };
                [run(3000), run(9000), run(9000)].join()
                """, """
                const run = (n) => {
                  const accounts = Array.from({ length: 8 }, () => ({ money: 1000, count: 0 }));
                  for (let i = 0; i < n; i++) {
                    const from = accounts[i & 7], to = accounts[(i * 3 + 1) & 7];
                    from.money -= i & 3;
                    to.money += i & 3;
                    from.count++;
                    to.count++;
                  }
                  return JSON.stringify(accounts);
                };
                [run(3000), run(9000), run(9000)].join()
                """, """
                const run = (n) => {
                  const list = [3, 1, 2, 4], bytes = new Uint8ClampedArray(8), copies = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list[i & 3] = i & 15;
                    bytes[i & 7] = i * 1.5 - 20;
                    copies[i & 3] = [...list];
                    s = (s + Math.min(...list) + bytes[i & 7]) | 0;
                  }
                  return s + ':' + copies.join() + bytes;
                };
                [run(3000), run(9000), run(9000)].join()
                """, """
                const run = (n) => {
                  const items = [{ a: 0, b: 1 }, { a: 1, b: 2 }, { a: 2, b: 3 }], names = ['a', 'b'];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    items[i % 3].a = i & 15;
                    s = (s * 3 + items[i & 1][names[i & 1]]) & 65535;
                  }
                  return s + JSON.stringify(items);
                };
                [run(3000), run(9000), run(9000)].join()
                """);
    }

    /** Each step of a loop inside can change two objects under the same names. */
    @Test
    public void testReadsAfterStoresInLoopsInside() {
        assertStringWithJavet("""
                const run = (n) => {
                  const bodies = Array.from({ length: 4 }, (_, k) => ({ x: k * 2, v: 0, m: k + 1 }));
                  for (let i = 0; i < n; i++) {
                    for (let j = 0; j < bodies.length; j++) {
                      const a = bodies[j];
                      for (let k = j + 1; k < bodies.length; k++) {
                        const b = bodies[k], d = a.x - b.x;
                        a.v -= d * b.m / 1024;
                        b.v += d * a.m / 1024;
                      }
                    }
                    for (const b of bodies) b.x += b.v / 1024;
                  }
                  return JSON.stringify(bodies);
                };
                [run(3000), run(6000), run(6000)].join()
                """);
    }

    /** A script can put one built-in in the place of another at any time. */
    @Test
    public void testReplacedBuiltins() {
        assertStringWithJavet("""
                const run = (n) => {
                  const list = [1, 2, 3], other = [1, 2, 3], lists = [list, other];
                  list.check = list.some;
                  other.check = other.some;
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (lists[i & 1].check((x) => x > 2)) s++;
                    if (i === n >> 1) other.check = other.every;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const run = (n) => {
                  const list = [1, 2, 3, 4];
                  let s = 0;
                  for (let i = 0; i < n; i++) s += list.find((x) => x > (i & 1));
                  return s;
                };
                const first = [run(300), run(1500)], { find, findLast } = Array.prototype;
                Array.prototype.find = findLast;
                const second = run(1500);
                Array.prototype.find = find;
                [first, second, run(1500)].join()
                """, """
                const describe = function (x) { return this.k + (x.length ?? 5); };
                const run = (n) => {
                  const o = { k: 1 }, args = [7];
                  let s = 0;
                  for (let i = 0; i < n; i++) s += describe.call(o, args) + Math.max(i & 7, 4);
                  return s;
                };
                const first = [run(300), run(1500)], { call, apply } = Function.prototype, { max, min } = Math;
                Function.prototype.call = apply;
                Math.max = min;
                const second = run(1500);
                Function.prototype.call = call;
                Math.max = max;
                [first, second, run(1500)].join()
                """,
                """
                        const add = function (a, b, c) { return this.k + a * 100 + (b ?? 0) * 10 + (c ?? 0); };
                        const run = (f, n) => { let s = 0; for (let i = 0; i < n; i++) s += f(i & 3, 1); return s; };
                        const pick = (list, n) => { let s = 0; for (let i = 0; i < n; i++) s += list[i < n / 2 ? 0 : 1](i & 3); return s; };
                        const one = add.bind({ k: 1 }, 1), two = add.bind({ k: 2 }, 1, 2), none = add.bind({ k: 3 });
                        [run(one, 900), run(two, 900), run(none, 900), run(one, 900), pick([one, two], 900), pick([two, none], 900), pick([none, one], 900)].join()
                        """);
    }

    /** New arrays and accumulators. */
    @Test
    public void testResults() {
        assertNests("""
                const run = (n) => {
                  const list = [4, 7, 9, 2];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const doubled = list.map((x) => x * 2 + i);
                    const odd = doubled.filter((x) => x & 1);
                    s += doubled[3] + doubled.length + odd.length + (odd[1] || 0);
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """,
                """
                        const run = (n) => {
                          const list = [4, 7, 9, 2];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            s += list.reduce((a, x) => a + x, i & 3) + list.reduce((a, x) => a > x ? a : x) - list.reduceRight((a, x) => a - x);
                            s += list.flatMap((x) => [x, i & 1])[5] + list.flatMap((x) => x > 5 ? [] : [x]).length;
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const users = [{ name: 'ann', age: 31 }, { name: 'bob', age: 17 }, { name: 'eve', age: 45 }];
                        const run = (n) => {
                          let last;
                          for (let i = 0; i < n; i++) {
                            last = users.filter((u) => u.age > (i & 31)).map((u) => ({ ...u, i })).map((u) => u.name + u.i);
                          }
                          return last.join('/');
                        };
                        [run(300), run(1500), run(1509)].join()
                        """,
                """
                        const kept = [];
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const row = [1, 2].map((x) => [x, i].map((y) => y + x));
                            if (i % 400 === 399) kept.push(row);
                            s += row[1][0];
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500), JSON.stringify(kept)].join()
                        """, """
                        const run = (n) => {
                          const words = ['x', 1, null, 'yy', undefined, { toString() { return 'o'; } }];
                          let s = 0, last;
                          for (let i = 0; i < n; i++) {
                            last = words.filter((w) => typeof w === 'string').map((w) => w + (i & 7));
                            s += last.length + words.filter((w) => w).length;
                          }
                          return s + last.join('|');
                        };
                        [run(300), run(1500), run(1500)].join()
                        """);
    }

    /** The searches stop at the element that the callback accepts, which can be the last one or none. */
    @Test
    public void testSearches() {
        assertNests("""
                const list = [{ id: 1, tag: 'a' }, { id: 2, tag: 'b' }, { id: 3, tag: 'a' }, { id: 4, tag: 'c' }];
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const found = list.find((x) => x.id === (i & 7));
                    s += found === undefined ? 100 : found.id;
                    s += list.findIndex((x) => x.tag === 'c') * 2 + list.findIndex((x) => x.id > 9);
                    s += list.findLast((x) => x.tag === 'a').id + list.findLastIndex((x) => x.id < (i & 3));
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const run = (n) => {
                  const list = [3, 8, 5, 1];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (list.some((x) => x === (i & 7))) s += 1;
                    if (list.every((x) => x > (i & 1))) s += 10;
                    if ([].some((x) => true) || ![].every((x) => false)) s += 1000;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """,
                """
                        const run = (n) => {
                          const list = [1, 2, 3];
                          const visits = [];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            s += list.find(function (x, k, all) { return this.limit < x && all[k] === x && arguments.length === 3; }, { limit: i & 3 }) || 9;
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """);
    }

    /** The kind of the new array depends on the constructor that the receiver has now. */
    @Test
    public void testSpecies() {
        assertStringWithJavet(
                """
                        class List extends Array {}
                        const run = (list, n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const r = list.map((x) => x + 1), even = list.filter((x) => x % 2 === 0);
                            s += r.length + even.length + (r.constructor === List ? 10 : 0) + (even.constructor === List ? 100 : 0);
                          }
                          return s;
                        };
                        const plain = [1, 2], other = [1, 2];
                        const first = [run(plain, 900), run(other, 900)];
                        other.constructor = List;
                        [first, run(other, 900), run(List.from([1, 2]), 900), run(plain, 900)].join()
                        """);
    }

    /** Stores of callbacks and of functions with loops take place at once, in the order of the script. */
    @Test
    public void testStores() {
        assertNests("""
                const run = (n) => {
                  const list = [1, 2, 3], out = [], sums = { all: 0, odd: 0 }, seen = new Set(), last = new Map();
                  for (let i = 0; i < n; i++) {
                    list.forEach((x, k) => {
                      if (out.length < 500) out.push(x + i);
                      sums.all += x;
                      if (x & 1) sums.odd += sums.all & 3;
                      seen.add((x * i) & 63);
                      last.set(x, (last.get(x) || 0) + k);
                      list[k] = (x + 1) & 7;
                    });
                  }
                  return JSON.stringify([out.length, out[499], sums, [...seen], [...last], list]);
                };
                [run(300), run(1500), run(1500)].join()
                """,
                """
                        const reverse = (a) => { for (let i = 0, j = a.length - 1; i < j; i++, j--) { const t = a[i]; a[i] = a[j]; a[j] = t; } };
                        const evens = (a) => { const r = []; for (const x of a) if (x % 2 === 0) r.push(x); r[r.length] = 'end'; return r; };
                        const run = (n) => {
                          const list = [1, 2, 4, 5, 6], bytes = new Uint8Array([250, 3, 9]);
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            reverse(list);
                            reverse(bytes);
                            const found = evens(list);
                            s += found.length + found[0] + bytes[0];
                            [1, 2].forEach((x) => { bytes[x] += 7; });
                          }
                          return s + list.join() + bytes.join();
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const words = ['a', 'b', 'a', 'c', 'b', 'a'];
                        const run = (n) => {
                          const count = {}, copy = { a: 0, b: 0, c: 0 };
                          for (let i = 0; i < n; i++) {
                            for (const w of words) count[w] = (count[w] || 0) + 1;
                            for (const k in count) copy[k] = count[k] + copy.a;
                          }
                          return JSON.stringify([count, copy]);
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const run = (n) => {
                          const items = [{ k: 'x', v: 1 }, { k: 'y', v: 2 }, { k: 'x', v: 3 }];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const sum = items.reduce((a, x) => { a[x.k] += x.v * i; a.n++; return a; }, { x: 0, y: 0, n: 0 });
                            s = (s + sum.x + sum.y * 3 + sum.n) | 0;
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const run = (n) => {
                          const base = { level: 1, width: 2 }, o = Object.create(base), names = ['level', 'width'];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            base[names[i & 1]] = i & 7;
                            s += o.level * 10 + o.width;
                            for (let j = 0; j < 2; j++) s += j;
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """);
    }

    /** A call runs the function that a property had before the arguments. */
    @Test
    public void testStoresBetweenLookUpAndCall() {
        assertStringWithJavet("""
                const run = (n) => {
                  const list = [1, 2, 3], counts = new Float64Array(4), f = (x) => 1, g = (x) => 100;
                  const objects = [{ f }, { f }];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list.forEach((x) => { counts[x]++; });
                    const o = objects[i & 1];
                    s += o.f(o.f = g);
                    s += o.f();
                    o.f = f;
                  }
                  return s + counts.join();
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** A name that the script computes can be that of a method that the loop calls, or of a global. */
    @Test
    public void testStoresByName() {
        assertStringWithJavet("""
                const run = (n) => {
                  const other = (x) => x * 100, names = ['size', 'apply'];
                  const tools = { size: 0, apply: (x) => x + 1 }, first = tools.apply;
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const swaps = i % 64 === 63;
                    tools[names[swaps ? 1 : 0]] = swaps ? other : i;
                    s += tools.apply(i & 3) + (tools.size & 1);
                    if (swaps) tools[names[1]] = first;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                var level = 0, width = 1;
                const names = ['level', 'width'];
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    level = i & 7;
                    globalThis[names[i & 1]] = i & 15;
                    s += level + width;
                  }
                  return s + ':' + level + ':' + width;
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** What a batch has stored is taken back when the interpreter repeats the call, so nothing happens twice. */
    @Test
    public void testStoresThatFail() {
        assertNests(
                """
                        const run = (n) => {
                          const list = [1, 2, 3], out = [1], sums = { n: 0, last: 0 }, seen = new Set([2]), last = new Map([[2, 'two']]), floats = new Float64Array(4);
                          let errors = 0;
                          for (let i = 0; i < n; i++) {
                            try {
                              list.forEach((x) => {
                                if (out.length < 60) out.push(x);
                                out[0] = i;
                                sums.n++;
                                sums['last'] = x;
                                seen.add((x * i) & 63);
                                last.set(x, i);
                                floats[x] += 0.5;
                                if (x === 3 && i % 41 === 40) throw new Error('stop');
                                if (x === 2 && i % 53 === 52) sums.extra = i;
                                if (x === 2 && i % 59 === 58) delete sums.extra;
                              });
                            } catch (e) { errors++; }
                          }
                          return JSON.stringify([out, sums, [...seen], [...last], [...floats], errors]);
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const fill = (a, n, bad) => { for (let i = 0; i < n; i++) a[i] = i === bad ? { i } : i * 2; };
                        const run = (n) => {
                          const list = Array.from({ length: 90 }, () => 0);
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            fill(list, 90, i % 100 === 99 ? 80 : -1);
                            s += typeof list[80] === 'object' ? list[80].i : list[80] + list[89];
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """, """
                        const run = (n) => {
                          const list = [5, 6, 7, 8];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            let visits = 0;
                            list.forEach((x) => { visits++; if (i % 100 === 99 && x === 6) list.pop(); s += x; });
                            if (list.length < 4) list.push(8);
                            s += visits * 100;
                          }
                          return s + list.join();
                        };
                        [run(300), run(1500), run(1500)].join()
                        """);
    }

    /** A store changes an object under all of its names. */
    @Test
    public void testStoresUnderOtherNames() {
        assertNests("""
                const run = (n) => {
                  const list = [1, 2, 3], kept = [], counts = new Float64Array(4);
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list.forEach((x) => { counts[x]++; });
                    const o = { a: i & 3, b: 1 };
                    kept[i & 3] = o;
                    list.forEach((x) => { kept[i & 3].a += x; });
                    s += o.a * 10 + o.b;
                  }
                  return s + counts.join();
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const run = (n) => {
                  const list = [1, 2, 3], kept = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const o = { a: i & 3, b: 1 };
                    kept[i & 3] = o;
                    list.forEach((x) => { kept[i & 3].a += x; });
                    s += o.a * 10 + o.b;
                  }
                  return s;
                };
                [run(3000), run(9000), run(9000)].join()
                """);
    }

    /** A constructor can return the strings of a tagged template. */
    @Test
    public void testTemplateObjects() {
        assertStringWithJavet("""
                function Text(strings) { return strings; }
                const tag = (strings, value) => new Text(strings);
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) if (tag`a${i}b`.length === 2) s++;
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** A script can redefine the length of typed arrays, and lend their methods to others. */
    @Test
    public void testTypedArrayLengths() {
        assertStringWithJavet(
                """
                        const run = (list, n) => { let s = 0; for (let i = 0; i < n; i++) s += list.length; return s; };
                        const list = new Uint8Array(4), first = [run(list, 900), run(list, 900)];
                        Object.defineProperty(Uint8Array.prototype, 'length', { get() { return 50; }, configurable: true });
                        const second = run(list, 900);
                        delete Uint8Array.prototype.length;
                        const parent = Object.getPrototypeOf(Uint8Array.prototype), length = Object.getOwnPropertyDescriptor(parent, 'length');
                        Object.defineProperty(parent, 'length', { get() { return 60; }, configurable: true });
                        const third = run(list, 900);
                        Object.defineProperty(parent, 'length', length);
                        const fourth = run(list, 900);
                        Object.defineProperty(list, 'length', { value: 70 });
                        [first, second, third, fourth, run(list, 900)].join()
                        """,
                """
                        const list = [1, 2, 3], bytes = Uint8Array.of(1, 2, 3);
                        list.forEach = Uint8Array.prototype.forEach;
                        bytes.forEach = Array.prototype.forEach;
                        const run = (a, n) => { let s = 0; for (let i = 0; i < n; i++) { try { a.forEach((x) => { s += x; }); } catch (e) { s += 100; } } return s; };
                        [run(list, 900), run(bytes, 900), run([4], 900), run(list, 900)].join()
                        """);
    }

    /** Typed arrays have the same methods, and a length that a script can redefine. */
    @Test
    public void testTypedArrays() {
        assertNests(
                """
                        const run = (n) => {
                          const list = new Float64Array([1, 2, 3.5]), bytes = Uint8Array.of(7, 8);
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            list.forEach((x, k) => { s += x * k; });
                            s += list.reduce((a, x) => a + x, 0) + list.findIndex((x) => x > (i & 3)) + (bytes.some((x) => x === 8) ? 1 : 0);
                            for (let k = 0; k < bytes.length; k++) bytes[k] += k;
                            s += bytes[1];
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """);
    }

    /** The callbacks share the variables of the iteration around the call. */
    @Test
    public void testVariables() {
        assertNests("""
                const run = (n) => {
                  const list = [1, 2, 3];
                  let total = 0;
                  for (let i = 0; i < n; i++) {
                    let sum = 0, last = null;
                    list.forEach((x) => { sum += x * i; if (x < 3) last = x; });
                    sum += 1;
                    total = (total + sum + last) | 0;
                  }
                  return total;
                };
                [run(300), run(1500), run(1500)].join()
                """,
                """
                        const run = (n) => {
                          const list = [5, 1, 4];
                          let total = 0;
                          for (let i = 0; i < n; i++) {
                            let count = 0, seen = -1;
                            const hit = list.some((x) => { count++; if (x < (i & 7)) { seen = x; return true; } return false; });
                            count += 10;
                            total += count * (hit ? 2 : 1) + seen;
                          }
                          return total;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const run = (n) => {
                          const rows = [[1, 2], [3], [4, 5, 6]];
                          let total = 0;
                          for (let i = 0; i < n; i++) {
                            let sum = 0;
                            rows.forEach((row) => { let part = 0; row.forEach((x) => { part += x + (i & 1); }); sum += part * 2; });
                            const add = (x) => { sum += x; return sum; };
                            rows[2].forEach(add);
                            total += add(1) + sum;
                          }
                          return total;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const kept = [];
                        const run = (n) => {
                          let total = 0;
                          for (let i = 0; i < n; i++) {
                            let count = 0;
                            [1, 2].forEach((x) => { count += x; if (i % 500 === 499) kept.push(() => count++ + x + i); });
                            count *= 2;
                            total += count;
                          }
                          return total;
                        };
                        [run(300), run(1500), run(1500), ...kept.map((f) => f()), ...kept.map((f) => f())].join()
                        """,
                """
                        const run = (n) => {
                          let total = 0;
                          for (let i = 0; i < n; i++) {
                            for (let j = 0; j < 3; j++) {
                              const k = i + j;
                              total = [1, 2, 3].reduce((a, x) => (a + x * k + j) | 0, total);
                            }
                          }
                          return total;
                        };
                        [run(300), run(900), run(900)].join()
                        """);
    }

    /** Closures share a variable of a call that has returned. */
    @Test
    public void testVariablesOfFinishedCalls() {
        assertStringWithJavet("""
                const counter = () => { let c = 0; return () => ++c; };
                const use = (next, count) => { for (let j = 0; j < count; j++) next(); return next(); };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = s * 3 + use(counter(), 3 + (i & 1)) & 1023;
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const counter = () => { let c = 0; return () => ++c; };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const next = counter(), other = counter();
                    if (i & 1) next();
                    if (i & 2) { other(); next(); }
                    s += next() * 10 + other();
                    for (let j = 0; j < 2; j++) s += j;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** A built-in looks at its receiver and its callback before the elements, of which there can be none. */
    @Test
    public void testWrongArguments() {
        assertStringWithJavet(
                """
                        const lists = [[1], []], callbacks = [(x) => x, undefined];
                        const run = (n) => {
                          let errors = 0;
                          for (let i = 0; i < n; i++) {
                            try { lists[i & 1].forEach(callbacks[i & 1]); } catch (e) { errors++; }
                            try { lists[i & 1].map(callbacks[i & 1]); } catch (e) { errors += e instanceof TypeError ? 10 : 1000; }
                          }
                          return errors;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const lists = [[], [1]];
                        const run = (n) => {
                          let errors = 0, s = 0;
                          for (let i = 0; i < n; i++) {
                            try { lists[i & 1].reduce((x, y) => x + y); s++; } catch (e) { errors++; }
                          }
                          return s + ':' + errors;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """, """
                        const lists = [[], [1]];
                        const run = (n) => {
                          let errors = 0, s = 0;
                          for (let i = 0; i < n; i++) {
                            try { lists[i & 1].reduceRight((x, y) => x + y); s++; } catch (e) { errors++; }
                          }
                          return s + ':' + errors;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """, """
                        const lists = [new Int8Array(0), new Int8Array([1])];
                        const run = (n) => {
                          let errors = 0, s = 0;
                          for (let i = 0; i < n; i++) {
                            try { lists[i & 1].reduce((x, y) => x + y); s++; } catch (e) { errors++; }
                          }
                          return s + ':' + errors;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """, """
                        const lists = [[], [1]];
                        const run = (n) => {
                          let errors = 0, s = 0;
                          for (let i = 0; i < n; i++) {
                            try { lists[i & 1].reduce((x, y) => x + y, 5); s++; } catch (e) { errors++; }
                          }
                          return s + ':' + errors;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """, """
                        const run = (n) => {
                          const view = new Uint8Array(4);
                          let errors = 0, s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i === n / 2) view.buffer.transfer();
                            try { view.forEach((x) => { s++; }); } catch (e) { errors++; }
                          }
                          return s + ':' + errors;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const run = (n) => {
                          const buffer = new ArrayBuffer(8, { maxByteLength: 8 }), view = new Uint8Array(buffer, 4, 4).fill(1);
                          let errors = 0, s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i % 100 === 50) buffer.resize(i % 200 === 50 ? 4 : 8);
                            try { s += view.reduce((x, y) => x + y, 0); } catch (e) { errors++; }
                            try { if (view.some((x) => x > 5)) s++; } catch (e) { errors += 10; }
                          }
                          return s + ':' + errors;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """);
    }
}
