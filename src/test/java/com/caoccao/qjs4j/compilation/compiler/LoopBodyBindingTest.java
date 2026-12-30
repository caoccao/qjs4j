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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * A block-scoped binding declared in the head or the body of a loop is a new one on every iteration and each time that
 * the loop starts, so closures that different iterations create do not share it.
 */
public class LoopBodyBindingTest extends BaseJavetTest {
    @Test
    public void testBindingsInLoopBodies() {
        assertStringWithJavet(
                "(() => { const fs = []; for (let i = 0; i < 3; i++) fs.push(() => i); return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; for (let i = 0; i < 3; i++) { const k = i; fs.push(() => k); } return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; for (let i = 0; i < 3; i++) { let k = i; fs.push(() => k); } return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; let i = 0; while (i < 3) { const k = i++; fs.push(() => k); } return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; for (var i = 0; i < 3; i++) { { const k = i; fs.push(() => k); } } return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; for (const v of [0, 1, 2]) { const k = v; fs.push(() => k); } return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; for (const key in { a: 1, b: 2 }) { const k = key; fs.push(() => k); } return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; let i = 0; do { const k = i; fs.push(() => k); } while (++i < 3); return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; for (let i = 0; i < 3; i++) { const k = i; fs.push(function () { return k; }); } return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; for (let i = 0; i < 3; i++) { const k = i; function f() { return k } fs.push(f); } return fs.map(f => f()).join(); })()",
                "(() => { const fs = []; for (let i = 0; i < 3; i++) { switch (i) { default: let k = i; fs.push(() => k); } } return fs.map(f => f()).join(); })()",
                """
                        (() => { const fs = []; for (let i = 0; i < 3; i++) {
                          class C { static v = i; static get() { return C.v } }
                          fs.push(() => C.get());
                        } return fs.map(f => f()).join(); })()""",
                "(() => { const fs = []; for (let i = 0; i < 4; i++) { const k = i; fs.push(() => k); if (i % 2) continue; } return fs.map(f => f()).join(); })()",
                """
                        (() => { const fs = []; for (let j = 0; j < 2; j++) {
                          for (let i = 0; i < 3; i++) { const k = j * 10 + i; fs.push(() => k); break; }
                        } return fs.map(f => f()).join(); })()""",
                "(() => { const fs = []; for (let i = 0; i < 3; i++) { let k = i; fs.push(() => k); k += 100; } return fs.map(f => f()).join(); })()",
                """
                        (() => { const fs = []; for (let i = 0; i < 3; i++) {
                          const { a, b: [c] } = { a: i, b: [i * 2] };
                          fs.push(() => a + ':' + c);
                        } return fs.map(f => f()).join(); })()""", """
                        (() => {
                          function* g() { for (let i = 0; i < 3; i++) { const k = i; yield () => k; } }
                          return [...g()].map(f => f()).join();
                        })()""");
    }

    @Test
    public void testCatchParameters() {
        assertStringWithJavet(
                "(() => { const fs = []; for (let i = 0; i < 3; i++) { try { throw i } catch (e) { fs.push(() => e) } } return fs.map(f => f()).join(); })()",
                """
                        (() => { const fs = []; for (let i = 0; i < 3; i++) {
                          try { throw { v: i } } catch ({ v }) { fs.push(() => v) }
                        } return fs.map(f => f()).join(); })()""", """
                        (() => { const fs = []; for (let i = 0; i < 3; i++) {
                          try { throw { v: i } } catch ({ v }) { fs.push(() => v) } finally { fs.push(() => 'f') }
                        } return fs.map(f => f()).join(); })()""", """
                        (() => {
                          try {
                            try { throw {} } catch ({ a = typeof b, b }) { return a }
                          } catch (e) { return e.name + ': ' + e.message }
                        })()""");
    }

