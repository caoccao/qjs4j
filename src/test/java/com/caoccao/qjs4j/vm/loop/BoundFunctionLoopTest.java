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
package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Loops that bind functions. The plan only creates the ones that something else can see. Compared with V8. */
public class BoundFunctionLoopTest extends BaseJavetTest {
    /** Compare scripts with V8, and make sure that the loop of their function {@code run} has a plan that does well. */
    private void assertPlans(String... scripts) {
        assertStringWithJavet(scripts);
        for (String script : scripts) {
            try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
                LoopPlans.runWithPlans(context, script);
                ValueLoop plan = LoopPlans.findLast((JSBytecodeFunction) context.eval("run"));
                assertThat(plan).as(script).isNotNull();
                assertThat(plan.skip).as(script).isZero();
                assertThat(plan.compiled).as(script).isNotNull();
            }
        }
    }

    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }

    /** The bound arguments come before those of the call, and the object is that of the first binding. */
    @Test
    public void testCalls() {
        assertPlans("""
                const add = function (x, y, z) { return this.k + x * 2 + (y ?? 5) + (z ?? 7); };
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s += add.bind({ k: i & 7 })(1) + add.bind({ k: 1 }, 2)(3) + add.bind({ k: 2 }, 3, i & 1)(4, 5);
                  }
                  return s;
                };
                [run(300), run(3000), run(9000)].join('|')
                """, """
                const partial = (f, ...rest) => f.bind(null, ...rest), sum = (a, b, c) => a + b * c;
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const f = partial(sum, i & 3, 2), g = ((x) => x + i).bind(undefined, 4);
                    s = (s + f(3) + g() + g(100)) | 0;
                  }
                  return s;
                };
                [run(300), run(3000), run(9000)].join('|')
                """);
        assertStringWithJavet("""
                const o = { k: 3, f(x) { return x * this.k; } }, list = [1, 2, 3];
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    s += list.map(o.f.bind(o))[2] + [4].reduce(((a, b) => a - b).bind(null, 9), 0);
                    if (i === n - 20) o.f = function (x) { return x + this.k; };
                  }
                  o.f = function (x) { return x * this.k; };
                  return s;
                };
                [run(300), run(3000), run(9000)].join('|')
                """,
                """
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const f = function () { return typeof this; }, g = function () { 'use strict'; return typeof this; };
                            s += f.bind(5)().length + g.bind(5)().length * 10 + f.bind()().length + g.bind(null).bind(3)().length;
                          }
                          return s;
                        };
                        [run(300), run(3000)].join('|')
                        """);
    }

    /** A function that leaves the iteration is an ordinary bound function. */
    @Test
    public void testCreation() {
        assertStringWithJavet(
                """
                        const kept = [], add = function sum(x, y, z) { return this.k + x + y + z; };
                        const run = (n) => {
                          for (let i = 0; i < n; i++) kept[i & 3] = add.bind({ k: i }, 1);
                          const f = kept[2];
                          return [f(2, 3), f.name, f.length, kept[1] !== kept[2], 'prototype' in f, Object.getPrototypeOf(f) === Function.prototype].join();
                        };
                        [run(300), run(3000), run(9000)].join('|')
                        """,
                """
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const f = ((a, b, c) => a).bind(null, i), g = f.bind(null, 1, 2, 3);
                            s += f.length + g.length + g.name.length + (i & 1 ? f : g)();
                          }
                          return s;
                        };
                        [run(300), run(3000)].join('|')
                        """,
                """
                        class Counter { constructor(k) { this.k = k; this.next = this.next.bind(this); } next() { return this.k++; } }
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) { const { next } = new Counter(i & 7); s += next() + next(); }
                          return s;
                        };
                        [run(300), run(3000)].join('|')
                        """);
    }

    /** Binding reads the name and the length of the function, which a getter can compute. */
    @Test
    public void testObservableBinding() {
        assertStringWithJavet(
                """
                        const f = function (x) { return x + this.k; };
                        let reads = 0;
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i === n - 100) Object.defineProperty(f, 'name', { get() { reads++; return 'x'; }, configurable: true });
                            s += f.bind({ k: 2 })(i & 7);
                          }
                          return s + ':' + reads;
                        };
                        [run(300), run(3000), run(3000)].join('|')
                        """,
                """
                        const f = function (x) { return x + this.k; };
                        let reads = 0;
                        Object.defineProperty(f, 'name', { get() { reads++; return 'x'; }, configurable: true });
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) s += f.bind({ k: 2 }, i & 7).length;
                          return s + ':' + reads;
                        };
                        [run(300), run(3000), run(3000)].join('|')
                        """,
                """
                                const f = function (x) { return x; };
                        Object.defineProperty(f, 'name', { value: 'a', writable: true });
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) { f.name = i % 3 === 0 ? 'abc' : 'd'; s += f.bind(null, i).name.length; }
                          return s;
                        };
                        [run(300), run(3000)].join('|')
                        """,
                """
                        const f = (x) => x + 1, original = Function.prototype.bind;
                        let calls = 0;
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i === n - 100) Function.prototype.bind = function (...rest) { calls++; return original.apply(this, rest); };
                            s += f.bind(null, i & 7)();
                          }
                          Function.prototype.bind = original;
                          return s + ':' + calls;
                        };
                        [run(300), run(3000)].join('|')
                        """);
    }
}
