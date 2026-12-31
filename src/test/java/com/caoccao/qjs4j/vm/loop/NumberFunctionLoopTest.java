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
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** Hot loops that call built-in functions of numbers, which a register plan computes itself. */
public class NumberFunctionLoopTest extends BaseJavetTest {
    private ValueLoop plan(String source) {
        return plan(source, JSUndefined.INSTANCE);
    }

    private ValueLoop plan(String source, JSValue argument) {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("(" + source + ")");
        for (int i = 0; i < 3; i++) {
            loop.call(context, JSUndefined.INSTANCE, JSNumber.of(20_000), argument);
            assertThat(context.hasPendingException()).isFalse();
        }
        return LoopPlans.find(loop);
    }

    @Test
    public void testArguments() {
        assertStringWithJavet("""
                const run = (n) => {
                  let s = 0, t = 0;
                  for (let i = 0; i < n; i++) {
                    s += Math.max(i & 7, 3, i & 15) + Math.min(i & 3, 1, 2, i & 1) - Math.max(i & 31);
                    s += Math.floor(i / 3, i, 'x') + Math.trunc(i / 7, null) + Math.max(2, 5, i % 9);
                    t += Math.imul(i) + (Math.pow(i) ? 1 : 2);
                  }
                  return [s, t].join();
                };
                run(5000)
                """,
                """
                        const results = [];
                        for (let i = 0; i < 3000; i++) {
                          results[i & 7] = [Math.max(), Math.min(), Math.floor(), Math.pow(i), Number(), isNaN(), Math.max(...[i & 3, 2])];
                        }
                        results.join()
                        """,
                """
                        const max = Math.max;
                        let s = 0;
                        for (let i = 0; i < 3000; i++) s += max(...[i & 3, 2, i & 7]);
                        String(s)
                        """, """
                        const { floor, max } = Math;
                        const near = (a, b) => max(Math.abs(a), Math.abs(b));
                        const clamp = (value, low, high) => Math.min(Math.max(value, low), high);
                        let s = 0;
                        for (let i = 0; i < 5000; i++) s += floor(near(i % 7 - 3, 2.5)) + clamp(i % 100, 10, 50);
                        String(s)
                        """);
    }

    @Test
    public void testExactReadsAndCallsOfOtherFunctions() {
        // The array holds integers, so the sum is one. The call can leave the loop in a way of its own.
        assertStringWithJavet("""
                const run = (values, digits) => {
                  let s = 0, t = 0;
                  for (let i = 0; i < 5000; i++) {
                    s += values[i & 3];
                    t += (i / 3).toFixed(digits).length;
                  }
                  return s + ':' + t;
                };
                const attempt = (values, digits) => {
                  try { return run(values, digits); } catch (error) { return error.message; }
                };
                [run([1, 2, 3, 4], 1), run([1, 2, 3, 4], 2), run([1, 2.5, 3, 4], 1), attempt([1, 2, 3, 4], 101)].join()
                """);
        ValueLoop plan = plan("""
                (n) => {
                  const values = [1, 2, 3, 4];
                  let s = 0, t = 0;
                  for (let i = 0; i < n; i++) {
                    s += values[i & 3];
                    t += (i / 3).toFixed(1).length;
                  }
                  return s + t;
                }
                """);
        assertThat(plan.compiled).isNotNull();
    }

