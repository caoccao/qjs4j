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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * {@code sort} and {@code toSorted} run V8's TimSort: the comparator is called with the same arguments in the same
 * order as in V8, so a comparator that is not a consistent ordering, or one with side effects, gives V8's result, and
 * sorted or reversed input costs {@code n - 1} comparisons.
 */
public class ArraySortOrderTest extends BaseJavetTest {
    @Test
    public void testAComparatorThatThrowsStopsTheSort() {
        assertStringWithJavet("""
                var a = [5, 1, 4, 2, 3], calls = 0;
                try { a.sort(function (x, y) { if (++calls === 3) throw new EvalError('stop'); return x - y; }); }
                catch (e) { a.push(e.name); }
                a.join() + ' ' + calls""",
                """
                        var a = [];
                        for (var i = 0; i < 100; i++) a.push((i * 37) % 100);
                        var calls = 0, b;
                        try { b = a.toSorted(function (x, y) { if (++calls === 150) throw new EvalError('stop'); return x - y; }); }
                        catch (e) { b = e.name; }
                        [b, calls, a.slice(0, 5).join()].join(' ')""",
                """
                        var t = new Int32Array([3, 1, 2]), calls = 0;
                        try { t.sort(function (x, y) { if (++calls === 2) throw new EvalError('stop'); return x - y; }); }
                        catch (e) { calls += e.name; }
                        [t.join(), calls].join(' ')""");
    }

    @Test
    public void testComparatorCallsFollowV8() {
        assertStringWithJavet("""
                function calls(array) {
                  var log = [];
                  array.slice().sort(function (a, b) { log.push(a + ',' + b); return a - b; });
                  return log.join(' ');
                }
                var out = [];
                for (var n = 2; n <= 9; n++) {
                  var up = [], down = [];
                  for (var i = 1; i <= n; i++) { up.push(i); down.unshift(i); }
                  out.push(calls(up), calls(down));
                }
                out.push(calls([2, 3, 1, 5, 4, 8, 7, 6]), calls([2, 3, 1, 5, 4, 7, 6]), calls([3, 1, 2]));
                out.join('\\n')""",
                """
                        function count(make) {
                          var a = make(), calls = 0;
                          a.sort(function (x, y) { calls++; return x - y; });
                          return calls;
                        }
                        var n = 20000;
                        [count(function () { var a = []; for (var i = 0; i < n; i++) a.push(i); return a; }),
                         count(function () { var a = []; for (var i = 0; i < n; i++) a.push(n - i); return a; }),
                         count(function () { var a = []; for (var i = 0; i < n; i++) a.push(i); a[n - 1] = 0; return a; }),
                         count(function () { var a = [], s = 42; for (var i = 0; i < n; i++) { s = (s * 1103515245 + 12345) & 0x7fffffff; a.push(s); } return a; }),
                         count(function () { var a = [], s = 7; for (var i = 0; i < n; i++) { s = (s * 1103515245 + 12345) & 0x7fffffff; a.push(s % 50); } return a; })].join()""");
    }

