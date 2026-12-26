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
package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The arguments of a call, and what else is between brackets. */
public class CallArgumentsTest extends BaseJavetTest {
    @Test
    public void testCommaWithoutAnArgument() {
        assertErrorWithJavet("function f() {} f(,);", "function f() {} f(, 1);", "function f() {} f(1,, 2);",
                "function f() {} f(1,,);", "function f() {} f(...[1],,);", "function f() {} f(, ...[1]);",
                "function f() {} new f(,);", "const o = { f() {} }; o.f(,);", "const o = { f() {} }; o?.f(,);",
                "function f() {} f?.(,);", "eval(,);", "function async() {} async(,);",
                "class A {} class B extends A { constructor() { super(,); } }", "function f() {} f`${f(,)}`;");
    }

    @Test
    public void testInOperatorInTheHeadOfAForLoop() {
        assertStringWithJavet("""
                (() => {
                  const f = value => value, o = { a: 1, f, true: 't' }, log = [];
                  for (var x = f('a' in o); x; x = false) { log.push(x); }
                  for (var x = ['a' in o]; x; x = false) { log.push(x[0]); }
                  for (var x = { b: 'a' in o }; x; x = false) { log.push(x.b); }
                  for (var x = { ['a' in o]: 2 }; x; x = false) { log.push(x.true); }
                  for (var x = o['a' in o]; x; x = false) { log.push(x); }
                  for (var x = o?.['a' in o]; x; x = false) { log.push(x); }
                  for (var x = o?.f('a' in o); x; x = false) { log.push(x); }
                  for (var x = new Array('a' in o); x; x = false) { log.push(x[0]); }
                  for (var x = f(...['a' in o]); x; x = false) { log.push(x); }
                  for (f('a' in o); log.length < 10;) { log.push('last'); }
                  return log.join();
                })()""",
                """
                        (() => {
                          const o = { a: 1 }, log = [];
                          for (var x = function (y = 'a' in o) { return y && 'a' in o; }; x; x = null) { log.push(x()); }
                          for (var x = (y = 'a' in o) => { return y && 'a' in o; }; x; x = null) { log.push(x()); }
                          for (var x = async (y = 'a' in o) => y; x; x = null) { log.push(typeof x()); }
                          for (var x = class { static y = 'a' in o; static { this.z = 'a' in o; } }; x; x = null) { log.push(x.y, x.z); }
                          for (var { y = 'a' in o, ['a' in o]: z = 3 } = {}; z; z = 0) { log.push(y, z); }
                          for (var [y = 'a' in o] of [[]]) { log.push(y); }
                          for (var key in o) { log.push(key); }
                          for ([key] in { bc: 1 }) { log.push(key); }
                          return log.join();
                        })()""");
        assertErrorWithJavet("for (var x = 'a' in {}; false;) {}", "for (var x = [], y = 'a' in {}; false;) {}",
                "for (var x = Object(), y = 'a' in {}; false;) {}", "for (var x = {}, y = 'a' in {}; false;) {}",
                "for (var x = [][0], y = 'a' in {}; false;) {}",
                "for (var x = function () {}, y = 'a' in {}; false;) {}",
                "for (var x = class { m() {} }, y = 'a' in {}; false;) {}",
                "for (var { x } = {}, y = 'a' in {}; false;) {}", "for (var x = () => {}, y = 'a' in {}; false;) {}",
                "for (var x = y => 'a' in {}; false;) {}");
    }

    @Test
    public void testLists() {
        assertStringWithJavet(
                """
                        (() => {
                          const f = (...values) => values.length + ':' + values;
                          function g(...values) { this.values = f(...values); }
                          const o = { f };
                          return [f(), f(1), f(1,), f(1, 2,), f(...[]), f(...[1, 2],), f(...[1], 2, ...[3],), f((1, 2)), f(a => a,).length,
                            new g(1,).values, new g(...[1, 2],).values, o.f(1,), o?.f(1, 2,), f?.(...[1],),
                            f(/* none */), f(1
                            ,
                            )].join('|');
                        })()""");
        assertErrorWithJavet("function f() {} f(1 2);", "function f() {} f(1;", "function f() {} f(1",
                "function f() {} f(...);", "function f() {} f({ a = 1 });", "function f() {} f(...{ a = 1 });");
    }
}
