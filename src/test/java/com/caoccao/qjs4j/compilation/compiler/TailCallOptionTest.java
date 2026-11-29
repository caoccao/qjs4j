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
import com.caoccao.qjs4j.core.module.JSFileSystemModuleLoader;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link JSRuntimeOptions#setProperTailCalls(boolean)}. With proper tail calls off, every call keeps its caller's frame
 * as in V8, so stack traces and the recursion limit are V8's; the scripts are compared with V8. The default keeps the
 * ES2015 behaviour the Test262 {@code tail-call-optimization} tests require.
 */
public class TailCallOptionTest extends BaseJavetTest {
    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setModuleLoader(new JSFileSystemModuleLoader())
                .setTemporalEnabled(true).setProperTailCalls(false));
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
    public void testTheDefaultEliminatesTailCalls() {
        JSRuntime runtime = new JSRuntime(new JSRuntimeOptions());
        try (var tailCalling = runtime.createContext()) {
            assertThat(runtime.getOptions().isProperTailCalls()).isTrue();
            assertThat(tailCalling.eval("""
                    'use strict';
                    function h(n) { return n === 0 ? 'done' : h(n - 1); }
                    h(200000)""").toString()).isEqualTo("done");
        } finally {
            runtime.close();
        }
    }
}
