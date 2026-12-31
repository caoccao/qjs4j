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
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Loops over maps, sets, strings, typed arrays and the entries of arrays inside of other loops. The plan does without
 * the iterators, and the interpreter gets one where it takes over. Compared with V8.
 */
public class CollectionLoopTest extends BaseJavetTest {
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
                LoopPlans.runWithPlans(context, script);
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

    /** A script can replace what a loop runs at any time, also in the middle of one. */
    @Test
    public void testChangedProtocol() {
        assertStringWithJavet("""
                const map = new Map([[1, 2], [3, 4]]), original = map.entries;
                let calls = 0;
                const run = (n, k) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i === k) Map.prototype[Symbol.iterator] = function () { calls++; return original.call(this); };
                    for (const [key, value] of map) s += key * value;
                  }
                  return s;
                };
                const log = [run(2000, -1), run(2000, 1500), calls, run(100, -1), calls];
                Map.prototype[Symbol.iterator] = original;
                log.push(run(2000, -1), calls);
                log.join()
                """, """
                const set = new Set([1, 2, 3]), prototype = Object.getPrototypeOf(set.values()), next = prototype.next;
                let calls = 0;
                const run = (n, k) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (const value of set.values()) {
                      s += value;
                      if (i === k && value === 1) prototype.next = function () { calls++; return next.call(this); };
                    }
                  }
                  return s;
                };
                const log = [run(2000, -1), run(2000, 1500), calls];
                prototype.next = next;
                log.push(run(2000, -1), calls);
                log.join()
                """, """
                const iterator = Object.getPrototypeOf(Object.getPrototypeOf([].keys())), list = [5, 6, 7];
                let closed = 0;
                const run = (n, k) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i === k) iterator.return = () => { closed++; return {}; };
                    for (const [index, value] of list.entries()) {
                      if (index > (i & 1)) break;
                      s += value;
                    }
                  }
                  return s;
                };
                const log = [run(2000, -1), closed, run(2000, 1900), closed];
                delete iterator.return;
                log.push(run(2000, -1), closed);
                log.join()
                """,
                """
                        const iterator = Object.getPrototypeOf(Object.getPrototypeOf([].keys())), own = iterator[Symbol.iterator];
                        const map = new Map([['a', 1], ['b', 2]]);
                        let calls = 0;
                        const run = (n, k) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i === k) iterator[Symbol.iterator] = function () { calls++; return this; };
                            for (const value of map.values()) s += value;
                            for (const [, value] of map) s += value;
                          }
                          return s;
                        };
                        const log = [run(2000, -1), run(2000, 1900), calls];
                        iterator[Symbol.iterator] = own;
                        log.push(run(2000, -1), calls);
                        log.join()
                        """,
                """
                        const words = ['ab', 'c'];
                        let calls = 0;
                        const original = String.prototype[Symbol.iterator];
                        const run = (n, k) => {
                          let s = '';
                          for (let i = 0; i < n; i++) {
                            if (i === k) String.prototype[Symbol.iterator] = function () { calls++; return original.call(this); };
                            for (const c of words[i & 1]) s = c + s.slice(0, 20);
                          }
                          return s;
                        };
                        const log = [run(2000, -1), run(2000, 1900), calls];
                        String.prototype[Symbol.iterator] = original;
                        log.push(run(2000, -1), calls);
                        log.join()
                        """);
    }