    @Test
    public void testDifferenceComparators() {
        assertStringWithJavet("""
                (() => {
                  const values = Array.from({length: 1200}, (_, i) => (i * 43 % 29) / 4 - 3);
                  values.push(-0, Infinity, NaN, -Infinity, 0, -0, NaN);
                  const show = a => Array.from(a, v => Object.is(v, -0) ? '-0' : String(v)).join();
                  const out = [];
                  for (const compare of [(x, y) => x - y, (x, y) => y - x, (x, y) => (x & 7) - (y & 7)]) {
                    out.push(show(values.toSorted(compare)), show(values.slice().sort(compare)));
                    const typed = new Float64Array(values.filter(v => !Number.isNaN(v)));
                    out.push(show(typed.toSorted(compare)), show(typed.sort(compare)));
                  }
                  return out.join('|');
                })()
                """, """
                (() => {
                  const compare = (a, b) => a - b;
                  const log = [];
                  const values = Array.from({length: 1200}, (_, i) => i);
                  const object = {valueOf() {
                    log.push(values.slice().reverse().sort(compare)[3]);
                    return 1199.5;
                  }};
                  const sorted = values.concat([object, '1200', undefined, , 1201]).sort(compare);
                  log.push(sorted.indexOf(object), sorted.indexOf('1200'), sorted.length, sorted.length - 1 in sorted);
                  const fail = {valueOf() { throw new RangeError('stop'); }};
                  try { values.concat([fail]).sort(compare); } catch (e) { log.push(e.name); }
                  try { values.concat([1n]).sort(compare); } catch (e) { log.push(e.name); }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testGallopingMergesFollowV8() {
        // Runs made of interleaved blocks of consecutive values, so that merging them gallops through whole blocks and
        // ends with either run exhausted, at any length; the comparator calls are folded into a checksum.
        assertStringWithJavet("""
                var seed = 12345;
                function random(n) { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed % n; }
                function build(runCount, blockLimit, total) {
                  var runs = [];
                  for (var r = 0; r < runCount; r++) runs.push([]);
                  for (var value = 0, r = 0; value < total; r = (r + 1 + random(runCount - 1)) % runCount) {
                    for (var size = 1 + random(blockLimit); size > 0 && value < total; size--) runs[r].push(value++);
                  }
                  var array = [];
                  for (var r = 0; r < runCount; r++) {
                    var run = random(4) === 0 ? runs[r].reverse() : runs[r];
                    for (var i = 0; i < run.length; i++) array.push(run[i]);
                  }
                  return array;
                }
                var out = [];
                for (var trial = 0; trial < 120; trial++) {
                  var array = build(2 + random(7), 1 + random(60), 64 + random(1500));
                  var checksum = 0, calls = 0;
                  array.sort(function (a, b) { calls++; checksum = (checksum * 31 + a * 7 + b) | 0; return a - b; });
                  var sorted = true;
                  for (var i = 1; i < array.length; i++) if (array[i - 1] > array[i]) sorted = false;
                  out.push(calls + ':' + checksum + (sorted ? '' : '!'));
                }
                out.join(' ')""");
    }

    @Test
    public void testInconsistentComparatorsGiveV8sOrder() {
        assertStringWithJavet("""
                [[3, 2, 1].sort((a, b) => a > b), [1, 3, 2, 5, 4].sort((a, b) => a < b), [5, 1, 4, 2, 3].sort(() => 1),
                 [5, 1, 4, 2, 3].sort(() => -1), [5, 1, 4, 2, 3].sort(() => 0)].map(a => a.join()).join(' | ')""",
                """
                        var out = [];
                        for (var n of [8, 9, 33, 64, 65, 100, 257, 1000, 3000]) {
                          for (var mode = 0; mode < 3; mode++) {
                            var a = [], s = n + mode;
                            for (var i = 0; i < n; i++) a.push(i % 3 === 0 ? i : n - i);
                            a.sort(function () { s = (s * 1103515245 + 12345) & 0x7fffffff; return (s >> 8) % 3 - 1 + mode - 1; });
                            out.push(a.join());
                          }
                        }
                        out.join('\\n')""",
                """
                        var out = [];
                        for (var n of [10, 70, 200, 1500]) {
                          var a = [];
                          for (var i = 0; i < n; i++) a.push(i);
                          var s = n;
                          // Mostly consistent, with an occasional wrong answer: long runs win, so the merges gallop.
                          a.reverse().sort(function (x, y) {
                            s = (s * 1103515245 + 12345) & 0x7fffffff;
                            return (s >> 4) % 97 === 0 ? y - x : x - y;
                          });
                          out.push(a.join());
                        }
                        out.join('\\n')""");
    }

    @Test
    public void testLengthsThatNoArrayHas() {
        assertErrorWithJavet("Array.prototype.toSorted.call({ length: 2 ** 32, get 0() { throw 'read'; } })",
                "Array.prototype.toSorted.call({ length: 2 ** 32 - 1, get 0() { throw 'read'; } })",
                "Array.prototype.toSorted.call({ length: 2 ** 31, get 0() { throw 'read'; } })");
    }

    @Test
    public void testMergesThatEndAfterOneStepFollowV8() {
        // Two natural runs of 32 that overlap in one or three elements once their ends are trimmed: the merge of a
        // one-element run ends at its first step.
        assertStringWithJavet("""
                function sortLog(array) {
                  var log = [];
                  array.sort(function (a, b) { log.push(a + ':' + b); return a - b; });
                  return array.join() + ' | ' + log.join(' ');
                }
                var low = [], high = [];
                for (var i = 0; i < 31; i++) low.push(i);
                low.push(100);
                high.push(50);
                for (var i = 0; i < 31; i++) high.push(101 + i);
                var three = [50, 60, 99];
                for (var i = 0; i < 29; i++) three.push(101 + i);
                [sortLog(low.concat(high)), sortLog(low.concat(three))].join('\\n')""");
    }

    @Test
    public void testSortedResultsAreStableAndPlaceUndefinedLast() {
        assertStringWithJavet("""
                var people = [];
                for (var i = 0; i < 300; i++) people.push({ age: (i * 7) % 10, id: i });
                people.sort(function (a, b) { return a.age - b.age; }).map(p => p.age + ':' + p.id).join()""", """
                var a = [3, undefined, 1, , 2, undefined];
                var log = [];
                var copy = a.toSorted(function (x, y) { log.push(x + ',' + y); return x - y; });
                [copy.length, copy.join(), String(copy[5]), log.join(' '), 4 in copy].join(' | ')""", """
                var a = [3, undefined, 1, , 2];
                a.sort();
                [a.length, a.join(), 3 in a, 4 in a].join()""",
                """
                        var t = new Float64Array([3, -0, 0, NaN, -1]);
                        var u = new Int8Array(10).map((v, i) => (i * 7) % 10 - 5);
                        [Array.from(t.toSorted()).map(v => Object.is(v, -0) ? '-0' : v).join(), u.sort((a, b) => b - a).join()].join(' | ')""");
    }

    @Test
    public void testTypedArraysAreSortedByMerging() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = method => {
                            const calls = [];
                            const lines = [];
                            for (let n = 0; n <= 12; n++) {
                              for (const make of [i => i, i => n - i, i => (i * 7) % 5]) {
                                calls.length = 0;
                                const sorted = Int8Array.from({ length: n }, (_, i) => make(i))[method]((x, y) => { calls.push(x + ':' + y); return x - y; });
                                lines.push(sorted + ' ' + calls);
                              }
                            }
                            return lines.join('\n');
                          };
                          return log('sort') + '\n' + log('toSorted');
                        })()""",
                """
                        (() => {
                          // Comparison functions that are no order: always the same answer, booleans, fractions, NaN and objects.
                          const array = Float64Array.from({ length: 40 }, (_, i) => (i * 17) % 23 - 5);
                          return [() => 1, () => -1, () => 0, (x, y) => x > y, (x, y) => (x - y) / 100, () => NaN, () => ({ valueOf: () => 1 })]
                            .map(compare => array.toSorted(compare).join()).join('\n');
                        })()""",
                """
                        (() => {
                          const array = new Uint8Array([3, 1, 2]);
                          const throwing = (x, y) => { if (x === 1 && y === 2) throw 7; return x - y; };
                          const results = [];
                          for (const method of ['sort', 'toSorted']) {
                            try { results.push(array[method](throwing).join()); } catch (e) { results.push('threw ' + e); }
                          }
                          return results.join() + array;
                        })()""",
                """
                        (() => {
                          const results = [];
                          for (const resize of [b => b.resize(8), b => b.resize(0), b => b.transfer(), b => b.resize(24)]) {
                            const buffer = new ArrayBuffer(16, { maxByteLength: 32 });
                            const array = new Int32Array(buffer);
                            array.set([4, 3, 2, 1]);
                            let calls = 0;
                            array.sort((x, y) => { if (++calls === 2) resize(buffer); return x - y; });
                            results.push(calls + ' ' + array);
                          }
                          return results.join('|');
                        })()""",
                "BigInt64Array.of(3n, -1n, 2n, 1n, -5n).sort((x, y) => (x < y ? 1 : -1)).join()");
    }
}