    @Test
    public void testFunctions() {
        assertStringWithJavet(
                """
                                // Each function has a loop of its own, whose plan computes it.
                        const numbers = [-0, 0, 0.5, -0.5, 0.49999999999999994, 1.5, -1.5, 2.5, -2.5, 7, -8, 2 ** 31, -(2 ** 31),
                          2 ** 32 + 3, 2 ** 52 + 1, 1e300, Infinity, -Infinity, NaN];
                        const show = (value) => Object.is(value, -0) ? '-0' : String(value);
                        const run = (expression) => {
                          const loop = new Function('numbers', 'n', `
                            const results = [];
                            for (let i = 0; i < n; i++) {
                              const a = numbers[i % 19], b = numbers[(i * 7 + 3) % 19];
                              results[i % 361] = ${expression};
                            }
                            return results;`);
                          return loop(numbers, 4000).map(show).join();
                        };
                        const expressions = ['Math.floor(a)', 'Math.ceil(a)', 'Math.round(a)', 'Math.trunc(a)', 'Math.abs(a)',
                          'Math.sign(a)', 'Math.sqrt(a)', 'Math.fround(a)', 'Math.max(a, b)', 'Math.min(a, b)', 'Math.imul(a, b)',
                          'Math.clz32(a)', 'Math.pow(a, 2)', 'a ** 0.5', '2 ** (b % 8)', 'a >>> b', 'a >>> 0', 'a >>> 5', 'a >>> 32',
                          'Number(a)', 'isNaN(a)', 'isFinite(a)', 'Number.isNaN(b)', 'Number.isFinite(b)', 'Number.isInteger(a)',
                          'Number.isSafeInteger(a)', 'Number.isInteger(a) ? a : b', '!isNaN(a) && isFinite(b) ? a - b : -1',
                          'isNaN(a) + 1', 'isNaN(a) === Number.isNaN(b)', '1 / Math.max(-0, a)', '1 / Math.min(a, 0)',
                          'Math.max(a, b, 1)', 'Math.floor(a) | 0', '(a >>> 1) - (b >>> 0)', 'Math.round(a) % 7', '-Math.floor(-a)'];
                        expressions.map(run).join('|')
                        """);
        // The last digits of these can differ.
        assertStringWithJavet(
                """
                        const names = ['acos', 'acosh', 'asin', 'asinh', 'atan', 'atanh', 'cbrt', 'cos', 'cosh', 'exp', 'expm1', 'log',
                          'log10', 'log1p', 'log2', 'sin', 'sinh', 'tan', 'tanh'];
                        const loops = names.map((name) => new Function('n',
                          `let s = 0; for (let i = 0; i < n; i++) s += Math.${name}((i % 9) / 10) || 1; return s;`));
                        const hypot = (n) => { let s = 0; for (let i = 0; i < n; i++) s += Math.hypot(i % 5, 3) + Math.hypot(i % 3, 2, 1); return s; };
                        const atan2 = (n) => { let s = 0; for (let i = 0; i < n; i++) s += Math.atan2(i % 5, 3); return s; };
                        [...loops, hypot, atan2].map((loop) => loop(3000).toPrecision(9)).join()
                        """);
    }

    @Test
    public void testHashes() {
        assertStringWithJavet(
                """
                        const hash = (n, seed) => {
                          let h = seed;
                          for (let i = 0; i < n; i++) {
                            h ^= i & 255;
                            h = Math.imul(h, 16777619) >>> 0;
                          }
                          return h;
                        };
                        const random = (n, state) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            state = (state + 0x6D2B79F5) | 0;
                            let t = Math.imul(state ^ (state >>> 15), 1 | state);
                            t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
                            s += ((t ^ (t >>> 14)) >>> 0) / 4294967296;
                          }
                          return s;
                        };
                        const shift = (n) => { let s = 0; for (let i = 0; i < n; i++) s = (s * 31 + i) >>> 0; return s; };
                        [hash(5000, 2166136261), hash(5000, 0.5), hash(5000, -1), hash(5000, '7'), random(5000, 1), random(5000, 2.5), shift(5000)].join()
                        """);
    }

    @Test
    public void testIntegerRanges() {
        assertStringWithJavet(
                """
                        const run = (points, n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) s += Math.max(i & 1, points[i & 3].x * 0.5) + Math.min(points[i & 3].x / 4, i & 3);
                          return s;
                        };
                        [run([{ x: 1 }, { x: 2 }, { x: 3 }, { x: -4 }], 4000), run([{ x: 0.5 }, { x: -0 }, { x: 1e12 }, { x: 7 }], 4000)].join()
                        """,
                """
                        let s = 0;
                        for (let i = 0; i < 4000; i++) s += Math.max(i & 1, i << 20) * 3 - Math.min(i << 20, i & 1) * 5;
                        String(s)
                        """,
                """
                        const run = (points, n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) s = (s + Math.imul(points[i & 3].x + i, 3)) | 0;
                          return s;
                        };
                        [run([{ x: 1 }, { x: 2 }, { x: 3 }, { x: 4 }], 4000), run([{ x: 0.5 }, { x: NaN }, { x: 1e12 }, { x: 2147483647 }], 4000)].join()
                        """,
                """
                        let s = 0, t = 0, u = 0;
                        for (let i = 0; i < 4000; i++) { s += (i - 2000) >>> 32; t += (i - 2000) >>> 33; u += (i - 2000) >>> i; }
                        [s, t, u].join()
                        """,
                """
                        const flags = [];
                        for (let i = 0; i < 4000; i++) { flags[i & 3] = Number.isInteger(2.5); flags[4 + (i & 3)] = isFinite(i & 1); }
                        flags.join()
                        """);
        assertThat(plan("""
                (n) => { let s = 0; for (let i = 0; i < n; i++) s += Math.max(i & 1, i << 20) * 3; return s; }
                """).compiled).isNotNull();
    }