    /** The loop itself replaces the method that steps its iterators, which takes effect with the next loop inside. */
    @Test
    public void testChangedStep() {
        assertStringWithJavet(
                """
                        const set = new Set([1, 2, 3]), map = new Map([[1, 2]]), text = 'abc', bytes = new Uint8Array([1, 2]), list = [4, 5];
                        const holders = [set.values(), map.keys(), text[Symbol.iterator](), list.keys()].map((x) => Object.getPrototypeOf(x));
                        const [ofSet, ofMap, ofText, ofList] = holders, log = [];
                        let calls = 0;
                        const count = (next) => function () { calls++; return next.call(this); };
                        const loops = [
                          (n, k) => { let s = 0; const f = count(ofSet.next); for (let i = 0; i < n; i++) for (const x of set) { s += x; if (i === k) ofSet.next = f; } return s; },
                          (n, k) => { let s = 0; const f = count(ofMap.next); for (let i = 0; i < n; i++) for (const [x, y] of map) { s += x * y; if (i === k) ofMap.next = f; } return s; },
                          (n, k) => { let s = 0; const f = count(ofMap.next); for (let i = 0; i < n; i++) for (const x of map.values()) { s += x; if (i === k) ofMap.next = f; } return s; },
                          (n, k) => { let s = 0; const f = count(ofText.next); for (let i = 0; i < n; i++) for (const x of text) { s += x.length; if (i === k) ofText.next = f; } return s; },
                          (n, k) => { let s = 0; const f = count(ofList.next); for (let i = 0; i < n; i++) for (const x of bytes) { s += x; if (i === k) ofList.next = f; } return s; },
                          (n, k) => { let s = 0; const f = count(ofList.next); for (let i = 0; i < n; i++) for (const [x, y] of list.entries()) { s += x * y; if (i === k) ofList.next = f; } return s; },
                          (n, k) => { let s = 0; const f = count(ofSet.next); for (let i = 0; i < n; i++) { s += [...set].length; if (i === k) ofSet.next = f; } return s; },
                          (n, k) => { let s = 0; const f = count(ofSet.next); for (let i = 0; i < n; i++) { s += Array.from(set).length; if (i === k) ofSet.next = f; } return s; },
                          (n, k) => { let s = 0; const f = count(ofSet.next); for (let i = 0; i < n; i++) { const [a] = set; s += a; if (i === k) ofSet.next = f; } return s; }];
                        for (const loop of loops) {
                          for (const [n, k] of [[60, 58], [900, 898], [900, 450]]) {
                            const before = holders.map((x) => x.next);
                            calls = 0;
                            const s = loop(n, k);
                            holders.forEach((x, i) => { x.next = before[i]; });
                            log.push(s, calls);
                          }
                        }
                        log.join()
                        """);
    }

    /** Some collections have an iterator of their own or are of a class of the script. */
    @Test
    public void testClasses() {
        assertStringWithJavet("""
                class Names extends Map { get(k) { return 'n' + super.get(k); } }
                class Counted extends Set { [Symbol.iterator]() { this.n = (this.n ?? 0) + 1; return super.values(); } }
                const names = new Names([[1, 2], [3, 4]]), counted = new Counted([5, 6]), own = new Map([[7, 8]]);
                own[Symbol.iterator] = function* () { yield [0, 1]; yield [0, 2]; };
                const all = [names, own, new Map([[9, 1]])];
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (const [k, v] of names) s += k * v;
                    for (const x of counted) s += x;
                    for (const [k, v] of all[i % 3]) s += k + v;
                  }
                  return s;
                };
                [run(300), run(2000), run(2000), counted.n].join()
                """,
                """
                        const run = (n) => {
                          const sources = [new Uint8Array([1, 2, 3]), new Float64Array([0.5, 1.5]), new Map([[1, 2]]).keys, 'x'];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            for (const x of sources[i & 1]) s += x;
                            for (const [k, x] of sources[0].entries()) s += k * x;
                            for (const k of sources[1].keys()) s += k;
                          }
                          return s;
                        };
                        [run(300), run(2000), run(2000)].join()
                        """);
    }

    /** The positions of the loops are those that the interpreter goes on with after any number of steps. */
    @Test
    public void testEarlyExits() {
        assertNests("""
                const map = new Map([['a', 1], ['b', 2], ['c', 3], ['d', 4]]);
                const run = (n) => {
                  const log = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (const [k, v] of map) {
                      if (v === (i & 3)) continue;
                      if (v > (i & 7)) break;
                      s += v;
                      if (i % 701 === 7 && v === 3) log.push([i, k].toString());
                    }
                  }
                  return s + log.join('/');
                };
                [run(300), run(3000), run(3000)].join('|')
                """, """
                const set = new Set([3, 1, 4, 5, 9]), text = 'a\\u{1F600}b\\u{1F601}\\ud800c';
                const run = (n) => {
                  const log = [];
                  let s = 0;
                  outer: for (let i = 0; i < n; i++) {
                    for (const x of set) {
                      for (const c of text) {
                        if (c === 'b' && x === 4 && (i & 15) === 2) continue outer;
                        s = (s * 3 + c.length + x) | 0;
                        if (i % 501 === 5 && c === '\\ud800') log.push([i, x, c.codePointAt(0)].toString());
                      }
                    }
                  }
                  return s + log.join('/');
                };
                [run(300), run(3000), run(3000)].join('|')
                """, """
                const list = [4, 5, 6, 7];
                const find = (values, x) => {
                  for (const [i, v] of values.entries()) if (v === x) return i;
                  return -1;
                };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += find(list, i & 7) * (i & 3);
                  return s;
                };
                [run(300), run(3000), run(3000)].join('|')
                """);
    }

