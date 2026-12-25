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
package com.caoccao.qjs4j.compilation.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.Test;

/** A shorthand property with an initializer, {@code {a = 1}}, which only a pattern can have. */
public class ShorthandInitializerTest extends BaseJavetTest {
    @Test
    public void testInALiteral() {
        assertErrorWithJavet("({ a = 1 });", "[{ a = 1 }];", "({ b: { a = 1 } });", "({ b: [{ a = 1 }] });",
                "[...[{ a = 1 }]];", "({ ...{ a = 1 } });", "var b = [{ a = 1 }];", "var { b } = { a = 1 };",
                "var a; ({ a } = { a = 1 });", "let b = { a = 1 };", "var b; b = b = [{ a = 1 }];", "throw { a = 1 };",
                "(function () { return [{ a = 1 }]; })", "(() => ({ a = 1 }))", "(() => [{ a = 1 }])",
                "(function* () { yield { a = 1 }; })", "(async () => { await { a = 1 }; })",
                "class C { x = { a = 1 }; }", "class C { [{ a = 1 }] = 1; }", "class C extends { a = 1 } {}",
                "(function (b = { a = 1 }) {})", "var { b = { a = 1 } } = {};", "`${{ a = 1 }}`;",
                "if ([{ a = 1 }]) {}", "while ({ a = 1 }) {}", "switch ([{ a = 1 }]) {}",
                "for (var b of [{ a = 1 }]) {}", "for (;; { a = 1 }) {}", "for ([{ a = 1 }]; false;) {}",
                "1 ? [{ a = 1 }] : 2;", "typeof { a = 1 };");
    }

    @Test
    public void testInAnArgument() {
        assertErrorWithJavet("function f() {} f({ a = 1 });", "function f() {} f([{ a = 1 }]);",
                "function f() {} f({ b: { a = 1 } });", "function f() {} f(1, [[{ a = 1 }]]);",
                "function f() {} f(...[{ a = 1 }]);", "function f() {} new f([{ a = 1 }]);",
                "function f() {} f?.([{ a = 1 }]);", "import({ a = 1 });", "import('x', [{ a = 1 }]);",
                "function async() {} async([{ a = 1 }]);");
        assertStringWithJavet("""
                (() => {
                  const f = value => JSON.stringify(value);
                  let a, b;
                  return f({ a: 1 }) + f(({ a = 1 }) => a)?.length + f([a, { b = 2 }] = [1, {}]) + a + b + f({ a, b });
                })()""");
    }

    @Test
    public void testInAPattern() {
        assertStringWithJavet("""
                (() => {
                  let a, b, c;
                  const log = [];
                  ({ a = 1 } = {}); log.push(a);
                  [{ a = 2 }] = [{}]; log.push(a);
                  ({ c: { a = 3 } } = { c: {} }); log.push(a);
                  [...[{ a = 4 }]] = [{}]; log.push(a);
                  [{ a = 5 } = {}] = []; log.push(a);
                  b = { a = 6 } = {}; log.push(a, JSON.stringify(b));
                  for ({ a = 7 } of [{}]) log.push(a);
                  for ([{ a = 8 }] of [[{}]]) log.push(a);
                  for ({ length: a, b = 9 } in { key: 1 }) log.push(a, b);
                  log.push((({ a = 10 }) => a)({}), (([{ a = 11 }]) => a)([{}]), ((b, { a = 12 }) => a)(1, {}));
                  log.push((({ a = [{ b } = { b: 13 }], c = b }) => c)({}));
                  log.push(typeof (async ({ a = 14 }) => a));
                  ({ a = 15, b: c = () => { ({ b = 16 } = {}); return b; } } = {}); log.push(a, c());
                  return log.join();
                })()""");
    }

    @Test
    public void testInPartOfAPattern() {
        // The literal is not the target itself.
        assertErrorWithJavet("[{ a = 1 }.b] = [];", "({ c: { a = 1 }.b } = {});", "({ c: [{ a = 1 }][0] } = {});",
                "[({ a = 1 })] = [{}];", "[1 ? { a = 1 } : 2] = [];", "var b; [b = { a = 1 }] = [];",
                "({ ...{ a = 1 } } = {});", "({ a = 1 }) = {};", "({ a = 1 } += 1);", "({ a = 1 }.b = 1);",
                "({ a = 1 }, 2);", "(2, { a = 1 });", "([{ a = 1 }] = [{}], { a = 1 });", "for ({ a = 1 }.b of []) ;",
                "([{ a = 1 }.b]) => 1;", "(b = { a = 1 }) => 1;", "[class extends { a = 1 } {}] = [];");
    }

    @Test
    public void testLiteralIsNoTargetOfACompoundAssignment() {
        assertErrorWithJavet("var a; ({ a } += 1);", "var a; [a] += 1;", "var a; ({ a } ??= 1);", "var a; [a] &&= [];",
                "var a; ({ a }) = {};", "var a; ([a]) = [];");
    }

    @Test
    public void testPosition() {
        // The first initializer is reported at its equals sign, as in V8.
        assertThatThrownBy(() -> context.eval("""
                f([
                  { a: 1 },
                  { b, a = 1, d = 3 }, { c = 2 },
                ]);""")).isInstanceOfSatisfying(JSException.class, exception -> {
            assertThat(exception.getSourceLocation().line()).isEqualTo(3);
            assertThat(exception.getSourceLocation().column()).isEqualTo(10);
        });
    }

    @Test
    public void testRestOfAnObjectPattern() {
        assertErrorWithJavet("({ ...{ a } } = {});", "({ ...[a] } = {});", "var { ...{ a } } = {};",
                "var { ...[a] } = {};", "(({ ...{ a } }) => 1);", "(function ({ ...{ a } }) {});",
                "for ({ ...{ a } } of []) ;", "({ ...a = 1 } = {});");
        assertStringWithJavet("""
                (() => {
                  let a, o = {};
                  ({ b: a, ...o.rest } = { b: 1, c: 2 });
                  ({ ...(a) } = o.rest);
                  const { ...copy } = { ...{ d: 3 } };
                  [...[a.e]] = [4];
                  return JSON.stringify([a, o, copy]);
                })()""");
    }
}
