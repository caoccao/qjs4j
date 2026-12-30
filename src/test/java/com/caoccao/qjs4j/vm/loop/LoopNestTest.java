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
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;

import java.lang.ref.WeakReference;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Loops inside of loops, which run together in one plan with generated code from the first opportunity. The interpreter
 * takes over in the middle where a guard fails. Compared with V8.
 */
public class LoopNestTest extends BaseJavetTest {
    /**
     * Compare scripts with V8, and make sure that the last loop of their function {@code run} has a plan that covers
     * the loops inside and has completed batches.
     */
    private void assertNests(String... scripts) {
        assertStringWithJavet(scripts);
        for (String script : scripts) {
            LoopPlans.requireNest(createRuntime(), script);
        }
    }

    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }

    /** A loop over an array sees what happens to it. */
    @Test
    public void testArraysThatChange() {
        assertNests("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const list = [1];
                    for (const v of list) { s += v * list.length; if (list.length < 5) list.push(v + 1); }
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """,
                """
                        const list = [3, 4, 5];
                        const run = (n, k) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) for (const v of list) { s += v; if (i === k) list[2] = 'zz'; if (i === k + 100) list.length = 1; }
                          return s;
                        };
                        let s = [run(900, -1), run(900, -1), String(run(900, 500)).length, String(run(900, -1)).length, list.join()].join();
                        list[0] = 1; list[1] = 2;
                        for (let k = 0; k < 20; k++) s += run(900, -1);
                        s
                        """,
                """
                        const next = Object.getPrototypeOf([][Symbol.iterator]()).next;
                        const prototype = Object.getPrototypeOf([][Symbol.iterator]());
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) for (const v of [1, 2, 3]) s += v; return s; };
                        const first = [run(900), run(900)];
                        prototype.next = function () { const r = next.call(this); if (!r.done) r.value *= 2; return r; };
                        const second = run(900);
                        prototype.next = next;
                        [first, second, run(900), run(900)].join()
                        """);
    }

    /** A loop can end, or go on, on behalf of a loop around it. */
    @Test
    public void testBreaks() {
        assertNests("""
                const run = (n) => {
                  let s = 0;
                  outer: for (let i = 0; i < n; i++) {
                    for (let j = 0; j < 6; j++) {
                      if (j === (i & 7)) continue outer;
                      if ((i + j) % 11 === 10) break;
                      if (i === 2500 && j === 1) break outer;
                      s = (s * 3 + j) | 0;
                    }
                    s += 1000;
                  }
                  return s;
                };
                [run(100), run(3000), run(2502), run(3000)].join()
                """, """
                const run = (rows, value) => {
                  for (let i = 0; i < rows.length; i++) {
                    for (let j = 0; j < rows[i].length; j++) {
                      if (rows[i][j] === value) return i + '/' + j;
                    }
                  }
                  return 'none';
                };
                const rows = Array.from({ length: 90 }, (_, i) => Array.from({ length: 9 }, (_, j) => i * 9 + j));
                let s = '';
                for (let k = 0; k < 40; k++) s += run(rows, k * 23) + ' ';
                String(s)
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    let j = 0;
                    do {
                      j++;
                      if (j === 3) continue;
                      if (j > (i & 7)) break;
                      s = (s + i * j) % 1000003;
                    } while (j < 6);
                    while (true) {
                      if (j-- < 0) break;
                      s ^= j;
                    }
                  }
                  return s;
                };
                [run(300), run(2000), run(2000)].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    a: for (const x of [1, 2, 3]) {
                      for (const k in { p: 1, q: 2 }) {
                        if (k === 'q' && x === (i & 3)) continue a;
                        if (x === 3 && i % 5 === 0) break a;
                        s += x * k.length;
                      }
                      s++;
                    }
                  }
                  return s;
                };
                [run(300), run(2000), run(2000)].join()
                """);
    }

    /** The variables of a loop inside belong to a new scope each time, which closures can keep. */
    @Test
    public void testClosures() {
        assertNests("""
                const kept = [];
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (let j = 0; j < 3; j++) {
                      if (i % 500 === 499) kept.push(() => i * 10 + j);
                      s += j;
                    }
                  }
                  return s;
                };
                [run(300), run(1500), run(1500), ...kept.map((f) => f())].join()
                """,
                """
                        let count = 0;
                        const tick = () => ++count;
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) for (let j = 0; j < 3; j++) s += tick() & 3; return s; };
                        [run(300), run(1500), run(1500), count].join()
                        """,
                """
                        const run = (n) => {
                          const f = () => v;
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            var v = i;
                            for (let j = 0; j < 2; j++) s = (s + j) | 0;
                          }
                          return s + ':' + f();
                        };
                        [run(300), run(1500), run(1500)].join()
                        """);
        assertStringWithJavet("""
                const run = (n) => {
                  let r = 0;
                  for (let i = 0; i < n; i++) {
                    let x = 0, j = 0;
                    while (j < 4) {
                      if (x) r += x();
                      if (((i + j) & 7) !== 3) { j++; continue; }
                      if (i & 1) x = () => 10;
                      for (let k = 0; k < 2; k++) r += k;
                      j++;
                    }
                  }
                  return r;
                };
                [run(300), ...Array.from({ length: 30 }, () => run(700)), run(5000)].join()
                """, """
                var last;
                const run = (n) => {
                  let r = 0;
                  for (let i = 0; i < n; i++) {
                    last = i & 1 ? () => i : null;
                    for (let k = 0; k < 3; k++) r += k;
                    if (i % 100 === 99) r += [].concat(last).length + (last ? last() : 0);
                  }
                  return r;
                };
                [run(300), run(1500), run(1500), last()].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    let total = i;
                    const add = (x) => { total += x; };
                    for (let j = 0; j < 4; j++) add(j);
                    s = (s + total) % 10007;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const run = (n, list) => {
                  let s = 0, get;
                  for (let i = 0; i < n; i++) {
                    let total = i; get = () => total;
                    for (const v of list) { s += v; if (i % 100 === 99) s += [].concat(v).length; }
                    if (i % 100 === 99) { total++; s += get(); }
                  }
                  return s;
                };
                [run(300, [1, 2]), run(1500, [1, 2]), run(1500, [1, 2])].join()
                """);
    }

    /** Closures share a variable that holds another closure, whose own variable only some of the paths assign. */
    @Test
    public void testClosuresInVariables() {
        assertStringWithJavet("""
                const call = (i) => {
                  let x = 0;
                  const f = () => x;
                  var held = f;
                  const h = () => held();
                  if (i & 1) x++;
                  held = () => 100;
                  return h();
                };
                const run = (n) => {
                  let wrong = 0;
                  for (let i = 0; i < n; i++) if (call(i) !== 100) wrong++;
                  return wrong;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const call = (i) => {
                  var held = null, other = null;
                  let x = 0;
                  const f = () => x;
                  held = f;
                  other = () => held();
                  const h = () => other() + held();
                  if (i & 1) x++;
                  const before = h();
                  if (i & 2) held = () => 50;
                  if (i & 4) other = f;
                  return before * 1000 + h();
                };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s * 3 + call(i)) & 65535;
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** A closure of an earlier iteration keeps the variable that it has, wherever the interpreter takes over later. */
    @Test
    public void testClosuresOfEarlierIterations() {
        assertNests("""
                const run = (n) => {
                  const kept = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const v = i;
                    for (let j = 0; j < 40; j++) s = (s + j * v) | 0;
                    if (i % 100 === 0) {
                      kept.push([i, () => v]);
                      if (kept.length > 40) kept.splice(0, 10);
                    }
                  }
                  return s + ':' + kept.filter(([k, f]) => f() !== k).length;
                };
                [run(300), run(1500), run(1500), run(9000)].join()
                """, """
                const run = (n) => {
                  const kept = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    let v = i;
                    for (let j = 0; j < 3; j++) v += j;
                    if (i % 50 === 49) kept.push(Object.assign(() => v, { wanted: v }));
                  }
                  return s + ':' + kept.filter((f) => f() !== f.wanted).length;
                };
                [run(300), run(1500), run(1500), run(9000)].join()
                """, """
                const run = (n) => {
                  const kept = [];
                  let s = 0, wrong = 0;
                  for (let i = 0; i < n; i++) {
                    const probe = i % 64 === 63 ? () => z : null;
                    for (let j = 0; j < 3; j++) { s += j; if (j === 2 && i % 50 === 10) s += JSON.parse('[1]').length; }
                    let z = i;
                    if (probe) kept.push([i, probe]);
                    for (let j = 0; j < 3; j++) s += z;
                    if (kept.length > 5) {
                      for (const [k, f] of kept) { try { if (f() !== k) wrong++; } catch { wrong += 1000; } }
                      kept.length = 0;
                    }
                  }
                  return s + ':' + wrong;
                };
                [run(300), run(1500), run(1500), run(9000)].join()
                """, """
                const run = (n) => {
                  const kept = [];
                  let v, s = 0;
                  for (let i = 0; i < n; i++) {
                    v = i;
                    for (let j = 0; j < 3; j++) s = (s + v) | 0;
                    if (i % 100 === 0) kept.push(() => v);
                    if (i % 100 === 50 && kept[kept.length - 1]() !== i) s += 1000000;
                  }
                  return s + ':' + kept.filter((f) => f() !== n - 1).length;
                };
                [run(300), run(1500), run(1500), run(9000)].join()
                """);
    }

    /** What a function assigns after a loop also changes for the closures that the loop has made. */
    @Test
    public void testClosuresThatOutliveALoop() {
        assertStringWithJavet("""
                let last;
                const call = (count, x) => {
                  const h = () => x;
                  let g = null;
                  for (let j = 0; j < count; j++) g = () => x;
                  x = 99;
                  last = [g];
                  return h();
                };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (let j = 0; j < 2; j++) s += j;
                    s += call(3 + (i & 1), 5);
                  }
                  return s + ':' + last[0]();
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                let last;
                const call = (count, x) => {
                  let g = null;
                  const h = () => x;
                  for (let j = 0; j < count; j++) { g = [() => x, j]; x++; }
                  last = g;
                  x += 100;
                  return h();
                };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (let j = 0; j < 2; j++) s += j;
                    s += call(3 + (i & 1), 5);
                    s += last[0]() - last[1];
                  }
                  return s + ':' + last[0]();
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /**
     * Closures with the same code and equal variables are different functions, and one with several names is the same.
     */
    @Test
    public void testClosuresWithTheSameCode() {
        assertStringWithJavet("""
                const counter = () => { let c = 0; return () => ++c; };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const p = counter(), q = counter();
                    const f = i & 1 ? p : q;
                    f();
                    s += p() * 10 + q();
                    for (let j = 0; j < 2; j++) s += j;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const create = (v) => () => v;
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const p = create(1), q = create(1);
                    let f = p;
                    if (i & 1) f = q;
                    if (f === p) s++;
                    for (let j = 0; j < 2; j++) s += j;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    let x = 0;
                    const f = () => x, g = f, list = [f, f];
                    if (i & 1) x++;
                    if (f === g) s++;
                    if (list[0] === g && list[1] === f) s += 10;
                    for (let j = 0; j < 2; j++) s += j;
                    s += g();
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    let x = 0;
                    const f = () => x, g = f;
                    if (i & 1) x++;
                    if (f === g) s++;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """);
    }

    /** An iteration ends in the interpreter, behind the loops inside, whose stores have taken place. */
    @Test
    public void testExitsBehindInnerLoops() {
        String[] scripts = {
                """
                        const run = (n) => {
                          const x = { u: 1, v: 2, w: 3 }, one = (q) => 1;
                          let s = 0;
                          for (let i = 0; i < n; i++) { try { for (const k in x) s += one(k); if (i % 7 === 3) throw 1; } catch (e) { } }
                          return s - 3 * n;
                        };
                        [run(100), run(300), run(500), run(700), run(1500)].join()
                        """,
                """
                        const run = (n) => {
                          const same = (q) => q;
                          let s = 0;
                          for (let i = 0; i < n; i++) { try { for (let j = 0; j < 3; j++) s += same(j); if (i % 7 === 3) throw 1; } catch (e) { } }
                          return s - 3 * n;
                        };
                        [run(100), run(300), run(500), run(700), run(1500)].join()
                        """,
                """
                        const run = (n) => {
                          const o = { u: 1, v: 2 }, one = (q) => 1;
                          let s = 0;
                          for (let i = 0; i < n; i++) { for (const k in o) s += one(o[k]); if (i % 5 === 3) s += JSON.parse('0'); }
                          return s - 2 * n;
                        };
                        [run(100), run(300), run(500), run(700), run(1500)].join()
                        """};
        assertStringWithJavet(scripts);
        for (String script : scripts) {
            LoopPlans.runWithPlans(resetContext(), script);
        }
    }

    /** The plan takes an iterator, an enumerator or a handler for granted until the interpreter needs it. */
    @Test
    public void testFailuresInside() {
        assertNests(
                """
                        const run = (list) => { let s = 0; for (let i = 0; i < 900; i++) for (const x of list) s += x.v; return s; };
                        const list = [{ v: 1 }, { v: 2 }, { v: 3 }, { v: 4 }];
                        const first = [run(list), run(list)];
                        let reads = 0;
                        Object.defineProperty(list[2], 'v', { get() { return ++reads; } });
                        const second = [run(list), run([{ v: 1 }, { v: 'a' }, { w: 1 }]).length, reads];
                        for (let k = 0; k < 20; k++) first.push(run([{ v: k }, { v: 2 }]));
                        [first, second].join(';')
                        """,
                """
                        const run = (o) => { let s = 0; for (let i = 0; i < 900; i++) for (const k in o) s = s * 3 % 1009 + o[k] * k.length; return s; };
                        let reads = 0;
                        [run({ a: 1, bc: 2, c: 3 }), run({ a: 1, bc: 2, c: 3 }), run({ a: 1, get bc() { return ++reads; }, c: 3 }), run({ a: 1, bc: '2', c: 3 }), reads,
                          ...Array.from({ length: 20 }, (_, k) => run({ a: k, bc: 2 }))].join(';')
                        """,
                """
                        let log = '';
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            try {
                              for (let j = 0; j < 4; j++) {
                                if (i % 300 === 299 && j === 2) null.x;
                                s += j;
                              }
                            } catch (e) {
                              log += e.constructor.name + s + ' ';
                            }
                            s++;
                          }
                          return s;
                        };
                        [run(200), run(1200), run(1200), log].join()
                        """,
                """
                        const run = (words) => {
                          let s = 0;
                          for (let i = 0; i < 1000; i++) {
                            let line = '';
                            for (let j = 0; j < words.length; j++) { const w = words[j]; line += w.length === undefined ? '#' : w; s += line.length; }
                            s += line.charCodeAt(1);
                          }
                          return s;
                        };
                        [run(['ab', 'cde', 'f']), run(['ab', 'cde', 'f']), run(['ab', 'cde', 7, 'f']), run(['ab', { length: 3 }])].join()
                        """,
                """
                        const limits = [5, 4];
                        const f = (x, m) => { let r = 1; for (let i = 0; i < m; i++) { if (i === x) return x; r += i; } return r; };
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s += Number(f(i % 700 === 699 ? '1' : i & 7, limits[i & 1])); return s; };
                        [run(300), run(1500), run(1500), ...Array.from({ length: 20 }, () => run(600))].join()
                        """);
        assertStringWithJavet("""
                const run = (n, t) => {
                  let s = 0;
                  var last = 0;
                  for (let i = 0; i < n; i++) {
                    for (let j = 0; j < 4; j++) if (t) s += JSON.stringify([last]).length - 5;
                    last = [t];
                  }
                  return s;
                };
                [run(300, 1), run(3000, 1), run(3000, 1), run(3000, 1), run(3000, 1)].join()
                """, """
                var last = 'x';
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (let j = 0; j < 3; j++) if (i > 600) s += String([last]).length;
                    last = 'y' + i;
                  }
                  return s;
                };
                [run(500), run(500), run(900), run(900), last].join()
                """);
    }

    /** A loop in a function has no frame that the interpreter could go on with. It repeats the whole call. */
    @Test
    public void testFunctions() {
        assertNests("""
                const gcd = (a, b) => { while (b) { const t = a % b; a = b; b = t; } return a; };
                const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s += gcd(i, 360); return s; };
                [run(300), run(2000), run(2000)].join()
                """,
                """
                        const digits = (x) => { let r = 0; do { r += x % 10; x = Math.floor(x / 10); } while (x > 0); return r; };
                        const index = (list, x) => { for (let i = 0; i < list.length; i++) if (list[i] === x) return i; return -1; };
                        const list = [5, 3, 8, 1, 9];
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s = (s * 7 + digits(i) + index(list, i % 10)) % 1000003; return s; };
                        [run(300), run(2000), run(2000)].join()
                        """,
                """
                        const stats = { calls: 0 };
                        const sum = (o) => { let r = 0; for (const k in o) r += o[k]; stats.calls++; return r; };
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s += sum(i & 1 ? { a: i, b: 1 } : { c: 2 }); return s; };
                        [run(300), run(2000), run(2000), stats.calls].join()
                        """,
                """
                        class List { constructor() { this.items = [3, 1, 2]; } sum(x) { let r = x; for (const v of this.items) r += v; return r; } }
                        const list = new List();
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) { s += list.sum(i & 3); } return s; };
                        const first = [run(300), run(1500), run(1500)];
                        list.items = [1, , 2];
                        const second = run(300);
                        list.items = [4];
                        [first, second, run(1500)].join()
                        """,
                """
                        function max() { let m = -Infinity; for (let i = 0; i < arguments.length; i++) if (arguments[i] > m) m = arguments[i]; return m; }
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) for (let j = 0; j < 2; j++) s += max(i, 5, j); return s; };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const last = [{ n: 0 }, { n: 0 }];
                        const find = (list, x) => { for (let i = 0; i < list.length; i++) if (list[i] === x) return i; return -1; };
                        const run = (n, list) => { let s = 0; for (let i = 0; i < n; i++) { last[i & 1].n += 1; s += find(list, i & 3); } return s; };
                        const usual = [1, 2, 3], holes = [1, , 3];
                        let s = run(1500, usual) + ',' + run(1500, usual) + ',' + run(1500, holes);
                        for (let k = 0; k < 20; k++) s += ',' + run(900, usual);
                        [s, last[0].n, last[1].n].join()
                        """);
        assertStringWithJavet("""
                const store = [0, 0, 0];
                const limits = [3, 2];
                const fill = (from, m) => { for (let i = 0; i < m; i++) store[i] = from + i; return from & 3; };
                const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s += fill(i, limits[i & 1]); return s; };
                [run(300), run(1500), run(1500), ...store].join()
                """,
                """
                        const limits = [3, 2];
                        const bump = (o, m) => { for (let j = 0; j < m; j++) o.n += j; return o.n; };
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) { const o = { n: i }; s = (s + bump(o, limits[i & 1]) + o.n) % 10007; } return s; };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const limits = [3, 2];
                        const count = (x, m) => { const o = { n: x }; for (let j = 0; j < m; j++) o.n += j; return o.n; };
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s = (s + count(i, limits[i & 1])) % 10007; return s; };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const longest = (n) => { let c = 0; for (let i = 0; i < n; i++) c = (c + i) | 0; return c; };
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s ^= longest(20000 + i); return s; };
                        [run(40), run(40)].join()
                        """);
    }

    /** A batch can end anywhere, also where the way into a loop has just been. */
    @Test
    public void testLongLoops() {
        assertNests("""
                const counts = [{ n: 0 }, { n: 0 }];
                const run = (m) => {
                  let s = 0;
                  for (let i = 0; i < 3; i++) {
                    let x = i;
                    for (let j = 0; j < m; j++) s = (s + j) | 0;
                    counts[i & 1].n += 1;
                    for (let k = 0; k < 4; k++) { x += k; s ^= x; }
                    s = (s + x) | 0;
                  }
                  return s;
                };
                [...Array.from({ length: 130 }, (_, k) => run(8080 + k)), counts[0].n, counts[1].n].join()
                """);
        assertStringWithJavet(
                """
                        const sum = (m) => { let r = 0; for (let j = 0; j < m; j++) r = (r + j) | 0; return r; };
                        const run = (m) => { let s = 0; for (let i = 0; i < 40; i++) s ^= sum(m + i); return s; };
                        [...Array.from({ length: 30 }, (_, k) => run(k * 300)), ...Array.from({ length: 40 }, (_, k) => run(k))].join()
                        """,
                """
                        let calls = 0;
                        const sum = (m) => { let r = 0; for (let j = 0; j < m; j++) r = (r + j) | 0; return r; };
                        const run = (m) => { let s = 0; for (let i = 0; i < 40; i++) { for (let j = 0; j < 3; j++) { s ^= j; calls++; } s ^= sum(m + i); } return s; };
                        [...Array.from({ length: 30 }, (_, k) => run(k * 300)), ...Array.from({ length: 40 }, (_, k) => run(k)), calls].join()
                        """);
    }

    /** What a loop inside changes can come from anywhere, and go on to anywhere. */
    @Test
    public void testLoopVariables() {
        assertNests("""
                const run = (n) => {
                  let s = 0, old = 0, last = 0;
                  for (let i = 0; i < n; i++) {
                    const before = s;
                    for (let j = 0; j < 4; j++) { old = last; last = s; s = (s + i * j) % 9973; }
                    s += before - old + last;
                  }
                  return [s, old, last].join('/');
                };
                [run(300), run(1500), run(1500)].join()
                """, """
                const run = (n) => {
                  let a = 1, b = 2, c = 3;
                  for (let i = 0; i < n; i++) {
                    for (let j = 0; j < 5; j++) { [a, b, c] = [b, c, (a + j) % 1009]; if (j === (i & 7)) break; }
                    const t = a; a = b; b = t;
                  }
                  return [a, b, c].join('/');
                };
                [run(300), run(1500), run(1500)].join()
                """,
                """
                        var total = 0; let last;
                        const box = { n: 0 };
                        const run = (n) => { for (let i = 0; i < n; i++) for (let j = 0; j < 3; j++) { total += j; box.n++; last = j ? 'j' + j : i; } };
                        run(300); run(1200); run(1200);
                        [total, box.n, last].join()
                        """,
                """
                        const run = (n) => {
                          let s = 0, kind = null;
                          for (let i = 0; i < n; i++) {
                            let x = i & 3, y;
                            for (let j = 0; j < 3; j++) { x = j === 2 && i % 700 === 699 ? 'x' : x + 0.5; y = x; kind = typeof y; }
                            s += y; if (typeof s === 'string') s = s.length;
                          }
                          return s + kind;
                        };
                        [run(300), run(1500), run(1500), ...Array.from({ length: 20 }, () => run(690))].join()
                        """,
                """
                        const run = (n) => { let j = 'start'; for (let i = 0; i < n; i++) { if (i > 400) for (j = 0; j < 3; j++); } return j; };
                        [run(100), run(401), run(402), run(1500), run(1500), run(100)].join()
                        """,
                """
                        function run(x, y) { for (let i = 0; i < 1500; i++) { x = i; for (let j = 0; j < 3; j++) x += j; } return arguments[0] + ':' + arguments[1]; }
                        [run(1, 2), run(3, 4), run(5, 6)].join()
                        """,
                """
                        function run(n, p) { let r = 0; for (let i = 0; i < n; i++) for (let j = 0; j < 3; j++) { p = i + j; r += p; } return r + ':' + arguments[1]; }
                        [run(300), run(1500), run(1500, -7), run(1500, -7)].join()
                        """,
                """
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            let x = i & 7;
                            const y = x;
                            for (let j = 0; j < 4; j++) x = (x * 3 + y) & 1023;
                            s = (s + x) % 10007;
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const run = (list) => {
                          let s = 0;
                          for (let i = 0; i < 700; i++) { const start = list[i & 3] | 0; for (let j = start; j < start + 3; j++) s += (j + 1) % 7; }
                          return s;
                        };
                        [run([1, 2, 3, 4]), run([1, 2, 3, 4]), run([2147483640, 2147483645, 2147483646, 5]), run([1.5, 536870910, 1073741822, -5]), run([2147483646, 1e15, -0, 3])].join()
                        """);
    }

    /** Every form of a loop can be inside of every other one. */
    @Test
    public void testNests() {
        assertNests("""
                const size = 9, a = [], b = [], c = [];
                for (let i = 0; i < size; i++) {
                  a.push([]); b.push([]); c.push([]);
                  for (let j = 0; j < size; j++) { a[i][j] = i + j; b[i][j] = i - j / 2; c[i][j] = 0; }
                }
                const run = (n) => {
                  for (let round = 0; round < n; round++)
                    for (let i = 0; i < size; i++)
                      for (let j = 0; j < size; j++) {
                        let sum = 0;
                        for (let k = 0; k < size; k++) sum += a[i][k] * b[k][j];
                        c[i][j] = sum + round;
                      }
                };
                run(3); run(9); run(9);
                c.map((row) => row.join()).join(';')
                """,
                """
                        const run = (n) => {
                          const list = Array.from({ length: n }, (_, i) => (i * 7919) % 61);
                          let swapped = true, passes = 0;
                          while (swapped) {
                            swapped = false; passes++;
                            for (let j = 0; j < list.length - 1; j++)
                              if (list[j] > list[j + 1]) { const x = list[j]; list[j] = list[j + 1]; list[j + 1] = x; swapped = true; }
                          }
                          return passes + ':' + list.join('');
                        };
                        [run(20), run(60), run(60)].join()
                        """,
                """
                        const run = (n) => {
                          const sieve = new Uint8Array(n);
                          let count = 0;
                          for (let i = 2; i < n; i++) {
                            if (sieve[i]) continue;
                            count++;
                            for (let j = i * i; j < n; j += i) sieve[j] = 1;
                          }
                          return count;
                        };
                        [run(100), run(3000), run(3000)].join()
                        """,
                """
                        const points = [{ x: 1, y: 2 }, { x: 3, y: 4 }], pairs = [['a', 1], ['bc', 2]];
                        const run = (turns) => {
                          let s = 0;
                          for (const turn of turns) {
                            for (const { x, y } of points) { s += x * y + turn; if (turn % 90 === 89 && x > 1) s += [].concat(x).length; }
                            for (const [name, value] of pairs) s += name.length * value;
                          }
                          return s;
                        };
                        const turns = Array.from({ length: 1200 }, (_, i) => i);
                        [run(turns), run(turns), run(turns)].join()
                        """,
                """
                        let list = null;
                        for (let k = 0; k < 6; k++) list = { v: k, next: list };
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) for (let p = list; p; p = p.next) { s = (s * 3 + p.v) | 0; if (i % 100 === 0) p.v++; }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const run = (n) => {
                          let s = 0, i = 0;
                          while (i++ < n) { let x = i & 255; while (x) { s += x & 1; x >>= 1; } }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const rows = [[1, 2], [3], []];
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) for (const row of rows) for (const v of row) s += v * i; return s; };
                        [run(300), run(1500), run(1500)].join()
                        """);
    }

    /** What a loop goes through can differ from what the plan has seen. */
    @Test
    public void testOtherSources() {
        assertNests(
                """
                        const run = (list) => { let s = 0; for (let i = 0; i < 700; i++) for (const v of list) s += v; return s; };
                        class Sub extends Array { *[Symbol.iterator]() { yield 7; } }
                        const own = [1, 2]; own[Symbol.iterator] = function* () { yield 9; };
                        const plain = [1, 2, 3], holes = [1, , 3];
                        [run(plain), run(plain), run(plain), run(Sub.of(1, 2)), run(plain), run(own), run(plain), run(new Set([4, 5])), run(plain), run('abc').length, run(plain),
                          run(new Float32Array([1, 2])), run(plain), run(holes), run(plain), run([]), ...Array.from({ length: 30 }, () => run(plain))].join()
                        """);
    }

    /** The names and the values that a {@code for...in} loop goes through, in all kinds of order. */
    @Test
    public void testPropertiesInOrder() {
        assertNests(
                """
                        const run = (o) => { let s = 0; for (let i = 0; i < 700; i++) for (const k in o) s = (s * 3 + o[k]) | 0; return s; };
                        const mixed = { b: 1, 2: 5, a: 3, 1: 7 }, hidden = { a: 1, b: 2, c: 3 };
                        Object.defineProperty(hidden, 'b', { enumerable: false });
                        [run(mixed), run(mixed), run(mixed), run(hidden), run(hidden), run({ x: 1, y: 2 }), run({}), run([7, 8]), run('hi'), run(null),
                          ...Array.from({ length: 30 }, () => run(mixed))].join()
                        """,
                """
                        const run = (o) => { let last = 0, n = 0; for (let i = 0; i < 700; i++) for (const k in o) { last = o[k]; n += k.length; } return String(last) + n; };
                        let reads = 0;
                        const getter = { a: 1, c: 3, get b() { return ++reads; } }, nested = { x: null, y: { toString: () => 'y' } };
                        [run({ a: 1, bc: 'x' }), run({ a: 1, bc: 'x' }), run(getter), run(getter), run(nested), run(Object.create({ up: 7 }, { own: { value: 1, enumerable: true } })), reads,
                          ...Array.from({ length: 30 }, () => run({ a: 1, bc: 'x' }))].join()
                        """,
                """
                        const run = (o) => { let s = 0; for (let i = 0; i < 700; i++) for (const k in o) { s += o[k]; for (const l in o) s += o[l] * k.length; } return s; };
                        [run({ a: 1, bc: 2 }), run({ a: 1, bc: 2 }), run({ a: 1, bc: 2 }), run({ a: 1, bc: 2, def: 3 })].join()
                        """,
                """
                        const o = { a: 1, b: 2, c: 3 };
                        const run = (n) => { let s = 0; for (let i = 0; i < n; i++) { for (const k in o) s += o[k]; o.a = i & 7; } return s; };
                        const first = [run(300), run(900), run(900)];
                        delete o.b;
                        const second = run(900);
                        o.d = 9;
                        [first, second, run(900)].join()
                        """);
    }

    /** A plan remembers what its code should expect, but not the objects that have shown it. */
    @Test
    public void testReclamation() throws InterruptedException {
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            WeakReference<JSValue> rows = new WeakReference<>(context
                    .eval("""
                            const sum = (rows) => {
                              let s = 0;
                              for (let i = 0; i < rows.length; i++) { const row = rows[i]; for (let j = 0; j < row.length; j++) s += row[j]; }
                              return s;
                            };
                            var rows = Array.from({ length: 4500 }, (_, i) => new Array(10).fill(i));
                            sum(rows);
                            rows
                            """));
            assertThat(LoopPlans.findLast((JSBytecodeFunction) context.eval("sum"))).isInstanceOf(LoopNest.class);
            context.eval("rows = null; sum([[1]])");
            assertThat(ReclamationCheck.isReclaimed(rows)).isTrue();
        }
    }

    /** What the plan knows about objects and variables before a loop need not be true inside or after it. */
    @Test
    public void testStateAtHeaders() {
        assertNests("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const p = { x: i, y: 1 };
                    for (let j = 0; j < 3; j++) { p.x += p.y; p.y = j; }
                    s = (s + p.x * 3 + p.y) % 10007;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """,
                """
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const x = i * 3; let y = x;
                            if (i & 1) y = 1;
                            for (let j = 0; j < 3; j++) { s = (s + y + j) % 10007; if (i % 50 === 49 && j === 1) s += [].concat(j).length; }
                            if (i % 50 === 49) s += [x].concat(1)[0];
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """,
                """
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i % 3 === 0) { var v = i; s += v & 1; } else if (i % 50 === 7) { s += [v].concat(1)[0]; }
                            for (let j = 0; j < 2; j++) s = (s + j) % 10007;
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """);
        assertStringWithJavet("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    let f; if (i & 1) f = () => n; else f = null;
                    for (let j = 0; j < 3; j++) s = (s + j) | 0;
                    if (i % 100 > 97) s += f ? f() : 2;
                  }
                  return s;
                };
                [run(300), run(1500), run(1500)].join()
                """,
                """
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            switch (i & 3) {
                              case 0: let k = i; for (let j = 0; j < 2; j++) s = (s + k + j) % 10007; break;
                              default: for (let j = 0; j < 2; j++) { s++; if (i % 100 === 99 && j) { try { k; } catch (e) { s += e.name.length; } } }
                            }
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500)].join()
                        """);
    }

    /** The stores of an iteration take place at its end, whether the next one belongs to this loop or to another. */
    @Test
    public void testStores() {
        assertNests(
                """
                        const o = { x: 0, y: 0 }, p = [{ v: 1 }, { v: 2 }];
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i & 1) p[0].v += 1; else p[1].v -= 1;
                            for (let j = 0; j < 3; j++) { p[j & 1].v = (p[1 - (j & 1)].v + j) % 1000; if (j === 1 && i & 2) o.x += j; o.y = s; }
                            s = (s + p[0].v * 3 + o.y) % 10007;
                          }
                          return s;
                        };
                        [run(300), run(1500), run(1500), o.x, o.y, p[0].v, p[1].v].join()
                        """,
                """
                        const o = { y: 0 }, list = [o, { y: 1 }];
                        const run = (n) => {
                          let u = 0;
                          for (let i = 0; i < n; i++) {
                            for (let k = 0; k < 4; k++) {
                              list[k & 1].y += 1;
                              if (i % 3 === 0) for (let l = 1; l < 3; l++) { list[k & 1].y = u; u = (u + l) % 100; }
                            }
                          }
                          return u;
                        };
                        [run(300), run(900), run(900), o.y, list[1].y].join()
                        """,
                """
                        const m = new Map(), words = ['a', 'b', 'a', 'c'];
                        const run = (n) => { for (let i = 0; i < n; i++) for (const w of words) m.set(w, (m.get(w) || 0) + 1); };
                        run(300); run(900); run(900);
                        [...m].join()
                        """,
                """
                        const list = [];
                        const run = (n) => { for (let i = 0; i < n; i++) for (let j = 0; j < 3; j++) list.push(i * j); return list.length; };
                        [run(300), run(600), run(600), list.reduce((x, y) => (x * 3 + y) | 0)].join()
                        """);
        assertStringWithJavet(
                """
                        const f = new Float64Array(16), g = new Int8Array(f.buffer);
                        const run = (n) => { for (let i = 0; i < n; i++) for (let j = 0; j < 8; j++) { f[j] = f[j + 1] * 0.5 + i; if (i > 400) g[j] += j; } };
                        run(300); run(500); run(500);
                        Array.from(f).join()
                        """);
    }

    /** A script that never leaves its loops can still be stopped, and what it has done so far is there. */
    @Test
    public void testTermination() {
        for (String body : List.of("for (let i = 0; ; i++) for (let j = 0; j < 5; j++) o.n++;",
                "for (let i = 0; ; i++) { let j = 0; while (true) { o.n++; j++; } }",
                "for (let i = 0; ; i++) { o.n++; endless(i); }")) {
            try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
                context.eval("var o = { n: 0 }; const endless = (x) => { while (x > 400) { } return x; };");
                context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() + 200);
                assertThatThrownBy(() -> context.eval(body)).as(body).isInstanceOf(JSTerminationException.class);
                context.getVirtualMachine().setExecutionDeadline(0);
                assertThat(((JSNumber) context.eval("o.n")).value()).as(body).isGreaterThan(400);
            }
        }
    }

    /** The interpreter runs the loops that no plan covers. */
    @Test
    public void testUncoveredLoops() {
        assertStringWithJavet("""
                let s = 0;
                for (let i = 0; i < 1200; i++) {
                  s += i & 1;
                  if (i % 400 === 399) for (const v of new Map([[1, 2]]).values()) s += v * 100;
                }
                String(s)
                """, """
                function* gen(n) { for (let i = 0; i < n; i++) for (let j = 0; j < 3; j++) { if (j === 1) yield i; } }
                let s = 0;
                for (const x of gen(700)) s += x;
                String(s)
                """, """
                let s = 0;
                for (let i = 0; i < 700; i++) {
                  for (const c of 'abc') s += c.charCodeAt(0);
                  for (const v of new Set([i, 1])) s += v;
                }
                String(s)
                """);
    }
}