    @Test
    public void testInterrupt() throws InterruptedException {
        assertHostInterrupt(context, "for (let i = 0, s = 0; i < Infinity; i++) s = Math.max(s, Math.floor(i / 2));");
        context.getRuntime().clearInterrupt();
        // A plan charges what the interpreter does for a call, which is one instruction.
        ValueLoop plan = plan("(n) => { let s = 0; for (let i = 0; i < n; i++) s += Math.min(i & 7, 3); return s; }");
        ValueLoop twice = plan("""
                (n) => { let s = 0; for (let i = 0; i < n; i++) s += Math.min(Math.min(i & 7, 3), 3); return s; }
                """);
        ValueLoop power = plan("(n) => { let s = 0; for (let i = 0; i < n; i++) s += (i & 7) ** 3; return s; }");
        assertThat(twice.handlerCost - plan.handlerCost).isOne();
        assertThat(plan.handlerCost).isEqualTo(power.handlerCost);
    }

    @Test
    public void testMixedValues() {
        // The first plan expects numbers. The next one leaves the test to the function, and covers every iteration.
        ValueLoop plan = plan("""
                (n) => {
                  const values = [1, 'a', 2.5, null, 7, undefined, 3, true];
                  let count = 0;
                  for (let i = 0; i < n; i++) {
                    if (Number.isInteger(values[i & 7])) count++;
                    if (isNaN(values[i & 7])) count++;
                  }
                  return count;
                }
                """);
        assertThat(count(plan, ValueLoop.EVALUATE)).isZero();
        assertThat(count(plan, ValueLoop.CALL)).isEqualTo(2);
        assertThat(plan.compiled).isNotNull();
        assertThat(plan.skip).isZero();
    }

    /** A method that the loop looks up can have the name of a property that it assigns. */
    @Test
    public void testNamesOfProperties() {
        assertStringWithJavet("""
                const values = Array.from({ length: 100 }, (value, index) => (index * 37 % 101) / 3 - 9);
                class Range {
                  min = Infinity; max = -Infinity;
                  add(value) { this.min = Math.min(this.min, value); this.max = Math.max(this.max, value); }
                }
                const range = new Range(), stats = { min: Infinity, max: -Infinity, floor: 0 };
                for (let i = 0; i < 5000; i++) {
                  const value = values[i % 100];
                  range.add(value);
                  stats.min = Math.min(stats.min, value);
                  stats.max = Math.max(stats.max, value);
                  stats.floor = Math.floor(stats.max);
                }
                [range.min, range.max, stats.min, stats.max, stats.floor].join()
                """,
                """
                        const own = Object.getOwnPropertyDescriptors(Math);
                        const run = (target, library, n) => {
                          let s = 0;
                          try {
                            for (let i = 0; i < n; i++) { s += library.max(i & 7, 3); target.max = i < 1500 ? target.max : Math.min; }
                            return s;
                          } catch (error) {
                            return error.message;
                          } finally {
                            Object.defineProperties(Math, own);
                          }
                        };
                        const target = { max: Math.max };
                        [run({ max: 0 }, Math, 3000), run(Math, Math, 3000), run({ max: 0 }, Math, 3000), run(target, { __proto__: target }, 3000),
                          run({ max: Math.max }, { __proto__: { max: Math.max } }, 3000), run(target, target, 3000)].join()
                        """,
                """
                        const objects = [{ max: 1 }, Math], original = Math.max;
                        let s = 0;
                        for (let i = 0; i < 6000; i++) {
                          s += Math.max(i & 7, 3);
                          // Every now and then, the next iteration finds another function.
                          objects[i & 1].max = i % 700 === 501 ? Math.min : original;
                        }
                        Math.max = original;
                        String(s)
                        """);
        ValueLoop plan = plan("""
                (n) => {
                  const stats = { max: 0 };
                  for (let i = 0; i < n; i++) stats.max = Math.max(stats.max, i % 1000);
                  return stats.max;
                }
                """);
        assertThat(count(plan, ValueLoop.EVALUATE)).isOne();
        assertThat(count(plan, GeneralValueLoop.PUT_VALUE)).isZero();
    }

