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
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.math.BigInteger;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ValueLoopTest extends BaseJavetTest {
    private static final int INTERVAL = Interpreter.BACKWARD_JUMPS_PER_POLL;

    @Test
    public void testBigIntsOfTheHost() {
        // The host's own equals and signum can run script. The interpreter must call each of them once per iteration.
        AtomicInteger calls = new AtomicInteger();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((p, q, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (p === q) s = (s + 1) | 0;
                    const both = p !== q;
                    s += p ? 1 : 0;
                    if (both) s = -1;
                  }
                  return s;
                })
                """);
        loop.call(context, JSUndefined.INSTANCE, JSNumber.of(1), JSNumber.of(1), JSNumber.of(20000));
        assertThat(plan(loop)).isNotNull();
        class HostInteger extends BigInteger {
            HostInteger() {
                super("7");
            }

            @Override
            public boolean equals(Object other) {
                calls.incrementAndGet();
                return super.equals(other);
            }

            @Override
            public int hashCode() {
                return super.hashCode();
            }

            @Override
            public int signum() {
                calls.incrementAndGet();
                return super.signum();
            }
        }
        JSValue left = new JSBigInt(new HostInteger());
        JSValue right = new JSBigInt(new HostInteger());
        // Too few iterations for a plan.
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, left, right, JSNumber.of(16)), 32);
        int each = calls.getAndSet(0) / 16;
        assertThat(each).isPositive();
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, left, right, JSNumber.of(20000)), 40000);
        assertThat(calls.get()).isEqualTo(each * 20000);
    }

    @Test
    public void testBlockBindings() {
        assertStringWithJavet("""
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i & 511;
                    const j = k * 2 + 1;
                    s = (s + j - k) | 0;
                  }
                  return s;
                }
                [run(3), run(256), run(8193)].join()
                """, """
                function run(n) {
                  let first = 1, second = 1, last;
                  for (let i = 0; i < n; i++) {
                    const next = (first + second) % 1000003;
                    first = second;
                    second = next;
                    last = i;
                  }
                  return [first, second, last].join();
                }
                [run(0), run(1), run(5000)].join()
                """, """
                function run(n) {
                  let a = 1, b = 2, swaps = 0;
                  for (let i = 0; i < n; i++) {
                    const t = a;
                    a = b;
                    b = t;
                    swaps = swaps + 1;
                  }
                  return [a, b, swaps].join();
                }
                [run(4096), run(4097)].join()
                """, """
                function run(n) {
                  let s = 0;
                  for (let i = n; i > 0; i--) {
                    { const x = i % 7; s += x; }
                    { const x = -i / 4; s -= x; }
                  }
                  return s;
                }
                [run(1), run(5001)].join()
                """, """
                function run(n) {
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) {
                      s = s + 1;
                      const x = i > 1500 ? y : 1;
                      const y = x;
                      s = s + y;
                    }
                  } catch (e) { return [e.name, s].join(); }
                  return s;
                }
                [run(1000), run(3000)].join()
                """);
    }

    @Test
    public void testBooleansInArithmetic() {
        assertStringWithJavet("""
                function run(n) {
                  let hits = 0, both = 0, last;
                  for (let i = 0; i < n; i++) {
                    const k = i % 5;
                    hits += (k < 2);
                    both = both + (k === 1) + !k;
                    last = k > 3;
                  }
                  return [hits, both, last].join();
                }
                [run(3), run(5001)].join()
                """, """
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const odd = (i & 1) === 1;
                    s += odd;
                    s -= odd === true ? 3 : 0;
                  }
                  return s;
                }
                String([run(3), run(4096)])
                """);
    }

    @Test
    public void testCallbackExceptionRunsOnce() {
        // The RangeError belongs to the first bad iteration. A dropped attempt must not leave a second one behind.
        assertStringWithJavet("""
                function run(n, step) {
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) {
                      const count = 1500 - i * step;
                      s += 'ab'.repeat(count).length;
                    }
                  } catch (e) { return [e instanceof RangeError, s].join(); }
                  return s;
                }
                [run(1501, 1), run(1502, 1), run(4000, 1)].join()
                """, """
                function run(n) {
                  let s = 0, i = 0;
                  try {
                    for (i = 0; i < n; i++) s += (i / 8).toFixed(i >> 4).length;
                  } catch (e) { return [e instanceof RangeError, i, s].join(); }
                  return s;
                }
                [run(1600), run(1700)].join()
                """);
    }

    @Test
    public void testCarriedValues() {
        assertStringWithJavet("""
                function run(n, text) {
                  let previous = 'none', current = 'start', s = 0;
                  for (let i = 0; i < n; i++) {
                    previous = current;
                    current = text.slice(i & 7, 9);
                    s += previous.length;
                  }
                  return [previous, current, s].join();
                }
                [run(1, 'abcdefghij'), run(4099, 'abcdefghij')].join()
                """, """
                function run(n) {
                  let current = 1, previous = 0, steps = 0, oldest = -1;
                  for (let i = 0; i < n; i++) {
                    const next = (current + previous) % 1009;
                    oldest = previous;
                    previous = current;
                    current = next;
                    steps++;
                  }
                  return [current, previous, oldest, steps].join();
                }
                [run(2), run(3000)].join()
                """, """
                function run(n, text) {
                  let last, code = 0;
                  for (let i = 0; i < n; i++) {
                    last = text.at(-1 - (i & 3));
                    code = last.codePointAt(0);
                  }
                  return [last, code].join();
                }
                [run(2, 'wxyz'), run(4098, 'wxyz')].join()
                """, """
                function run(n, text) {
                  let position = 0;
                  for (let i = 0; i < n; i++) position = text.indexOf('b', position) + 1;
                  return position;
                }
                [run(3, 'abcabcabc'), run(4100, 'abcabcabc')].join()
                """);
    }

    @Test
    public void testComputedAndIndexedReads() {
        assertStringWithJavet("""
                function run(n, keys, o) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s + o[keys[i & 3]]) | 0;
                  return s;
                }
                const key = Symbol('d');
                const own = {a: 1, b: 2, c: 3, [key]: 4};
                const inherited = Object.create({b: 20, c: 30, [key]: 40}, {a: {value: 10}});
                let gets = 0;
                const getter = {a: 1, get b() { return ++gets; }, c: 3, [key]: 4};
                const keys = ['a', 'b', 'c', key];
                [run(4096, keys, own), run(4096, keys, inherited), run(4096, keys, getter), gets,
                  run(4096, ['a', 'x', 'c', key], own), run(4096, [0, 1, 2, '3'], [5, 6, 7, 8])].join()
                """, """
                function run(n, text, bytes, big) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const c = text[i & 15];
                    const b = bytes[i & 7];
                    s += c.length + b + big[i & 1];
                  }
                  return s;
                }
                const bytes = new Uint8Array([1, 2, 3, 4, 250, 6, 7, 8]);
                String(run(4096, 'abcdefghijklmnop', bytes, new Float64Array([0.5, -2])))
                """, """
                function run(n, items) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const item = items[i & 3];
                    s += item.name.length + item.tags.length;
                  }
                  return s;
                }
                const items = [{name: 'a', tags: []}, {tags: [1, 2], name: 'bcd'}, {name: 'ef', tags: ['x']}, null];
                items[3] = {name: '', tags: {length: 5}};
                String(run(4097, items))
                """);
    }

    @Test
    public void testConditions() {
        assertStringWithJavet("""
                function run(n) {
                  let odd = 0, even = 0, rest = 0;
                  for (let i = 0; i < n; i++) {
                    if (i % 3 === 0) {
                      if (i & 1) odd++; else even += 2;
                    } else if (i & 4) rest = (rest + i) | 0;
                  }
                  return [odd, even, rest].join();
                }
                [run(1), run(256), run(5001)].join()
                """,
                """
                        function run(n, values) {
                          let hits = 0, max = -1, last = null;
                          for (let i = 0; i < n; i++) {
                            const v = values[i & 7];
                            if (v > 2 && v < 7 || v === 9) hits++;
                            if (v > max) { max = v; last = i; }
                            if (!(v >= 3)) hits += 0.5;
                          }
                          return [hits, max, last].join();
                        }
                        [run(3, [5, 1, 9, 3, 4, 7, 2, 8]), run(4099, [5, 1, 9, 3, 4, 7, 2, 8]), run(4099, [NaN, 1, NaN, 3, 4, 7, 2, 8])].join()
                        """,
                """
                        function run(n, values) {
                          let s = 0, first = 'none', text = '';
                          for (let i = 0; i < n; i++) {
                            const v = values[i & 7];
                            s += (v ?? 10) === 10 ? 1 : 2;
                            first = v || first;
                            text = v && text;
                            const both = v !== 'a' && i > 5;
                            if (both) s += 3;
                          }
                          return [s, first, text, typeof text].join();
                        }
                        [run(5, [1, 'a', null, undefined, 0, '', true, NaN]), run(4097, [1, 'a', null, undefined, 0, '', true, NaN])].join()
                        """,
                """
                        function run(n) {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i % 5 === 0) continue;
                            const k = i & 1 ? i : -i;
                            if (i === 3000) break;
                            s = (s + k) | 0;
                          }
                          return s;
                        }
                        [run(4), run(3000), run(6000)].join()
                        """, """
                        function run(n, points) {
                          let s = 0, missing = 0;
                          for (let i = 0; i < n; i++) {
                            const next = points[i & 3].next?.x;
                            if (next == null) missing++; else s += next;
                            if (typeof points[i & 3].x === 'number') s += points[i & 3].x;
                          }
                          return [s, missing].join();
                        }
                        const points = [{x: 1, next: {x: 2}}, {x: 'a', next: null}, {x: 3}, {x: null, next: {x: 0.5}}];
                        [run(6, points), run(4098, points)].join()
                        """, """
                        function run(n) {
                          let a = 1, b = 2, c = 3, turns = 0;
                          for (let i = 0; i < n; i++) {
                            if (i % 3 === 0) { const t = a; a = b; b = t; }
                            else if (i % 3 === 1) { const t = a; a = b; b = c; c = t; turns++; }
                            else a = b;
                          }
                          return [a, b, c, turns].join();
                        }
                        [run(2), run(4), run(3001)].join()
                        """);
    }

    @Test
    public void testConversionsStayInTheInterpreter() {
        assertStringWithJavet("""
                function run(n, x) {
                  let left, right, both;
                  for (let i = 0; i < n; i++) {
                    const k = i & 7;
                    left = 'a' + k;
                    right = k + 'b';
                    both = undefined + k;
                  }
                  return [left, right, both].join();
                }
                run(4096)
                """, """
                function run(n) {
                  let x = 1, y = 0, s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = x;
                    s = s + k;
                    y = true - k;
                    x = null;
                  }
                  return [x, y, s].join();
                }
                run(4096)
                """, """
                function run(n) {
                  let x = 1, s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i & 1;
                    s = x * k;
                    x = '20';
                  }
                  return [typeof x, x, s].join();
                }
                run(4096)
                """, """
                function run(n, x) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = x + 1;
                    s = s + k;
                  }
                  return [typeof s, String(s).length].join();
                }
                [run(1024, 1), run(1024, '1'), run(1024, null), run(1024, undefined), run(1024, true)].join()
                """, """
                function run(n, x) {
                  let s = x, hits = 0;
                  for (let i = 0; i < n; i++) {
                    const next = s * 3n + 1n;
                    s = next % 1000003n;
                    hits++;
                  }
                  return [s, hits].join();
                }
                run(1024, 5n)
                """);
    }

    @Test
    public void testDeclarationsInBranches() {
        assertStringWithJavet("""
                function run(n) {
                  let s = 0, last;
                  for (let i = 0; i < n; i++) {
                    let x;
                    if (i & 1) { const y = i * 2; x = y; } else { let y = 'z'; x = y; y = 0; s += y; }
                    if (x === 'z') s++; else s += x;
                    last = x;
                  }
                  return [s, last].join();
                }
                [run(2), run(4097)].join()
                """, """
                function run(n) {
                  const kept = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i * 2;
                    if (i % 1000 === 999) { const own = s; kept.push(() => [k, own, s].join('/')); }
                    s = (s + k) | 0;
                  }
                  return kept.map((f) => f()).join();
                }
                run(4096)
                """, """
                function run(n) {
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) {
                      if (i > 3000) s += late;
                      let late = i;
                      s += late;
                    }
                  } catch (e) { return [e.name, s].join(); }
                  return s;
                }
                [run(3000), run(4096)].join()
                """, """
                function run(n) {
                  let last, best = null, s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i % 100 === 50) last = i * 2;
                    if (i % 700 === 600) best = null; else if (i % 700 === 300) best = i;
                    if (best !== null) s = s + best;
                  }
                  return [last, best, s].join();
                }
                [run(40), run(600), run(601), run(5000)].join()
                """);
    }

    @Test
    public void testDecodedPlans() {
        // Without this a body that the decoder rejects would still pass every other test here.
        String[] covered = {"""
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const k = i & 511; s = (s + k) | 0; }
                  return s;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const k = i & 7; s += 'abcdefghijkl'.slice(k, k + 3).charCodeAt(1); }
                  return s;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += parseInt('12', 10) + i.toString(16).trim().length;
                  return s;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const r = Math.sqrt(i); const f = Math.floor(r); s += r - f; }
                  return s;
                })
                """, """
                (function (n) {
                  let current = 1, previous = 0, steps = 0;
                  for (let i = 0; i < n; i++) {
                    const next = (current + previous) % 1009;
                    previous = current;
                    current = next;
                    steps++;
                  }
                  return current + previous + steps;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const k = i & 7; if (k === 3) s++; else s = s ^ k; }
                  return s;
                })
                """, """
                (function (n) {
                  let a = 1, b = 2, s = 0;
                  for (let i = 0; i < n; i++) { const t = a; a = b; b = t; s = s + a; }
                  return s;
                })
                """, """
                (function (n) {
                  let s = 0, t = 0;
                  for (let i = 0; i < n; i++) { try { s = (s + i) | 0; } catch (e) { s = -1; } finally { t++; } }
                  return s + t;
                })
                """,
                """
                        (function (n) {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            switch ('abcd'[i & 3]) { case 'a': s += 1; break; case 'b': s += 2; case 'c': s += 3; break; default: s--; }
                          }
                          return s;
                        })
                        """,
                """
                        (function (n) {
                          let s = 0;
                          for (let i = 0; i < n; i++) { if (i < 0) throw new Error('never'); s += i % 3 || 5; }
                          return s;
                        })
                        """, """
                        (function (n) {
                          let s = 0;
                          for (let i = 0; i < n; i++) s += (i % 5 < 2);
                          return s;
                        })
                        """, """
                        (function (n) {
                          let s;
                          for (let i = 0; i < n; i++) { const k = i & 7; s = 'a' + k; }
                          return s;
                        })
                        """};
        for (String source : covered) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(source);
            loop.call(context, JSUndefined.INSTANCE, JSNumber.of(20000));
            ValueLoop plan = plan(loop);
            assertThat(plan).as(source).isNotNull();
            JSNumber limit = JSNumber.of(20000);
            assertThat(plan.execute(frame(context.getVirtualMachine(), loop, limit), 0)).as(source).isEqualTo(INTERVAL);
        }
        // The interpreter keeps the proxy, a loop in which neither path is covered, and the generator function.
        String[] rejected = {"""
                (function (n) {
                  const a = [];
                  for (let i = 0; i < n; i++) { const k = i & 7; a[k] = new Proxy({}, { k }); }
                  return a.length;
                })
                """, """
                (function (n) {
                  const a = [];
                  for (let i = 0; i < n; i++) { if (i & 1) a[0] = new WeakRef(a); else delete a[1]; }
                  return a.length;
                })
                """, """
                (function (n) {
                  const f = [];
                  for (let i = 0; i < n; i++) { const k = i & 7; f[0] = function* () { yield k; }; }
                  return f.length;
                })
                """};
        for (String source : rejected) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(source);
            loop.call(context, JSUndefined.INSTANCE, JSNumber.of(20000));
            assertThat(plan(loop)).as(source).isNull();
        }
    }

    @Test
    public void testDoubtfulVariables() {
        disableCompiledFunctions();
        // Each loop has a variable that no path which runs can use as the plan expects: a string in arithmetic, a
        // binding in its temporal dead zone and a name that does not exist.
        String[] sources = {"""
                (() => {
                  let kind = 'x';
                  const set = (value) => { kind = value; };
                  return (n) => {
                    let s = 0;
                    for (let i = 0; i < n; i++) { const v = kind; if (v === 'x') s = (s + 1) | 0; else s = s + v * 2; }
                    return s;
                  };
                })()
                """, """
                (n => {
                  let s = 0;
                  for (let i = 0; i < n; i++) { if (i < 0) s = late; s = (s + 1) | 0; }
                  let late = 1;
                  return s;
                })
                """, """
                (n => {
                  let s = 0;
                  for (let i = 0; i < n; i++) { if (i < 0) s = missing.first + absent; s = (s + 1) | 0; }
                  return s;
                })
                """};
        for (String source : sources) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(source);
            JSNumber limit = JSNumber.of(20000);
            assertNumberValue(loop.call(context, JSUndefined.INSTANCE, limit), 20000);
            StackFrame frame = frame(context.getVirtualMachine(), loop, limit);
            int late = List.of(loop.getBytecode().getLocalVarNames()).indexOf("late");
            if (late >= 0) {
                frame.locals[late] = VirtualMachine.UNINITIALIZED_MARKER;
            }
            assertThat(plan(loop).execute(frame, 0)).as(source).isEqualTo(INTERVAL);
        }
        assertStringWithJavet("""
                const log = [];
                let shared = 'x';
                function run(n, change) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const v = shared;
                    if (v === 'x') s = (s + 1) | 0; else s = (s + v * 2) | 0;
                    if (i === change) shared = shared === 'x' ? 3 : 'x';
                  }
                  return s;
                }
                log.push(run(9000, -1), run(9000, 5000), run(9000, 5000), run(9000, 8999), run(300, -1));
                log.join()
                """, """
                function run(n, first) {
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) { if (i > first) s = s + late; s++; }
                  } catch (e) { return [e.name, s].join(); }
                  let late = 1;
                  return s;
                }
                [run(9000, 9000), run(9000, 7000), run(9000, -1)].join()
                """);
    }

    @Test
    public void testExitReturnsAfterOneIteration() {
        disableCompiledFunctions();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((Out, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s = (s + i) | 0;
                    if (i % 100 === 99) new Out(i);
                  }
                  return s;
                })
                """);
        JSValue out = context.eval("var last = -1; (function (i) { last = i; }).bind(null)");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, out, JSNumber.of(20000)), 199990000);
        assertNumberValue(context.eval("last"), 19999);
        CallLoop calls = callLoop(loop);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            StackFrame frame = frame(virtualMachine, loop, out, JSNumber.of(20000));
            virtualMachine.interruptCounter = 30000;
            // The construction with a bound function waits for the interpreter, which owes a poll as soon as it
            // completes the iteration.
            assertThat(calls.execute(frame, 0)).isOne();
            assertNumberValue(frame.locals[3], 99);
            assertNumberValue(frame.locals[2], 98 * 99 / 2);
            // One remainder for each iteration, and the poll will charge 156 jumps that nobody made.
            assertThat(calls.values.handlerCost).isOne();
            assertThat(virtualMachine.interruptCounter).isEqualTo(30000 - 99 + INTERVAL - 100);
            assertNumberValue(context.eval("last"), 19999);
            // A plan that stops too soon to pay for itself leaves the rest of the interval alone.
            frame.locals[3] = JSNumber.of(90);
            virtualMachine.interruptCounter = 30000;
            assertThat(calls.execute(frame, 0)).isEqualTo(INTERVAL - 9);
            assertThat(virtualMachine.interruptCounter).isEqualTo(30000 - 9);
            frame.locals[3] = JSNumber.of(0);
            assertThat(calls.execute(frame, 0)).isEqualTo(INTERVAL);
            assertNumberValue(frame.locals[3], 0);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testExitsRunOnce() {
        assertStringWithJavet("""
                function run(n, out) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s = (s + i) | 0;
                    if (i % 40 === 39) out.push(s);
                  }
                  return s;
                }
                const out = [];
                [run(5000, out), out.length, out[0], out[124]].join()
                """, """
                function run(n, limit) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i > limit) missingName(i);
                    s = (s + i) | 0;
                  }
                  return s;
                }
                const log = [run(5000, 5000)];
                try { run(5000, 4000); } catch (e) { log.push(e.name); }
                let calls = 0;
                globalThis.missingName = (i) => { calls += i; };
                log.push(run(5000, 4000), calls);
                delete globalThis.missingName;
                log.join()
                """, """
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i % 1500 === 1499) for (let k = 0; k < 300; k++) s = (s + k) | 0;
                    if (i % 2000 === 1999) n -= 10;
                    s ^= i;
                  }
                  return [s, n].join();
                }
                [run(1000), run(5000)].join()
                """);
    }

    @Test
    public void testFailedIterationContinuesOnTheStack() {
        // One receiver in four has a method of its own. The plan stops there, and the call loop runs it exactly once.
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((items, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += items[i & 3].slice(1).length;
                  return s;
                })
                """);
        JSArray items = (JSArray) context.eval("['ab', 'abc', 'abcd', 'a']");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, items, JSNumber.of(20000)), 30000);
        ValueLoop plan = plan(loop);
        JSObject own = (JSObject) context.eval("({calls: 0, slice(x) { this.calls += x; return 'xyz'; }})");
        items.set(2, own);
        StackFrame frame = frame(context.getVirtualMachine(), loop, items, JSNumber.of(20000));
        assertThat(plan.execute(frame, 0)).isEqualTo(2);
        assertNumberValue(frame.locals[2], 3);
        assertNumberValue(frame.locals[3], 2);
        assertNumberValue(own.get("calls"), 0);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, items, JSNumber.of(20000)), 30000);
        assertNumberValue(own.get("calls"), 5000);
    }

    @Test
    public void testFinallyBlocks() {
        assertStringWithJavet("""
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    try { if (i % 7 === 3) continue; s = (s + i) | 0; } finally { s = (s + 2) | 0; }
                  }
                  return s;
                }
                [run(4), run(5000)].join()
                """, """
                function run(n, stop) {
                  let s = 0, t = 0;
                  for (let i = 0; i < n; i++) {
                    try {
                      try { if (i === stop) return ['returned', s, t].join(); if (i & 1) continue; s ^= i; }
                      finally { if (i % 3) t++; else t += 2; }
                    } catch (e) { s = 0; } finally { s = (s + 1) | 0; if (i === stop + 5) s = -1; }
                  }
                  return [s, t].join();
                }
                [run(5000, 6000), run(5000, 4000), run(5000, -3)].join()
                """, """
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    try { s = (s + i) | 0; if (i === 3000) throw 'lost'; }
                    finally { if (i % 50 === 7 || i === 3000) continue; if (i === 4000) break; s ^= 1; }
                    s = (s + 3) | 0;
                  }
                  return s;
                }
                [run(60), run(5000)].join()
                """);
        // The normal path and the early exit each run the finally block with a state of their own.
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                (n => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    try { if (i % 7 === 3) continue; s = (s + 1) | 0; } finally { s = (s + 2) | 0; }
                  }
                  return s;
                })
                """);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(21000)), 60000);
        StackFrame frame = frame(context.getVirtualMachine(), loop, JSNumber.of(20000));
        assertThat(plan(loop).execute(frame, 0)).isEqualTo(INTERVAL);
    }

    @Test
    public void testGuardsRepeatNoEffect() {
        assertStringWithJavet("""
                function run(n, items) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const item = items[i & 3];
                    s += item.slice(1).length;
                  }
                  return s;
                }
                let calls = 0;
                const own = {slice(x) { calls += x; return 'abc'; }};
                const strings = ['ab', 'abc', 'abcd', 'a'];
                const log = [run(4096, strings)];
                strings[2] = own;
                log.push(run(4096, strings), calls);
                strings[2] = [1, 2, 3];
                log.push(run(4096, strings));
                log.join()
                """, """
                function run(n, text, end) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i & 3;
                    s += text.slice(k, end).length;
                  }
                  return s;
                }
                let conversions = 0;
                const end = {valueOf() { return ++conversions & 7; }};
                const log = [run(2048, 'abcdefgh', 5), run(2048, 'abcdefgh', end), conversions];
                log.push(run(2048, 'abcdefgh', '6'), run(2048, 'abcdefgh'), run(2048, 'abcdefgh', null));
                const text = {toString() { conversions++; return 'abcdefgh'; }, slice: String.prototype.slice};
                log.push(run(2048, text, 7), conversions);
                log.join()
                """, """
                function run(n, text) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const c = text.charCodeAt(i & 3);
                    s = s + c;
                  }
                  return s;
                }
                const log = [run(2048, 'abcd')];
                const original = String.prototype.charCodeAt;
                let calls = 0;
                try {
                  String.prototype.charCodeAt = function (i) { calls++; return original.call(this, i) + 1; };
                  log.push(run(2048, 'abcd'), calls);
                } finally { String.prototype.charCodeAt = original; }
                log.push(run(2048, 'abcd'), run(2048, 'ab'), calls);
                log.join()
                """, """
                function run(n, read) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const x = read('0x1f', 16);
                    s = s + x;
                  }
                  return s;
                }
                let calls = 0;
                [run(4096, parseInt), run(4096, (a, b) => { calls++; return a.length + b; }), calls,
                  run(4096, parseInt), run(5, String)].join()
                """);
    }

    @Test
    public void testHostCallbacksRunOncePerCall() {
        // Only a callback that declares itself pure may run ahead. This one counts its calls.
        int[] calls = new int[2];
        JSNativeCallback.UnaryNumber meter = new JSNativeCallback.UnaryNumber() {
            @Override
            public double applyAsDouble(double value) {
                calls[0]++;
                return value;
            }

            @Override
            public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
                return JSNumber.of(applyAsDouble(((JSNumber) args[0]).value()));
            }
        };
        JSFunction run = (JSFunction) context.eval("""
                ((read, o, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const x = read(i & 1);
                    const y = o.v;
                    s += x + y;
                  }
                  return s;
                })
                """);
        assertNumberValue(run.call(context, JSUndefined.INSTANCE, new JSNativeFunction(context, "meter", 1, meter),
                context.eval("({get v() { return 1; }})"), JSNumber.of(20000)), 30000);
        assertThat(calls[0]).isEqualTo(20000);

        // A callback that throws in an ordinary call leaves its exception for the caller, not for a second attempt.
        JSNativeCallback.Primitive limited = new JSNativeCallback.Primitive((context, receiver, args) -> {
            calls[1]++;
            return context.throwRangeError("limit");
        }, JSString.class);
        ((JSObject) context.eval("String.prototype")).set("limited",
                new JSNativeFunction(context, "limited", 1, limited));
        try {
            assertThat(context.eval("""
                    let caught = '';
                    try { 'a'.limited(1); } catch (e) { caught = e.name + ': ' + e.message; }
                    caught
                    """).toString()).isEqualTo("RangeError: limit");
            assertThat(calls[1]).isEqualTo(1);
            assertThat(limited.evaluate(context, new JSString("a"), 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE))
                    .isNull();
            assertThat(context.hasPendingException()).isFalse();
        } finally {
            context.eval("delete String.prototype.limited");
        }
    }

    @Test
    public void testInterruptBudgetAndTermination() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((text, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i & 3;
                    s += text.slice(k, k + 2).charCodeAt(1) + text.length;
                  }
                  return s;
                })
                """);
        JSString text = new JSString("abcdef");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, text, JSNumber.of(20000)), 2110000);
        ValueLoop plan = plan(loop);
        // Two calls and one read of an uncached name enter a handler.
        assertThat(plan.handlerCost).isEqualTo(3);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            StackFrame frame = frame(virtualMachine, loop, text, JSNumber.of(300));
            virtualMachine.interruptCounter = 3 * INTERVAL;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 2)).isZero();
            assertThat(plan.execute(frame, 0)).isEqualTo(INTERVAL);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertNumberValue(frame.locals[2], INTERVAL * 105.5);
            assertNumberValue(frame.locals[3], INTERVAL);
            // The loop ends inside the interval, then has nothing left to run.
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(300 - INTERVAL);
            assertThat(plan.execute(frame, 0)).isZero();
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000 - 3 * (300 - INTERVAL));

            // A stop in the first call charges that call alone and commits nothing.
            frame.locals[3] = JSNumber.of(0);
            JSValue sum = frame.locals[2];
            virtualMachine.interruptCounter = 10000;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(9999);
            assertThat(frame.locals[2]).isSameAs(sum);
            assertNumberValue(frame.locals[3], 0);

            // A failed guard leaves the frame and the budget as they were.
            frame.locals[0] = context.eval("({slice() { throw new Error('called'); }, length: 1})");
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isZero();
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
            assertThat(frame.locals[2]).isSameAs(sum);
            assertThat(context.hasPendingException()).isFalse();
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testInterruptBudgetOfPollingCallbacks() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((text, o, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const t = text.trim();
                    s += t.length + o.v;
                  }
                  return s;
                })
                """);
        JSString text = new JSString("   ab   ");
        JSValue data = context.eval("({v: 1})");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, text, data, JSNumber.of(20000)), 60000);
        ValueLoop plan = plan(loop);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            StackFrame frame = frame(virtualMachine, loop, text, data, JSNumber.of(20000));
            virtualMachine.interruptCounter = 30000;
            assertThat(plan.execute(frame, 0)).isEqualTo(INTERVAL);
            // Two handlers, and one poll for each of the six spaces.
            assertThat(virtualMachine.interruptCounter).isEqualTo(30000 - 8 * INTERVAL);
            // The read after trim fails its guard. Ordinary dispatch repeats the iteration and charges all of it.
            frame.locals[1] = context.eval("({get v() { return 1; }})");
            virtualMachine.interruptCounter = 30000;
            assertThat(plan.execute(frame, 0)).isZero();
            assertThat(virtualMachine.interruptCounter).isEqualTo(30000);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testLocalsOfOtherTypes() {
        assertStringWithJavet("""
                function run(n) {
                  let s = 0, t = '', x;
                  for (let i = 0; i < n; i++) {
                    if (i & 1) s += i;
                    if (i % 1000 === 999) t += i;
                    if (i % 1000 === 500) x = x + 1;
                  }
                  return [s, t, x].join();
                }
                [run(900), run(5000), run(5000)].join()
                """, """
                function run(n, start) {
                  let t = start, s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i % 100 === 50) t = t + 1;
                    s = s ^ i;
                  }
                  return [typeof t, String(t).length, s].join();
                }
                [run(5000, 1), run(5000, 'a'), run(5000, 0.5), run(5000, null), run(5000, 'b')].join()
                """);
        // A string that a rare path extends rules out a plan that expects a number there, but not the next one.
        disableCompiledFunctions();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((t, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) { if (i > 30000) t += i; s = (s + (i & 7)) | 0; }
                  return s;
                })
                """);
        JSString text = new JSString("text");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, text, JSNumber.of(20000)), 70000);
        StackFrame frame = frame(context.getVirtualMachine(), loop, text, JSNumber.of(20000));
        assertThat(plan(loop).execute(frame, 0)).isEqualTo(INTERVAL);
        assertThat(frame.locals[0]).isSameAs(text);
    }

    @Test
    public void testLooseEqualityWithNull() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((o, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (o == null) s++;
                    if (null != o) s += 10;
                    if ((o ?? 1) === 1) s += 100;
                  }
                  return s / n;
                })
                """);
        JSObject undetectable = context.createJSObject();
        undetectable.setHTMLDDA(true);
        JSNumber limit = JSNumber.of(5000);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNull.INSTANCE, limit), 101);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSUndefined.INSTANCE, limit), 101);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(0), limit), 10);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, context.createJSObject(), limit), 10);
        // Loosely equal to null, but an object to the ?? operator.
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, undetectable, limit), 1);
        StackFrame frame = frame(context.getVirtualMachine(), loop, undetectable, limit);
        assertThat(plan(loop).execute(frame, 0)).isEqualTo(INTERVAL);
        assertNumberValue(frame.locals[2], INTERVAL);
    }

    @Test
    public void testProtectedBlockAddsNoSteps() {
        String[] sources = {"""
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const k = i & 7; s = (s + k) | 0; }
                  return s;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { try { const k = i & 7; s = (s + k) | 0; } catch (e) { s = e; } }
                  return s;
                })
                """, """
                (function (n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { const k = i & 7; try { s = (s + k) | 0; } catch { s++; } finally { } }
                  return s;
                })
                """};
        int[] dispatches = {0, 2, 6};
        for (int i = 0; i < sources.length; i++) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval(sources[i]);
            assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(20000)), 70000);
            // AND, ADD and INT32, which writes the sum itself.
            assertThat(plan(loop).steps).as(sources[i]).hasSize(3);
            // The budget still pays for the handlers that install and remove the marker.
            assertThat(plan(loop).handlerCost).as(sources[i]).isEqualTo(dispatches[i]);
        }
    }

    @Test
    public void testProtectedBlocks() {
        assertStringWithJavet("""
                function run(n) {
                  let s = 0, t = 0;
                  for (let i = 0; i < n; i++) {
                    try {
                      const k = i & 7;
                      s = (s + k) | 0;
                      t = s ^ i;
                    } catch (e) { s = -1; }
                  }
                  return [s, t].join();
                }
                [run(1), run(256), run(5001)].join()
                """, """
                function run(n, items) {
                  let s = 0, caught = 0, last = '';
                  for (let i = 0; i < n; i++) {
                    try {
                      s += items[i & 7].text.length;
                    } catch (e) { caught++; last = e.name; }
                  }
                  return [s, caught, last].join();
                }
                const item = {text: 'abc'};
                const log = [run(4096, [item, item, item, item, item, item, item, item])];
                log.push(run(4096, [item, item, item, null, item, item, {}, item]));
                log.join()
                """, """
                function run(n, x) {
                  const log = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    try {
                      if (i === 1500) throw new RangeError('thrown');
                      if (i === 1600) null.x;
                      if (i === 1700) later;
                      if (i === 1800) s = x + 1n;
                      s = (s + i) | 0;
                    } catch (e) { log.push(e.name, i, s); }
                  }
                  let later;
                  return [s, ...log].join();
                }
                [run(1000, 1), run(4096, 1)].join()
                """, """
                function run(n) {
                  let s = 0, cleaned = 0;
                  const log = [];
                  for (let i = 0; i < n; i++) {
                    try {
                      try { s = (s + i) | 0; if (i === 700) throw 'a'; if (i === 800) continue; }
                      finally { cleaned++; if (i === 900) log.push(s); }
                      s ^= 5;
                    } catch (e) { log.push(e, s); } finally { cleaned += 2; }
                  }
                  return [s, cleaned, ...log].join();
                }
                [run(600), run(4096)].join()
                """, """
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    try { s += 1; if (i === 2000) return ['returned', s].join(); } finally { s += 2; }
                  }
                  return s;
                }
                [run(1999), run(4096)].join()
                """,
                """
                        function run(n, start) {
                          let s = start, t = 0, old;
                          for (let i = 0; i < n; i++) {
                            try { old = s++; t += old; if (i % 50 === 49) throw t; t--; } catch (e) { t = e % 1000; } finally { t++; }
                          }
                          return [s, t, old].join();
                        }
                        [run(40, 0), run(4096, 0.5), run(300, '7')].join()
                        """,
                """
                        var total = 0, failures = 0;
                        for (let i = 0; i < 4096; i++) {
                          try { total = total + i; if (i === 3000) throw i; } catch (e) { failures += e; }
                        }
                        [total, failures].join()
                        """);
    }

    @Test
    public void testRealmAndCaptures() {
        assertStringWithJavet("""
                function make(text) {
                  let end = 3;
                  return {
                    run(n) {
                      let s = 0;
                      for (let i = 0; i < n; i++) {
                        const part = text.slice(i & 1, end);
                        s += part.length;
                      }
                      return s;
                    },
                    set(value) { end = value; }
                  };
                }
                const a = make('abcdef'), b = make('xy');
                const log = [a.run(2048), b.run(2048)];
                a.set(5);
                b.set(-1);
                log.push(a.run(2048), b.run(2048));
                a.set('4');
                log.push(a.run(2048));
                log.join()
                """, """
                function run(n) {
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) {
                      const x = later;
                      s += x;
                    }
                  } catch (e) { return [e.name, s].join(); }
                  return s;
                }
                const log = [run(4096)];
                let later = 2;
                log.push(run(4096));
                later = 'z';
                log.push(run(700).length);
                log.join()
                """);
        try (JSContext foreign = context.getRuntime().createContext()) {
            // A method of another realm keeps its own native frame and realm.
            JSFunction run = (JSFunction) context.eval("""
                    ((text, n) => {
                      let s = 0;
                      for (let i = 0; i < n; i++) { const c = text.read(i & 1); s += c; }
                      return s;
                    })
                    """);
            JSObject holder = context.createJSObject();
            JSNativeCallback.Read read = new JSNativeCallback.Read((context, receiver, args) -> {
                assertThat(context).isSameAs(foreign);
                return args[0];
            }, JSObject.class, (receiver, key) -> {
                throw new AssertionError("The realm guard must fail");
            }, false);
            holder.set("read", new JSNativeFunction(foreign, "read", 1, read));
            assertNumberValue(run.call(context, JSUndefined.INSTANCE, holder, JSNumber.of(4096)), 2048);
        }
    }

    @Test
    public void testSelectionOfEarlierValues() {
        assertStringWithJavet("""
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const a = i * 2, b = i * 3;
                    const c = i & 1 ? a : b;
                    s += c;
                  }
                  return s;
                }
                [run(4), run(5000)].join()
                """, """
                function run(n) {
                  let s = 0, v;
                  for (let i = 0; i < n; i++) {
                    const a = i * 2, b = i * 3;
                    if (i % 3) v = a; else v = b;
                    s = (s + v) | 0;
                  }
                  return [s, v].join();
                }
                [run(4), run(5000)].join()
                """, """
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const a = 'ab'.charAt(i & 1), b = 'cd'.charAt(i & 1), c = 'ef'.charAt(i & 1);
                    const d = i % 3 === 0 ? a : i % 3 === 1 ? b : c;
                    s += d.charCodeAt(0);
                  }
                  return s;
                }
                [run(6), run(4096)].join()
                """, """
                function run(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const a = i & 3, b = i & 5, c = i & 9;
                    s += a || b || c;
                    s += (a && b) - (b && c);
                  }
                  return s;
                }
                [run(16), run(4096)].join()
                """);
    }

    @Test
    public void testSwitches() {
        assertStringWithJavet("""
                function run(n, words) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    switch (words[i & 7]) {
                      case 'get': s += 1; break;
                      case 'post': s += 20; break;
                      case 'put': s += 300;
                      case 'head': s += 4000; break;
                      default: s += 50000;
                    }
                  }
                  return s;
                }
                const words = ['get', 'post', 'put', 'delete', 'head', 'x', 'p' + 'ut', 5];
                [run(7, words), run(4096, words)].join()
                """, """
                function run(n) {
                  let s = 0, t = '';
                  for (let i = 0; i < n; i++) {
                    switch (i % 6) {
                      case 0: { const k = i * 2; s += k; break; }
                      default: s -= 1;
                      case 4: s ^= 3; break;
                      case 1: continue;
                      case 2: { const k = 'b'; t = k; }
                    }
                    s = (s + 7) | 0;
                  }
                  return [s, t].join();
                }
                [run(5), run(4096)].join()
                """);
    }

    @Test
    public void testValuesOfUnusedPaths() {
        assertStringWithJavet("""
                function run(n, limit) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i > limit) s += notDefinedYet;
                    s = (s + (i & 7)) | 0;
                  }
                  return s;
                }
                const log = [run(5000, 5000)];
                try { run(5000, 4000); } catch (e) { log.push(e.name); }
                globalThis.notDefinedYet = 2;
                log.push(run(5000, 4000));
                globalThis.notDefinedYet = 'x';
                log.push(run(5000, 4990));
                delete globalThis.notDefinedYet;
                log.join()
                """, """
                const log = [];
                function run(n, limit) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i > limit) s += later;
                    s++;
                  }
                  return s;
                }
                log.push(run(4096, 5000));
                try { run(4096, 3000); } catch (e) { log.push(e.name); }
                const later = 3;
                log.push(run(4096, 3000));
                log.join()
                """);
        // A missing name stops the path that reads it, and no other.
        disableCompiledFunctions();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                (n => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i > 30000) s += notDefinedAtAll;
                    s = (s + (i & 7)) | 0;
                  }
                  return s;
                })
                """);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(20000)), 70000);
        StackFrame frame = frame(context.getVirtualMachine(), loop, JSNumber.of(20000));
        assertThat(plan(loop).execute(frame, 0)).isEqualTo(INTERVAL);
    }

    @Test
    public void testWaitingPlanLeavesTheLoopToTheInterpreter() {
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((f, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) { try { s = f(s, 10); } catch (e) { s = -1; } }
                  return s;
                })
                """);
        JSValue builtIn = context.eval("parseInt");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, builtIn, JSNumber.of(20000)), 0);
        CallLoop calls = callLoop(loop);
        assertThat(calls).isNotNull();
        // The plan expects a built-in function. Each failure gives the interpreter the next intervals to itself.
        JSValue script = context.eval("((a, b) => (a + b) | 0)");
        StackFrame frame = frame(context.getVirtualMachine(), loop, script, JSNumber.of(20000));
        assertThat(calls.execute(frame, 0)).isEqualTo(INTERVAL);
        assertNumberValue(frame.locals[3], 0);
        for (int i = 0; i < ValueLoop.RETRY_INTERVALS; i++) {
            assertThat(callLoop(loop)).isNull();
        }
        assertThat(callLoop(loop)).isSameAs(calls);
    }

    /** The plans of the only counted loop in a function that has run, or null when none covers it. */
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

    /** The register plan of the only counted loop in a function that has run, or null when none covers it. */
    private static ValueLoop plan(JSBytecodeFunction function) {
        return LoopPlans.find(function);
    }
}
