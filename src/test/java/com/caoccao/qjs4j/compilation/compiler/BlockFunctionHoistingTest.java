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
