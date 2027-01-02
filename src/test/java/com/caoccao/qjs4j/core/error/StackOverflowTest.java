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

package com.caoccao.qjs4j.core.error;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

/** The RangeError of code that uses up the stack without calling a script function. */
public class StackOverflowTest extends BaseJavetTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    public void testArraysJoinAfterAnOverflowInJoin() throws InterruptedException {
        // An array that is being joined gives an empty string. The stack can end anywhere in join, also where it is
        // about to finish.
        List<String> results = new ArrayList<>();
        Thread thread = new Thread(null, () -> {
            try (JSRuntime runtime = new JSRuntime(); JSContext smallStackContext = runtime.createContext()) {
                smallStackContext
                        .eval("""
                                const array = [1, 2, 3];
                                const localized = [4, 5];
                                function f() { array.join(); localized.toLocaleString(); f(); }
                                function run() { try { f(); } catch (e) { return e.name + array.join() + localized.toLocaleString(); } }""");
                for (int i = 0; i < 400; i++) {
                    runAtDepth(i % 80, () -> results.add(smallStackContext.eval("run()").toString()));
                }
            }
        }, "small-stack", 512 * 1024);
        thread.start();
        thread.join();
        assertThat(results).hasSize(400).containsOnly("RangeError1,2,34,5");
    }

    @Test
    @Timeout(60)
    public void testFirstErrorsOfAProcess() throws Exception {
        // What the JVM cannot initialize or link at the end of the stack stays unusable for good. It has done that for
        // the other tests long ago.
        Path java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
        String classpath = Path.of(StackOverflowProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                + File.pathSeparator
                + Path.of(JSRuntime.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path outputFile = temporaryDirectory.resolve("stack-overflow.log");
        Process process = new ProcessBuilder(java.toString(), "-Xmx64m", "-XX:+UseSerialGC", "-cp", classpath,
                StackOverflowProbe.class.getName()).redirectErrorStream(true).redirectOutput(outputFile.toFile())
                .start();
        try {
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            process.destroyForcibly();
        }
        assertThat(Files.readString(outputFile)).isEqualToIgnoringNewLines("""
                at A.method
                at new A
                at A.create
                at f
                RangeError""");
    }

    @Test
    public void testFunctionOfTheHandlerIsOnTheStack() {
        assertStringWithJavet("""
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                function read() { try { proxy.x; } catch (e) { return e.stack.split('\\n')[1].trim().split(' (')[0]; } }
                read()""");
    }

    @Test
    public void testHandlerInOneCallOfARecursion() {
        // The other calls of the same function are not inside the handler.
        assertStringWithJavet(
                """
                        function f(depth) { if (depth === 0) { try { return f(1); } catch (e) { return 'caught ' + e.name; } } return f(depth + 1); }
                        f(0)""",
                """
                        function f(depth) { if (depth === 50) { try { return f(51); } catch (e) { return depth + e.name; } } return f(depth + 1); }
                        f(0)""",
                """
                        function f(depth) { try { return g(depth); } catch (e) { return depth + e.name; } }
                        function g(depth) { return depth < 5 ? h(depth + 1) : k(0); }
                        function h(depth) { return f(depth); }
                        function k(depth) { return k(depth + 1); }
                        f(0)""");
    }

    @Test
    public void testHandlersInAllCallsOfARecursion() {
        // The calls at the very end of the stack have no room for a handler, but no more than those are left out.
        assertBooleanWithJavet("""
                let calls = 0, handlers = 0;
                function f() { calls++; try { f(); } finally { handlers++; } }
                for (let i = 0; i < 20; i++) { try { f(); } catch (e) { if (e.name !== 'RangeError') { throw e; } } }
                handlers > calls / 2""",
                """
                        let calls = 0, handlers = 0;
                        const object = { get x() { calls++; try { return this.x; } catch (e) { handlers++; throw e; } } };
                        for (let i = 0; i < 20; i++) { try { object.x; } catch (e) { if (e.name !== 'RangeError') { throw e; } } }
                        handlers > calls / 2""",
                """
                        let calls = 0, handlers = 0;
                        function f() { calls++; try { [1].forEach(g); } finally { handlers++; } }
                        function g() { for (const value of [1]) { f(); } }
                        for (let i = 0; i < 20; i++) { try { f(); } catch (e) { if (e.name !== 'RangeError') { throw e; } } }
                        handlers > calls / 2""",
                """
                        let handlers = 0;
                        function f() { try { return f(); } catch (e) { handlers++; return e.name === 'RangeError'; } }
                        f() && handlers === 1""");
    }

    @Test
    public void testHandlersInTheSameFunction() {
        assertStringWithJavet("""
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let log = '';
                for (let i = 0; i < 3; i++) {
                  try { proxy.x; log += 'read'; } catch (e) { log += e.name + i; } finally { log += 'finally'; }
                }
                log""",
                """
                        const proxy = new Proxy({}, {});
                        Object.setPrototypeOf(proxy, proxy);
                        let log = '';
                        const iterable = { [Symbol.iterator]() { return { next() { return { done: false }; }, return() { log += 'closed'; return {}; } }; } };
                        try { for (const value of iterable) { proxy.x; } } catch (e) { log += e.name; }
                        log""",
                """
                        let nested = [];
                        for (let i = 0; i < 100000; i++) { nested = [nested]; }
                        let log = '';
                        const iterable = { [Symbol.iterator]() { return { next() { return { value: nested, done: false }; }, return() { log += 'closed'; return {}; } }; } };
                        try { Array.from(iterable, String); } catch (e) { log += e.name; }
                        log""",
                """
                        const proxy = new Proxy({}, {});
                        Object.setPrototypeOf(proxy, proxy);
                        function* generate() { try { yield proxy.x; } catch (e) { yield e.name; } }
                        generate().next().value""",
                """
                        const proxy = new Proxy({}, {});
                        const object = { __proto__: proxy, read() { try { return super.x; } catch (e) { return e.name; } } };
                        Object.setPrototypeOf(proxy, proxy);
                        object.read()""");
    }

    @Test
    public void testHandlerWithRoomBehindCallsWithout() throws InterruptedException {
        // Most of the stack goes to flat, which is one call. At some of the depths the script functions that it calls
        // are too few to give enough of the stack back, so that the first call with room is the one with the handler.
        List<String> results = new ArrayList<>();
        Thread thread = new Thread(null, () -> {
            try (JSRuntime runtime = new JSRuntime(); JSContext smallStackContext = runtime.createContext()) {
                smallStackContext
                        .eval("""
                                function recurse() { recurse(); }
                                function flatten(array, call) {
                                  if (call) { return flatten(array, false); }
                                  try { array.flat(Infinity); return 'flat'; } catch (e) { return e.name; }
                                }
                                function run(depth) {
                                  let array = new Proxy([1], { get(target, key) { if (key === '0') { recurse(); } return target[key]; } });
                                  for (let i = 0; i < depth; i++) { array = [array]; }
                                  return flatten(array, true);
                                }""");
                for (int depth = 0; depth < 6000; depth += 25) {
                    results.add(smallStackContext.eval("run(" + depth + ")").toString());
                }
            } catch (RuntimeException e) {
                results.add(e.toString());
            }
        }, "small-stack", 512 * 1024);
        thread.start();
        thread.join();
        assertThat(results).hasSize(240).containsOnly("RangeError");
    }

    @Test
    public void testNestedArrays() {
        assertStringWithJavet("""
                let nested = [];
                for (let i = 0; i < 100000; i++) { nested = [nested]; }
                let result;
                try { nested.join(); } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                let nested = [];
                for (let i = 0; i < 100000; i++) { nested = [nested]; }
                let result;
                try { `${nested}`; } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                // Compiled flat can fit 100,000 levels on the test stack. A cycle always exhausts it.
                const nested = [];
                nested.push(nested);
                let result;
                try { nested.flat(Infinity); } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                let nested = {};
                for (let i = 0; i < 200000; i++) { nested = new Proxy(nested, {}); }
                let result;
                try { Object.getPrototypeOf(nested); } catch (e) { result = e.name + ': ' + e.message; }
                result""");
    }

    @Test
    public void testPromises() {
        assertStringWithJavet("""
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                Promise.resolve(proxy).catch(e => e.name + ': ' + e.message)""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                new Promise(resolve => resolve(proxy)).catch(e => e.name + ': ' + e.message)""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                Promise.resolve(1).then(() => proxy).catch(e => e.name + ': ' + e.message)""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                Promise.resolve(1).then(Reflect.get.bind(null, proxy, 'x')).catch(e => e.name + ': ' + e.message)""",
                """
                        const proxy = new Proxy({}, {});
                        Object.setPrototypeOf(proxy, proxy);
                        Promise.all([1, proxy]).catch(e => e.name + ': ' + e.message)""", """
                        const proxy = new Proxy({}, {});
                        Object.setPrototypeOf(proxy, proxy);
                        Array.fromAsync(proxy).catch(e => e.name + ': ' + e.message)""", """
                        const proxy = new Proxy({}, {});
                        Object.setPrototypeOf(proxy, proxy);
                        (async () => { try { await proxy; } catch (e) { return e.name + ': ' + e.message; } })()""", """
                        let nested = [];
                        for (let i = 0; i < 100000; i++) { nested = [nested]; }
                        Promise.resolve(nested).then(String).catch(e => e.name + ': ' + e.message)""");
    }

    @Test
    public void testProxyThatIsItsOwnPrototype() {
        assertStringWithJavet("""
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { proxy.x; } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { 'x' in proxy; } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { proxy.x = 1; } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { proxy[0]; } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { proxy.x(); } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { `${proxy}`; } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { [...proxy]; } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { const { x } = proxy; } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { Reflect.set(proxy, 'x', 1); } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { Object.create(proxy).x; } catch (e) { result = e.name + ': ' + e.message; }
                result""", """
                const proxy = new Proxy({}, {});
                Object.setPrototypeOf(proxy, proxy);
                let result;
                try { new Proxy({}, proxy).x; } catch (e) { result = e.name + ': ' + e.message; }
                result""");
    }

    @Test
    public void testRegularExpressionNestedTooDeeply() {
        assertStringWithJavet("""
                const pattern = '(?='.repeat(100000) + 'a' + ')'.repeat(100000);
                let result;
                try { 'a'.match(pattern); } catch (e) { result = e.name + e.message.slice(-32); }
                result""", """
                const pattern = '(?='.repeat(100000) + 'a' + ')'.repeat(100000);
                let result;
                try { new RegExp(pattern).test('a'); } catch (e) { result = e.name + e.message.slice(-32); }
                result""");
    }

    /** Run with a number of Java frames below, so that the stack ends at another place each time. */
    private static void runAtDepth(int depth, Runnable runnable) {
        if (depth == 0) {
            runnable.run();
        } else {
            runAtDepth(depth - 1, runnable);
        }
    }
}
