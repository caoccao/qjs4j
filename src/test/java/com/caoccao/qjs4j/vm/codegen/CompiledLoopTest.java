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
package com.caoccao.qjs4j.vm.codegen;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.builtins.text.StringPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.utils.jvm.JvmMembers;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.loop.BoundFunctionLoopTest;
import com.caoccao.qjs4j.vm.loop.CallLoopTest;
import com.caoccao.qjs4j.vm.loop.ClosureLoopTest;
import com.caoccao.qjs4j.vm.loop.CollectionLoopTest;
import com.caoccao.qjs4j.vm.loop.ConstructorLoopTest;
import com.caoccao.qjs4j.vm.loop.CopyLoopTest;
import com.caoccao.qjs4j.vm.loop.Creation;
import com.caoccao.qjs4j.vm.loop.ElementLoopTest;
import com.caoccao.qjs4j.vm.loop.FieldLoopTest;
import com.caoccao.qjs4j.vm.loop.InlinedFunctionTest;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.IterationLoopTest;
import com.caoccao.qjs4j.vm.loop.LoopPlans;
import com.caoccao.qjs4j.vm.loop.LoopFormTest;
import com.caoccao.qjs4j.vm.loop.NumberFunctionLoopTest;
import com.caoccao.qjs4j.vm.loop.NumberMethodLoopTest;
import com.caoccao.qjs4j.vm.loop.ObjectLoopTest;
import com.caoccao.qjs4j.vm.loop.OuterVariableLoopTest;
import com.caoccao.qjs4j.vm.loop.RandomNumberLoopTest;
import com.caoccao.qjs4j.vm.loop.RegExpLoopTest;
import com.caoccao.qjs4j.vm.loop.StringLoopTest;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoopTest;
import com.caoccao.qjs4j.vm.numeric.ArithmeticLoopTest;
import com.caoccao.qjs4j.vm.numeric.IndexedLoopTest;
import com.caoccao.qjs4j.vm.numeric.IndexedPredicateTest;
import com.caoccao.qjs4j.vm.numeric.NumericLoopTest;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Loops whose plans get generated code at the first opportunity. Compared with V8. */
public class CompiledLoopTest extends BaseJavetTest {
    @Override
    protected JSRuntime createRuntime() {
        return createCompilingRuntime(0);
    }

    /** New cells, cells shared by siblings and the model's cells can occur in the same closure. */
    @Test
    public void testClosureBindings() {
        JSArray list = (JSArray) context.eval("new Array(8).fill(null)");
        ValueLoop loop = plan(context, """
                (n, list) => {
                  let total = 0;
                  for (let i = 0; i < n; i++) {
                    let x = i, y = 2 * i;
                    list[i & 7] = () => ++x + ++total + ++y;
                  }
                }
                """, 2, 3000, list);
        assertThat(loop.compiled.getClass().getDeclaredFields()).noneMatch(field -> field.getType() == Creation.class);
        JSFunction first = (JSFunction) list.get(0);
        JSFunction next = (JSFunction) list.get(1);
        assertThat(first.call(context, JSUndefined.INSTANCE)).isEqualTo(JSNumber.of(3 * 2992 + 3));
        assertThat(next.call(context, JSUndefined.INSTANCE)).isEqualTo(JSNumber.of(3 * 2993 + 4));
        assertThat(first.call(context, JSUndefined.INSTANCE)).isEqualTo(JSNumber.of(3 * 2992 + 7));

        assertStringWithJavet("""
                function make(n, initial) {
                  const left = new Array(8).fill(null), right = new Array(8).fill(null);
                  for (let i = 0; i < n; i++) {
                    let a = i, b = 2 * i, c = 3 * i;
                    left[i & 7] = () => [++a, b];
                    right[i & 7] = () => [++b, ++initial, ++c, a];
                  }
                  return [left, right];
                }
                const runs = [make(3043, 10), make(5031, -3)];
                runs.map(([l, r]) => l.map((f, k) => [f(), r[k](), r[k](), f()])).join('|')
                """, """
                const targets = [{x: 3}, {x: 7}];
                function install(n, offset) {
                  const items = new Array(8).fill(null);
                  function capture(k) { return () => this.x + ++offset + ++k; }
                  for (let i = 0; i < n; i++) items[i & 7] = capture.call(targets[i & 1], i);
                  return items;
                }
                [install(3008, 50), install(3012, 0)].map(a => a.map(f => [f(), f()])).join('|')
                """, """
                // A large set of bindings can use the general creation step.
                const saved = new Array(8).fill(null);
                for (let i = 0; i < 3000; i++) {
                  let a = i, b = i + 1, c = i + 2, d = i + 3, e = i + 4, f = i + 5, g = i + 6;
                  let h = i + 7, j = i + 8, k = i + 9, l = i + 10, m = i + 11, n = i + 12;
                  saved[i & 7] = () => [a, b, c, d, e, f, g, h, j, k, l, m, n];
                }
                saved.map(f => f()).join('|')
                """);
    }

    /** The counter is an int in the generated code. A counter that is none has to stay in the interpreter. */
    @Test
    public void testCounters() {
        assertStringWithJavet(
                """
                        const run = (start, end) => { let s = 0, c = 0; for (let i = start; i < end; i++) { s = (s + i) | 0; c += 'a'.length; } return s + ':' + c; };
                        [run(0, 3000), run(-1500, 1500), run(0.5, 2000), run(0, 1999.5), run(-0, 700), run(NaN, 5), run(0, NaN),
                          run(2147481000, 2147484000), run(-2147484000, -2147481000), run(1073741000, 1073743000), run(5, 5), run(7, 3)].join()
                        """,
                """
                        const run = (start, end) => { let s = 0, c = 0; for (let i = start; i <= end; i++) { s = (s + i) | 0; c += 'a'.length; } return s + ':' + c; };
                        [run(0, 3000), run(-3, 1999.5), run(-1999.5, 0), run(2147481000, 2147484000), run(4, 4), run(5, 4)].join()
                        """,
                """
                        const run = (start, end) => { let s = 0, c = 0; for (let i = start; i > end; i--) { s = (s + i) | 0; c += 'a'.length; } return s + ':' + c; };
                        [run(3000, 0), run(1500, -1500.5), run(0, -1999.5), run(-2147481000, -2147484000), run(3, 3), run(2000, -Infinity === 0 ? 1 : -1)].join()
                        """,
                """
                        const run = (start, end) => { let s = 0, c = 0; for (let i = start; i >= end; i--) { s = (s + i) | 0; c += 'a'.length; } return s + ':' + c; };
                        [run(3000, 0), run(1500, -1500.5), run(-0, -1999), run(3, 3), run(2, 3)].join()
                        """,
                """
                        let steps = 0;
                        for (let i = 0; i < 10; i--) { steps += 'a'.length; if (i < -3000) break; }
                        String(steps)
                        """);
    }

