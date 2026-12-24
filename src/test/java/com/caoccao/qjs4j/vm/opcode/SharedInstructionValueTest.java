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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * Values an instruction produces the same way every time are created once and shared: the eight {@code typeof} strings
 * and the stack markers {@code try} and {@code finally} push. Sharing must not be observable, including when the same
 * instruction is active in several frames at once (recursion, suspended generators). Compared with V8.
 */
public class SharedInstructionValueTest extends BaseJavetTest {
    @Test
    public void testArrayLiteralsTakeTheirElementsDirectly() {
        assertStringWithJavet("""
                var made = [];
                for (var i = 0; i < 3; i++) made.push([i, 'x' + i, { i }, i * 1.5]);
                made[0][0] = 'changed';
                JSON.stringify([made, made[1].length, Array.isArray(made[2]), [].length, [[]].length])""");
    }

    @Test
    public void testStringLiteralsAndTypeofResultsAreValues() {
        assertStringWithJavet("""
                function kinds() {
                  return [undefined, null, true, 1, 'a', Symbol('s'), 1n, {}, function () {}, class {}, [], /r/]
                    .map(v => typeof v).join();
                }
                var literals = [];
                for (var i = 0; i < 3; i++) { var s = 'literal'; s += i; literals.push(s, 'literal'); }
                [kinds(), kinds() === kinds(), literals.join(), typeof typeof 1,
                  (function () { return typeof arguments; })()].join('|')""");
    }

    @Test
    public void testTryAndFinallyMarkersAreSharedSafely() {
        assertStringWithJavet("""
                var log = [];
                function nested(depth) {
                  try {
                    if (depth > 0) return nested(depth - 1) + 1;
                    throw new Error('bottom');
                  } catch (e) {
                    log.push('caught ' + depth);
                    return 0;
                  } finally {
                    log.push('finally ' + depth);
                  }
                }
                function* gen() {
                  for (var i = 0; i < 2; i++) {
                    try { yield i; } finally { log.push('gen finally ' + i); }
                  }
                }
                var a = gen(), b = gen();
                a.next(); b.next(); a.next(); b.return(9); a.next();
                [nested(3), log.join(';')].join('|')""");
    }
}
