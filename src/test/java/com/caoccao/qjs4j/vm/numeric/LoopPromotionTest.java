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

package com.caoccao.qjs4j.vm.numeric;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.loop.LoopPlans;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Loops that begin with a numeric plan and go on in generated code. All of them do so at once here, unless noted. */
public class LoopPromotionTest extends BaseJavetTest {
    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }

    private ValueLoop run(String source, int calls, int iterations, String... arguments) {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
        JSValue[] values = new JSValue[arguments.length + 1];
        values[0] = JSNumber.of(iterations);
        for (int i = 0; i < arguments.length; i++) {
            values[i + 1] = context.eval("(" + arguments[i] + ")");
        }
        for (int i = 0; i < calls; i++) {
            assertThat(function.call(context, JSUndefined.INSTANCE, values)).isInstanceOf(JSNumber.class);
        }
        return LoopPlans.find(function);
    }

    /** The array that a loop reads or writes can be of another kind in the next call, or from some iteration on. */
    @Test
    public void testArrayKinds() {
        assertStringWithJavet(
                """
                        const run = (a, n) => { let s = 0; for (let i = 0; i < n; i++) { const v = a[i & 7]; if (typeof v === 'number') s = (s + v) | 0; else s = (s * 3 + 1) | 0; } return s; };
                        const kinds = [[1, 2, 3, 4, 5, 6, 7, 8], [1.5, 2, -3, 4e9, 5, 6, 7, 8], [1, 2, , 4, 5, 6, 7, 8], [1, 2, 3], ['a', 2, null, 4, undefined, 6, {}, 8], new Uint8Array(8).fill(200),
                          new Int8Array(8).fill(200), new Float32Array([0.1, 2, 3]), new Float64Array(new BigUint64Array(8).fill(0x7FFC0DEADBEEF001n).buffer), new BigInt64Array(8), 'text', { 1: 5 }];
                        [...kinds, ...kinds].map((a) => run(a, 3000)).join()
                        """,
                """
                        const run = (a, b, n) => { let s = 0; for (let i = 0; i < n; i++) { const x = i > 1500 ? b : a; x[i & 7] = i; s++; } return s; };
                        const show = (x) => Array.from(x, String).join();
                        [[1, 2, 3, 4, 5, 6, 7, 8], [1, 'x'], new Uint8Array(8), new Float64Array(5), new Uint8ClampedArray(8), Object.freeze([1, 2, 3, 4, 5, 6, 7, 8]), new BigInt64Array(8)].map((b) => {
                          const a = new Int16Array(8);
                          let r;
                          try { r = run(a, a, 3000) + run(a, b, 3000); } catch (e) { r = e.name; }
                          return [r, show(a), show(b)].join(':');
                        }).join('|')
                        """,
                """
                        const run = (a, vs, n) => { let last; for (let i = 0; i < n; i++) { const v = vs[i & 3]; last = v; a[i & 7] = v; } return typeof last; };
                        let calls = 0;
                        [[1, 2, 3, 4], [1, '2', null, undefined], [true, 0.5, NaN, -0], [1, { valueOf() { calls++; return 9; } }, 3, 4], [1, 2n, 3, 4]].map((vs) => {
                          const a = new Uint8Array(8), f = new Float64Array(8), plain = [];
                          let r;
                          try { r = run(a, vs, 2000) + run(f, vs, 2000) + run(plain, vs, 2000); } catch (e) { r = e.name; }
                          return [r, a.join(), f.join(), plain.map(String).join(), calls].join(':');
                        }).join('|')
                        """);
    }

    /**
     * Generated code that leaves an iteration to the interpreter in every batch has the right results, too. It is only
     * of no use.
     */
    @Test
    public void testCompletedBatches() {
        String[][] cases = {{"(n) => { let s = 0; for (let i = 0; i < n; i++) s = (s + i) | 0; return s; }"}, {
                "(n, a) => { let s = 0; for (let i = 0; i < n; i++) { s = (s + a[(i + 1) & 7]) | 0; a[i & 7] = i; } return s; }",
                "new Uint8Array(8)"},
                {"(n, a, b) => { let s = 0; for (let i = 0; i < n; i++) { a[i & 7] = i; s = (s + b[i & 7]) | 0; } return s; }",
                        "new Uint8Array(8)", "new Uint8Array(8)"},
                {"(n, m) => { let s = 0; for (let i = 0; i < n; i++) { m[i & 7][0] += 1; m[i & 7][1] += 2; s++; } return s; }",
                        "Array.from({ length: 8 }, () => [0, 0])"},
                {"(n, a, b) => { let s = 0; for (let i = 0; i < n; i++) { a[0] = i; s = (s + b[1]) | 0; b[2] = s; } return s; }",
                        "[1, 2, 3]", "[1, 2, 3]"},
                {"(n) => { let s = 0; for (let i = 0; i < n; i++) s += Math.floor(i / 3) + new Date(i).getTime(); return s; }"},
                {"(n) => { let s = 0; for (let i = 0; i < n; i++) s += Math.abs(i) + (i * 2).toString().length; return s; }"},
                {"(n, m, w) => { let s = 0; for (let i = 0; i < n; i++) s += m.get(w[i & 1]) + w[i & 1].indexOf('b') + Math.sqrt(i); return s; }",
                        "new Map([['a', 1], ['b', 2]])", "['a', 'b']"},
                {"(n, o) => { let s = 0; for (let i = 0; i < n; i++) s = (s + o[i & 3].m() + o[i & 3].k) | 0; return s; }",
                        "(() => { const p = { k: 1, m() { return this.v; } }; return [1, 2, 3, 4].map((v) => Object.assign(Object.create(p), { v })); })()"},
                {"(n, o) => { let s = 0; for (let i = 0; i < n; i++) { o[i & 3].v = i; s = (s + o[i & 3].w) | 0; } return s; }",
                        "[{ v: 1, w: 2 }, { a: 0, v: 1, w: 2 }, { v: 1, w: 2 }, { b: 0, v: 1, w: 2 }]"},
                {"(n, a) => { let s = 0; for (let i = 0; i < n; i++) { a.push(i); s++; } return s; }", "[]"}};
        VirtualMachine virtualMachine = context.getVirtualMachine();
        for (String[] testCase : cases) {
            JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + testCase[0] + ")");
            JSValue[] values = new JSValue[testCase.length];
            for (int i = 1; i < values.length; i++) {
                values[i] = context.eval("(" + testCase[i] + ")");
            }
            values[0] = JSNumber.of(1000);
            for (int i = 0; i < 3; i++) {
                assertThat(function.call(context, JSUndefined.INSTANCE, values)).isInstanceOf(JSNumber.class);
            }
            ValueLoop plan = LoopPlans.find(function);
            assertThat(plan).as(testCase[0]).isNotNull();
            assertThat(plan.compiled).as(testCase[0]).isNotNull();
            values[0] = JSNumber.of(10_000);
            StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, values, values.length, null, null, 0);
            frame.activate(virtualMachine, null, 0, 0, false);
            Arrays.fill(frame.locals, values.length, frame.locals.length, JSNumber.of(0));
            int saved = virtualMachine.interruptCounter;
            try {
                virtualMachine.interruptCounter = 100_000;
                for (int i = 0; i < 3; i++) {
                    assertThat(plan.executeCompiled(frame, 0, Interpreter.BACKWARD_JUMPS_PER_POLL)).as(testCase[0])
                            .isEqualTo(Interpreter.BACKWARD_JUMPS_PER_POLL);
                }
            } finally {
                virtualMachine.interruptCounter = saved;
            }
        }
    }

    /** An element of a typed array is what the array has made of the stored number. */
    @Test
    public void testConvertedElements() {
        assertStringWithJavet(
                """
                        const run = (a, n) => { let s = 0; for (let i = 0; i < n; i++) { a[i] = i; s += a[i]; } return s; };
                        [[], new Uint8Array(3000), new Int16Array(2000), [1, 2, 3], new Float32Array(3000)].map((a) => [run(a, 3000), run(a, 3000)].join(':')).join()
                        """,
                """
                        const f = new Float32Array(1), c = new Uint8ClampedArray(2), list = [0];
                        const fround = (f, n) => { let t = 0; for (let i = 0; i < n; i++) { f[0] = i + 0.1; t += f[0]; } return t; };
                        const clamp = (c, n) => { let t = 0; for (let i = 0; i < n; i++) { c[1] = i & 127; c[1] += 100; c[1] += 100.5; t += c[1]; } return t; };
                        [fround(f, 3000), fround(list, 3000), clamp(c, 3000), clamp(list, 3000)].join()
                        """,
                """
                        const run = (a, b, n) => { let h = 0; for (let i = 0; i < n; i++) { a[0] = i * 1.5; h = (h * 3 + b[1]) | 0; } return h; };
                        const buffer = new ArrayBuffer(64), f = new Float64Array(buffer), log = [];
                        for (const b of [new Uint32Array(buffer), new Uint8Array(buffer, 1), new Uint16Array(buffer), f, [1, 2, 3], new Uint32Array(16)]) log.push(run(f, b, 2000), run(b, f, 2000), run(b, b, 2000));
                        log.join()
                        """,
                """
                        const total = (rows, n) => { let s = 0; for (let i = 0; i < n; i++) s += rows[i][0]; return s; };
                        const rows = Array(299).fill(new Float64Array([1])), log = [];
                        for (const last of [new BigInt64Array([2n]), new Uint8Array([3]), [4], ['5'], [, 6]]) {
                          const all = [...rows, last];
                          for (let k = 0; k < 20; k++) { try { log[log.length - 1] === total(all, 300) || log.push(total(all, 300)); } catch (e) { log.push(e.name); } }
                        }
                        log.join()
                        """);
    }

    /** What a receiver inherits only stays the same as long as no store of the loop changes it. */
    @Test
    public void testInheritedProperties() {
        assertStringWithJavet(
                """
                        const proto = { k: 1, m() { return this.v; } }, other = { k: 7, m() { return this.v * 10; } };
                        const kids = (q, n) => Array.from({ length: n }, (_, v) => Object.assign(Object.create(q), { v }));
                        const read = (o, n) => { let s = 0; for (let i = 0; i < n; i++) s = (s * 3 + o[i & 7].k + o[i & 7].m()) | 0; return s; };
                        const same = kids(proto, 8), mixed = [...kids(proto, 4), ...kids(other, 4)];
                        const log = [read(same, 2000), read(mixed, 2000)];
                        proto.k = 2; log.push(read(same, 2000));
                        proto.m = function () { return 100; }; log.push(read(same, 2000), read(mixed, 2000));
                        same[3].k = 50; log.push(read(same, 2000));
                        Object.setPrototypeOf(same[5], other); log.push(read(same, 2000));
                        Object.defineProperty(other, 'k', { get() { return this.v; } }); log.push(read(same, 2000), read(mixed, 2000));
                        log.join()
                        """,
                """
                        const proto = { k: 1 }, kids = Array.from({ length: 8 }, () => Object.create(proto));
                        const run = (o, q, n) => { let s = 0; for (let i = 0; i < n; i++) { s = (s * 3 + o[i & 7].k) | 0; q.k = (q.k + 1) & 15; } return s; };
                        const unrelated = { k: 3 };
                        [run(kids, unrelated, 2000), run(kids, proto, 2000), run(kids, kids[2], 2000), run([...kids.slice(0, 7), proto], proto, 2000)].join()
                        """,
                """
                        class A { constructor(v) { this.v = v; } m() { return this.v; } }
                        class B { constructor(v) { this.v = v; } m() { return this.v + 100; } }
                        const run = (o, n) => { let s = 0; for (let i = 0; i < n; i++) { if (i === 900) A.prototype.m = function () { return 5; }; s = (s + o[i & 7].m()) | 0; } return s; };
                        const list = Array.from({ length: 8 }, (_, i) => i & 1 ? new A(i) : new B(i)), own = Array.from({ length: 8 }, (_, i) => ({ v: i, m: i & 1 ? function () { return this.v; } : () => 3 }));
                        [run(list, 800), run(list, 3000), run(own, 3000), run(list, 3000)].join()
                        """);
    }

    /** The host interrupts between two batches. What the completed iterations have stored is there, once. */
    @Test
    public void testInterrupts() {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("""
                ((n, o) => { for (let i = 0; i < n; i++) { o.last = i; o.count = (o.count + 1) | 0; } return o.count; })
                """);
        assertThat(function.call(context, JSUndefined.INSTANCE, JSNumber.of(3000),
                context.eval("({ last: 0, count: 0 })"))).hasToString("3000");
        assertThat(LoopPlans.find(function).compiled).isNotNull();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        for (int budget = 1000; budget < 3000; budget += 333) {
            JSObject counter = (JSObject) context.eval("({ last: 0, count: 0 })");
            try {
                virtualMachine.interruptCounter = budget;
                context.getRuntime().requestInterrupt();
                assertThatThrownBy(() -> function.call(context, JSUndefined.INSTANCE, JSNumber.of(1_000_000), counter))
                        .isInstanceOf(JSTerminationException.class);
            } finally {
                context.getRuntime().clearInterrupt();
                virtualMachine.interruptCounter = saved;
            }
            double count = ((JSNumber) counter.get("count")).value();
            assertThat(count).isBetween(256.0, 3500.0);
            assertThat(((JSNumber) counter.get("last")).value()).isEqualTo(count - 1);
        }
    }

    /** The interpreter takes over where the values of a collection are no numbers, or come to an end. */
    @Test
    public void testIteration() {
        assertStringWithJavet(
                """
                        const walk = (a) => { let s = 0, last; for (const e of a) { last = e; if (e > 900) break; s = (s * 3 + e) | 0; } return s + ':' + String(last); };
                        const list = Array.from({ length: 700 }, (_, i) => i), holes = [...list], text = [...list], long = [...list];
                        delete holes[650]; text[650] = 'x'; long.length = 710;
                        [list, holes, text, long, new Float32Array(700).fill(0.1), new Set(list), new Map([[1, 2]]).values(), [NaN, -0, 1e300], list.map((x) => x + 300), '123', [], list.values(), list].map((a) => [walk(a), walk(a)].join()).join('|')
                        """,
                """
                        let calls = 0;
                        const a = Array.from({ length: 3000 }, (_, i) => i);
                        delete a[2000];
                        Object.defineProperty(Array.prototype, 2000, { get() { calls++; return 1; }, configurable: true });
                        const count = (a) => { let n = 0; for (const x of a) n++; return n; };
                        const log = [count(a), count(a), count(a), calls];
                        delete Array.prototype[2000];
                        log.join()
                        """,
                """
                        const walk = (a) => { let s = 0; for (const e of a) { s = (s + e) | 0; if (e === 40 && a.length < 1000) a.push(1000 + a.length); } return s; };
                        const grow = Array.from({ length: 600 }, (_, i) => i % 300);
                        [walk(grow), walk(grow), grow.length].join()
                        """);
    }

    /** Numbers outside of the range of an integer lose their high bits. */
    @Test
    public void testLargeIntegers() {
        assertStringWithJavet(
                """
                        const run = (f, n) => { let h = 7; for (let i = 0; i < n; i++) h = (h * f + i) | 0; return h; };
                        [31, 1000003, 16777619, 4294967297, 1e15, 1e20, -1e19, 0.1, NaN, Infinity].map((f) => run(f, 2000)).join()
                        """);
    }

    /** An object can change its layout while a loop reads or writes one of its properties. */
    @Test
    public void testLayouts() {
        assertStringWithJavet(
                """
                        const wide = () => { const x = { v: 4, w: 5, x: 6 }; for (let i = 0; i < 80; i++) x['f' + i] = i; return x; };
                        const run = (o, change, n) => { let s = 0; for (let i = 0; i < n; i++) { if (i === 1000) change(o); o.w = i & 63; s = (s * 3 + o.w + o.v) | 0; } return s; };
                        const changes = [() => 0, (o) => { delete o.x; }, (o) => { delete o.w; }, (o) => { delete o.v; o.v = 9; }, Object.freeze, (o) => Object.defineProperty(o, 'w', { value: 1, writable: false }),
                          (o) => Object.defineProperty(o, 'v', { get() { return 41; } }), (o) => Object.defineProperty(o, 'w', { set() { this.count = (this.count | 0) + 1; }, get() { return 2; } }), (o) => { o.v = 'text'; }];
                        const log = [];
                        for (const make of [wide, () => ({ v: 1, w: 2, x: 3 }), () => Object.assign([], { v: 1, w: 2 }), () => Object.assign(new Map(), { v: 1, w: 2 })]) for (const change of changes) {
                          const o = make();
                          log.push(run(o, () => 0, 2000), run(o, change, 2500), o.v, o.w, o.count);
                        }
                        log.join()
                        """,
                """
                        const run = (o, n) => { let s = 0; for (let i = 0; i < n; i++) { const { v, w } = o[i & 7]; s = (s * 3 + v - w) | 0; } return s; };
                        const list = Array.from({ length: 8 }, (_, i) => ({ v: i, w: 2 })), many = Array.from({ length: 8 }, (_, i) => ({ ['x' + i]: 0, v: i, w: 3 }));
                        const log = [run(list, 2000), run(many, 2000)];
                        list[3] = { w: 1, v: 100 }; log.push(run(list, 2000));
                        delete list[4].w; log.push(run(list, 2000));
                        list[5] = new Proxy({ v: 1, w: 2 }, {}); log.push(run(list, 2000), run(many, 2000));
                        log.join()
                        """,
                """
                        var shared = 1;
                        const run = (o, n) => { let s = 0; for (let i = 0; i < n; i++) { shared = (shared + 1) & 1023; o[i & 1].shared = i & 255; s = (s + shared) | 0; } return s; };
                        [run([{ shared: 1 }, { shared: 2 }], 2000), run([globalThis, { shared: 1 }], 2000), run([Object.create(globalThis), { shared: 1 }], 2000), shared].join()
                        """);
    }

    /** An iteration whose last store fails has made none of its stores. */
    @Test
    public void testRefusedStores() {
        assertStringWithJavet(
                """
                        const run = (q, n) => { const r = { v: 0 }; for (let i = 0; i < n; i++) { r.v = (r.v + 1) | 0; q[i % 9] = i & 15; } return r.v; };
                        [[], new Uint8Array(5), new Float64Array(9), Object.freeze([1, 2, 3]), [1, 2, , 4], 'text', { 2: 5 }].map((q) => [run(q, 2000), run(q, 700), typeof q === 'string' ? q : Object.values(q).join()].join(':')).join('|')
                        """,
                """
                        const run = (q, n) => { const r = { v: 0 }; try { for (let i = 0; i < n; i++) { r.v = (r.v + 1) | 0; q.push(i); } } catch (e) { r.name = e.name; } return [r.v, r.name, q.length].join(); };
                        const calls = [];
                        [[], [1, 'x'], Object.freeze([1]), Object.defineProperty([1, 2], 'length', { writable: false }), Object.assign([], { push(v) { if (v % 1000 === 0) calls.push(v); } }), []].map((q) => run(q, 2000)).join('|') + calls
                        """,
                """
                        const run = (map, set, n) => { let s = 0; for (let i = 0; i < n; i++) { map.set(i & 7, i); if (set.has(i & 15)) s++; set.add(i & 31); } return s; };
                        const map = new Map(), set = new Set(), log = [run(map, set, 1500)];
                        const { set: original } = Map.prototype;
                        let count = 0;
                        Map.prototype.set = function (k, v) { count++; return original.call(this, k, v * 2); };
                        log.push(run(map, set, 1500), count);
                        Map.prototype.set = original;
                        log.push(run(map, set, 1500), count, [...map].join(';'), set.size);
                        log.join('|')
                        """);
    }

    /** A store of this iteration, or of an earlier one, can change what the next read gives. */
    @Test
    public void testSharedBuffers() {
        assertStringWithJavet(
                """
                        const run = (a, b, n) => { let s = 0; for (let i = 0; i < n; i++) { a[i & 7] = i * 5; s = (s * 3 + b[i & 7]) | 0; } return s; };
                        const buffer = new ArrayBuffer(128), log = [];
                        const views = [new Uint8Array(buffer), new Int16Array(buffer, 2), new Float32Array(buffer, 4), new Uint8ClampedArray(buffer, 1), new Uint32Array(buffer).subarray(1), new Float64Array(16), [1, 2, 3, 4, 5, 6, 7, 8]];
                        for (const a of views) for (const b of views) log.push(run(a, b, 1200), run(a, a, 600));
                        log.join()
                        """,
                """
                        const run = (a, b) => { let s = 0; for (let k = 0; k < 5; k++) { let i = k; for (const e of a) { b[(i + 9) & 63] = (e + 1) & 255; s = (s + e) | 0; i++; } } return s; };
                        const buffer = new ArrayBuffer(2400), other = new Uint8Array(2400), log = [];
                        const views = [new Uint8Array(buffer), new Uint16Array(buffer), new Int8Array(buffer, 16), other];
                        for (const a of views) for (const b of views) log.push(run(a, b), run(a, other));
                        log.join()
                        """,
                """
                        const run = (a, n) => { let s = 0; for (let i = 0; i < n; i++) { if (i % 500 === 499) buffer.resize(buffer.byteLength === 64 ? 6 : 64); a[i & 7] = i; const v = a[(i + 1) & 7]; if (v === undefined) s++; else s = (s + v) | 0; } return s; };
                        const buffer = new ArrayBuffer(64, { maxByteLength: 128 });
                        [new Uint8Array(buffer), new Int16Array(buffer, 2, 8), new Float64Array(buffer, 8)].map((a) => [run(a, 4000), run(a, 4000), a.length].join(':')).join('|')
                        """);
    }

    /** The numeric plan runs the loop until it has done enough work, and whatever has no register plan. */
    @Test
    public void testTiers() {
        disableCompiledFunctions();
        String sum = "(n) => { let s = 0; for (let i = 0; i < n; i++) s = (s + i) | 0; return s; }";
        String walk = "(n, a) => { let s = 0; for (const v of a) s = (s + v) | 0; return s; }";
        String list = "Array.from({ length: 1000 }, (_, i) => i)";
        String big = "(n) => { let s = 1n; for (let i = 0; i < n; i++) s = (s * 3n + 1n) % 1000003n; return Number(s); }";
        assertThat(run(sum, 2, 2000).compiled).isNotNull();
        assertThat(run(walk, 5, 0, list).compiled).isNotNull();
        assertThat(run(big, 2, 2000)).isNull();
        for (long threshold : new long[]{JSRuntimeOptions.DEFAULT_LOOP_COMPILATION_THRESHOLD, -1}) {
            context.getRuntime().close();
            context = new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(threshold)).createContext();
            disableCompiledFunctions();
            assertThat(run(sum, 2, 2000)).isNull();
            assertThat(run(walk, 5, 0, list)).isNull();
            assertThat(run(sum, 2, 200_000)).isNull();
            assertThat(run(sum, 4, 200_000) != null).isEqualTo(threshold > 0);
            assertThat(run(walk, 700, 0, list) != null).isEqualTo(threshold > 0);
        }
    }
}