    /** The callbacks get the value first and then the key, and see entries that others add. */
    @Test
    public void testForEach() {
        assertNests("""
                const map = new Map([[1, 'a'], [2, 'bb'], [3, 'ccc']]), set = new Set([5, 6]);
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    map.forEach((value, key) => { s += value.length * key; });
                    set.forEach((value, key, all) => { if (all === set && value === key) s += value; });
                  }
                  return s;
                };
                [run(300), run(3000), run(3000)].join()
                """);
        assertStringWithJavet("""
                const map = new Map();
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    map.clear();
                    map.set(1, 1);
                    map.forEach(function (value, key) { s += value; if (key < 5) map.set(key + 1, value * 2); }, [i]);
                  }
                  return s;
                };
                [run(300), run(3000)].join()
                """,
                """
                        const set = new Set([1, 2, 3]);
                        const run = (n, f) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            try { set.forEach(i === n - 5 ? f : (x) => { s += x; if (s % 997 === 0) throw s; }); } catch (e) { s += typeof e === 'number' ? 1 : 1000; }
                          }
                          return s;
                        };
                        [run(300), run(3000), run(3000, 1)].join()
                        """);
    }

    /** A loop finds what its body adds to the collection, replaces in it or deletes. */
    @Test
    public void testLiveChanges() {
        assertStringWithJavet("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const map = new Map([[1, 1]]);
                    for (const [k, v] of map) {
                      s += k * v;
                      if (k < 6) map.set(k + 1, v + (i & 1));
                      map.set(1, 50);
                    }
                    s += map.get(1) + map.size;
                  }
                  return s;
                };
                [run(300), run(3000), run(3000)].join()
                """, """
                const set = new Set([1, 2, 3, 4]);
                const run = (n) => {
                  const log = [];
                  for (let i = 0; i < n; i++) {
                    let s = '';
                    for (const x of set) {
                      s += x;
                      if ((i & 63) === 9 && x === 2) { set.delete(3); set.delete(2); set.add(7); }
                      if ((i & 63) === 10 && x === 1) { set.clear(); set.add(1); set.add(2); set.add(3); set.add(4); }
                      if (s.length > 8) break;
                    }
                    if ((i & 63) < 12 && i < 200) log.push(s);
                  }
                  return log.join();
                };
                [run(300), run(3000)].join('|')
                """, """
                const list = [1, 2, 3];
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (const [k, v] of list.entries()) {
                      s += k * v;
                      if (k === 2 && list.length < 5) list.push(9);
                      if (k === 4) list.length = 3;
                    }
                  }
                  return s;
                };
                [run(300), run(3000), run(3000)].join()
                """);
    }

    /** Taking an array apart and putting everything into one iterate as well. */
    @Test
    public void testPatternsAndSpreads() {
        assertNests(
                """
                        const map = new Map([['a', 1], ['b', 2]]), set = new Set([3, 1, 2]);
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const all = [...set, i & 3, ...map.values()], keys = Array.from(map.keys());
                            for (const x of all) s += x;
                            s += keys[1].length + keys.length + [...'h\\u{1F600}i'].length + [...map].length + [...map.entries()][1][1];
                          }
                          return s;
                        };
                        [run(300), run(3000), run(3000)].join()
                        """);
        assertPlans("""
                const set = new Set([3, 1, 2]), map = new Map([['a', 1]]), text = 'xy', bytes = new Uint8Array([7, 8]);
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const all = [i & 7, ...set, 5, ...bytes, ...map.keys(), ...text], other = ['p', ...map];
                    s += all.length + all[0] + all[3] * 3 + all[6] + all[8].length + other[1][1];
                  }
                  return s;
                };
                [run(300), run(3000), run(9000)].join()
                """);
        assertStringWithJavet("""
                const map = new Map([['a', 1], ['b', 2]]), set = new Set([3]);
                const run = (n) => {
                  const log = [];
                  for (let i = 0; i < n; i++) {
                    const [x, y = 5] = set, [[k, v], second, third] = map, [c, ...others] = 'xyz';
                    if (i % 499 === 1) log.push(x, y, k, v, second.join(''), typeof third, c, others.length);
                  }
                  return log.join();
                };
                [run(300), run(3000)].join('|')
                """,
                """
                        const lists = [[], [5], [5, 6, 7], new Uint8Array(1), new Set(), new Set([1]), new Map(), new Map([[1, 2]])];
                        const run = (n) => {
                          let s = '';
                          for (let i = 0; i < n; i++) {
                            const list = lists[i >> 6 & 7];
                            const [a, b = 'x'] = list.keys(), [c, d = 'y'] = list.values(), [e, f = 'z'] = [...list.entries()].map((entry) => entry.length);
                            if (i % 61 === 1) s += [a, b, c, d, e, f].map(String).join('/') + ';';
                          }
                          return s;
                        };
                        [run(300), run(3000)].join('|')
                        """,
                """
                        class List extends Array {}
                        const makers = [Array, List], set = new Set([1, 2]);
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const made = makers[i % 700 === 3 ? 1 : 0].from(set);
                            s += made.length + (made instanceof List ? 100 : 0);
                          }
                          return s;
                        };
                        [run(300), run(3000)].join()
                        """, """
                        const holes = [1, , 3], view = new Uint8Array([7, 8]);
                        const run = (n) => {
                          let s = '';
                          for (let i = 0; i < n; i++) {
                            const all = [...holes, ...view, ...[...holes.entries()].flat()];
                            if (i % 700 === 3) s += all.map(String).join('/') + ';';
                          }
                          return s;
                        };
                        [run(300), run(3000)].join('|')
                        """);
    }

    /** What the loops give, with one of each kind at a time. */
    @Test
    public void testValues() {
        assertNests("""
                const map = new Map([[1, 2], ['k', 4], [0.5, 6]]);
                const run = (n) => {
                  let s = 0, t = '';
                  for (let i = 0; i < n; i++) {
                    for (const [k, v] of map) s += typeof k === 'number' ? k * v : v;
                    for (const k of map.keys()) s += typeof k === 'string' ? 1 : k;
                    for (const v of map.values()) s += v;
                    for (const entry of map.entries()) s += entry[1] + entry.length;
                  }
                  return s + t;
                };
                [run(300), run(3000), run(3000)].join()
                """, """
                const set = new Set([1, 'k', 0.5]);
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (const x of set) s += typeof x === 'number' ? x : 7;
                    for (const [a, b] of set.entries()) s += a === b ? 1 : 100;
                    for (const x of set.keys()) s += x === 'k' ? 3 : 0;
                  }
                  return s;
                };
                [run(300), run(3000), run(3000)].join()
                """, """
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (const c of 'a\\u{1F600}\\udc00\\ud800') s += c.length * c.codePointAt(0);
                    for (const c of '') s += 1000;
                  }
                  return s;
                };
                [run(300), run(3000), run(3000)].join()
                """, """
                const list = [5, 'x', 7];
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (const k of list.keys()) s += k;
                    for (const x of list.values()) s += typeof x === 'number' ? x : 1;
                    for (const [k, x] of list.entries()) s += typeof x === 'number' ? x * k : k;
                  }
                  return s;
                };
                [run(300), run(3000), run(3000)].join()
                """, """
                const bytes = new Uint8Array([1, 2, 250]), numbers = new Float64Array([0.25, -0]);
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (const x of bytes) s += x;
                    for (const [k, x] of bytes.entries()) s += k * x;
                    for (const x of numbers) s += 1 / x < 0 ? 1 : x;
                    bytes[0] = i;
                  }
                  return s;
                };
                [run(300), run(3000), run(3000)].join()
                """);
    }
}