    @Test
    public void testDecimalLengths() {
        for (long power = 1; power <= Integer.MAX_VALUE; power *= 10) {
            for (int delta = -1; delta <= 1; delta++) {
                int value = (int) power + delta;
                assertThat(StringLengths.integer(value)).isEqualTo(Integer.toString(value).length());
                assertThat(StringLengths.integer(-value)).isEqualTo(Integer.toString(-value).length());
            }
        }
        for (double value : new double[]{Integer.MIN_VALUE, Integer.MAX_VALUE, -0.0, Double.NaN,
                Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1e-7, 1e-6, 1e21, 0x1.0p40, Double.MIN_VALUE}) {
            assertThat(StringLengths.number(value)).isEqualTo(JSString.ofNumber(value).length());
        }
    }

    /** An operation that computes a sum itself has to find the terms as they were. */
    @Test
    public void testDeferredSums() {
        assertStringWithJavet(
                """
                        const run = (list) => { let s = 1, r = 0; for (let i = 0; i < 3000; i++) { const x = list[i & 3].v, t = s + x; s = (x ^ i) & 1023; r = t ^ r; } return [s, r].join(); };
                        [run([{ v: 1 }, { v: 20 }, { v: 300 }, { v: 4000 }]), run([{ v: 1.5 }, { v: 20 }, { v: NaN }, { v: 1e12 }])].join('|')
                        """,
                """
                        const run = (list) => { let a = 5, r = 0; for (let i = 0; i < 3000; i++) { const x = list[i & 3].v; const t = a - x + i; a = (x + i) & 255; const u = t - x; r = (r + u) | 0; } return [a, r].join(); };
                        [run([{ v: 1 }, { v: 20 }, { v: 300 }, { v: 4000 }]), run([{ v: 1.5 }, { v: -0 }, { v: Infinity }, { v: 2 ** 40 + 1 }])].join('|')
                        """,
                """
                        const run = (list) => { let r = 0; for (let i = 0; i < 3000; i++) { const x = list[i & 3].v, t = i & 8 ? x : x + i; r = (r ^ t) | 0; } return r; };
                        [run([{ v: 1 }, { v: 20 }, { v: 300 }, { v: 4000 }]), run([{ v: 0.5 }, { v: -0.5 }, { v: 1e20 }, { v: 7 }])].join('|')
                        """,
                """
                        const run = (list) => { let r = 0; for (let i = 0; i < 3000; i++) { const x = list[i & 3].v; r = (x - (r - (x - i)) + x) | 0; } return r; };
                        const many = (list) => { let r = 0; for (let i = 0; i < 3000; i++) { const x = list[i & 3].v; r = (r + x + x + x + x + x + x + x + x + x + i) | 0; } return r; };
                        [many([{ v: 1 }, { v: 20 }, { v: 300 }, { v: 0.75 }]), run([{ v: 1 }, { v: 20 }, { v: 300 }, { v: 4000 }]), run([{ v: 2147483647 }, { v: -2147483648 }, { v: 3 }, { v: 1.25 }])].join('|')
                        """);
    }