    /** A loop that a jump has left starts with new variables the next time. The closures from before keep theirs. */
    @Test
    public void testHeadsAfterJumps() {
        assertStringWithJavet("""
                (() => {
                  const kept = [];
                  for (let k = 0; k < 3; k++) {
                    for (let j = 0; j < 9; j++) { j = k + 4; kept.push(() => j); break; }
                  }
                  return kept.map((f) => f()).join();
                })()
                """, """
                (() => {
                  const kept = [];
                  outer: for (let k = 0; k < 3; k++) {
                    for (let j = k * 10; ; j++) { kept.push(() => j); if (j & 1) continue outer; }
                  }
                  return kept.map((f) => f()).join();
                })()
                """, """
                (() => {
                  const kept = [];
                  for (let k = 0; k < 3; k++) {
                    try {
                      for (let j = k * 10; ; j++) { kept.push(() => j); if (j & 1) throw j; }
                    } catch { }
                  }
                  return kept.map((f) => f()).join();
                })()
                """, """
                (() => {
                  const kept = [];
                  const add = (k) => { for (let j = k; ; j++) { kept.push(() => j); if (j & 1) return; } };
                  add(0); add(2); add(4);
                  return kept.map((f) => f()).join();
                })()
                """,
                """
                        (() => {
                          const kept = [];
                          for (let k = 0; k < 3; k++) {
                            for (let j = k, m = 1, get = () => j + ':' + m; ; j++, m++) { kept.push(get, () => j + m); j += 10; if (m > k) break; }
                          }
                          return kept.map((f) => f()).join();
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          for (let k = 0; k < 3; k++) {
                            for (let [a, { b }] = [k, { b: k * 2 }]; a < 9; a++) { kept.push(() => a + ':' + b); if (a > k) break; }
                          }
                          return kept.map((f) => f()).join();
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          for (let k = 0; k < 3; k++) {
                            for (let j; ;) { kept.push(() => j); j = k; break; }
                            for (const c = { k }; ;) { kept.push(() => c.k); break; }
                          }
                          return kept.map((f) => f()).join();
                        })()
                        """, """
                        (() => {
                          const kept = [];
                          for (let k = 0; k < 3; k++) {
                            for (let j = k * 10; ; j++) { kept.push(eval('() => j')); if (j & 1) break; }
                          }
                          return kept.map((f) => f()).join();
                        })()
                        """, """
                        (() => {
                          const kept = [];
                          for (let k = 0; k < 3; k++) {
                            for (let j = 0; ; j++) { kept.push([() => j, () => { j += 100; }]); if (j === 1) break; }
                          }
                          kept[1][1]();
                          kept[4][1]();
                          return kept.map(([get]) => get()).join();
                        })()
                        """, """
                        (() => {
                          const kept = [];
                          let s = 0;
                          for (let i = 0; i < 9000; i++) {
                            for (let j = i; j < i + 4; j++) {
                              s = (s + j) | 0;
                              if (i % 100 === 50 && j === i + 2) { kept.push([j, () => j]); break; }
                            }
                          }
                          return s + ':' + kept.filter(([j, get]) => get() !== j).length;
                        })()
                        """);
    }

    /**
     * An initializer in the head of a loop cannot read a variable that has none yet, whatever an earlier pass has left.
     */
    @Test
    public void testHeadsInTheirDeadZone() {
        assertStringWithJavet("""
                (() => {
                  let r = '';
                  for (let k = 0; k < 3; k++) {
                    try { for (let j = k === 1 ? j : 5; ;) { r += j; break; } } catch (e) { r += e.name; }
                  }
                  return r;
                })()
                """, """
                (() => {
                  const heads = [
                    () => { for (let a = b, b = 1; ;) return a; },
                    () => { for (let [a = b, b] = [1, 2]; ;) return a + b; },
                    () => { for (let [a = b, b] = []; ;) return a; },
                    () => { for (let a = 1, b = a + 1; ;) return b; },
                    () => { for (let a = typeof a; ;) return a; },
                    () => { for (let a = (a = 5); ;) return a; },
                    () => { for (let a = eval('a'); ;) return a; },
                    () => { for (let a = (() => a)(); ;) return a; },
                    () => { for (let f = () => typeof f; ;) return f(); },
                    () => { for (const { a, b = a } = { a: 3 }; ;) return b; },
                    () => { for (const a = 1; ; a++) { } },
                    () => { let a = 5; for (let a = a; ;) return a; },
                    () => { let a = 5; for (let i = a, b = 2; ;) return i + a + b; },
                  ];
                  return heads.map((f) => { try { return f(); } catch (e) { return e.name; } }).join();
                })()
                """);
    }

