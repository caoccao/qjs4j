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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** {@code Iterator.prototype.includes} and {@code Iterator.prototype.join}. */
public class IteratorIncludesJoinTest extends BaseJavetTest {
    @Test
    public void testIncludes() {
        assertBooleanWithJavet("Iterator.from([NaN]).includes(NaN)", "[-0].values().includes(0)",
                "[1, 2].values().includes(3)", "[undefined].values().includes()", "[].values().includes()",
                "new Set(['a', 'b']).values().includes('b')", "['1'].values().includes(1)");
        assertStringWithJavet("""
                [0, 1, 2, 3, Infinity, -0].map(skipped => [1, 2, 1].values().includes(1, skipped)).join()""", """
                (() => {
                  const iterator = [1, 2, 3].values();
                  return [iterator.includes(2), iterator.next().value].join();
                })()""");
    }

    @Test
    public void testIncludesClosesTheIterator() {
        assertStringWithJavet(
                """
                        (() => {
                          const run = (search, skipped, overrides) => {
                            const log = [];
                            const iterator = Object.defineProperties({ __proto__: Iterator.prototype }, Object.getOwnPropertyDescriptors({
                              get next() { log.push('get next'); let i = 0; return () => ({ done: i >= 3, value: i++ }); },
                              return() { log.push('return'); return {}; },
                              ...overrides,
                            }));
                            try {
                              log.push(iterator.includes(search, skipped));
                            } catch (e) {
                              log.push(e instanceof Error ? e.name + ': ' + e.message : e);
                            }
                            return log.join();
                          };
                          return [
                            run(1), run(9), run(1, 1), run(1, 2),
                            run(1, -1), run(1, 1.5), run(1, '1'), run(1, null), run(1, NaN), run(1, -Infinity), run(1, 2 ** 53), run(1, 1n),
                            run(1, 0, { return() { throw 'closing'; } }), run(1, 0, { return() { return 1; } }), run(1, 0, { return: undefined }),
                            run(1, -1, { return() { throw 'closing'; } }), run(1, 0, { return: 1 }),
                            run(1, 0, { next() { throw 'next'; } }), run(1, 0, { next() { return 1; } }), run(1, 0, { next: 1 }),
                          ].join('\\n');
                        })()""");
    }

    @Test
    public void testJoin() {
        assertStringWithJavet("Iterator.from([1, null, 3]).join('-')", "[1, undefined, [2, 3], {}].values().join()",
                "[].values().join()", "[null].values().join('x')", "[1, 2].values().join(undefined)",
                "[1, 2].values().join(null)", "[1, 2].values().join('')", "'ab'[Symbol.iterator]().join('ab')",
                "['x'.repeat(2000), 'y', 'z'.repeat(5000)].values().join('-'.repeat(1500))");
        assertStringWithJavet("""
                (() => {
                  const iterator = [1, 2, 3].values();
                  return iterator.join({ toString() { iterator.next(); return '+'; } });
                })()""");
    }

    @Test
    public void testJoinClosesTheIterator() {
        assertStringWithJavet(
                """
                        (() => {
                          const run = (separator, overrides) => {
                            const log = [];
                            const iterator = Object.defineProperties({ __proto__: Iterator.prototype }, Object.getOwnPropertyDescriptors({
                              get next() { log.push('get next'); let i = 0; return () => ({ done: i >= 3, value: i++ }); },
                              return() { log.push('return'); return {}; },
                              ...overrides,
                            }));
                            try {
                              log.push(iterator.join(separator));
                            } catch (e) {
                              log.push(e instanceof Error ? e.name + ': ' + e.message : e);
                            }
                            return log.join();
                          };
                          const failing = { toString() { throw 'conversion'; } };
                          return [
                            run('-'), run(failing), run(Symbol()), run(failing, { return() { throw 'closing'; } }),
                            run('-', { next() { return { value: failing }; } }), run('-', { next() { return { value: Symbol() }; } }),
                            run('-', { next() { throw 'next'; } }), run('-', { next() { return 1; } }),
                          ].join('\\n');
                        })()""");
    }

    @Test
    public void testNextThatCannotBeReadLeavesTheIteratorOpen() {
        assertStringWithJavet(
                """
                        ['includes', 'join'].map(method => {
                          let log = '';
                          const iterator = { __proto__: Iterator.prototype, get next() { throw 'get next'; }, return() { log += 'return'; return {}; } };
                          try {
                            iterator[method](1);
                          } catch (e) {
                            return e + log;
                          }
                        }).join()""");
    }

    @Test
    public void testProperties() {
        assertErrorWithJavet("Iterator.prototype.includes.call(1)", "Iterator.prototype.join.call(undefined)");
        assertStringWithJavet(
                """
                        [Iterator.prototype.includes, Iterator.prototype.join].map(method => [method.name, method.length, 'prototype' in method]).join()""",
                "Object.getOwnPropertyNames(Iterator.prototype).sort().join()");
    }
}
