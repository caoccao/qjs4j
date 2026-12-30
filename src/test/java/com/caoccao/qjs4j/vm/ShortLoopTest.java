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
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.vm.function.FunctionCaches;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Functions whose loops are shorter than a poll interval. They run in plans once the calls add up. */
public class ShortLoopTest extends BaseJavetTest {
    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }

    private FunctionCaches getCaches(String function) {
        return ((JSBytecodeFunction) context.eval(function)).getTemplate().caches;
    }

    @Test
    public void testFirstPoll() {
        disableCompiledFunctions();
        context.eval(
                """
                        var sum = (values) => { let total = 0; for (let i = 0; i < values.length; i++) total += values[i]; return total; };
                        var pair = (values) => { let total = 0; for (let i = 0; i < 2; i++) total += values[i]; return total; };
                        const values = Array.from({ length: 100 }, (_, i) => i);
                        const functions = [sum, pair];
                        for (let i = 0; i < 40000; i++) functions[i % 2](values);""");
        assertThat(getCaches("sum").getFirstPoll()).as("the VM has found the function").isEqualTo(2);
        // A plan that has helped once keeps the early poll, and one that does not help loses it.
        FunctionCaches pair = getCaches("pair");
        pair.tryEarlyPoll();
        assertThat(pair.getFirstPoll()).isEqualTo(2);
        context.eval("for (let i = 0; i < 100; i++) [values].forEach(pair);");
        assertThat(pair.getFirstPoll()).isEqualTo(Interpreter.BACKWARD_JUMPS_PER_POLL);
        context.eval("for (let i = 0; i < 100; i++) [[1, 2, 3, 4]].forEach(sum);");
        assertThat(getCaches("sum").getFirstPoll()).isEqualTo(Interpreter.BACKWARD_JUMPS_PER_POLL);
    }

    /** A long loop gets to a poll by itself. An early one would only help generated code that does something. */
    @Test
    public void testFirstPollOfLongLoops() {
        context.eval(
                """
                        var add = (length) => { let total = 0; for (let i = 0; i < length; i++) total = (total + i) | 0; return total; };
                        var read = (() => {
                          const proxies = [0, 1, 2, 3].map((x) => new Proxy({ x }, { get(target, key) { return target[key]; } }));
                          return (length) => { let total = 0; for (let i = 0; i < length; i++) total = (total + proxies[i & 3].x) | 0; return total; };
                        })();
                        for (let i = 0; i < 50; i++) { add(5000 + i); read(5000); }""");
        assertThat(getCaches("add").getFirstPoll()).isEqualTo(2);
        assertThat(getCaches("read").getFirstPoll()).isEqualTo(Interpreter.BACKWARD_JUMPS_PER_POLL);
        getCaches("read").tryEarlyPoll();
        assertThat(getCaches("read").getFirstPoll()).isEqualTo(Interpreter.BACKWARD_JUMPS_PER_POLL);
        // The loops can become short later.
        for (int i = 0; i < 8; i++) {
            getCaches("read").tryEarlyPoll();
        }
        assertThat(getCaches("read").getFirstPoll()).isEqualTo(2);
    }

    /** An early poll charges a whole interval like any other, so loops owe a limited amount for each iteration. */
    @Test
    public void testInterruptCounter() {
        for (long threshold : new long[]{0, -1}) {
            try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(threshold));
                    JSContext other = runtime.createContext()) {
                other.getVirtualMachine().codeRealm = null;
                other.eval(
                        """
                                var spin = (length) => { let total = 0; for (let i = 0; i < length; i++) total = (total + i * i) | 0; return total; };
                                for (let i = 0; i < 40000; i++) Reflect.apply(spin, undefined, [100]);""");
                JSBytecodeFunction spin = (JSBytecodeFunction) other.eval("spin");
                assertThat(spin.getTemplate().caches.getFirstPoll()).isEqualTo(2);
                VirtualMachine virtualMachine = other.getVirtualMachine();
                int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
                for (int length : new int[]{12, 100, 1000}) {
                    virtualMachine.interruptCounter = 60000;
                    spin.call(other, JSUndefined.INSTANCE, JSNumber.of(length));
                    assertThat(60000 - virtualMachine.interruptCounter).as(threshold + ": " + length)
                            .isBetween(length / interval * interval, length + 2 * interval);
                }
            }
        }
    }

    @Test
    public void testResults() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = [], values = Array.from({ length: 90 }, (_, i) => (i * 7) % 31), words = values.map((v) => 'w' + v);
                          const functions = [
                            (n) => { let s = 0; for (let i = 0; i < 60; i++) s = (s + i * n) | 0; return s; },
                            (n) => { let s = 0; for (const v of values) { if (v === n % 50) return s; s += v; } return s; },
                            (n) => { let s = ''; for (let i = 0; i < 20; i++) s += words[(i + n) % 90]; return s.length; },
                            (n) => { let c = 0; while (n > 1) { n = n % 2 ? 3 * n + 1 : n / 2; c++; } return c; },
                            (n) => { const o = {}; for (let i = 0; i < 10; i++) o['k' + (i + n) % 13] = i; return Object.keys(o).join(''); },
                            (n) => { let s = 0; for (let i = 0; i < 12; i++) for (let j = 0; j < 9; j++) s ^= i * j + n; return s; },
                            (n) => { const c = values.slice(); for (let i = 0; i < c.length; i++) c[i] = c[i] * n % 17; return c.join(''); },
                            (n) => { try { for (let i = 0; i < 40; i++) if (i === n % 60) throw i; } catch (e) { return -e; } return n; },
                            function (n) { let s = 0; for (let i = 0; i < arguments.length + 9; i++) { s += arguments[0]; n++; } return s + n; },
                            (n) => { let s = 0; do { s += n; } while (s % 11); return s; }];
                          for (let n = 1; n < 700; n++) {
                            const results = functions.map((f) => f(n));
                            if (n % 50 === 0 || n < 4) log.push(results.join());
                          }
                          return log.join(';');
                        })()""",
                """
                        (() => {
                          function* steps(n) { for (let i = 0; i < n; i++) { let s = 0; for (let j = 0; j < 30; j++) s += j * i; yield s; } }
                          const log = [];
                          for (let round = 0; round < 60; round++) log.push([...steps(round % 9)].join('.'));
                          return log.join();
                        })()""");
    }
}