    @Test
    public void testPlans() {
        ValueLoop plan = plan("""
                (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += Math.max(Math.floor(Math.sqrt(i)), i & 7, 3) + (i ** 2 >>> 1);
                  return s;
                }
                """);
        // The maximum of three numbers takes two steps.
        assertThat(count(plan, ValueLoop.EVALUATE)).isEqualTo(5);
        assertThat(count(plan, ValueLoop.SHR)).isOne();
        assertThat(count(plan, ValueLoop.CALL)).isZero();
        assertThat(count(plan, ValueLoop.BOX)).isZero();
        assertThat(plan.compiled).isNotNull();

        // A test ends in a branch without a boolean.
        plan = plan("""
                (n) => {
                  let count = 0;
                  for (let i = 0; i < n; i++) if (Number.isInteger(i / 4) && !isNaN(i)) count++;
                  return count;
                }
                """);
        assertThat(count(plan, ValueLoop.EVALUATE)).isEqualTo(2);
        assertThat(count(plan, BranchingValueLoop.NONZERO)).isEqualTo(2);
        assertThat(count(plan, BranchingValueLoop.TEST)).isZero();

        // The function computes what the conversion of a string gives.
        plan = plan("""
                (n) => {
                  const words = ['1', '2.5', 'x', ''];
                  let s = 0;
                  for (let i = 0; i < n; i++) s += Number(words[i & 3]) > 1 ? 1 : 0;
                  return s;
                }
                """);
        assertThat(count(plan, ValueLoop.CALL)).isOne();
        assertThat(count(plan, ValueLoop.EVALUATE)).isZero();

        // What every iteration computes from the same numbers takes no step of it.
        plan = plan("""
                (n) => {
                  let s = 0, i = 0;
                  while (i < Math.floor(n / 2)) { s += i; i++; }
                  return s;
                }
                """);
        assertThat(count(plan, ValueLoop.EVALUATE)).isZero();
        assertThat(((GeneralValueLoop) plan).invariants).anyMatch(step -> step.opcode() == ValueLoop.EVALUATE);
    }

    @Test
    public void testReplacedFunctions() {
        assertStringWithJavet("""
                const { floor, max, abs } = Math, log = [];
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += Math.floor(i / 2) + Math.max(i & 3, 1);
                  return s;
                };
                log.push(run(3000));
                let calls = 0;
                Math.floor = (x) => { calls++; return floor(x) + 1; };
                log.push(run(3000), calls);
                Math.floor = abs;
                log.push(run(3000));
                delete Math.max;
                try { run(3000); } catch (error) { log.push(error.message); }
                Math.max = Math.min;
                log.push(run(3000));
                Object.defineProperty(Math, 'floor', { get() { calls++; return floor; }, configurable: true });
                log.push(run(3000), calls);
                Object.defineProperty(Math, 'floor', { value: floor, writable: true, configurable: true });
                Math.max = max;
                log.push(run(3000));
                log.join()
                """, """
                const log = [], original = Math.round;
                const run = (n, at) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i === at) Math.round = (x) => -x;
                    s += Math.round(i / 4);
                  }
                  return s;
                };
                log.push(run(3000, -1), run(3000, 1500), run(3000, -1));
                Math.round = original;
                log.push(run(3000, -1));
                log.join()
                """, """
                const functions = [Math.floor, Math.ceil, (x) => x * 2, Math.abs, Number.isInteger];
                const run = (compute, n) => { let s = 0; for (let i = 0; i < n; i++) s += compute(i / 4); return s; };
                const log = [];
                for (let k = 0; k < 10; k++) log.push(run(functions[k % 5], 2500));
                let s = 0;
                for (let i = 0; i < 5000; i++) s += functions[i % 5](i / 3);
                [log, s].join()
                """, """
                const run = (n, last) => {
                  let s = 0, compute = Math.floor;
                  for (let i = 0; i < n; i++) {
                    s += compute(i / 7);
                    if (i === last) compute = Math.ceil;
                  }
                  return s;
                };
                [run(4000, 2300), run(4000, 1), run(4000, 3999)].join()
                """, """
                const run = (n, limit) => {
                  let s = 0, compute = Math.floor;
                  for (let i = 0; i < n; i++) {
                    if (i > limit) s += Math.missing(i);
                    else if (i % 5 === 0) s += Math.trunc(i / 3);
                    if (i === 2000) compute = Math.ceil;
                    s += compute(i / 7);
                  }
                  return s;
                };
                const log = [run(4000, 5000)];
                try { run(4000, 3000); } catch (error) { log.push(error.message); }
                log.join()
                """);
    }

