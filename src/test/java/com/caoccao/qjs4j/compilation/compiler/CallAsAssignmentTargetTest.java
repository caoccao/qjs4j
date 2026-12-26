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
package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * In non-strict code, assigning to a call is no early error: the call runs and a ReferenceError follows. The code after
 * that never runs, but its own early errors count. Compared with V8.
 */
public class CallAsAssignmentTargetTest extends BaseJavetTest {
    private void assertNonStrictWithJavet(String... scripts) {
        for (String script : scripts) {
            assertWithJavet(() -> v8Runtime.getExecutor(script).executeString(),
                    () -> resetContext().eval(script).toString());
        }
    }

    @Test
    public void testEarlyErrorsInCodeThatNeverRuns() {
        assertErrorWithJavet("f() = /(/;", "f() = /a/gg;", "f() += /[b-a]/u;", "f() = g = /(/;", "f() = f() = /(/;",
                "f() = `${/(/}`;", "f() = (a = /(/) => 0;", "f() = () => { break };", "f() = () => { continue };",
                "f() = () => { a: { break b } };", "f() = class { a() { this.#b } };",
                "f() = { __proto__: 1, __proto__: 2 };", "function g(a = f() = /(/) { }", "for (f() of []) /(/;",
                "for (f() of []) (() => { break });", "for (f() of []) { break a; }", "for (f() in {}) /(/;",
                "async () => { for await (f() of []) /(/; };");
    }

    @Test
    public void testOnlyTheCallRuns() {
        assertNonStrictWithJavet("""
                var log = [], f = () => log.push('call');
                function* values() { yield f() = yield 'value'; }
                for (const run of [
                  () => f() = log.push('right'), () => f() += log.push('right'), () => f() = f() = log.push('right'),
                  () => log.push(f() = [1, ...[2]], { a: f() }), () => f() = class { static { log.push('class'); } },
                  () => { let z = 1; f() = () => z; }, () => f() = eval("log.push('eval')"), () => [...values()]
                ]) {
                  try { run(); log.push('no error'); } catch (error) { log.push(error.name); }
                }
                log.join();""");
    }

    @Test
    public void testTheLoopClosesItsIterator() {
        assertNonStrictWithJavet(
                """
                        var log = [], f = () => log.push('call');
                        var list = {
                          [Symbol.iterator]() {
                            return { next() { log.push('next'); return { value: 1, done: false }; }, return() { log.push('return'); return {}; } };
                          }
                        };
                        try { for (f() of list) log.push('body'); } catch (error) { log.push(error.name); }
                        outer: for (var i of [1, 2]) { try { for (f() of [1]) { continue outer; } } catch (error) { log.push(error.name + i); } }
                        try { for (f() in { a: 1 }) log.push('body'); } catch (error) { log.push(error.name); }
                        for (f() of []) { var hoisted = 1; function g() { } }
                        log.push(typeof hoisted, typeof g, eval("1; for (f() of []) { 2 }"));
                        log.join();""");
    }
}
