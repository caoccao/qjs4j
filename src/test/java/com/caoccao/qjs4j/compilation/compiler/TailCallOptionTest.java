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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link JSRuntimeOptions#setProperTailCalls(boolean)}. Proper tail calls are off by default, so every call keeps its
 * caller's frame as in V8: stack traces and the recursion limit are V8's, and the scripts are compared with V8. Turned
 * on, they give the ES2015 behaviour the Test262 {@code tail-call-optimization} tests require.
 */
public class TailCallOptionTest extends BaseJavetTest {
    @Test
    public void testADefaultStackTraceKeepsAStrictCaller() {
        assertBooleanWithJavet("""
                'use strict';
                function leaf() { return new Error().stack; }
                function outer() { return leaf(); }
                outer().includes('at outer ')""");
    }

    @Test
    public void testDeepStrictRecursionReachesTheCallLimit() {
        assertStringWithJavet("""
                'use strict';
                function h(n) { return n === 0 ? 0 : h(n - 1); }
                try { h(200000); 'completed'; } catch (e) { e instanceof RangeError ? 'RangeError' : String(e); }""");
    }

    @Test
    public void testStackTracesKeepEveryFrame() {
        assertStringWithJavet("""
                'use strict';
                class Repo { find(id) { return this.load(id); } load(id) { throw new Error('missing ' + id); } }
                function outer() { return middle(); }
                function middle() { return inner(); }
                function inner() { return new Repo().find(7); }
                var trace;
                try { outer(); } catch (e) { trace = e.stack; }
                trace.split('\\n').slice(1, 6).map(line => line.trim().split(' ')[1]).join()""");
    }

    @Test
    public void testTheOptionEliminatesTailCalls() {
        assertThat(new JSRuntimeOptions().isProperTailCalls()).isFalse();
        JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setProperTailCalls(true));
        try (var tailCalling = runtime.createContext()) {
            assertThat(runtime.getOptions().isProperTailCalls()).isTrue();
            assertThat(tailCalling.eval("""
                    'use strict';
                    function h(n) { return n === 0 ? 'done' : h(n - 1); }
                    h(200000)""").toString()).isEqualTo("done");
            assertThat(tailCalling.eval("""
                    'use strict';
                    function leaf() { return new Error().stack; }
                    function outer() { return leaf(); }
                    outer().includes('at outer ')""").toString()).isEqualTo("false");
        } finally {
            runtime.close();
        }
    }

    @Test
    public void testTheOptionKeepsTheReceiverOfAnEvalInAWithStatement() {
        JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setProperTailCalls(true));
        try (var tailCalling = runtime.createContext()) {
            assertThat(tailCalling
                    .eval("""
                            const object = { eval(value) { return (this === object) + value; } };
                            with (object) {
                              var results = [(function () { 'use strict'; return eval('a'); })(), (() => { 'use strict'; return eval(...['b']); })()];
                            }
                            results.push((function () { 'use strict'; return eval('1 + 1'); })());
                            results.join()""")
                    .toString()).isEqualTo("truea,trueb,2");
        } finally {
            runtime.close();
        }
    }

    @Test
    public void testUsingResourcesAreDisposedAfterTheReturnedCall() {
        assertStringWithJavet("""
                'use strict';
                const log = [];
                function value() { log.push('call'); return 42; }
                function scoped() {
                  using resource = { [Symbol.dispose]() { log.push('disposed'); } };
                  return value();
                }
                scoped();
                log.join()""");
    }
}
