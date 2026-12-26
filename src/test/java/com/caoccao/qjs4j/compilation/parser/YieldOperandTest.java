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

/** What a {@code yield} takes as its operand: any expression on the same line. */
public class YieldOperandTest extends BaseJavetTest {
    @Test
    public void testNoOperand() {
        assertStringWithJavet("""
                (() => {
                  function* g(object) {
                    const list = [yield, (yield), { a: yield }.a, `${yield}`];
                    object[yield] = (yield) ? list.join() : 'none';
                    for (var last = yield in {});
                    return last;
                  }
                  const object = {};
                  const generator = g(object);
                  let result;
                  for (let i = 0; !(result = generator.next(i)).done; i++);
                  return JSON.stringify([object, result.value]);
                })()""");
        assertErrorWithJavet("function* g() { return yield ? 1 : 2; }", "function* g() { (yield in {}); }",
                "function* g() { yield.x; }", "function* g() { yield => 1; }");
    }

    @Test
    public void testTemplateLiteral() {
        assertStringWithJavet("function* a1() { yield `a`; return yield `b${yield 1}c`; } [...a1()].join()", """
                (() => {
                  const tag = strings => strings[0];
                  function* g() {
                    yield`a`;
                    yield `b`.length;
                    yield tag`c`;
                    yield* `de`;
                    yield yield `f`;
                    const list = [yield `g`, yield `h`];
                    yield `i
                j`;
                    return `${yield `k`}${yield}`;
                  }
                  return [...g()].join('|');
                })()""", """
                (() => {
                  class C { static *f() { yield `class`; } }
                  const object = { *f() { yield `object`; } };
                  return [...C.f(), ...object.f()].join();
                })()""", """
                (() => {
                  function* g() { yield
                    `on the next line`; }
                  return JSON.stringify([...g()]);
                })()""");
        assertStringWithJavet("""
                (async () => {
                  async function* g() { yield `a`; yield await `b`; }
                  let result = '';
                  for await (const value of g()) { result += value; }
                  return result;
                })()""");
    }
}