    @Test
    public void testIterationBindingsOfLeftIterations() {
        // A continue ends the iteration as its last statement does, and a break leaves the binding to its closures.
        assertStringWithJavet("""
                const fs = [];
                for (const e of [1, 2, 3, 4]) { fs.push(() => e); if (e % 2) continue; fs.push(() => -e); }
                fs.map((f) => f()).join()
                """,
                """
                        const fs = [];
                        for (const [k, v] of Object.entries({ a: 1, b: 2, c: 3 })) { fs.push(() => k + v); if (v > 1) continue; v; }
                        for (let key in { x: 1, y: 2 }) { fs.push(() => key); if (key) continue; key = 'z'; }
                        fs.map((f) => f()).join()
                        """,
                """
                        const fs = [];
                        outer: for (const e of [1, 2, 3]) {
                          for (const i of [10, 20]) { fs.push(() => e + i); if (i === 10) continue; if (e < 3) continue outer; }
                        }
                        fs.map((f) => f()).join()
                        """,
                """
                        const fs = [];
                        for (let j = 0; j < 3; j++) for (const e of [j, 5]) { fs.push(() => e); break; }
                        for (let j = 0; j < 3; j++) for (const [e] of [[j], [5]]) { fs.push(() => e); if (j) break; }
                        fs.map((f) => f()).join()
                        """,
                """
                        function* g(list) { for (const e of list) { yield () => e; if (e < 3) continue; yield () => 'last'; } }
                        [...g([1, 2, 3])].map((f) => f()).join()
                        """,
                """
                        const fs = [];
                        let count = 0;
                        for (const e of Array.from({ length: 2000 }, (_, i) => i)) { if (++count % 300 === 7) fs.push(() => e); if (count) continue; }
                        fs.map((f) => f()).join()
                        """);
    }

    @Test
    public void testVarOfALoopHeadIsTheFunctionsVariable() {
        assertStringWithJavet("""
                (function () { { for (var a of [1, 2]); } return String(a); })()""", """
                (function () { if (true) { for (var a in { key: 1 }); } return a; })()""",
                """
                        (function () { try { for (var [a, { b }] of [[1, { b: 2 }]]); } finally { a++; } return [a, b].join(); })()""",
                """
                        (function () { for (var i of [1, 2]) { for (var j of [i * 10]); } return [i, j].join(); })()""",
                """
                        (function () { for (let i of [1, 2]) { for (var j in [i]); } return j; })()""", """
                        (function () { switch (1) { case 1: for (var a of ['case']); } return a; })()""",
                """
                        (function () { let f; { for (var a of [1, 2]) { f = () => a++; } } f(); return String(a); })()""",
                """
                        (function (a) { { for (var a of ['set']); } return a + arguments[0]; })('argument')""", """
                        (function (a = 'default', f = () => a) { { for (var a of ['set']); } return a + f(); })()""",
                """
                        (function () { try { throw 'caught'; } catch (a) { for (var a in { key: 1 }); return a; } })()""",
                """
                        (function (x = 1) { try { throw 'caught'; } catch (a) { var a = 'set'; var inner = a; } return inner + a; })()""",
                """
                        (() => { { for (var a = 'initial' in {}); } return a; })()""", """
                        (function* () { { for (var a of [1]) { yield a; } } yield a + 1; })().toArray().join()""");
        assertStringWithJavet("{ for (var loopVariable of ['script']); } loopVariable");
    }
}