    @Test
    public void testSeveralRealms() {
        JSBytecodeFunction run = (JSBytecodeFunction) context.eval("""
                ((math, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += math.floor(i / 2);
                  return s;
                })
                """);
        JSNumber count = JSNumber.of(5000);
        assertNumberValue(run.call(context, JSUndefined.INSTANCE, context.eval("Math"), count), 6247500);
        try (JSContext other = context.getRuntime().createContext()) {
            assertNumberValue(run.call(context, JSUndefined.INSTANCE, other.eval("Math"), count), 6247500);
        }
        assertNumberValue(run.call(context, JSUndefined.INSTANCE, context.eval("Math"), count), 6247500);
    }

    @Test
    public void testStoresIntoObjects() {
        assertStringWithJavet("""
                const points = Array.from({ length: 8 }, (value, index) => ({ x: index / 3, y: 0, whole: false }));
                const sizes = new Float64Array(16), flags = [];
                for (let i = 0; i < 5000; i++) {
                  const point = points[i & 7];
                  point.y = Math.max(point.y, Math.round(point.x * i)) % 1000;
                  point.whole = Number.isInteger(point.x);
                  sizes[Math.min(i, 15)] += Math.abs(point.y - 5);
                  flags[i & 15] = isFinite(point.y / (i & 1));
                }
                [points.map(({ x, y, whole }) => [x, y, whole]), Array.from(sizes), flags].join()
                """);
    }

    /** A loop that meets several functions in one place calls them. Other loops with the same code share its plan. */
    @Test
    public void testVaryingFunctions() {
        disableCompiledFunctions();
        JSBytecodeFunction run = (JSBytecodeFunction) context.eval("""
                ((compute, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += compute(i / 4) + Math.trunc(i / 8);
                  return s;
                })
                """);
        JSValue floor = context.eval("Math.floor");
        JSValue ceil = context.eval("Math.ceil");
        JSNumber count = JSNumber.of(4000);
        for (int i = 0; i < 20; i++) {
            assertNumberValue(run.call(context, JSUndefined.INSTANCE, floor, count), 2996000);
            assertNumberValue(run.call(context, JSUndefined.INSTANCE, ceil, count), 2999000);
        }
        ValueLoop plan = LoopPlans.find(run);
        // The other function stays the same.
        assertThat(count(plan, ValueLoop.CALL)).isOne();
        assertThat(count(plan, ValueLoop.EVALUATE)).isOne();
        assertThat(plan.skip).isZero();

        assertStringWithJavet(
                """
                        const run = (compute, n) => { let s = 0; for (let i = 0; i < n; i++) s += compute(i / 4, 7); return s; };
                        const functions = [Math.max, Math.min, Math.pow, Math.imul, Number, (x) => -x, Math.floor, Number.isInteger, isNaN, parseInt];
                        const log = [];
                        for (let k = 0; k < 40; k++) log.push(run(functions[k * 7 % 10], 700));
                        log.join()
                        """,
                """
                        const top = (values) => { let s = -1; for (let i = 0; i < values.length; i++) s = Math.max(s, values[i]); return s; };
                        const numbers = Array.from({ length: 500 }, (value, index) => index / 3), log = [];
                        for (let k = 0; k < 60; k++) log.push(top(k % 20 < 10 ? numbers : k % 20 < 15 ? numbers.map(String) : [...numbers, 'x', null]));
                        log.join()
                        """);
    }

    private static long count(ValueLoop plan, int opcode) {
        return Arrays.stream(plan.steps).filter(step -> step.opcode() == opcode).count();
    }
}
