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

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** What comes before {@code in} and {@code of}, or before the first semicolon, in the head of a for loop. */
public class ForHeadTargetTest extends BaseJavetTest {
    @Test
    public void testInIsNoOperator() {
        assertErrorWithJavet("var a, b, c; for (a, b in c;;) break;", "var a, b; for ([a] in b;;) break;",
                "var a, b, c; for ([a] + b in c;;) break;", "var a, b; for (a in b;;) break;",
                "var a, b; for ({ a } in b;;) break;");
        assertStringWithJavet("""
                (() => {
                  const o = { a: 1 }, log = [];
                  let a, i = 0;
                  for (a = ('a' in o), i = 1; i < 2; i++) log.push(a);
                  for ([a] = ['a' in o]; i < 3; i++) log.push(a);
                  for ({ b: a } = { b: 'a' in o }; i < 4; i++) log.push(a);
                  return log.join();
                })()""");
    }

    @Test
    public void testPatternTarget() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  let a, b;
                  for ([a] in { xy: 1 }) log.push(a);
                  for ([a, b] in 0, { pq: 1 }) log.push(a, b);
                  for ({ length: a } in { abc: 1 }, { de: 1 }) log.push(a);
                  for ([a] in 'k' in {} ? {} : { z: 1 }) log.push(a);
                  for ([a = 'k' in { k: 1 }] of [[]]) log.push(a);
                  return log.join();
                })()""");
        assertErrorWithJavet("var a; for ([a] of [], []) ;", "for ([1] in {}) ;", "for (([a]) of []) ;",
                "for ({ m() {} } of []) ;");
    }
}
