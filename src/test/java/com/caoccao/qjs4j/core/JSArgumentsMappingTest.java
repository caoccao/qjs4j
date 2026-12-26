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
package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * An element of the arguments object of a sloppy function with a simple parameter list is the parameter at its position
 * (ES2024 10.4.4), whichever way the element or the parameter is read or written, until the element is unmapped.
 * Compared with V8.
 */
public class JSArgumentsMappingTest extends BaseJavetTest {
    @Test
    public void testAlternatingWritesSeeEachOther() {
        assertStringWithJavet("""
                (function (a) { arguments[0]++; a++; arguments[0]++; return [a, arguments[0]].join(); })(1)""",
                """
                        (function (a) { arguments[0] += 5; a += 5; arguments['0'] += 5; return [a, arguments[0]].join(); })(1)""",
                """
                        (function (a, b) {
                          for (let i = 0; i < 20; i++) { arguments[0]++; a++; b = a; arguments[1] += 1; }
                          return [a, b, ...arguments].join();
                        })(1, 2)""",
                """
                        (function (a) { function a() {} return [typeof arguments[0], (arguments[0]++, String(a))].join(); })(1)""",
                """
                        (function (a) { eval('a = 12'); var read = arguments[0]; eval('arguments[0] = 13'); return [read, a].join(); })(1)""");
    }

    @Test
    public void testAnUnmappedElementIsIndependent() {
        assertStringWithJavet("""
                (function (a) { delete arguments[0]; a = 5; arguments[0] = 6; return [a, arguments[0]].join(); })(1)""",
                """
                        (function (a) {
                          a = 5;
                          Object.defineProperty(arguments, 0, { writable: false });
                          a = 6;
                          arguments[0] = 7;
                          return [a, arguments[0]].join();
                        })(1)""", """
                        (function (a) {
                          Object.defineProperty(arguments, 0, { value: 7, writable: false });
                          var defined = a;
                          a = 8;
                          return [defined, a, arguments[0]].join();
                        })(1)""", """
                        (function (a) {
                          Object.defineProperty(arguments, 0, { get() { return 'getter'; }, configurable: true });
                          a = 5;
                          return [a, arguments[0]].join();
                        })(1)""",
                """
                        (function (a) { a = 5; Object.freeze(arguments); a = 6; return [a, arguments[0]].join(); })(1)""",
                """
                        (function (a, b) { b = 5; arguments[1] = 6; return [a, b, arguments.length, arguments[1]].join(); })(1)""",
                """
                        (function (a) { 'use strict'; a = 5; arguments[0]++; return [a, arguments[0]].join(); })(1)""");
    }

    @Test
    public void testBuiltInFunctionsReadAndWriteTheParameters() {
        assertStringWithJavet("""
                (function (a, b) { a = 5; return [Reflect.get(arguments, 0), Reflect.get({ __proto__: arguments }, 0),
                  Object.create(arguments)[0], Object.values(arguments).join('/'), JSON.stringify(arguments),
                  Object.getOwnPropertyDescriptor(arguments, 0).value, [...arguments].join('/')].join(); })(1, 2)""",
                """
                        (function (a, b) { Reflect.set(arguments, 0, 6); Reflect.set({}, '1', 7, arguments);
                          return [a, b].join(); })(1, 2)""", """
                        (function (a, b) { Object.assign(arguments, [21, 22]); return [a, b].join(); })(1, 2)""",
                """
                        (function (a, b, c) { Array.prototype.reverse.call(arguments); return [a, b, c].join(); })(1, 2, 3)""",
                """
                        (function (a, b, c) { Array.prototype.fill.call(arguments, 4, 1); return [a, b, c].join(); })(1, 2, 3)""",
                """
                        (function (a, b, c) { Array.prototype.shift.call(arguments); return [a, b, c].join(); })(1, 2, 3)""",
                """
                        (function (a, b) { var o = Object.create(arguments); o[0] = 9; return [a, o[0]].join(); })(1, 2)""");
    }

    @Test
    public void testFunctionArgumentsHasTheValuesOfTheParameters() {
        // As in V8, a parameter that a closure or the arguments object shares has the value that the caller passed.
        assertStringWithJavet("""
                (function f(a, b) { a = 5; b = 6; return [...f.arguments].join(); })(1)""", """
                (function f(a, b) { b = 6; return [...f.arguments].join(); })(1, 2, 3)""", """
                (function f(a) { a = 5; return (() => String(f.arguments[0]))(); })(1)""", """
                (function f(a) { a = 5; return (function () { return String(f.arguments[0]); })(); })(1)""", """
                (function f(a) { arguments[0] = 5; return [a, f.arguments[0]].join(); })(1)""", """
                (function f(a) { a = 5; const g = () => a; return [g(), f.arguments[0]].join(); })(1)""", """
                (function f(a, a) { a = 5; return [...f.arguments].join(); })(1, 2)""", """
                (function f(a = 0) { a = 5; return String(f.arguments[0]); })(1)""", """
                (function f(a, ...b) { a = b = 5; return [...f.arguments].join(); })(1, 2, 3)""", """
                (function f(a) { return a > 2 ? [...f.arguments].join() : f(a + 1) + ';' + f.arguments[0]; })(1)""");
    }

    @Test
    public void testFunctionArgumentsIsANewObject() {
        assertStringWithJavet("""
                (function f(a) { const list = f.arguments; list[0] = 9; a = 5;
                  return [a, list[0], f.arguments[0], f.arguments === list, f.arguments === arguments].join(); })(1)""",
                """
                        (function f(a) { const list = f.arguments; return [list.callee === f, list.length, String(list),
                          Object.getOwnPropertyNames(list), typeof list[Symbol.iterator]].join(); })(1, 2)""");
    }

    @Test
    public void testHotLoopsSeeTheParameters() {
        assertStringWithJavet("""
                (function (a, b) {
                  var sum = 0;
                  for (var i = 0; i < 20000; i++) { a = i; sum += arguments[0]; arguments[1] = i; sum += b; }
                  return [sum, a, b].join();
                })(1, 2)""",
                """
                        function first(list) { return list[0]; }
                        (function (a) {
                          var sum = 0;
                          for (var i = 0; i < 20000; i++) { a = i; sum += first(arguments); list = arguments; list[0] = -i; sum -= a; }
                          return String(sum);
                        })(1)""",
                """
                        (function f(a) {
                          var sum = 0;
                          for (var i = 0; i < 20000; i++) { a = i; sum += f.arguments[0]; }
                          return String(sum);
                        })(1)""");
    }
}
