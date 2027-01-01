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
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.exceptions.JSTerminationException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Hot loops that sort short arrays, or change arrays with other built-in methods. The plan of such a loop makes the
 * changes at once and takes them back if the interpreter has to repeat an iteration. Compared with V8.
 */
public class ArrayChangeLoopTest extends BaseJavetTest {
    /** Compare scripts with V8, and make sure that a plan of their function {@code run} has completed batches. */
    private void assertNests(String... scripts) {
        assertStringWithJavet(scripts);
        for (String script : scripts) {
            LoopPlans.requireNest(createRuntime(), script);
        }
    }

    /** Compare scripts with V8, and with the interpreter when it leaves the loops to plans. */
    private void assertPlans(String... scripts) {
        assertStringWithJavet(scripts);
        for (String script : scripts) {
            try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
                LoopPlans.runWithPlans(context, script);
            }
        }
    }

    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }

    /** Two names can mean one array, and a loop can go through the array that its body changes. */
    @Test
    public void testAliases() {
        assertNests("""
                const run = (n) => {
                  const a = [5, 3, 8, 1], b = [a, a, [4, 2]];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const x = b[i % 3];
                    a[0] = i & 7;
                    x.sort((p, q) => p - q);
                    s = (s * 3 + a[0] + x[1]) | 0;
                    x.reverse();
                    s = (s * 3 + a[0] + a.length) | 0;
                  }
                  return s + ':' + b.join('/');
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  const list = [3, 1, 2, 6, 5];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list[i % 5] = i & 15;
                    for (const x of list) {
                      s = (s * 5 + x) | 0;
                      if (x & 1) list.sort((p, q) => q - p);
                    }
                    list.forEach((x, k) => { if (k === 1) list.reverse(); s = (s * 7 + x) | 0; });
                  }
                  return s + ':' + list;
                };
                [run(300), run(5000), run(5000)].join()
                """);
        // The loop has read ahead in the array.
        assertPlans("""
                const run = (n) => {
                  const list = Array.from({ length: n }, (_, i) => (i * 7) % 31), other = [2, 1];
                  let s = 0, i = 0;
                  for (const x of list) {
                    s = (s * 5 + x) | 0;
                    const target = i % 100 === 99 ? list : other;
                    if (i++ % 100 === 98) list.fill(4, -3);
                    target.reverse();
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """);
    }

    /** How often and with what a sort calls its function does not depend on whether a plan runs it. */
    @Test
    public void testComparisons() {
        String script = """
                const run = (n, size) => {
                  const list = Array.from({ length: size }, (_, k) => (k * 7) % 11), log = [];
                  let calls = 0, order = 0;
                  for (let i = 0; i < n; i++) {
                    list[i % size] = (i * 5) % 13;
                    const sorted = list.slice().sort((x, y) => { calls++; order = (order * 31 + x * 16 + y) | 0; return x - y; });
                    if (i % 100 === 0) log.push(calls, order, sorted.join(''));
                  }
                  return log.join();
                };
                [1, 2, 3, 5, 8, 14, 15, 16, 17].map((size) => run(1500, size)).join('|')
                """;
        String expected;
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(Long.MAX_VALUE));
                JSContext context = runtime.createContext()) {
            expected = context.eval(script).toString();
        }
        assertThat(context.eval(script)).hasToString(expected);
        try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
            LoopPlans.runWithPlans(context, script);
        }
        // A result that is not a number, or the same as 0, leaves the elements where they are.
        assertPlans(
                """
                        const run = (compare) => {
                          const out = [];
                          for (let i = 0; i < 1500; i++) {
                            const sorted = [3, i & 3, 2, 5].sort(compare);
                            if (i % 300 < 4) out.push(sorted.join(''));
                          }
                          return out.join();
                        };
                        [(x, y) => x > y ? 1 : -1, () => NaN, () => -0, () => undefined, (x, y) => String(x - y), () => null, (x, y) => ({ valueOf: () => x - y }),
                          (x, y) => (x - y) / 100, (x, y) => (x - y) * Infinity].map(run).join('|')
                        """);
    }

    /** Copies of arrays that a plan makes. The elements of a copy are its own. */
    @Test
    public void testCopies() {
        assertNests(
                """
                        const run = (n) => {
                          const list = [5, 1, 4], nested = [1, [2, [3, [4]]], [], [5]], out = [];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            list[i % 3] = i & 7;
                            const part = list.slice(1), tail = list.slice(-2, i & 3), all = list.toReversed(), other = list.with(-1, i & 3), flat = nested.flat();
                            part[0] = 9;
                            all.push(1);
                            s = (s * 3 + part.length + tail.length * 5 + all[0] + other[2] + flat.length) | 0;
                            for (const x of flat.flat(Infinity)) s = (s + x) | 0;
                            if (i % 500 === 0) out.push(list, part, tail, all, other);
                          }
                          return s + ':' + out.map((x) => x.join('')).join('/');
                        };
                        [run(300), run(5000), run(5000)].join()
                        """);
    }

    /** What a plan has changed before a failure is as it was when the interpreter repeats the iteration. */
    @Test
    public void testFailures() {
        assertNests(
                """
                        const run = (n) => {
                          const list = [4, 2, 6, 3, 1], log = [], items = Array.from({ length: n }, (_, i) => i % 200 === 199 ? { valueOf() { log.push(list.join('')); return 1; } } : i & 3);
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            list.sort((x, y) => x - y);
                            const last = list.pop(), first = list.shift();
                            list.unshift(last, first);
                            list.reverse();
                            const cut = list.splice(1, 2);
                            list.push(cut[1]);
                            list.fill(cut[0], 2);
                            for (let j = 0; j < 2; j++) s = (s * 3 + list[j]) | 0;
                            s = (s + items[i]) | 0;
                            list.push(i % 9);
                            list[1] = i & 5;
                          }
                          return s + ':' + list + ':' + log;
                        };
                        [run(300), run(5000), run(5000)].join('|')
                        """,
                """
                        const run = (n) => {
                          const list = ['d', 'b', 'e'], log = [];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            try {
                              const last = list.pop();
                              list.unshift(last);
                              list.sort((x, y) => { if (i % 150 === 149 && x === 'b') throw new Error(list.join('')); return x < y ? -1 : 1; });
                              list.push(list.shift());
                            } catch (e) {
                              log.push(e.message);
                              list.reverse();
                            }
                            s = (s * 3 + list[0].charCodeAt(0)) | 0;
                          }
                          return s + ':' + list + ':' + log;
                        };
                        [run(300), run(5000), run(5000)].join('|')
                        """);
    }

    /** An array that a plan declines goes the ordinary way, which can throw, run accessors or leave holes. */
    @Test
    public void testHolesAndFrozenArrays() {
        assertPlans(
                """
                        const log = [], show = (a) => Array.isArray(a) ? Array.from({ length: a.length }, (_, i) => i in a ? String(a[i]) : '_').join('') : String(a);
                        const specials = [() => [3, , 1], () => [3, undefined, 1], () => ['c', undefined, , 'a'], () => [], () => Object.freeze([]), () => Object.freeze([3, 1, 2]),
                          () => Object.defineProperty([3, 1, 2], 1, { get() { log.push('get'); return 7; }, set(v) { log.push('set' + v); }, configurable: true }),
                          () => Object.defineProperty([3, 1, 2], 'length', { writable: false }), () => Object.preventExtensions([3, 1, 2]), () => Object.assign([3, 1, 2], { extra: 1 }),
                          () => Object.setPrototypeOf([3, , 1], { __proto__: Array.prototype, 1: 9 })];
                        const calls = ['sort((x, y) => x - y)', 'toSorted((x, y) => x - y)', 'pop()', 'shift()', 'unshift(1)', 'reverse()', 'fill(2, 1)', 'splice(0, 1)', 'slice(1)', 'flat()', 'toReversed()', 'with(0, 5)', 'push(8)'];
                        for (const call of calls) {
                          // Each function has a loop of its own with only one of the calls.
                          const run = new Function('special', 'log', `
                            const other = [5, 1, 4];
                            let s = 0, kept = 0;
                            for (let i = 0; i < 5500; i++) {
                              const list = i === 5000 ? special : other;
                              other[1] = i & 3;
                              let r = 0;
                              try { r = list.${call}; } catch (e) { log.push(e.name); }
                              s = (s * 3 + (typeof r === 'number' ? r : typeof r === 'object' ? r.length : 1) + list.length) | 0;
                              if (i === 5000) kept = r;
                              if (other.length < 3) other.push(7);
                              if (other.length > 3) other.pop();
                            }
                            return [s, kept];`);
                          for (const special of specials) {
                            const list = special(), [s, kept] = run(list, log);
                            log.push(s, show(list), show(kept));
                          }
                        }
                        log.join()
                        """);
    }

    /** An array is as it was before the iteration that the host ends. */
    @Test
    public void testInterrupts() {
        context.eval("""
                const list = [1, 2, 3, 4];
                const endless = () => {
                  for (let i = 0;; i++) {
                    list.sort((x, y) => (x + i) % 4 - (y + i) % 4);
                    for (let j = 0; j < 40; j++) list.push(list.shift());
                    list.push(list.splice(1, 1)[0]);
                  }
                };
                """);
        for (int round = 0; round < 5; round++) {
            Thread stop = new Thread(() -> {
                try {
                    Thread.sleep(30);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                context.getRuntime().requestInterrupt();
            });
            stop.start();
            try {
                assertThatThrownBy(() -> context.eval("endless()")).isInstanceOf(JSTerminationException.class);
            } finally {
                context.getRuntime().clearInterrupt();
            }
            assertThat(context.eval("list.slice().sort().join('')")).hasToString("1234");
        }
    }

    /** The stores into an array that only the iteration knows wait for its end, unless a method needs them before. */
    @Test
    public void testLocalArrays() {
        assertNests("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const a = [3, 1, 2];
                    a[0] = i & 7;
                    const sorted = a.toSorted((x, y) => x - y);
                    a[1] = i & 3;
                    a.reverse();
                    s = (s * 3 + sorted[0] * 100 + a[0] * 10 + a[2]) | 0;
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const a = [3, 1, 2];
                    a[0] = i & 7;
                    a.reverse();
                    s = (s * 3 + a[0] * 10 + a[2]) | 0;
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const a = [3, 1, 2];
                    a[0] = i & 7;
                    s = (s * 3 + a.toSorted((x, y) => x - y)[i % 3]) | 0;
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const a = new Array(4).fill(i & 3), b = i & 1 ? a : [5, 6], c = a.slice(1);
                    b[1] = i & 7;
                    a.unshift(9, i & 5);
                    c.push(a.pop());
                    const [x, y] = a.splice(1, 2);
                    s = (s * 3 + x + y * 10 + a.length * 100 + b.length + c[3]) | 0;
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """);
    }

    /** The log only keeps so much of the arrays that a function changes in a loop. */
    @Test
    public void testLongArrays() {
        assertPlans(
                """
                        const change = (list, count) => {
                          let c = 0;
                          for (let j = 0; j < count; j++) { list.fill(j, j & 1); c = (c * 3 + list[0] + list[list.length - 1]) | 0; }
                          return c;
                        };
                        const run = (n) => {
                          const small = [1, 2, 3], big = Array.from({ length: 8000 }, (_, i) => i);
                          let s = 0;
                          for (let i = 0; i < n; i++) s = (s * 3 + (i % 1000 === 700 ? change(big, 200) : change(small, 3))) | 0;
                          return s;
                        };
                        [run(300), run(5000), run(5000)].join()
                        """,
                """
                        const take = (list, count) => {
                          let c = 0;
                          for (let j = 0; j < count; j++) { const part = list.splice(j & 3, 2); c = (c * 3 + part.length + (part[1] ?? 1)) | 0; part.push(j); list.push(part[0], j); }
                          return c;
                        };
                        const run = (n) => {
                          const small = [1, 2, 3], big = Array.from({ length: 8000 }, (_, i) => i & 1 ? i : 'x' + i);
                          let s = 0;
                          for (let i = 0; i < n; i++) s = (s * 3 + (i % 1000 === 700 ? take(big, 200) : take(small, 3))) | 0;
                          return s + ':' + small + big.slice(-5);
                        };
                        [run(300), run(5000), run(5000)].join()
                        """);
    }

    /** A loop with the test at its end is a part of the plan as well. */
    @Test
    public void testLoopsWithTheTestAtTheEnd() {
        assertNests("""
                const digits = (x) => { let c = 0; do { c += x % 10; x = (x / 10) | 0; } while (x > 0); return c; };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s * 3 + digits(i * 37)) | 0;
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """,
                """
                        const find = (list, x) => { let low = 0, high = list.length; do { const middle = (low + high) >> 1; if (list[middle] < x) low = middle + 1; else high = middle; } while (low < high); return low; };
                        const run = (n) => {
                          const list = [1, 4, 6, 9, 12, 15, 20];
                          let s = 0;
                          for (let i = 0; i < n; i++) s = (s * 3 + find(list, i % 23)) | 0;
                          return s;
                        };
                        [run(300), run(5000), run(5000)].join()
                        """);
    }

    /** Flattening an array reads the arrays in it, too, which can wait for a store. */
    @Test
    public void testNestedArrays() {
        assertPlans("""
                const run = (n) => {
                  const grid = [[0, 0], [0, 0]];
                  let s = 0;
                  for (let i = 0; i < n; i++) { grid[i & 1][0] = i; s += grid.flat()[(i & 1) * 2]; }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const row = [1], rows = [row, [2, [3, row]]];
                    rows[1].push(i);
                    row[0] = i & 7;
                    s = (s * 3 + rows.flat().length + rows.flat(Infinity)[3]) | 0;
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """);
    }

    /** An array pattern stays at the end of what it reads, even if there is more by the time of the next value. */
    @Test
    public void testPatternsAtTheEnd() {
        assertPlans("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const list = [];
                    const [a = list.unshift(1, 2), b = 7, ...rest] = list;
                    s = (s * 3 + a * 10 + b + rest.length) | 0;
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  const list = [3], other = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list.pop();
                    const [a = (list.push(i & 3), list.push(2), 5), b = 7] = list;
                    const [c, d = list.push(8), e = 9] = list;
                    [other[list.push(4) & 1], other[2]] = list;
                    s = (s * 3 + a * 10 + b + c + d + e + other[2]) | 0;
                    list.splice(0);
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const set = new Set(), map = new Map(), list = [];
                    const [a = set.add(1).add(2).size, b = 7] = set;
                    const [c = map.set(1, 2).set(3, 4).size, d = 8] = map;
                    const [e = list.push(1), f = list.push(2)] = list.values();
                    s = (s * 3 + a * 10 + b + c + d + e + f) | 0;
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """);
    }

    /** What an iteration reads before a change is not the same each time. */
    @Test
    public void testReadsBeforeChanges() {
        assertNests("""
                const run = (n) => {
                  const a = [3, 1, 2, 0];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s = (s * 3 + a[0] + a[2] * 10 + a.length) | 0;
                    a.reverse();
                  }
                  return s + ':' + a;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  const a = [3, 1, 2, 0];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s = (s * 3 + a[0] + a[2] * 10 + a.length) | 0;
                    a.push(a.shift());
                  }
                  return s + ':' + a;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  const a = [3, 1, 2, 0];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s = (s * 3 + a[0] + a[2] * 10 + a.length) | 0;
                    if (i & 1) a.pop(); else a.unshift(i & 7);
                  }
                  return s + ':' + a;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  const a = [3, 1, 2, 0];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s = (s * 3 + a[0] + a[2] * 10 + a.length) | 0;
                    a.sort((x, y) => (x + i) % 4 - (y + i) % 4);
                  }
                  return s + ':' + a;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  const a = [3, 1, 2, 0];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s = (s * 3 + a[0] + a[2] * 10 + a.length) | 0;
                    a.splice(i & 1, 1);
                    a.push(i & 7);
                    a.fill(i & 3, 3);
                  }
                  return s + ':' + a;
                };
                [run(300), run(5000), run(5000)].join()
                """);
        // An array pattern takes the values one after another, and a default value can change the array in between.
        assertPlans("""
                const run = (n) => {
                  const a = [3, undefined, 2, 0, 5, 1];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const [x, y = a.pop() ?? 7, z] = a;
                    a.push(i & 3);
                    s = (s * 3 + x + y * 10 + z * 100) | 0;
                    for (const [p, q = a.reverse().length] of [[i & 1], a]) s = (s * 5 + p + q) | 0;
                    a[1] = i % 3 ? undefined : 4;
                  }
                  return s + ':' + a;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  const a = [], box = [0, 0];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    a.push(i & 7);
                    for (box[a.pop() & 1] of a) s = (s * 3 + box[0] + box[1] * 10) | 0;
                  }
                  return s + ':' + a;
                };
                [run(300), run(5000), run(5000)].join()
                """);
    }

    /** The methods can be others from some point on. */
    @Test
    public void testReplacedMethods() {
        assertPlans(
                """
                        const { sort, pop, slice } = Array.prototype, out = [];
                        const run = (n) => {
                          const list = [3, 1, 2];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const x = list.slice().sort((p, q) => p - q).pop();
                            s = (s * 3 + x) | 0;
                            if (i === 700) Array.prototype.pop = function () { return 7; };
                            if (i === 900) Array.prototype.pop = pop;
                            if (i === 1100) Array.prototype.sort = function (compare) { return sort.call(this, (x, y) => compare(y, x)); };
                            if (i === 1300) Array.prototype.sort = sort;
                            if (i === 1400) list.slice = () => [9];
                            if (i === 1450) delete list.slice;
                          }
                          return s;
                        };
                        [run(300), run(2000), run(300)].join()
                        """,
                """
                        class Sorted extends Array { static get [Symbol.species]() { return Array; } }
                        const run = (n) => {
                          const lists = [[3, 1, 2], Sorted.from([6, 4, 5])];
                          let s = '';
                          for (let i = 0; i < n; i++) {
                            const list = lists[i > 1000 ? i & 1 : 0], copy = list.slice(1), sorted = list.toSorted((x, y) => y - x);
                            if (i % 500 === 499) s += [copy instanceof Sorted, sorted instanceof Sorted, list.splice(0, 0) instanceof Sorted, copy.sort((x, y) => x - y)].join('');
                            if (i === 1200) list.constructor = { [Symbol.species]: function (length) { return { length: 0, made: length }; } };
                          }
                          return s;
                        };
                        [run(300), run(2000), run(300)].join()
                        """);
    }

    /** The comparison function can change the array, which has no influence on the order. */
    @Test
    public void testSnapshots() {
        assertNests("""
                const run = (n) => {
                  const list = [3, 1, 2, 5, 4];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list.sort((x, y) => { list[x % 5] = i & 3; return y - x; });
                    s = (s * 3 + list[0] * 10 + list[4]) | 0;
                    list[2] = i % 7;
                    list[0] = 8;
                  }
                  return s + ':' + list;
                };
                [run(300), run(5000), run(5000)].join()
                """);
        assertPlans("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const list = [3, 1, 2, 5, 4];
                    let calls = 0;
                    list.sort((x, y) => { if (calls++ === (i & 3)) list.push(9); return x - y; });
                    s = (s * 3 + list.length + list[0] + list[5] * 7) | 0;
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  const list = [3, 1, 2];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list.sort((x, y) => { if (list.length < 4) list.push(9); return x - y; });
                    s = (s * 3 + list.length + list[0] + (list[3] ?? 50) * 7) | 0;
                    list.pop();
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """);
    }

    /** Sorts with functions of different forms. */
    @Test
    public void testSorts() {
        assertNests("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s * 3 + [3, i & 7, 2, 5, 1].sort((x, y) => x - y)[1]) | 0;
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """,
                """
                        const rows = Array.from({ length: 12 }, (_, i) => ({ a: (i * 5) % 7, b: i % 3, name: 'n' + i })), byA = (x, y) => x.a - y.a;
                        const run = (n) => {
                          let s = '';
                          for (let i = 0; i < n; i++) {
                            rows[i % 12].a = i % 5;
                            const sorted = [...rows].sort(byA);
                            const names = rows.toSorted((x, y) => x.b - y.b || (x.name < y.name ? 1 : x.name > y.name ? -1 : 0));
                            if (i % 250 === 0) s += sorted.map((x) => x.name).join('') + names[3].name + names[11].name;
                          }
                          return s;
                        };
                        [run(300), run(5000), run(5000)].join()
                        """,
                """
                        class Best {
                          constructor() { this.list = []; this.sign = -1; }
                          compare(x, y) { return this.sign * (x.score - y.score); }
                          add(score) { this.list.push({ score }); this.list.sort((x, y) => this.compare(x, y)); if (this.list.length > 5) this.list.pop(); return this.list[0].score; }
                        }
                        const run = (n) => {
                          const best = new Best();
                          let s = 0;
                          for (let i = 0; i < n; i++) { s = (s * 3 + best.add((i * 7) % 19)) | 0; if (i % 90 === 0) best.list.shift(); }
                          return s + ':' + best.list.map((x) => x.score);
                        };
                        [run(300), run(5000), run(5000)].join()
                        """,
                """
                        const run = (n) => {
                          const numbers = [2.5, -1, 0, 7, 3], median = (list) => { const sorted = [...list].sort((x, y) => x - y); return sorted[sorted.length >> 1]; };
                          let s = 0;
                          for (let i = 0; i < n; i++) { numbers[i % 5] = (i % 17) / 4 - 2; s += median(numbers); }
                          return s;
                        };
                        [run(300), run(5000), run(5000)].join()
                        """,
                """
                        const run = (n) => {
                          const list = [3, 1, 2], names = ['pear', 'Fig', 'apple', 'ähre'];
                          let s = '';
                          for (let i = 0; i < n; i++) {
                            const count = list.push(i & 7);
                            list.sort((x, y) => y - x);
                            if (i % 250 === 0) s += count + names.toSorted((x, y) => x.localeCompare(y)).join('') + list.pop();
                            else list.shift();
                          }
                          return s;
                        };
                        [run(300), run(5000), run(5000)].join()
                        """);
        // The functions are closures of the same code with other variables.
        assertPlans(
                """
                        const by = (key) => (x, y) => x[key] - y[key], rows = Array.from({ length: 12 }, (_, i) => ({ a: (i * 5) % 7, b: i % 3, name: 'n' + i }));
                        const run = (n) => {
                          let s = '';
                          for (let i = 0; i < n; i++) {
                            rows[i % 12].a = i % 5;
                            const sorted = [...rows].sort(i & 1 ? by('a') : by('b')), other = [...rows].sort(by(i % 3 ? 'a' : 'b'));
                            if (i % 250 < 2) s += sorted.map((x) => x.name).join('') + other[3].name;
                          }
                          return s;
                        };
                        [run(300), run(5000), run(5000)].join()
                        """);
    }

    /** Stacks and queues. */
    @Test
    public void testStacksAndQueues() {
        assertNests("""
                const graph = Array.from({ length: 16 }, (_, i) => [(i * 2 + 1) % 16, (i * 2 + 2) % 16, (i + 5) % 16]);
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const seen = new Array(16).fill(false), queue = [i & 15];
                    seen[i & 15] = true;
                    while (queue.length) {
                      const x = i & 1 ? queue.shift() : queue.pop();
                      s = (s * 3 + x) | 0;
                      for (const y of graph[x]) if (!seen[y]) { seen[y] = true; queue.push(y); }
                    }
                  }
                  return s;
                };
                [run(300), run(5000), run(5000)].join()
                """, """
                const run = (n) => {
                  const pool = [], take = () => pool.pop() ?? { x: 0, uses: 0 };
                  let s = 0, held = [];
                  for (let i = 0; i < n; i++) {
                    const o = take();
                    o.x = i & 7;
                    o.uses++;
                    held.push(o);
                    if (held.length > (i & 3)) { s = (s * 3 + o.x + o.uses) | 0; pool.push(held.shift()); }
                  }
                  return s + ':' + pool.length + held.length;
                };
                [run(300), run(5000), run(5000)].join()
                """);
    }

    /** Undefined elements come last without a comparison, and holes after them. */
    @Test
    public void testUndefinedElements() {
        assertNests("""
                const run = (n) => {
                  const lists = [[3, undefined, 1], ['c', , 'a'], ['e', 1, 'd']], out = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const list = lists[i % 1000 === 700 ? i % 2000 === 700 ? 1 : 0 : 2];
                    list.sort(() => -1);
                    s = (s * 3 + list.length) | 0;
                  }
                  return s + lists.map((list) => Object.keys(list) + '/' + list).join();
                };
                [run(300), run(5000), run(5000)].join()
                """);
    }

    /** A loop that only sorts an array in place has a plan with a log. */
    @Test
    public void testUsefulPlan() {
        disableCompiledFunctions();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                (n) => {
                  const list = [3, 1, 2];
                  let s = 0;
                  for (let i = 0; i < n; i++) { list.sort((x, y) => x - y); s += list[i % 3]; }
                  return s;
                }
                """);
        for (int i = 0; i < 3; i++) {
            assertThat(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(3000))).hasToString("6000");
        }
        assertThat(LoopPlans.find(loop)).isInstanceOfSatisfying(LoopNest.class, nest -> {
            assertThat(nest.logs).isTrue();
            assertThat(nest.isUseful()).isTrue();
        });
    }
}
