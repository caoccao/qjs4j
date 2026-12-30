/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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
 * A function declared in a block of sloppy code also gets a var binding of the function around it, unless a parameter
 * has the name (ECMAScript B.3.2.1).
 */
public class BlockFunctionHoistingTest extends BaseJavetTest {
    /**
     * A try block has its functions from the start, also those behind a label. The var gets each one where it is
     * declared.
     */
    @Test
    public void testFunctionsInTryBlocks() {
        assertStringWithJavet(
                """
                        Function(`
                          let r = '';
                          try { r += typeof l + l(); x: y: function l() { return 1; } } catch (e) { r += e.name; }
                          try { throw 2; } catch (e) { r += typeof m + m(); x: function m() { return e; } } finally { r += typeof n; x: function n() { } }
                          return r;
                        `)()
                        """,
                """
                        Function(`
                          const r = [typeof f];
                          try { r.push(typeof f); throw 1; function f() { } } catch { r.push(typeof f); }
                          try { x: function f() { } } catch { }
                          return [...r, typeof f].join();
                        `)()
                        """, """
                        (0, eval)(`
                          try { typeof l + l(); x: function l() { return 1; } } catch (e) { e.name; } finally { }
                        `)
                        """, """
                        [
                          (0, eval)('try { 5; function a() { } } finally { }'),
                          (0, eval)('try { 6; x: function a() { } } finally { }'),
                          (0, eval)('try { x: function a() { } } finally { }'),
                        ].join()
                        """);
    }

    /** A block has new functions each time that it is entered. The closures from before keep theirs. */
    @Test
    public void testFunctionsOfEarlierPasses() {
        assertStringWithJavet("""
                (() => {
                  const kept = [];
                  for (let k = 0; k < 4; k++) { function f() { return k; } kept.push(() => f()); if (k & 1) continue; }
                  return kept.map((f) => f()).join();
                })()
                """,
                """
                        (() => {
                          const kept = [];
                          'use strict';
                          for (let k = 0; k < 4; k++) { { function f() { return 'f' + k; } kept.push(() => f()); if (k & 1) f = () => 'new' + k; } }
                          return kept.map((f) => f()).join();
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          for (let k = 0; k < 3; k++) { function f(d) { return d ? k + f(d - 1) : 'end' + k; } kept.push(() => f(2)); }
                          return kept.map((f) => f()).join();
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          for (let k = 0; k < 4; k++) { if (k !== 1) function f() { kept.push(() => f === me); return k; } const me = f; me(); }
                          return kept.map((f) => f()).join();
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          for (let k = 0; k < 4; k++) {
                            try { function f() { return 'f' + k; } kept.push(() => f()); if (k & 1) throw k; }
                            catch (e) { function g() { return 'g' + e; } kept.push(() => g()); }
                            finally { function h() { return 'h' + k; } kept.push(() => h()); }
                          }
                          return kept.map((f) => f()).join();
                        })()
                        """,
                """
                        (() => {
                          const kept = [];
                          for (let k = 0; k < 3; k++) { with ({ q: k }) { function f() { return q + ':' + k; } kept.push(() => f()); } }
                          return kept.map((f) => f()).join();
                        })()
                        """);
    }

    @Test
    public void testNamesInPatterns() {
        assertStringWithJavet("""
                (function ([x], { y, z: { z } }, w = 1) {
                  { function x() {} function y() {} function z() {} function w() {} }
                  return [x, y, z, w].join();
                })([2], { y: 3, z: { z: 4 } })""", """
                (function (a, ...[x, { y }]) {
                  { function a() {} function x() {} function y() {} }
                  return [a, x, y].join();
                })(1, 2, { y: 3 })""", """
                (function (...{ length: x, 0: y }) {
                  { function x() {} function y() {} }
                  return [x, y].join();
                })(5, 6, 7)""");
    }

    @Test
    public void testNamesOfRestParameters() {
        assertStringWithJavet("""
                (function (...x) {
                  if (false) { function x() {} }
                  return typeof x + x[0];
                })(1)""", """
                (function (...x) {
                  { function x() {} }
                  if (true) function x() {}
                  switch (1) { case 1: function x() {} }
                  return typeof x + x[0];
                })(1)""", """
                (function (...x) {
                  var x;
                  { function x() {} }
                  return typeof x + x[0];
                })(1)""", """
                (function x(...y) {
                  { function x() {} function y() {} }
                  return typeof x + typeof y;
                })(1)""", """
                (function (...arguments) {
                  { function arguments() {} }
                  return typeof arguments + arguments.length;
                })(1, 2, 3)""", """
                (function (...x) {
                  return (() => { { function x() {} } return typeof x; })() + typeof x;
                })(1)""", """
                (function (...x) {
                  return eval('{ function x() {} } typeof x') + typeof x;
                })(1)""");
    }

    @Test
    public void testOtherKindsOfFunctions() {
        assertStringWithJavet("""
                ((...x) => { { function x() {} } return typeof x + x[0]; })(1)""", """
                ({ m(...x) { { function x() {} } return typeof x + x[0]; } }).m(1)""", """
                [...(function* (...x) { { function x() {} } yield typeof x + x[0]; })(1)].join()""", """
                Function('...x', '{ function x() {} } return typeof x + x[0];')(1)""");
    }
}