    @Test
    public void testDisabledCompilation() {
        String source = "(n) => { let s = 0; for (let i = 0; i < n; i++) { s += 'abc'.length; } return s; }";
        assertThat(plan(context, source, 3, 2000).compiled).isNotNull();
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(-1));
                JSContext context = runtime.createContext()) {
            assertThat(plan(context, source, 3, 200_000).compiled).isNull();
        }
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            assertThat(plan(context, source, 3, 2000).compiled).isNull();
            assertThat(plan(context, source, 3, 200_000).compiled).isNotNull();
        }
        assertThat(new JSRuntimeOptions().getLoopCompilationThreshold())
                .isEqualTo(JSRuntimeOptions.DEFAULT_LOOP_COMPILATION_THRESHOLD);
    }

    /** An array can hold something else than the numbers that it had so far. */
    @Test
    public void testElements() {
        // This NaN looks like a hole in the storage of an array.
        JSValue list = context.eval("new Float64Array(new BigUint64Array(8).fill(0x7FFC0DEADBEEF001n).buffer)");
        String count = "(n, list) => { let s = 0; for (let i = 0; i < n; i++) { if (!(list[i & 7] > 0)) s += 'a'.length; } return s; }";
        ValueLoop plan = plan(context, count, 2, 3000, list);
        assertThat(plan.compiled).isNotNull();
        assertThat(plan.skip).isZero();
        assertStringWithJavet(
                """
                        const run = (list) => { let s = 0; for (let i = 0; i < 3000; i++) { s = (s * 3 + (list[i % 700 > 690 ? 1 : 0] - 1) * 'a'.length) | 0; } return s; };
                        [run([5, 6]), run([5, '7']), run([5, null]), run([5, , 3]), run([1.5, true]), run([5, { valueOf: () => 8 }]), run([5, [9]]), run([5]), run('56'),
                          run(new Float32Array([5, 0.1])), run(new Uint16Array([5])), run(Object.freeze([5, 6]))].join()
                        """,
                """
                        const run = (list) => { let s = 0; for (let i = 0; i < 3000; i++) { const [a, b] = list[i % 700 > 690 ? 1 : 0]; s = (s * 3 + (a - 1) * (b - 2) * 'a'.length) | 0; } return s; };
                        [run([[5, 6], [7, 8]]), run([[5, 6], ['7', '8']]), run([[5, 6], [7]]), run([[5, 6], [, 8]]), run([[5, 6], '78']), run([[5, 6], [null, true]])].join()
                        """,
                """
                        const run = (list, step) => { let s = 0; for (let i = 0; i < 3000; i++) { s = (s * 3 + (list[(i & 3) * step] - 1) * 'a'.length) | 0; } return s; };
                        [run([1, 2, 3, 4], 1), run([1, 2, 3, 4], 0.5), run([1, 2, 3, 4], -1), run([1, 2, 3, 4], 1e9), run([1, 2, 3, 4], NaN)].join()
                        """);
    }

    /** A script can use up its stack while a plan gets its code. That is worth no other error than the usual one. */
    @Test
    public void testEndOfTheStack() throws Exception {
        List<String> results = new ArrayList<>();
        int[] withoutCode = new int[1];
        for (int size = 200_000; size < 240_000; size += 9_777) {
            Thread thread = new Thread(null, () -> {
                try (JSRuntime runtime = createCompilingRuntime(0); JSContext context = runtime.createContext()) {
                    context.getVirtualMachine().codeRealm = null;
                    // Each level of the recursion runs a loop that has not run before.
                    results.add(context
                            .eval("""
                                    const list = ['x', [1, 2], 'yz', [3]], loops = [];
                                    for (let k = 0; k < 2000; k++) loops.push(new Function('n', 'a', 'let s = ' + k + '; for (let i = 0; i < n; i++) { s = (s + a[i & 3].length) | 0; } return s;'));
                                    const run = (level) => loops[level](600, list) + run(level + 1);
                                    let name = '';
                                    try { run(0); } catch (e) { name = e.name; }
                                    name
                                    """)
                            .toString());
                    JSArray loops = (JSArray) context.eval("loops");
                    int compiled = 0;
                    for (int i = 0; i < 2000; i++) {
                        ValueLoop plan = LoopPlans.find((JSBytecodeFunction) loops.get(i));
                        if (plan != null) {
                            compiled += plan.compiled != null ? 1 : 0;
                            withoutCode[0] += plan.compiled == null ? 1 : 0;
                        }
                    }
                    assertThat(compiled).isPositive();
                    // The next loop that has room for it gets its code again.
                    assertThat(plan((JSBytecodeFunction) loops.get(1999), 1, 600, context.eval("list")).compiled)
                            .isNotNull();
                } catch (Throwable e) {
                    results.add(e.toString());
                }
            }, "end of the stack", size);
            thread.start();
            thread.join();
        }
        assertThat(results).hasSize(5).containsOnly("RangeError");
        assertThat(withoutCode[0]).isPositive();
    }

    /** An iteration that the plan cannot finish must leave its variables alone. */
    @Test
    public void testFailedGuards() {
        assertStringWithJavet(
                """
                        const values = ['ab', [1, 2, 3], 'c', { length: 7 }, 'defg'];
                        let s = 0, last = 0;
                        for (let i = 0; i < 4000; i++) { last = values[i % 997 === 996 ? 3 : i & 1].length; s = (s * 3 + last) | 0; }
                        [s, last].join()
                        """,
                """
                        const list = [1, 2, 3, , 5, 'x', 7, 8];
                        let s = 0, x = 0;
                        for (let i = 0; i < 4000; i++) { x = list[i % 1013 > 1000 ? i & 7 : i & 1]; s = (s + (x === undefined ? 100 : +x || 9)) | 0; }
                        [s, x].join()
                        """,
                """
                        const list = [[1, 2], [3], [4, 5, 6], [, 7], [8, 'y']];
                        let s = '';
                        let t = 0;
                        for (let i = 0; i < 3000; i++) { const [a, b] = list[i % 701 > 690 ? i % 5 : 2]; t = (t + a * b) | 0; if (i % 701 > 690) s += a + ':' + b + ';'; }
                        [t, s].join()
                        """,
                """
                        const out = [];
                        let total = 0;
                        for (let i = 0; i < 3000; i++) {
                          const value = i % 503 === 502 ? 10n : i;
                          if (value === 10n) out.push(i); else total = (total + value) | 0;
                        }
                        [total, out.length].join()
                        """,
                """
                        let sum = 0, thrown = 0;
                        for (let i = 0; i < 3000; i++) { try { if (i % 700 === 699) null.x; sum = (sum + i) | 0; } catch (e) { thrown += e instanceof TypeError ? 1 : 0; } }
                        [sum, thrown].join()
                        """);
    }

    /** The generated method must use the column, including when a store reads the previous value. */
    @Test
    public void testFieldColumn() {
        JSArray list = (JSArray) context.eval("Array.from({ length: 5 }, (_, i) => ({ total: i }))");
        ValueLoop loop = plan(context, "(n, a) => { for (let i = 0; i < n; i++) a[i % 5].total += 0.25; }", 2, 5000,
                list);
        assertThat(loop.compiled.getClass().getDeclaredFields())
                .anyMatch(field -> field.getType() == FieldColumn.class);
        assertThat(((JSObject) list.get(4)).get("total")).isEqualTo(JSNumber.of(504));
    }

    /** Only committed stores reach the objects. The last bit of the mask is a valid element. */
    @Test
    public void testFieldColumnExits() {
        assertStringWithJavet("""
                const a = Array.from({length: 32}, () => ({score: 'untouched'}));
                for (let i = 0; i < 5000; i++) {
                  if (i & 1) a[(i * 3) & 31].score = (i - 4990) * 0;
                }
                a.map(o => Object.is(o.score, -0) ? '-0' : o.score).join()
                """, """
                const a = [{v: 1}, {v: 2}, {v: 3}, {v: 4}];
                function run(n, shift) {
                  for (let i = 0; i < n; i++) a[(i & 3) + (i >> shift)].v += 0.5;
                }
                run(5000, 20);
                let error;
                try { run(5000, 10); } catch (e) { error = e.name; }
                [error, ...a.map(o => o.v)].join()
                """, """
                const a = [{v: 1}, {v: 2}];
                function run(n, step) {
                  for (let i = 0; i < n; i++) a[(i & 1) * step].v = i / (i - 3000);
                }
                run(4000, 1);
                a[0.5] = {v: 0};
                run(3001, 0.5);
                [a[0].v, a[1].v, a[0.5].v].join()
                """);
    }

    /** A later batch can find aliases, a different layout, an accessor or a hole. */
    @Test
    public void testFieldColumnGuards() {
        assertStringWithJavet("""
                const a = [{v: 0}, {v: 1}, {v: 2}, {v: 3}];
                function run(n) { for (let i = 0; i < n; i++) a[i & 3].v++; }
                run(4000);
                a[1] = a[3];
                run(1001);
                a[1] = {v: 7};
                a[0] = {x: 4, v: 0.25};
                run(1003);
                [a[0].x, ...a.map(o => o.v)].join()
                """, """
                const a = [{v: 0}, {v: 1}];
                function run(n) { for (let i = 0; i < n; i++) a[i & 1].v = i; }
                run(4000);
                let total = 0;
                Object.defineProperty(a[1], 'v', { set(v) { total += a[0].v + v; } });
                run(503);
                a[1] = {v: 1};
                Object.freeze(a[0]);
                let error;
                try { run(500); } catch (e) { error = e.name; }
                [total, a[0].v, error].join()
                """, """
                const a = [{v: 1}, {v: 2}];
                function run(n) { for (let i = 0; i < n; i++) a[i & 1].v += i; }
                run(4000);
                delete a[1];
                Object.setPrototypeOf(a, {1: {v: 7}});
                run(1000);
                [a[0].v, a[1].v, Object.hasOwn(a, 1)].join()
                """, """
                const a = [{v: 1}, {v: 2}];
                function run(n) { for (let i = 0; i < n; i++) a[i & 1].v++; }
                run(4000);
                let conversions = 0;
                a[1].v = {valueOf() { conversions++; return a[0].v; }};
                run(501);
                [a[0].v, a[1].v, conversions].join()
                """, """
                const a = Array.from({length: 33}, () => ({v: 0}));
                for (let i = 0; i < 5000; i++) a[i % 33].v += i;
                a.map(o => o.v).join()
                """, """
                const a = [{v: 1, x: 1}, {v: 2, x: 2}];
                for (let i = 0; i < 4096; i++) {
                  const o = a[i & 1];
                  o.v = o.x + i;
                }
                a.map(o => o.v).join()
                """);
    }

    /** Revalidate every receiver. Even a failed check must not call a getter or run part of the loop twice. */
    @Test
    public void testIntegerFieldGuards() {
        assertStringWithJavet("""
                class Entry {
                  constructor(k) { this.k = k; }
                  read() { return this.k + 1; }
                }
                const a = [new Entry(1), new Entry(2)];
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; ++i) s = (s + a[i & 1].read()) | 0;
                  return s;
                }
                const result = [run(5000)];
                const original = Entry.prototype.read;
                Entry.prototype.read = function() { return this.k + 10; };
                result.push(run(501));
                Entry.prototype.read = original;
                a[1].read = function() { return -this.k; };
                result.push(run(503));
                result.join()
                """, """
                const a = [{x: 1}, {x: 2}];
                function run(n) {
                  let total = 0;
                  for (let i = 0; i < n; ++i) total += a[i & 1].x;
                  return total;
                }
                const r = [run(5000)];
                let reads = 0;
                Object.defineProperty(a[1], 'x', {get() { return ++reads; }});
                r.push(run(3000), reads);
                delete a[1];
                Object.setPrototypeOf(a, {1: {x: 7}});
                r.push(run(3000));
                a.length = 1;
                r.push(run(3000));
                r.join()
                """, """
                const a = [{x: 3, y: 1}, {x: 4, y: 2}];
                function run(n) {
                  let total = 0;
                  for (let i = 0; i < n; ++i) {
                    const {x, y} = a[i & 1];
                    total += x / y;
                  }
                  return total;
                }
                const r = [run(5000)];
                for (const y of [-0, 0.25, 2147483648, NaN, -2147483648]) {
                  a[1].y = y;
                  r.push(run(257));
                }
                r.join()
                """, """
                const a = [{x: 1}, {x: 2}];
                let calls = 0;
                Object.setPrototypeOf(a, {get 2() { return {x: ++calls}; }});
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += a[(i & 1) + (i >> 12)].x;
                  return s;
                }
                [run(4000), run(5000), calls].join()
                """, """
                const o = {x: 4}, a = [o, o];
                let s = 0;
                for (let i = 0; i < 5000; i++) {
                  s += a[i & 1].x;
                  o.x = i;
                }
                [s, o.x].join()
                """);
    }

    /** Check the generated representation as well as the results. Aliases are harmless for reads. */
    @Test
    public void testIntegerFields() {
        JSArray list = (JSArray) context.eval("""
                (() => {
                  class Item {
                    constructor(price, count) { this.price = price; this.count = count; }
                    cost() { return this.price * this.count; }
                  }
                  const item = new Item(9, 3);
                  return [item, new Item(-4, 2), item];
                })()
                """);
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("""
                (n, items) => {
                  let total = 0;
                  for (let i = 0; i < n; i++) total += items[i % 3].cost();
                  return total;
                }
                """);
        ValueLoop loop = plan(function, 3, 6000, list);
        assertThat(loop.compiled.getClass().getDeclaredFields())
                .anyMatch(field -> field.getType() == IntegerFields.class);
        assertThat(function.call(context, JSUndefined.INSTANCE, JSNumber.of(6000), list)).isEqualTo(JSNumber.of(92000));
        ((JSObject) list.get(2)).set("price", JSNumber.of(10));
        assertThat(function.call(context, JSUndefined.INSTANCE, JSNumber.of(6000), list))
                .isEqualTo(JSNumber.of(104000));
    }

    /** Sums that stay integers, leave the range of an int, or meet other numbers than integers. */
    @Test
    public void testIntegers() {
        assertStringWithJavet(
                """
                        const run = (s, x) => { for (let i = 0; i < 2000; i++) { s = (s + x + 'a'.length) | 0; } return s; };
                        [run(0, 1), run(2147483647, 1), run(-2147483648, -2147483648), run(0.5, 1), run(undefined, 1), run('5', 1), run(-0, 0),
                          run(0, 0.25), run(0, NaN), run(0, Infinity), run(0, 1e300), run(0, 4294967296.5), run(1e15, 3), run(null, true)].join()
                        """,
                """
                        const run = (a, b) => { let s = 0; for (let i = 0; i < 2000; i++) { s = (s - (a - b) + (i - a) - 'ab'.length) | 0; } return s; };
                        [run(3, 7), run(0.5, 0.25), run(2147483647, -2147483648), run(-2147483648, 2147483647), run(1e10, 1), run(NaN, 1)].join()
                        """,
                """
                        let a = 0, b = 0, c = 0, d = 0;
                        for (let i = -1500; i < 1500; i++) {
                          a = ((i * 31) ^ (i >> 3)) + 'x'.length;
                          b = (b + (i << 20) * 1000) | 0;
                          c = (c ^ (i & 255) * (i & 1023)) | 0;
                          d += (i | 1) * 'xy'.length;
                        }
                        [a, b, c, d].join()
                        """,
                """
                        const zeros = [];
                        for (let i = -600; i < 600; i++) { const p = i * 0, q = (i & 3) * -5, r = (i & 1) - (i & 1), t = 'x'.length; if (i % 300 === 0) zeros.push(1 / p, 1 / q, 1 / r, t); }
                        zeros.join()
                        """,
                """
                        const run = (m) => { let s = 0; for (let i = -1200; i < 1200; i++) { s = (s * 5 + i % m + 'a'.length) | 0; } return s; };
                        [run(7), run(-7), run(2.5), run(0), run(1), run(1e10), run(Infinity)].join()
                        """,
                """
                        const signs = [];
                        for (let i = -600; i < 600; i++) { const r = i % 3, t = 'x'.length; if (i % 299 === 0) signs.push(1 / r, t); }
                        signs.join()
                        """,
                """
                        let x = 1, y = 1, s = 0;
                        for (let i = 0; i < 3000; i++) { const t = x + y; x = y; y = t & 0xFFFFFF; s = (s + t + 'a'.length) | 0; }
                        [x, y, s].join()
                        """,
                """
                        let big = 1, s = 0;
                        for (let i = 0; i < 2000; i++) { big = big + big; if (big > 1e18) big = 1; s = (s + big + 'a'.length) | 0; }
                        [big, s].join()
                        """,
                """
                        let s = 0, less = 0;
                        const limits = [0, 1.5, -0, 2147483648, NaN];
                        for (let i = 0; i < 3000; i++) { const k = i & 7, l = limits[i % 5]; if (k < l) less++; if (k <= l) less += 2; if (k === l) less += 4; if (k - 4) s = (s + k) | 0; }
                        [s, less].join()
                        """);
    }

    /** Different shapes, functions and element kinds reach the same generated code. */
    @Test
    public void testKinds() {
        assertStringWithJavet(
                """
                        const run = (list, key) => { let s = ''; for (let i = 0; i < 1500; i++) { const v = list[i & 3][key]; s = (s + v).slice(-40); } return s; };
                        [run([{ a: 1 }, { b: 2, a: 'x' }, { a: null }, { get a() { return 5; } }], 'a'), run([[1, 2], ['p', 'q'], 'rs', new Uint8Array([8, 9])], 1),
                          run([{ 1: 'k' }, [0, , 2], '', [undefined, true]], 1)].join('|')
                        """,
                """
                        const run = (list) => { let s = 0; for (let i = 0; i < 1500; i++) { s = (s * 3 + list[i & 3] + list.length) | 0; } return s; };
                        [run([1, 2, 3, 4]), run([1.5, 2, NaN, 4]), run(new Float64Array([1, 2.5, -0, 1e9])), run(new Int8Array([-1, 2, 3, 4])),
                          run([1, '2', 3, 4]), run([1, , 3, 4]), run('1234'), run([1n, 2, 3, 4].map(Number))].join()
                        """,
                """
                        const run = (f, v) => { let s = ''; for (let i = 0; i < 1500; i++) { const r = f(v, i); s = (r + s).slice(0, 30); } return s; };
                        [run((v, i) => v + i, 1), run((v, i) => v + i, 'a'), run((v, i) => typeof v + (v ? 1 : 0), 0), run((v) => v ?? 'none', undefined), run((v, i) => v && i, 'x')].join('|')
                        """,
                """
                        const text = 'The quick brown fox';
                        let s = 0;
                        for (let i = 0; i < 3000; i++) { s = (s + text.charCodeAt(i & 15) + text.slice(i & 7, 12).length + parseInt('1' + (i & 7), 10) + (i * 0.37).toFixed(1).length) | 0; }
                        String(s)
                        """);
    }

    /** HotSpot does not compile a method with more than 8,000 bytes. A plan that needs one runs without it. */
    @Test
    public void testLargeBodies() {
        String add = "s = (s + words[i & 3].charCodeAt(0)) | 0; ";
        String function = "(s, words, i) => { " + add.repeat(11) + "return s; }";
        String small = "(n, words, add) => { let s = 0; for (let i = 0; i < n; i++) { s = add(s, words, i); } return s; }";
        String large = "(n, words, add) => { let s = 0; for (let i = 0; i < n; i++) { " + add.repeat(22)
                + "s = add(add(s, words, i), words, i); } return s; }";
        JSValue words = context.eval("['a', 'b', 'c', 'd']");
        assertThat(plan(context, small, 1, 3000, words, context.eval(function)).compiled).isNotNull();
        ValueLoop plan = plan(context, large, 1, 3000, words, context.eval(function));
        assertThat(plan.skip).isZero();
        assertThat(plan.compiled).isNull();
        assertThat(context.eval("(" + large + ")(3000, ['a', 'b', 'c', 'd'], " + function + ")"))
                .hasToString(Integer.toString(750 * 44 * ('a' + 'b' + 'c' + 'd')));
    }

    /** After a while, a batch is longer than a poll interval. It has to end where the loop does, and to be paid for. */
    @Test
    public void testLongBatches() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = [], a = Array.from({ length: 5000 }, (_, i) => i), q = [0, 0, 0, 0, 0, 0, 0, 0], o = { n: 0 };
                          const loops = [
                            (n) => { let s = 0; for (let i = 0; i < n; i++) s = (s + i) | 0; return s; },
                            (n) => { let s = 0; for (let i = 0; i < n; i++) s += a[i & 4095]; return s; },
                            (n) => { let s = 0.5; for (let i = n; i > 0; i--) s += i & 7; return s; },
                            (n) => { for (let i = 0; i < n; i++) q[i & 7] = i; return q.join(); },
                            (n) => { let c = 0; for (let i = 0; i < n; i++) { if (i % 3 === 0) c++; o.n = c; } return c + o.n; },
                            (n) => { let i = 0, s = 0; while (i < n) { s = (s ^ i) | 0; q[s & 7] = i; i += 2; } return s + q.join(); },
                            (n) => { let s = 0; for (let i = 0; i < n; i++) { if (i === n - 700) break; s = (s + 'abc'.length * i) | 0; } return s; },
                            (n) => { let s = 0; for (let i = 0; i < n; i++) { if (i % 1500 === 1400) { s += Number(new Date(i)); continue; } s += i; } return s; },
                            (n) => { let x = 1, y = 2; for (let i = 0; i < n; i++) [x, y] = [y, x + (i & 1)]; return x + ':' + y; },
                            (n) => { let s = 0; for (let k = 0; k * 1000 < n; k++) for (const v of a) s = (s + v) | 0; return s; },
                            (n) => { let s = 2 ** 51 - 5; for (let i = 0; i < n; i++) s += 2147483647; return s; },
                            (n) => { let s = 0; for (let i = 0; i < n; i++) s = (s + (() => i)()) | 0; return s; }];
                          for (const loop of loops) {
                            loop(600000);
                            for (const n of [0, 1, 255, 256, 257, 1023, 1024, 1025, 1279, 1280, 1281, 2047, 2049, 5001, 70001]) log.push(loop(n));
                          }
                          return log.join('|');
                        })()""");
    }

    @Test
    public void testLongBatchesOweAsMuch() {
        for (String source : new String[]{
                "(n) => { let s = 0; for (let i = 0; i < n; i++) s = (s + i) | 0; return s; }",
                "(n) => { const q = [1, 2]; for (let i = 0; i < n; i++) q[i & 1] = i; return q[0]; }",
                "(n) => { let s = 0; for (let i = 0; i < n; i++) s += 'abc'.slice(i & 1).length; return s; }",
                "(n) => { let s = 0, i = 0; while (i < n) { s += i & 3; i += 1; } return s; }"}) {
            int[] owed = new int[2];
            for (int mode = 0; mode < 2; mode++) {
                try (JSRuntime runtime = createCompilingRuntime(mode - 1);
                        JSContext context = runtime.createContext()) {
                    JSFunction loop = (JSFunction) context.eval(source);
                    loop.call(context, JSUndefined.INSTANCE, JSNumber.of(600_000));
                    VirtualMachine virtualMachine = context.getVirtualMachine();
                    virtualMachine.interruptCounter = 60_000;
                    loop.call(context, JSUndefined.INSTANCE, JSNumber.of(10_240));
                    owed[mode] = 60_000 - virtualMachine.interruptCounter;
                }
            }
            assertThat(owed[1]).as(source).isCloseTo(owed[0], within(600));
            assertThat(owed[1]).as(source).isGreaterThan(10_000);
        }
    }

    @Test
    public void testMembers() throws Exception {
        assertThat(JvmMembers.assertMembers(StringRun.class)).containsExactlyInAnyOrder("SIZE", "FINISH");
        List<String> checked = JvmMembers.assertMembers(LoopCompiler.class);
        assertThat(checked).contains("ELEMENT", "INTERRUPT_COUNTER", "CONTEXT").hasSizeGreaterThan(50);
        assertThat(JvmMembers.assertMembers(PropertySites.class)).contains("INHERITS", "READ").hasSize(5);
    }

    /** Code that expects integers gives way to another one if a variable keeps holding something else. */
    @Test
    public void testMismatches() {
        String source = "(n, s) => { for (let i = 0; i < n; i++) { if (i > 1e6) { s = (s + 'a'.length) | 0; } } return s; }";
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
        ValueLoop plan = plan(function, 1, 2000, JSNumber.of(0.5));
        CompiledLoop first = plan.compiled;
        assertThat(first).isNotNull();
        assertThat(plan(function, 1, 20_000, JSNumber.of(5)).compiled).isSameAs(first);
        CompiledLoop second = plan(function, 1, 20_000, JSNumber.of(0.5)).compiled;
        assertThat(second).isNotNull().isNotSameAs(first);
        assertThat(plan(function, 3, 20_000, JSNumber.of(0.5)).compiled).isSameAs(second);
        assertStringWithJavet(
                """
                        const run = (n, s) => { for (let i = 0; i < n; i++) { if (i > 1e6) { s = (s + 'a'.length) | 0; } } return s; };
                        [run(20000, 0.5), run(20000, -0), run(20000, 7), run(20000, 1e10), run(20000, NaN)].map((v) => Object.is(v, -0) ? '-0' : v).join()
                        """,
                """
                        const run = (s) => { for (let i = 0; i < 600; i++) { s = (s + 'a'.length) | 0; } return s; };
                        const all = [];
                        for (let k = 0; k < 40; k++) all.push(run(k + 0.5));
                        all.join()
                        """);
    }

    /** Integers have no negative zero, so an operation that can give one needs doubles. */
    @Test
    public void testNegativeZeros() {
        assertStringWithJavet(
                """
                        const run = (n, k) => { let s = 0; for (let i = -n; i < n; i++) { s = (s * 3 + (1 / ((i & 3) * k) < 0 ? 'a'.length : 0)) | 0; } return s; };
                        const five = (n) => { let s = 0; for (let i = -n; i < n; i++) { s = (s * 3 + (1 / ((i & 3) * -5) < 0 ? 'a'.length : 0)) | 0; } return s; };
                        const none = (n) => { let s = 0; for (let i = -n; i < n; i++) { s = (s * 3 + (1 / (i * 0) < 0 ? 'a'.length : 0)) | 0; } return s; };
                        const both = (n) => { let s = 0; for (let i = -n; i < n; i++) { s = (s * 3 + (1 / ((i | 0) * (i >> 9)) < 0 ? 'a'.length : 0)) | 0; } return s; };
                        [run(1500, -5), run(1500, 5), run(1500, 0), five(1500), none(1500), both(1500)].join()
                        """,
                """
                        const run = (n, m) => { let s = 0; for (let i = -n; i < n; i++) { s = (s * 3 + (1 / (i % m) < 0 ? 'a'.length : 0)) | 0; } return s; };
                        [run(1500, 3), run(1500, -3), run(1500, 1), run(1500, 2.5), run(1500, 0)].join()
                        """,
                """
                        const keep = (n, s) => { for (let i = 0; i < n; i++) { if (i > 1e6) s = (s + 'a'.length) | 0; } return s; };
                        [Object.is(keep(5000, -0), -0), Object.is(keep(5000, 0), 0), keep(5000, 7)].join()
                        """);
    }

    /** Where some numbers have a fraction, the code is generated once more, without integers, and then stays. */
    @Test
    public void testNumbersWithFractions() {
        JSObject values = (JSObject) context
                .eval("Array.from({ length: 20000 }, (_, i) => i % 25 === 24 ? i + 0.5 : i % 9)");
        for (String source : new String[]{
                "(a) => { let s = 0; for (let i = 0; i < a.length; i++) s += a[i]; return s; }",
                "(a, n) => { let s = 0; for (let i = 0; i < n; i++) s += a[i]; return s; }",
                "(a) => { let s = 0; for (const v of a) s += v; return s; }"}) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(source);
            JSValue sum = loop.call(context, JSUndefined.INSTANCE, values, JSNumber.of(20_000));
            CompiledLoop compiled = null;
            for (int i = 1; i <= 60; i++) {
                assertThat(loop.call(context, JSUndefined.INSTANCE, values, JSNumber.of(20_000))).isEqualTo(sum);
                compiled = i == 30 ? LoopPlans.find(loop).compiled : compiled;
            }
            assertThat(compiled).as(source).isNotNull();
            assertThat(LoopPlans.find(loop).compiled).as(source).isSameAs(compiled);
        }
    }

    /** A numeric argument can stay in its register even when the method has a different name. */
    @Test
    public void testNumericStores() {
        disableCompiledFunctions();
        JSArray array = (JSArray) context.eval("Object.assign([], { add: Array.prototype.push })");
        ValueLoop loop = plan(context, "(n, a) => { for (let i = 0; i < n; i++) a.add(i * 0.5); }", 3, 3001, array);
        assertThat(loop.compiled).isNotNull();
        assertThat(loop.steps).anyMatch(step -> step.opcode() == GeneralValueLoop.PUT_ITEM && step.unboxed());
        assertThat(loop.compiled.getClass().getDeclaredFields())
                .anyMatch(field -> field.getType() == JSNativeCallback.PreparedStore.class);
        assertThat(array.getLength()).isEqualTo(9003);
        assertNumberValue(array.get(9002), 1500);
        assertNumberValue(array.get(3002), 0.5);

        assertStringWithJavet("""
                function run(a) {
                  for (let i = 0; i < 4099; i++) a.push(i * -0.5);
                  return [a.length, a[1], a[3000], a[4098], 1 / a[0]].join();
                }
                const borrowed = { length: 0, push: Array.prototype.push };
                let calls = 0;
                const proto = Object.create(Array.prototype);
                Object.defineProperty(proto, 3000, { set(v) { calls++; } });
                const inherited = Object.setPrototypeOf([], proto);
                [run([]), run(['text']), run(borrowed), run(inherited), calls, run([])].join('|')
                """, """
                const out = [], state = { last: -1 };
                for (let i = 0; i < 4001; i++) {
                  if (i & 1) out.push(i + 0.25);
                  state.last = i;
                }
                [out.length, out[0], out[1999], state.last].join()
                """);
    }

    /** What one path has found out about an object does not hold for another path. */
    @Test
    public void testPaths() {
        assertStringWithJavet(
                """
                        const run = (list) => { let s = 0; for (let i = 0; i < 3000; i++) { const p = list[i % 500 === 499 ? 1 : 0]; if (i % 500 !== 499) { const [a] = p; s = (s + a) | 0; } const [b] = p; s = (s * 3 + b) | 0; } return s; };
                        [run([[1, 2], new Set([7])]), run([[1, 2], [3]]), run([[5], { [Symbol.iterator]: () => [9][Symbol.iterator]() }])].join()
                        """,
                """
                        const a = new Map([[1, 5]]), b = new Map([[1, 7]]);
                        b.get = Map.prototype.has;
                        const run = (list) => { let s = 0; for (let i = 0; i < 3000; i++) { s = (s * 3 + (list[i & 1].get(1) === true ? 100 : 1)) | 0; } return s; };
                        [run([a, b]), run([b, a]), run([a, a])].join()
                        """,
                """
                        const run = (list) => { let s = ''; for (let i = 0; i < 1500; i++) { s = (list[i & 3].toString() + s).slice(0, 25); } return s; };
                        [run(['ab', 5, 'c', 1.5]), run(['ab', [1, 2], true, 'd'])].join('|')
                        """);
    }

    /** A prepared slot belongs to one receiver and one batch, even when receivers share a layout. */
    @Test
    public void testPreparedStores() {
        disableCompiledFunctions();
        JSArray array = (JSArray) context.eval("[1, 2, 3]");
        JSValue item = context.eval("({ x: 42 })");
        ValueLoop loop = plan(context, "(n, a, item) => { for (let i = 0; i < n; i++) a.push(item); }", 2, 3001, array,
                item);
        assertThat(loop.compiled.getClass().getDeclaredFields())
                .anyMatch(field -> field.getType() == JSNativeCallback.PreparedStore.class);
        assertThat(array.getLength()).isEqualTo(6005);
        assertNumberValue(array.get(2), 3);
        assertThat(array.get(3)).isSameAs(item);
        assertThat(array.get(6004)).isSameAs(item);

        assertStringWithJavet("""
                const a = [], b = [], p = Object.create(Array.prototype);
                let calls = 0;
                Object.defineProperty(p, 0, { set(v) { calls += v; } });
                Object.setPrototypeOf(b, p);
                function run(first, second) {
                  for (let i = 0; i < 5003; i++) {
                    const target = i === 3701 ? second : first;
                    target.push(i);
                  }
                }
                run([], []);
                run(a, b);
                [a.length, a[3701], a[5001], b.length, Object.hasOwn(b, 0), calls].join()
                """, """
                const a = [], b = [];
                function run() {
                  for (let i = 0; i < 5000; i++) (i & 1 ? a : b).push(i);
                }
                run();
                const out = [a.length, b.length, a[2499], b[2499]];
                a.push = function(v) { this.last = v; };
                run();
                out.concat(a.last, a.length, b.length, b[4999]).join()
                """, """
                const a = [], b = Object.preventExtensions([]);
                function run(x, y) {
                  for (let i = 0; i < 4097; i++) (i < 3799 ? x : y).push('value');
                }
                run([], []);
                let error;
                try { run(a, b); } catch (e) { error = e.name; }
                [a.length, a[3798], b.length, error].join()
                """, """
                const a = [];
                function run() {
                  for (let i = 0; i < 6000; i++) a.push(i);
                }
                run();
                a.length = 4294967294;
                let error;
                try { run(); } catch (e) { error = e.name; }
                [error, a.length, a[0], a[4294967294], a[4294967295]].join()
                """);
    }

    /** The stores of an iteration depend on the way that it takes, and take place in their order. */
    @Test
    public void testStores() {
        assertStringWithJavet("""
                const o = { x: 0, y: 0, z: 0 }, a = [0, 0, 0, 0], log = [];
                for (let i = 0; i < 3000; i++) {
                  if (i & 1) o.x = i;
                  if (i & 2) { a[i & 3] = o.x; o.y += 1; } else if (i & 4) o.z = 'z' + i;
                  a[(i >> 2) & 3] = i * 0.5;
                  if (i % 1000 === 999) log.push(JSON.stringify(o), a.join('/'));
                }
                log.join('|')
                """, """
                const m = new Map(), u = new Set(), p = [];
                for (let i = 0; i < 3000; i++) {
                  m.set(i % 5, (m.get(i % 5) || 0) + i);
                  if (i % 3 === 0) u.add(i % 11);
                  if (i % 7 === 0) p.push({ i, twice: [i, i * 2] });
                }
                [[...m], [...u], p.length, JSON.stringify(p[400])].join('|')
                """,
                """
                        const rows = Array.from({ length: 8 }, (_, i) => ({ n: i, tags: [i] }));
                        for (let i = 0; i < 3000; i++) { const r = rows[i & 7]; r.n = (r.n * 3 + i) | 0; r.tags = [r.n, r.tags[0]]; }
                        JSON.stringify(rows)
                        """);
    }

    /** A failed conversion or a length overflow has to resume at the same iteration. */
    @Test
    public void testStringLengthGuards() {
        assertStringWithJavet("""
                const log = [];
                const obj = { [Symbol.toPrimitive](hint) { log.push(hint); return '🙂'; } };
                const parts = ['a', obj, Symbol()];
                for (let k = 1; k <= 2; k++) {
                  let s = 0, i = 0;
                  try {
                    for (; i < 5000; i++) {
                      const p = parts[i === 4071 ? k : 0];
                      s += (`a${p}${i}`).length + ('a' + p + i).length;
                    }
                  } catch (e) { log.push(e.name); }
                  log.push(i, s);
                }
                log.join()
                """, """
                let big = 'x'.repeat(1024);
                for (let j = 0; j < 18; j++) big += big;
                const parts = ['a', big];
                let i = 0, s = 0, error;
                try {
                  for (; i < 5000; i++) {
                    const p = parts[i === 3997 ? 1 : 0];
                    s += ('(' + p + p + ')').length;
                  }
                } catch (e) { error = e.name; }
                [i, s, error].join()
                """);
    }

    @Test
    public void testStringLengths() {
        ValueLoop loop = plan(context,
                "(n) => { let s = 0; for (let i = 0; i < n; i++) s += ((i + 'π') + ('🙂' + (i >> 2))).length; return s; }",
                2, 5000);
        assertThat(loop.compiled.getClass().getDeclaredFields())
                .noneMatch(field -> field.getType() == JSNativeCallback.Pure.class);
        assertIntegerWithJavet("""
                let s = 0;
                for (let i = -5000; i < 5000; i++) {
                  const part = 'λ' + i;
                  s += part.length + (part + part).length + `🙂${i / 8}!${i >>> 0}`.length;
                }
                s
                """, """
                const parts = [null, 2, 1.25, true, 'λ', undefined, false, '🙂'];
                let s = 0;
                for (let i = 0; i < 7000; i++) s += ('[' + parts[i & 7] + i + ']').length;
                s
                """);
        assertStringWithJavet("""
                let s = 0, last;
                const saved = [];
                for (let i = 0; i < 7000; i++) {
                  const text = 'p' + i;
                  const t = i & 1 ? text + 'q' : 'r' + i;
                  s += t.length + (text + '!').length;
                  if (i % 601 === 0) saved.push(t);
                  last = text;
                }
                [last, s, saved].join('|')
                """);
    }

    @Test
    public void testStringRangeGuards() {
        assertStringWithJavet("""
                const run = text => {
                  let s = 0;
                  for (let i = 0; i < 5000; i++) s += text.slice(-5, 7 - (i & 1)).charCodeAt(1);
                  return s;
                };
                const {slice, charCodeAt} = String.prototype;
                const results = [run('abcdefgh')];
                try {
                  String.prototype.slice = String.prototype.substring;
                  results.push(run('abcdefgh'));
                  String.prototype.slice = slice;
                  String.prototype.charCodeAt = function (k) { return this.length + k; };
                  results.push(run('abcdefgh'));
                  String.prototype.charCodeAt = charCodeAt;
                  results.push(run({slice() { return 'xy'; }}));
                } finally {
                  String.prototype.slice = slice;
                  String.prototype.charCodeAt = charCodeAt;
                }
                results.join()
                """, """
                const saved = [];
                let s = 0, last;
                for (let i = 0; i < 5000; i++) {
                  const part = 'abcdefgh'.slice(i & 3, 6);
                  s += part.length + part.charCodeAt(1);
                  if ((i & 511) === 0) saved.push(part);
                  last = i & 1 ? part : part.substring(1);
                }
                [s, last, saved].join('|')
                """, """
                let s = 0;
                try {
                  String.prototype[4] = 'Z';
                  for (let i = 0; i < 5000; i++) {
                    const t = 'abcdefgh'.slice(i & 1, 4);
                    s += t[i === 4512 ? 4 : 1].charCodeAt(0);
                  }
                } finally { delete String.prototype[4]; }
                String(s)
                """);
    }

    @Test
    public void testStringRanges() {
        ValueLoop loop = plan(context,
                "(n, text) => { let s = 0; for (let i = 0; i < n; i++) s += text.substring(i & 3, 7).slice(-3).charCodeAt(i & 1); return s; }",
                2, 5000, new JSString("abcdefgh"));
        assertThat(loop.compiled.getClass().getDeclaredFields())
                .anyMatch(field -> field.getType() == StringPrototype.Range.class);
        assertIntegerWithJavet("""
                let sum = 0;
                const text = 'a🙂bπ🚀cd'.repeat(60);
                for (let i = 0; i < 7000; i++) {
                  const t = text.substring(22, i & 7).slice(1, -2).substr(-9, 8);
                  sum += t.length + t.at(-2).charCodeAt() + t[i & 7].charCodeAt(0) + t.codePointAt(7);
                }
                sum
                """, """
                let s = 0;
                for (let i = 0; i < 5000; i++) {
                  const t = 'a🙂b'.slice(1, 2 + (i & 1));
                  s += t.codePointAt(0) + t.charAt(1).length + (t.charCodeAt(1) | 0);
                }
                s
                """, """
                let s = 0;
                for (let i = 0; i < 5000; i++) {
                  const t = 'abcdef'.slice(i % 7 - 2.5);
                  s += t.slice().length + t.substring(4294967297, -Infinity).length
                     + t.slice(-Infinity, NaN).length + t.substr(-3, i % 4 - 1).length;
                }
                s
                """);
    }

    /** A failed guard publishes the string at the previous back edge. Conversions still run in script order. */
    @Test
    public void testStringRunGuards() {
        assertStringWithJavet("""
                function run(s, part) {
                  for (let i = 0; i < 3031; i++) s += part;
                  return s;
                }
                let calls = 0;
                const obj = {toString() { calls++; return 'x'; }};
                [run('', 'a'), run(3, 'b'), run('', 1), run('x', obj), calls, run('', '')].join('|')
                """, """
                let text = 'start', total = 0;
                try {
                  for (let i = 0; i < 7000; i++) {
                    text += 'yz';
                    if (i === 3761) throw Error();
                    total += text.length;
                  }
                } catch (e) {}
                [text, total].join('|')
                """, """
                const part = 'x'.repeat(131072);
                let text = '', i = 0, error;
                try {
                  for (; i < 5000; i++) text += part;
                } catch (e) { error = e.name; }
                [error, i, text.length].join()
                """);
    }

    /** Both directions can keep the string in locals. A consumer of its characters still needs the actual string. */
    @Test
    public void testStringRuns() {
        ValueLoop append = plan(context,
                "(n, part) => { let s = 'start'; for (let i = 0; i < n; i++) s += part; return s; }", 2, 5000,
                new JSString("abc"));
        ValueLoop prepend = plan(context,
                "(n) => { let s = 'end'; for (let i = 0; i < n; i++) s = 'x' + s; return s; }", 2, 5000);
        for (ValueLoop loop : List.of(append, prepend)) {
            assertThat(loop.compiled.getClass().getDeclaredFields())
                    .noneMatch(field -> field.getType() == JSNativeCallback.Pure.class);
        }
        assertStringWithJavet("""
                function build(n, part, reset) {
                  let text = 'initial', count = 0, last = '';
                  for (let i = 0; i < n; i++) {
                    if (i % 173 === 15) text = reset;
                    last = text;
                    if ((i & 3) !== 1) text += part;
                    count += last.length + text.length;
                  }
                  return [last, text, count].join('|');
                }
                [build(9007, '🙂', 'λ'), build(3041, '', 'new'), build(5143, 'xyz', '')].join('/')
                """, """
                function build(n, part) {
                  let text = 'end';
                  for (let i = 0; i < n; i++) text = part + text;
                  return text;
                }
                [build(4103, 'π!'), build(1203, ''), build(2011, '🙂')].join('|')
                """, """
                let s = 'start', seen = [];
                for (let i = 0; i < 4307; i++) {
                  s += 'λ';
                  if (i % 317 === 0) seen.push(s);
                }
                seen.join('|')
                """);
    }

    /**
     * @param threshold
     *            0 to run all iterations in generated code after the first batch of a plan. With 1, that code runs the
     *            first iterations of each batch and the steps of the plan run the others, as before HotSpot has
     *            compiled it.
     */
    private static JSRuntime createCompilingRuntime(long threshold) {
        return new JSRuntime(new JSRuntimeOptions().setModuleLoader(new JSFileSystemModuleLoader())
                .setTemporalEnabled(true).setLoopCompilationThreshold(threshold));
    }

    /** The plan of the first counted loop in a function after calls with a number of iterations each. */
    private static ValueLoop plan(JSBytecodeFunction function, int calls, int iterations, JSValue... arguments) {
        JSValue[] values = new JSValue[arguments.length + 1];
        values[0] = JSNumber.of(iterations);
        System.arraycopy(arguments, 0, values, 1, arguments.length);
        for (int i = 0; i < calls; i++) {
            function.call(function.getHomeContext(), JSUndefined.INSTANCE, values);
        }
        return LoopPlans.find(function);
    }

    private static ValueLoop plan(JSContext context, String source, int calls, int iterations, JSValue... arguments) {
        return plan((JSBytecodeFunction) context.eval("(" + source + ")"), calls, iterations, arguments);
    }

    static final class Arithmetic extends ArithmeticLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Calls extends CallLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    /** The loop tests of the plans, with all of their plans in generated code. */
    static final class Closures extends ClosureLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Constructors extends ConstructorLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Copies extends CopyLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Fields extends FieldLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Indexed extends IndexedLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class InlinedFunctions extends InlinedFunctionTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Iterations extends IterationLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class LoopForms extends LoopFormTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class NumberFunctions extends NumberFunctionLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Numbers extends NumericLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Objects extends ObjectLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class OuterVariables extends OuterVariableLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Predicates extends IndexedPredicateTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class RandomNumbers extends RandomNumberLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class RegExps extends RegExpLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Strings extends StringLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class Values extends ValueLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(0);
        }
    }

    static final class WarmUpOfBoundFunctions extends BoundFunctionLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    static final class WarmUpOfCollections extends CollectionLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    static final class WarmUpOfCopies extends CopyLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    static final class WarmUpOfElements extends ElementLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    static final class WarmUpOfIndexed extends IndexedLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    /** The same with generated code for a part of each batch. */
    static final class WarmUpOfIterations extends IterationLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    static final class WarmUpOfLoopForms extends LoopFormTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    static final class WarmUpOfNumberMethods extends NumberMethodLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    static final class WarmUpOfNumbers extends NumericLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    static final class WarmUpOfObjects extends ObjectLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }

    static final class WarmUpOfValues extends ValueLoopTest {
        @Override
        protected JSRuntime createRuntime() {
            return createCompilingRuntime(1);
        }
    }
}
