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

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The names that classes, functions and variables have to have, or can have. */
public class ClassNameSyntaxTest extends BaseJavetTest {
    @Test
    public void testContextualKeywords() {
        assertStringWithJavet(
                """
                        (() => {
                          class async {} class of {} class as {} class from {} class get {} class set {}
                          const log = [async, of, as, from, get, set].map(value => value.name);
                          log.push((class of {}).name, (class async {}).name, (function async() {}).name, (function* of() {}).name);
                          log.push((async function from() {}).name, (class from extends async { static n = from.name; }).n);
                          return log.join();
                        })()""");
        assertErrorWithJavet("class let {}", "class static {}", "class yield {}", "class enum {}");
    }

    @Test
    public void testDeclarationWithoutAName() {
        assertErrorWithJavet("class {}", "class extends Object {}", "class { static x = 1; }", "{ class {} }",
                "function f() { class {} }", "switch (1) { case 1: class {} }", "() => { class {} };", "class {}.x;",
                "class { m() { class {} } }", "class A { static { class {} } }", "class\n{}", "class",
                "class A {} class {}");
        moduleMode = true;
        assertThatThrownBy(() -> resetContext().eval("export class {}", "m.mjs", true))
                .hasMessageContaining("Unexpected token '{'");
        assertThatThrownBy(() -> resetContext().eval("class {}", "m.mjs", true))
                .hasMessageContaining("Unexpected token '{'");
    }

    @Test
    public void testExpressionWithoutAName() {
        assertStringWithJavet("""
                (() => {
                  const A = class {}, log = [A.name, (class {}).name, [class {}][0].name, new (class { x = 1; })().x];
                  log.push(typeof class extends A {}, (() => class {})().name);
                  return log.join();
                })()""");
    }

    @Test
    public void testVariables() {
        assertStringWithJavet("""
                let of = 1; let as = 2, from = 3; let async = 4; let get = 5;
                [of, as, from, async, get].join()""", """
                (() => {
                  const of = 1; let as; let from; var async;
                  as = from = async = 2;
                  return [of, as, from, async].join();
                })()""");
    }
}
