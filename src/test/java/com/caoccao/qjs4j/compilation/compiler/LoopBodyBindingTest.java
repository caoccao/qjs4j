/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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
 * A block-scoped binding declared inside a loop body is a new binding on every iteration.
 * <p>
 * Only a loop head's bindings were renewed between iterations, so every {@code let}, {@code const}, class or catch
 * parameter in a loop body was one binding for the whole loop, and closures created on different iterations shared it:
 * {@code for (let i = 0; i < 3; i++) { const k = i; fs.push(() => k) }} returned 2, 2, 2.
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
