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
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Loops whose plan contains the code of the script functions that they call. Compared with V8. */
public class InlinedFunctionTest extends BaseJavetTest {
    private static final int INTERVAL = Interpreter.BACKWARD_JUMPS_PER_POLL;

    /** On JDK 21, a loop with a direct call is profiled for half of these iterations before it gets a plan. */
    private static final int WARM_UP = 262144;

    private int sources;

    private Integer[] operations(String source, String argument) {
        return Arrays.stream(plan(run(WARM_UP, source, argument)).steps).map(ValueLoop.Step::opcode)
                .toArray(Integer[]::new);
    }

    /** Run a loop, which is the first one in a function, until it has a plan. Equal sources would share it. */
    private JSBytecodeFunction run(int iterations, String source, String... arguments) {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ") /* " + ++sources + " */");
        JSValue[] values = new JSValue[arguments.length + 1];
        values[0] = JSNumber.of(iterations);
        for (int i = 0; i < arguments.length; i++) {
            values[i + 1] = context.eval(arguments[i]);
        }
        function.call(context, JSUndefined.INSTANCE, values);
        return function;
    }

    private JSBytecodeFunction run(String source, String... arguments) {
        return run(5000, source, arguments);
    }

    @Test
    public void testArgumentLoops() {
        assertStringWithJavet("""
                        function sum(...values) { let t = 0; for (const v of values) t += v; return t; }
                        function join(...values) {
                          let t = '';
                          for (let i = 0; i < values.length; i++) t += values[i];
                          return t;
                        }
                        function count() {
                          let t = 0;
                          for (let i = 0; i < arguments.length; i++) t += arguments[i];
                          return t;
                        }
                        let s = 0, l = 0;
                        for (let i = 0; i < 2000; i++) {
                          s = (s + sum(i, 1, 2) + sum() + sum(1, 2, 3, 4, i & 7) + count(i, 5)) | 0;
                          l += join(i, 'a', 2).length + join().length;
                        }
                        [s, l].join()
                """, """
                function find(...values) { for (const v of values) { if (v > 5) return v; } return -1; }
                function skip(...values) {
                  let t = 0;
                  for (const v of values) { if (v & 1) continue; t += v; }
                  return t;
                }
                function stop(...values) {
                  let t = 0;
                  for (const v of values) { if (v === 3) break; t = t * 2 + v; }
                  return t;
                }
                function last(...values) {
                  let i = 0;
                  do { i++; } while (i < values.length);
                  return values[i - 1];
                }
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  s = (s * 3 + find(i & 3, i & 7, i & 15) + skip(i, i + 1, 4)) | 0;
                  s = (s + stop(i & 1, i & 3, i & 7) + last(1, i, 9)) | 0;
                }
                String(s)
                """, """
                // A loop with a test that depends on the argument has no fixed number of turns.
                function bits(v) { let t = 0; while (v > 0) { t += v & 1; v >>= 1; } return t; }
                function nested(...values) {
                  let t = 0;
                  for (const v of values) for (const w of values) t += v * w;
                  return t;
                }
                function many(...values) {
                  let t = 0;
                  for (let i = 0; i < 100; i++) t += values.length;
                  return t;
                }
                let s = 0;
                for (let i = 0; i < 1500; i++) { s = (s + bits(i) + nested(i, 2, 3)) | 0; }
                for (let i = 0; i < 1500; i++) { s = (s + many(i, i)) | 0; }
                String(s)
                """);
    }

    @Test
    public void testArguments() {
        assertStringWithJavet("""
                const three = (a, b, c) => [a, b, c].length + (c === undefined ? 100 : c);
                const defaults = (a, b = a + 1, c = b * 2) => a + b + c;
                function rest(a, ...others) { return a + others.length * 10 + (others.length > 1 ? others[1] : 0); }
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  s = (s + three(i) + three(i, 1) + three(i, 1, 2) + three(i, 1, 2, 3)) | 0;
                  s = (s + defaults(i) + defaults(i, 1) + defaults(i, undefined, 5) + defaults(1, 2, i, 4)) | 0;
                  s = (s + rest(i) + rest(i, 1) + rest(i, 1, i)) | 0;
                }
                String(s)
                """, """
                // The elements of the arguments object are the parameters in sloppy code with simple parameters.
                function mapped(a, b) {
                  a = a + 5; b = 7;
                  return arguments[0] + arguments.length + (arguments[1] ?? 100);
                }
                function strict(a) { 'use strict'; a = a + 5; return arguments[0]; }
                function late(a) { const list = arguments; a++; return list[0]; }
                function withDefault(a = 3) { a = a + 1; return (arguments[0] ?? 50) + arguments.length; }
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  s = (s * 3 + mapped(i, 2) + mapped(i) + strict(i) + late(i)) | 0;
                  s = (s + withDefault() + withDefault(undefined) + withDefault(i)) | 0;
                }
                String(s)
                """, """
                const add = (a, b, c) => a + b * 2 + (c ?? 0);
                const forward = (...all) => add(...all);
                const around = (first, ...others) => add(...others, first);
                const copy = (...all) => [...all, 1].length;
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  s = (s + forward(i, 1) + forward(i, 1, 2) + around(i, 1, 2)) | 0;
                  s = (s + add(...[i, 4], 5) + copy(i, i)) | 0;
                }
                String(s)
                """, """
                const take = ({ x, y = 3 }) => x + y;
                const pair = ([a, b]) => a * 2 + b;
                const both = ([a], { x }) => a - x;
                const points = [{ x: 1, y: 2 }, { x: 3 }, { x: 5, y: 6 }];
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  s = (s + take(points[i % 3]) + pair([i, 1]) + both([i, 2], points[i % 3])) | 0;
                }
                String(s)
                """);
        assertStringWithJavet("""
                const take = ({ x }) => x;
                const out = [];
                for (const value of [null, undefined, 5, 'text']) {
                  const list = [{ x: 1 }, { x: 2 }]; let s = 0;
                  try {
                    for (let i = 0; i < 1000; i++) {
                      if (i === 700) list[1] = value;
                      const v = take(list[i & 1]);
                      s += v === undefined ? 100000 : v;
                    }
                  } catch (e) { out.push(e.name); }
                  out.push(s);
                }
                out.join()
                """);
    }

    @Test
    public void testCalleesThatChange() {
        assertStringWithJavet("""
                        const each = (f, n) => { let s = 0; for (let i = 0; i < n; i++) s = f(s, i, 2); return s; };
                        const add = (s, i, k) => (s + i * k) | 0, mix = (s, i, k) => (s * 31 + i - k) | 0;
                        const out = [];
                        for (let j = 0; j < 12; j++) {
                          const rest = (...all) => all.length + all[0];
                          for (const f of [add, mix, Math.max, rest, add]) out.push(each(f, 1500 + j));
                        }
                        out.join()
                """, """
                const optional = (f, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) { if (f) s = f(s, i); s++; }
                  return s;
                };
                const out = [];
                for (let j = 0; j < 6; j++) {
                  out.push(optional(undefined, 9000), optional((s, i) => (s ^ i) + 1, 9000), optional(null, 5));
                }
                out.join()
                """, """
                // The loop replaces the function that it calls, itself and by way of another function.
                function run(n, change) {
                  let f = (x) => x + 1, s = 0;
                  const g = (x) => x * 2, swap = () => { f = g; };
                  for (let i = 0; i < n; i++) { s = (s + f(i)) | 0; if (i === change) swap(); }
                  for (let i = 0; i < n; i++) { s = (s + f(i)) | 0; if (i === change) f = Math.abs; }
                  return s;
                }
                [run(2000, 9999), run(2000, 700), run(2000, 1999), run(3000, 1500)].join()
                """, """
                const fs = [(x) => x + 1, (x) => x + 1, (x) => x * 3];
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  const f = fs[i & 1];
                  s = (s + f(i) + fs[0](i)) | 0;
                  if (i === 1000) fs[1] = fs[2];
                  if (i === 2000) fs[0] = (x) => -x;
                }
                String(s)
                """, """
                class A { size(k) { return k + 1; } }
                class B extends A { size(k) { return k * 2; } }
                const a = new A(), items = [a, new A(), new A()]; let s = 0;
                for (let i = 0; i < 6000; i++) {
                  s = (s + items[i % 3].size(i) + a.size(i)) | 0;
                  if (i === 1000) items[1] = new B();
                  if (i === 2000) a.size = (k) => 7;
                  if (i === 3000) delete a.size;
                  if (i === 4000) A.prototype.size = function (k) { return k - 1; };
                }
                String(s)
                """);
    }

    @Test
    public void testCallsOnRarePaths() {
        // Another callback on a path that few iterations take does not keep the others from running on registers.
        JSBytecodeFunction loop = run("""
                (n, f, o) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) { if (i % 100 === 99) { f(i); o.f(i); } s += i & 3; }
                  return s;
                }
                """, "(() => { let t = 0; return (x) => { t += x; }; })()", "({ f(x) { return x; } })");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        for (String source : new String[]{"(() => { let t = 0; return (x) => { t -= x; }; })()", "undefined",
                "(x) => 5"}) {
            StackFrame frame = frame(virtualMachine, loop, JSNumber.of(100000), context.eval(source),
                    context.eval("({ f: 1 })"));
            plan(loop).skip = 0;
            assertThat(plan(loop).execute(frame, 0)).as(source).isEqualTo(99);
        }
        assertStringWithJavet("""
                const run = (f, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) { if (i % 700 === 600) f?.(i); s = (s + i) | 0; }
                  return s;
                };
                let a = 0, b = 0; const out = [];
                for (let j = 0; j < 4; j++) {
                  out.push(run((x) => { a += x; }, 3000), run(undefined, 3000), run((x) => { b ^= x; }, 3000));
                }
                [out, a, b].join()
                """, """
                // The object literal ends the path, and with it the only call of a function that shares a variable.
                let c = 0, last = null, s = 0;
                const reset = () => { c = 0; last = {}; }, get = (x, y, z) => c, inc = () => { c++; };
                for (let i = 0; i < 9000; i++) { if (i % 1000 === 0) reset(); inc(); s = (s + get(i, i, i)) | 0; }
                [s, c].join()
                """);
    }

    @Test
    public void testCallsThatLeaveThePlan() {
        assertStringWithJavet("""
                        const log = [];
                        const check = (x) => { if (x === 900) throw new RangeError('stop ' + x); return x & 3; };
                        const note = (x) => { if (x % 400 === 0) log.push(x); return 1; };
                        const fact = (x) => x < 2 ? 1 : x * fact(x - 1);
                        let s = 0, message = '';
                        try {
                          for (let i = 0; i < 2000; i++) { s += note(i) + check(i) + fact(i & 3); }
                        } catch (e) { message = e.name + e.message; }
                        [s, message, log].join()
                """, """
                let reads = 0;
                const point = { get x() { reads++; return reads; }, y: 1 };
                const plain = { x: 1, y: 1 };
                const sum = (p) => p.x + p.y;
                let s = 0;
                for (let i = 0; i < 2000; i++) s += sum(i % 500 === 499 ? point : plain);
                [s, reads].join()
                """, """
                // A closure, a generator, an async function and a class need their own call.
                const make = (x) => () => x;
                function* one() { yield 1; }
                const later = async (x) => x;
                class C { constructor() { this.v = 2; } }
                let s = 0;
                for (let i = 0; i < 1000; i++) { s += make(i)(); }
                for (let i = 0; i < 1000; i++) { s += typeof one() === 'object' ? 1 : 0; }
                for (let i = 0; i < 1000; i++) { s += typeof later(i) === 'object' ? 1 : 0; }
                for (let i = 0; i < 1000; i++) { try { C(); } catch (e) { s += e.name.length; } }
                String(s)
                """, """
                const parse = (x) => {
                  try { if (x % 700 === 699) throw x; return x; } catch (e) { return -e; } finally { x = 0; }
                };
                let s = 0;
                for (let i = 0; i < 2500; i++) s += parse(i);
                String(s)
                """);
    }

    @Test
    public void testDeepCalls() {
        // A call that exceeds the depth limit throws, whether or not a plan contains the function.
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxCallDepth(40));
                JSContext context = runtime.createContext()) {
            assertThat(context.eval("""
                    const inner = (x) => x + 1, outer = (x) => inner(x) + 1;
                    const loop = (n) => { let s = 0; for (let i = 0; i < n; i++) s = outer(s, i, 0); return s; };
                    const at = (depth, n) => depth === 0 ? loop(n) : at(depth - 1, n);
                    const deepest = (n) => {
                      for (let depth = 1; depth < 60; depth++) {
                        try { if (at(depth, n) !== 2 * n) return -1; } catch (e) { return depth; }
                      }
                    };
                    loop(5000);
                    deepest(1) > 10 && deepest(5000) === deepest(1)
                    """)).isEqualTo(JSBoolean.TRUE);
        }
    }

    @Test
    public void testGlobals() {
        assertStringWithJavet("""
                var total = 0, step = 1;
                function add(x) { total = (total + x * step) | 0; return total; }
                function reset() { total = 5; }
                for (let i = 0; i < 3000; i++) { add(i); if (i === 1000) step = 3; if (i === 2000) total = 1; }
                const first = total;
                for (let i = 0; i < 3000; i++) { total++; add(1); if (total > 9000) reset(); }
                [first, total, globalThis.total].join()
                """, """
                var shared = 1; let lexical = 2;
                const read = () => shared + lexical, write = (x) => { shared = x; lexical = x + 1; };
                let s = 0;
                for (let i = 0; i < 3000; i++) { s = (s + read()) | 0; write(i & 7); s += globalThis.shared; }
                [s, shared, lexical].join()
                """, """
                let s = 0, message = '';
                const read = () => missing;
                try {
                  for (let i = 0; i < 3000; i++) { if (i > 1000) s += read(); s++; }
                } catch (e) { message = e.name; }
                [s, message].join()
                """);
    }

    @Test
    public void testInterrupts() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((n, count) => { let s = 0; for (let i = 0; i < n; i++) s += count(i, i, i); return s; })
                """);
        JSValue count = context.eval("((...values) => values.length)");
        loop.call(context, JSUndefined.INSTANCE, JSNumber.of(5000), count);
        CallLoop calls = callLoop(loop);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            StackFrame frame = frame(virtualMachine, loop, JSNumber.of(100000), count);
            // The plan polls when the counter does not cover a batch, and leaves the loop at a whole iteration.
            virtualMachine.interruptCounter = 1;
            assertThat(calls.execute(frame, 0)).isZero();
            assertThat(virtualMachine.interruptCounter)
                    .isEqualTo(VirtualMachine.INTERRUPT_CHECK_INTERVAL - calls.values.handlerCost * INTERVAL);
            assertThat(((JSNumber) frame.locals[2]).value()).isEqualTo(3 * INTERVAL);
            virtualMachine.interruptCounter = 1;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> calls.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(((JSNumber) frame.locals[2]).value()).isEqualTo(3 * INTERVAL);
            assertThat(((JSNumber) frame.locals[3]).value()).isEqualTo(INTERVAL);
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testNamedFunctionExpressions() {
        assertStringWithJavet("""
                const f = function self(x) { return typeof self === 'function' && x > 2 ? x : 1; };
                const g = function self(x) { self = 5; return typeof self + x; };
                const h = function self(x) { 'use strict'; try { self = 5; } catch (e) { return e.name; } return x; };
                let s = 0, t = '';
                for (let i = 0; i < 1000; i++) { s += f(i); t = g(i); }
                for (let i = 0; i < 1000; i++) { t += i > 997 ? h(i) : ''; }
                s + t
                """);
    }

    @Test
    public void testNamesOfVariables() {
        assertStringWithJavet("""
                // Which functions the plan contains changes while it finds out which variables they assign.
                var x = 0, y = 0, f = (v) => v + y; const keep = f;
                function b() { x = x + 1; f = keep; }
                function h(i) { const r = f(i) + f(i + 1); b(); return r; }
                let s = 0;
                for (let i = 0; i < 9000; i++) s = (s + h(i)) | 0;
                [s, x, y].join()
                """, """
                // A method has the name of a global.
                var total = 0; const o = { total(v) { return v & 1; } };
                function add(v) { total = total + v; }
                let s = 0;
                for (let i = 0; i < 5000; i++) { if (i & 1) s += o.total(i); add(i); }
                [s, total].join()
                """, """
                const make = (v) => [(d) => { v += d; return v; }, () => v];
                const [p, q] = make(1), [r, t] = make(10); let s = 0;
                for (let i = 0; i < 4000; i++) {
                  s = (s + p(i, 0, 0) - r(1, 0, 0) + q(0, 0, 0) + t(0, 0, 0)) | 0;
                }
                [s, q(), t()].join()
                """);
    }

    @Test
    public void testNestedArrays() {
        assertStringWithJavet("""
                const rest = (...all) => { const a = all[0]; return a !== null && a === all[0]; };
                const object = function () {
                  const a = arguments[0];
                  return a !== null && a === arguments[0] && [a, 1][0] === a;
                };
                const copy = (...all) => {
                  const [p, q] = all, c = [...all];
                  return p !== null && p === c[0] && q === c[1];
                };
                const grow = (...all) => { const c = [...all, all[0] !== null]; return c[0] === all[0]; };
                const twice = (...all) => { const c = [...all, all[0]]; return c[0] === c[1]; };
                const pick = (c, ...all) => { const t = c ? all[0] : [c, 1]; return t === all[0]; };
                const out = [];
                for (let j = 0; j < 2; j++) {
                  let c = 0, d = 0, e = 0, f = 0, g = 0, h = 0;
                  for (let i = 0; i < 2000; i++) c += rest([i, 1]) ? 1 : 0;
                  for (let i = 0; i < 2000; i++) d += object([i, 1]) ? 1 : 0;
                  for (let i = 0; i < 2000; i++) { const t = [i, 2]; e += copy(t, [i]) ? 1 : 0; }
                  for (let i = 0; i < 2000; i++) f += grow([i, 1]) ? 1 : 0;
                  for (let i = 0; i < 2000; i++) g += pick(i & 1, [i, 1]) ? 1 : 0;
                  for (let i = 0; i < 2000; i++) h += twice([i, 1]) ? 1 : 0;
                  out.push(c, d, e, f, g, h);
                }
                out.join()
                """);
    }

    @Test
    public void testNestedCalls() {
        assertStringWithJavet("""
                        const half = (v) => v * 0.5, twice = (v) => half(v) + half(v + 1);
                        const pick = (a, b) => a < b ? twice(a) : half(b);
                        const clamp = (v, lo, hi) => v < lo ? lo : v > hi ? hi : v;
                        const tag = (v) => 'id-' + v, name = (v) => tag(clamp(v, 10, 99)).toUpperCase();
                        let s = 0, l = 0;
                        for (let i = 0; i < 2000; i++) { s += pick(i, 700) + clamp(i, 5, 50); l += name(i).length; }
                        [s, l].join()
                """, """
                // The two functions call each other.
                const even = (n) => n === 0 ? true : odd(n - 1), odd = (n) => n === 0 ? false : even(n - 1);
                let s = 0;
                for (let i = 0; i < 1500; i++) { if (even(i & 7)) s += i; if (even(0)) s++; }
                String(s)
                """, """
                const compose = (f, g) => (x) => f(g(x));
                const inc = (x) => x + 1, dbl = (x) => x * 2;
                const a = compose(inc, dbl), b = compose(dbl, inc), c = compose(a, b);
                let s = 0;
                for (let i = 0; i < 3000; i++) { s = (s + a(i) - b(i) + c(i) * 3) | 0; }
                String(s)
                """);
    }

    @Test
    public void testPlans() {
        disableCompiledFunctions();
        // No call, no array and no test are left of functions whose arguments decide everything.
        String count = "(n, f) => { let s = 0; for (let i = 0; i < n; i++) s += f(i, i, i); return s; }";
        assertThat(operations(count, "(...values) => values.length")).containsExactly(ValueLoop.ADD);
        assertThat(operations(count, "(function () { return arguments.length; })")).containsExactly(ValueLoop.ADD);
        assertThat(operations(count, """
                (...values) => { let t = 0; for (const v of values) t += v; return t; }
                """)).containsExactly(ValueLoop.ADD, ValueLoop.ADD, ValueLoop.ADD, ValueLoop.ADD);
        assertThat(operations(count, """
                (function () { let t = 1; for (let i = 0; i < arguments.length; i++) t *= arguments[i]; return t; })
                """)).containsExactly(ValueLoop.MUL, ValueLoop.MUL, ValueLoop.MUL, ValueLoop.ADD);
        assertThat(operations("""
                (n, f) => { let s = 0; for (let i = 0; i < n; i++) { const [a, b] = f(i, 7); s += a * b; } return s; }
                """, "(a, b) => [b, a]")).containsExactly(ValueLoop.MUL, ValueLoop.ADD);
        assertThat(operations("""
                (n, o) => { let s = 0; for (let i = 0; i < n; i++) s += o.f(i, 1); return s; }
                """, "({ f(a, b = 2, c = 3) { return a * c; } })")).containsExactly(ValueLoop.MUL, ValueLoop.ADD);
        // Both ways through the body of a loop over the arguments lead to its next turn.
        assertThat(operations(count, """
                (...values) => { let m = values[0]; for (const v of values) if (v > m) m = v; return m; }
                """)).contains(BranchingValueLoop.LESS).doesNotContain(BranchingValueLoop.EXIT);
        // Each iteration finds the function anew and checks that it is one with the same code.
        ValueLoop plan = plan(run("""
                (n, fs) => { let s = 0; for (let i = 0; i < n; i++) s += fs[i & 1](i, 1); return s; }
                """, "[1, 2].map(() => (a, b) => a + b)"));
        assertThat(Arrays.stream(plan.steps).map(ValueLoop.Step::intrinsic).filter(FunctionCheck.class::isInstance))
                .hasSize(1);
    }

    @Test
    public void testPlansCoverWhatRuns() {
        disableCompiledFunctions();
        // A path that has not run says nothing about the variables that it names.
        for (String source : new String[]{"((limit) => (v) => typeof limit === 'number' ? v > limit : false)('none')",
                "((best) => (v) => { if (best === null || v > best) best = v; return best; })(null)",
                "(() => { globalThis.scale = 2; return (v) => v * scale; })()"}) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                    ((n, f) => {
                      let s = 0;
                      for (let i = 0; i < n; i++) { if (i & 1) s += f(i & 63) ? 1 : 0; if (i < 0) s += scale; }
                      return s;
                    })
                    """);
            JSValue function = context.eval(source);
            loop.call(context, JSUndefined.INSTANCE, JSNumber.of(5000), function);
            StackFrame frame = frame(context.getVirtualMachine(), loop, JSNumber.of(100000), function);
            assertThat(callLoop(loop).execute(frame, 0)).as(source).isZero();
            assertThat(((JSNumber) frame.locals[3]).value()).as(source).isEqualTo(INTERVAL);
        }
        // The replacement of the function at the end of the loop does not count, because no plan covers that path.
        JSBytecodeFunction loop = run("""
                (n) => {
                  let c = 0, log = null, f = (x) => { c += x; };
                  const g = (x) => { c -= x; }, swap = () => { f = g; log = {}; };
                  for (let i = 0; i < n; i++) { f(i); if (i === n - 1) swap(); }
                  return c;
                }
                """);
        CallLoop calls = null;
        for (int i = 0; i <= ValueLoop.RETRY_INTERVALS && calls == null; i++) {
            // The plan waits after the last iteration.
            calls = callLoop(loop);
        }
        assertThat(calls).isNotNull();
        assertThat(calls.values).isNotNull();
    }

    @Test
    public void testPlansFollowTheCallee() {
        disableCompiledFunctions();
        for (String source : new String[]{
                "(n, f) => { let s = 0; for (let i = 0; i < n; i++) s = f(s, i, 3); return s; }",
                "(n, f) => { let s = 0, i = 0; while (i < n) { s = f(s, i, 3); i += 1; } return s; }"}) {
            JSBytecodeFunction loop = run(source, "(a, b, c) => (a + b * c) | 0");
            assertThat(steps(loop)).as(source).contains(ValueLoop.MUL).doesNotContain(ValueLoop.XOR);
            loop.call(context, JSUndefined.INSTANCE, JSNumber.of(9000), context.eval("((a, b, c) => (a + b) ^ c)"));
            assertThat(steps(loop)).as(source).contains(ValueLoop.XOR).doesNotContain(ValueLoop.MUL);
        }
    }

    @Test
    public void testRealms() {
        try (JSRuntime runtime = new JSRuntime();
                JSContext first = runtime.createContext();
                JSContext second = runtime.createContext()) {
            first.eval("""
                    var base = 1;
                    const f = (x, y, z) => (x + base) | 0;
                    const loop = (g, n) => { let s = 0; for (let i = 0; i < n; i++) s = g(s, i, 0); return s; };
                    """);
            second.eval("""
                    var base = 2;
                    const f = (x, y, z) => (x + base) | 0;
                    """);
            JSFunction loop = (JSFunction) first.eval("loop");
            JSValue own = first.eval("f");
            JSValue foreign = second.eval("f");
            for (int i = 0; i < 3; i++) {
                assertThat(loop.call(first, JSUndefined.INSTANCE, own, JSNumber.of(5000)).toString()).isEqualTo("5000");
                // A function of another realm reads the globals of that realm.
                assertThat(loop.call(first, JSUndefined.INSTANCE, foreign, JSNumber.of(5000)).toString())
                        .isEqualTo("10000");
            }
        }
    }

    @Test
    public void testReceivers() {
        assertStringWithJavet("""
                class Shape {
                  constructor(w, h) { this.w = w; this.h = h; }
                  scale(k, l, m) { return this.w * k + this.h * l + m; }
                  twice(k) { return this.scale(k, 2, 0) + this.scale(1, k, 1); }
                  total(n) { let s = 0; for (let i = 0; i < n; i++) s = (s + this.twice(i)) | 0; return s; }
                }
                const shapes = [new Shape(1, 2), new Shape(3, 4)]; let s = 0;
                for (let i = 0; i < 2000; i++) s = (s + shapes[i & 1].twice(i)) | 0;
                [s, shapes[0].total(3000), shapes[1].total(3000)].join()
                """, """
                // A sloppy method sees the wrapper object of a primitive, and a strict one the primitive.
                String.prototype.sloppy = function () { return typeof this === 'object' ? 1 : 2; };
                String.prototype.strict = function () { 'use strict'; return typeof this === 'object' ? 1 : 2; };
                const box = { sloppy: String.prototype.sloppy, strict: String.prototype.strict };
                const run = (list) => {
                  let s = 0;
                  for (let i = 0; i < 3000; i++) s = (s * 3 + list[i & 3].sloppy() + list[i & 1].strict() * 2) | 0;
                  return s;
                };
                const lists = [[box, box, box, box], [box, 'text', box, 'text'], ['a', 'b', 'c', 'd']];
                const out = lists.map(run).join();
                delete String.prototype.sloppy; delete String.prototype.strict;
                out
                """, """
                String.prototype.twice = function () { 'use strict'; return this.length * 2; };
                const text = 'abc', words = ['a', 'bc']; let s = 0;
                for (let i = 0; i < 3000; i++) { s += text.twice(); if (i % 500 === 499) s += words[i & 1].twice(); }
                delete String.prototype.twice;
                String(s)
                """, """
                function sloppy(a, b, c) { return this === globalThis ? 1 : 2; }
                function strict(a, b, c) { 'use strict'; return this === undefined ? 10 : 20; }
                const o = {
                  q: 5,
                  arrow() { return (a, b, c) => this.q + a; },
                  f() {
                    const g = (x, y, z) => this.q; let s = 0;
                    for (let i = 0; i < 1500; i++) s += g(i, i, i);
                    return s;
                  }
                };
                const arrow = o.arrow(), other = o.arrow.call({ q: 7 }), holder = { q: 100, arrow }; let s = 0;
                for (let i = 0; i < 2000; i++) {
                  s = (s + sloppy(i, i, i) + strict(i, i, i) + arrow(i, i, i) + other(1, i, i)) | 0;
                }
                for (let i = 0; i < 2000; i++) s = (s + holder.arrow(i, i, i)) | 0;
                [s, o.f(), o.f.call({ q: 1 })].join()
                """);
    }

    @Test
    public void testReturnValues() {
        assertStringWithJavet("""
                const order = (a, b) => { if (a < b) return [a, b]; return [b, a]; };
                const pick = (c, a, b) => { let p = [a, b]; if (c) p = [b, a]; return p[0] - p[1]; };
                const sizes = (c) => { let p = [1, 2]; if (c) p = [3]; return p.length; };
                let s = 0;
                for (let i = 0; i < 3000; i++) {
                  const [lo, hi] = order(i & 15, 7), pair = order(i & 3, 2);
                  s = (s * 3 + lo * 2 + hi + pair.length + pair[1] + pick(i & 1, i, 5) + sizes(i % 3)) | 0;
                }
                String(s)
                """, """
                // Every name of an array means the same object.
                const same = (c, a) => { const p = [a, 1], q = c ? p : [a, 1]; return p === q; };
                const self = (...all) => all === all;
                const list = (...all) => all;
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  const a = list(i, 1), b = a;
                  s += (same(i & 1, i) ? 1 : 0) + (self(i) ? 10 : 0);
                  s += (a === b ? 100 : 0) + (list(i) === list(i) ? 1000 : 0);
                }
                String(s)
                """, """
                const nothing = (a) => { a + 1; }, early = (a) => { if (a & 1) return; return a; };
                const truth = (a) => a > 5, text = (a) => a === 3 ? 'three' : `n${a}`;
                let s = 0, t = 0;
                for (let i = 0; i < 2000; i++) {
                  s += nothing(i) === undefined ? 1 : 0;
                  s += early(i) ?? 7;
                  if (truth(i & 7)) t++;
                  t += truth(i) + text(i & 7).length;
                }
                [s, t].join()
                """);
    }

    @Test
    public void testSharedVariables() {
        assertStringWithJavet("""
                        function counter(c) {
                          return { add: (d) => { c += d; return c; }, get: () => c, both: (d) => [c, c += d] };
                        }
                        const a = counter(1), b = counter(100); let s = 0;
                        const run = (x, y, n) => {
                          let t = 0;
                          for (let i = 0; i < n; i++) { x.add(i); y.add(1); t = (t + x.get() - y.get()) | 0; }
                          return t;
                        };
                        for (let i = 0; i < 2000; i++) {
                          a.add(i); b.add(1);
                          const [u, v] = a.both(2);
                          s = (s + v - u + b.get()) | 0;
                        }
                        [s, run(a, b, 2000), run(a, a, 2000), run(b, a, 2000), run(b, b, 2000), a.get(), b.get()].join()
                """, """
                // The function changes a variable of the loop, or one that an earlier call has left behind.
                let previous = null;
                const run = (n, old) => {
                  let t = 0, s = 0;
                  const own = (d) => { t += d; return t; }, f = old ?? own;
                  for (let i = 0; i < n; i++) { t = (t + 1) | 0; s = (s + f(i & 7)) | 0; }
                  previous = own;
                  return s + ':' + t;
                };
                const out = [];
                for (let j = 0; j < 8; j++) out.push(run(1500, j % 3 ? null : previous));
                out.join()
                """, """
                const run = (n) => {
                  let i = 0, limit = n, s = 0;
                  const next = () => i++, shrink = () => { limit--; };
                  while (i < limit) { s = (s + next()) | 0; if (i % 10 === 0) shrink(); }
                  for (let j = 0; j < limit; j++) { s = (s + j) | 0; if (j % 100 === 0) shrink(); }
                  return [i, limit, s].join();
                };
                [run(3000), run(5000)].join()
                """, """
                // A binding of the loop body belongs to one iteration. A closure keeps the one it has captured.
                let f = (a, b, c) => 1, s = 0;
                for (let i = 0; i < 3000; i++) {
                  const v = i;
                  if (i % 700 === 600) f = (a, b, c) => v;
                  s = (s * 3 + f(i, i, i)) | 0;
                }
                String(s)
                """, """
                const make = (v) => [(d) => { v = v + d; }, () => v];
                const [put, get] = make('a'), [add, now] = make(0); let l = 0;
                for (let i = 0; i < 1200; i++) { add(i); if (i % 100 === 0) put(i); l += get().length + now(); }
                [l, get(), now()].join()
                """);
    }

    @Test
    public void testStringsAfterNumbers() {
        assertStringWithJavet("""
                const add = (a, b, c) => a + b;
                const run = (x, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const t = add(i, x, 0);
                    s = (s + (typeof t === 'string' ? t.length * 100 : t)) | 0;
                  }
                  return s;
                };
                [1, 'a', 2.5, 'bc', null, [1]].map((x) => run(x, 3000)).join()
                """);
    }

    private static CallLoop callLoop(JSBytecodeFunction function) {
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                return function.getTemplate().caches.getCallLoop(pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1), pc);
            }
        }
        throw new AssertionError("No loop");
    }

    private static StackFrame frame(VirtualMachine virtualMachine, JSBytecodeFunction loop, JSValue... args) {
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        for (int i = args.length; i < frame.locals.length; i++) {
            frame.locals[i] = JSNumber.of(0);
        }
        return frame;
    }

    private static ValueLoop plan(JSBytecodeFunction function) {
        return LoopPlans.find(function);
    }

    /** The operations of the first loop, which need not be a counted one. */
    private static Integer[] steps(JSBytecodeFunction function) {
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                int header = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                NumericLoop loop = function.getTemplate().caches.sampleLoop(header, pc);
                ValueLoop plan = loop instanceof NumericLoop.General general ? general.values : plan(function);
                return Arrays.stream(plan.steps).map(ValueLoop.Step::opcode).toArray(Integer[]::new);
            }
        }
        throw new AssertionError("No loop");
    }
}
