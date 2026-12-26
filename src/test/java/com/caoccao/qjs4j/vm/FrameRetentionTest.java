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
package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A closure that calls eval, one that eval code creates and a suspended generator keep the frame they need, which holds
 * the variables around them, and not the frames of the functions that happened to call theirs.
 */
public class FrameRetentionTest extends BaseJavetTest {
    /**
     * @param make
     *            defines the function {@code make}, which returns something that keeps a frame
     */
    private void assertCallerIsReleased(String make) throws InterruptedException {
        assertVariableIsReleased(make + """

                function caller() { let own = { from: 'the caller' }; globalThis.passed = own; return make(); }""");
    }

    /**
     * @param caller
     *            defines the function {@code caller}, which has an object in a local variable alone, and returns
     *            something that keeps a frame
     */
    private void assertVariableIsReleased(String caller) throws InterruptedException {
        resetContext().eval(caller);
        context.eval("globalThis.kept = []; kept.push(caller());");
        WeakReference<JSValue> own = new WeakReference<>(
                context.getGlobalObject().get(JSPropertyKey.fromString("passed")));
        context.processMicrotasks();
        // The virtual machine keeps the last operands and arguments, which these calls replace.
        context.eval("""
                globalThis.passed = null;
                function use(a, b, c) { return c > 0 ? use({}, {}, c - 1) : [a, b, c].length; }
                use({}, {}, 20);
                for (let i = 0; i < 9; i++) { new WeakRef({}); Math.max.apply(null, Array(i).fill(1)); }""");
        assertThat(ReclamationCheck.isReclaimed(own)).as(caller).isTrue();
        assertThat(context.eval("kept.length").toString()).isEqualTo("1");
    }

    @Test
    public void testAClosureOfEvalCodeReleasesTheCallers() throws InterruptedException {
        assertCallerIsReleased("function make() { return eval('() => 1'); }");
        assertCallerIsReleased("function make() { return eval('(function () { return eval(\"1\"); })'); }");
        assertCallerIsReleased("function make() { return eval('eval(\"() => 1\")'); }");
        assertCallerIsReleased("function make() { eval('var v = 1'); return () => v; }");
        assertCallerIsReleased("function make() { return (0, eval)('() => eval(\"1\")'); }");
    }

    @Test
    public void testAClosureThatCallsEvalReleasesTheCallers() throws InterruptedException {
        assertCallerIsReleased("function make() { return () => eval('1'); }");
        assertCallerIsReleased("function make(read = () => eval('1')) { return read; }");
        assertCallerIsReleased("function make() { return function () { return () => eval('1'); }(); }");
        assertCallerIsReleased("function make() { return new (class { #x = 1; m = () => eval('this.#x'); }); }");
        assertCallerIsReleased("function make() { return [1].map(() => () => eval('1'))[0]; }");
    }

    @Test
    public void testASuspendedGeneratorReleasesTheCallers() throws InterruptedException {
        assertCallerIsReleased("function* g() { yield 1; yield 2; } function make() { return g(); }");
        assertCallerIsReleased("""
                function* g() { yield 1; yield 2; }
                function make() { const i = g(); i.next(); return i; }""");
        // The function that resumes a generator is not kept either.
        for (String body : new String[]{"for (var i = 0; i < 100; i++) yield i;", "while (true) yield 1;"}) {
            assertVariableIsReleased("function* g() { " + body + " }" + """

                    function caller() {
                      let own = { from: 'the caller' };
                      globalThis.passed = own;
                      const i = g();
                      for (let n = 0; n < 9; n++) i.next();
                      return i;
                    }""");
        }
        assertCallerIsReleased("""
                async function f() { await new Promise(resolve => { globalThis.resolve = resolve; }); }
                function make() { f(); return globalThis.resolve; }""");
        assertCallerIsReleased("""
                async function* g() { yield 1; }
                function make() { const i = g(); i.next(); return i; }""");
    }

    @Test
    public void testTheEnclosingVariablesStay() {
        assertStringWithJavet(
                """
                        function outer(a) {
                          var b = 'b';
                          function make() { var c = 'c'; return source => eval(source); }
                          return make();
                        }
                        var run = outer('a');
                        [run('a + b + c'), run('a = 1, b = 2, c = 3, a + b + c'), run('eval("a + b")'), run('(() => c)()')].join();""",
                """
                        function outer() { return eval('var v = 1; (function () { return eval("(d) => v += d"); })()'); }
                        var add = outer();
                        [add(1), add(2)].join();""",
                """
                        function outer() { eval('var v = 1'); return [() => v, () => eval('v++'), () => eval('delete v')]; }
                        var [read, bump, remove] = outer();
                        [bump(), read(), remove(), (() => { try { return read(); } catch (e) { return e.name; } })()].join();""");
    }

    @Test
    public void testTheRunningCallersAreStillFound() {
        assertStringWithJavet("""
                function* g() { yield new Error().stack; yield new Error().stack; }
                function first(i) { return i.next().value; }
                function second(i) { return i.next().value; }
                var i = g();
                [first(i).includes('at first'), second(i).includes('at second')].join();""", """
                function* g() { yield g.caller; yield g.caller; }
                function make() { return g(); }
                function use(i) { return [i.next().value, i.next().value]; }
                use(make()).map(String).join();""",
                """
                        class P {}
                        class Q extends P { constructor() { var init = eval('() => super()'); init(); this.a = eval('() => this')(); } }
                        var q = new Q();
                        String(q.a === q);""",
                """
                        function f(n) { return n ? eval('f(n - 1)') : f.caller === f; }
                        String(f(3));""");
    }
}
