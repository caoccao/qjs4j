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

package com.caoccao.qjs4j.builtins.disposable;

import com.caoccao.javet.values.V8Value;
import com.caoccao.javet.values.reference.V8ValuePromise;
import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class UsingDeclarationTest extends BaseJavetTest {

    @Test
    public void testAModulesResourcesAreDisposedAsItsBlocksAre() {
        // using and await using share the module's scope, and the module's evaluation waits for an async disposer that
        // takes several jobs. Each disposer logs to a global, read once evaluation has settled.
        String code = """
                globalThis.log = [];
                using a = { [Symbol.dispose]() { log.push("a"); } };
                await using b = { async [Symbol.asyncDispose]() { await null; await null; log.push("b"); } };
                using c = { [Symbol.dispose]() { log.push("c"); } };
                log.push("body");""";
        assertWithJavet(() -> {
            v8Runtime.resetContext();
            try (V8ValuePromise promise = v8Runtime.getExecutor(code).setModule(true).execute()) {
                v8Runtime.await();
                String state = promise.getState() == V8ValuePromise.STATE_FULFILLED ? "fulfilled" : "not fulfilled";
                return state + " " + v8Runtime.getExecutor("log.join()").executeString();
            }
        }, () -> {
            JSContext moduleContext = resetContext();
            moduleContext.eval(code, FILE_NAME, true);
            return "fulfilled " + moduleContext.eval("log.join()").toJavaObject();
        });
    }

    @Test
    public void testAModuleThatThrowsDisposesItsResources() {
        // V8 rejects the module's evaluation promise where qjs4j throws, so the two errors are compared directly.
        String code = """
                using a = { [Symbol.dispose]() { throw new Error("disposed"); } };
                JSON.parse("{");""";
        assertWithJavet(() -> {
            v8Runtime.resetContext();
            try (V8ValuePromise promise = v8Runtime.getExecutor(code).setModule(true).execute()) {
                v8Runtime.await();
                if (promise.getState() != V8ValuePromise.STATE_REJECTED) {
                    return "settled";
                }
                promise.markAsHandled();
                try (V8Value reason = promise.getResult()) {
                    return reason.toString();
                }
            }
        }, () -> {
            try {
                resetContext().eval(code, FILE_NAME, true);
                return "settled";
            } catch (JSException e) {
                return e.getMessage();
            }
        });
    }

    @Test
    public void testAnAsyncDisposerThatThrowsIsCalledOnce() {
        // DisposeResources calls each disposer once. b throws without awaiting, so its error is the completion and c,
        // the null resource, is awaited before a; a then leaves the completion as it is. V8 15.8 calls b a second
        // time before a and throws a SuppressedError of b's error suppressing itself; its AsyncDisposableStack calls b
        // once. This follows the specification, and is not compared with V8.
        JSValue value = resetContext().eval("""
                const log = [];
                (async () => {
                    using a = { [Symbol.dispose]() { log.push("a"); } };
                    await using b = { [Symbol.asyncDispose]() { log.push("b"); throw new Error("b"); } };
                    await using c = null;
                })().then(() => "fulfilled " + log, (e) => "rejected " + e + " " + log);""");
        assertThat(value).isInstanceOf(JSPromise.class);
        JSPromise promise = (JSPromise) value;
        assertThat(awaitPromise(promise)).isTrue();
        assertThat(promise.getResult().toString()).isEqualTo("rejected Error: b b,a");
    }

    @Test
    public void testAReplacedGlobalOrPrototypeMethodDoesNotChangeUsing() {
        assertStringWithJavet("""
                const log = [];
                const IntrinsicSuppressedError = SuppressedError;
                DisposableStack.prototype.use = function () { log.push("use"); };
                DisposableStack.prototype.dispose = function () { log.push("dispose"); };
                globalThis.DisposableStack = function () { log.push("DisposableStack"); };
                globalThis.SuppressedError = function () { log.push("SuppressedError"); };
                const errors = [];
                try {
                    using a = { [Symbol.dispose]() { log.push("a"); throw new Error("a"); } };
                    throw new Error("block");
                } catch (e) {
                    errors.push(e);
                }
                try {
                    (() => {
                        using b = { [Symbol.dispose]() { log.push("b"); throw new Error("b"); } };
                        throw new Error("arrow");
                    })();
                } catch (e) {
                    errors.push(e);
                }
                for (const e of errors) {
                    log.push(e instanceof IntrinsicSuppressedError, e.error.message, e.suppressed.message);
                }
                log.join();""", """
                (async () => {
                    const log = [];
                    AsyncDisposableStack.prototype.use = function () { log.push("use"); };
                    AsyncDisposableStack.prototype.disposeAsync = function () { log.push("disposeAsync"); };
                    globalThis.AsyncDisposableStack = function () { log.push("AsyncDisposableStack"); };
                    globalThis.DisposableStack = function () { log.push("DisposableStack"); };
                    {
                        await using a = { async [Symbol.asyncDispose]() { log.push("a"); } };
                        using b = { [Symbol.dispose]() { log.push("b"); } };
                        log.push("body");
                    }
                    return log.join();
                })();""");
    }

    @Test
    public void testAResourceIsDisposedWhenACallThrowsInAnyFunctionBody() {
        assertStringWithJavet("""
                const log = [];
                const resource = (name) => ({ [Symbol.dispose]() { log.push(name); } });
                function fail() {
                    throw new Error("fail");
                }
                const attempts = [
                    () => { using a = resource("arrow"); fail(); },
                    () => new (class { constructor() { using a = resource("constructor"); fail(); } })(),
                    () => new (class { method() { using a = resource("method"); fail(); } })().method(),
                    () => ({ get value() { using a = resource("getter"); fail(); } }).value,
                    () => { class C { static { using a = resource("static block"); fail(); } } },
                    () => { try { } finally { using a = resource("finally"); fail(); } },
                    () => { function* g() { using a = resource("generator"); fail(); } g().next(); },
                ];
                for (const attempt of attempts) {
                    try {
                        attempt();
                    } catch (e) {
                        log.push(e.message);
                    }
                }
                log.join();""", """
                (async () => {
                    const log = [];
                    function fail() {
                        throw new Error("fail");
                    }
                    try {
                        await (async () => {
                            using a = { [Symbol.dispose]() { log.push("using"); } };
                            await using b = { async [Symbol.asyncDispose]() { log.push("await using"); } };
                            fail();
                        })();
                    } catch (e) {
                        log.push(e.message);
                    }
                    return log.join();
                })();""");
    }

    @Test
    public void testAResourceWithoutADisposeMethodIsReportedAsV8ReportsIt() {
        assertErrorWithJavet("{ using a = 1; }", "{ using a = {}; }", "{ using a = { [Symbol.dispose]: 1 }; }",
                "{ using a = { [Symbol.dispose]: null }; }",
                "{ using a = { get [Symbol.dispose]() { throw new RangeError('getter'); } }; }");
        assertStringWithJavet("""
                (async () => {
                    const results = [];
                    const resources = [
                        "a",
                        {},
                        { [Symbol.asyncDispose]: 1, [Symbol.dispose]() { } },
                        { [Symbol.asyncDispose]: undefined, [Symbol.dispose]: 1 },
                        { get [Symbol.asyncDispose]() { throw new RangeError("getter"); } },
                    ];
                    for (const resource of resources) {
                        try {
                            await using a = resource;
                            results.push("registered");
                        } catch (e) {
                            results.push(e.constructor.name + ": " + e.message);
                        }
                    }
                    return results.join("|");
                })();""");
    }

    @Test
    public void testAThenThatThrowsRejectsOneAwaitOfAwaitUsing() {
        // Reading then of what a disposer returns throws: that await rejects, the error is suppressed with the body's,
        // and the scope goes on to dispose the other resources.
        assertStringWithJavet(
                """
                        const log = [];
                        (async () => {
                            await using a = { [Symbol.asyncDispose]() { log.push("a"); } };
                            await using b = { [Symbol.asyncDispose]() { log.push("b"); return new Proxy({}, { get() { throw "then trap"; } }); } };
                            throw "body";
                        })().then(() => "fulfilled " + log, (e) => "rejected " + e.name + " " + e.error + " " + e.suppressed + " " + log);""",
                """
                        const log = [];
                        (async () => {
                            await using a = { [Symbol.asyncDispose]() { log.push("a"); } };
                            await using b = { [Symbol.asyncDispose]() { log.push("b"); return { get then() { throw "then getter"; } }; } };
                        })().then(() => "fulfilled " + log, (e) => "rejected " + e + " " + log);""");
    }

    @Test
    public void testAwaitUsingAsyncDisposeOnReturn() {
        assertStringWithJavet("""
                (async () => {
                    const log = [];
                    async function f() {
                        await using r = {
                            [Symbol.asyncDispose]() { log.push("a"); }
                        };
                        log.push("b");
                        return 1;
                    }
                    const value = await f();
                    return JSON.stringify(log) + "|" + String(value);
                })();""", """
                (async () => {
                    const log = [];
                    async function f() {
                        await using r = {
                            [Symbol.asyncDispose]() { log.push("a"); }
                        };
                        log.push("b");
                        return 2;
                    }
                    const value = await f();
                    return JSON.stringify(log) + "|" + String(value);
                })();""");
    }

    @Test
    public void testAwaitUsingAwaitsAsOftenAsV8() {
        // A ticker counts the jobs between the disposals and the code after the block.
        assertStringWithJavet("""
                (async () => {
                    const log = [];
                    let ticks = 0;
                    const tick = () => { log.push("tick " + ticks); if (++ticks < 4) Promise.resolve().then(tick); };
                    Promise.resolve().then(tick);
                    {
                        await using a = { [Symbol.asyncDispose]() { log.push("a"); } };
                    }
                    log.push("after block");
                    for (let i = 0; i < 6; i++) await null;
                    return log.join();
                })();""", """
                (async () => {
                    const log = [];
                    let ticks = 0;
                    const tick = () => { log.push("tick " + ticks); if (++ticks < 4) Promise.resolve().then(tick); };
                    Promise.resolve().then(tick);
                    {
                        await using a = null;
                    }
                    log.push("after block");
                    for (let i = 0; i < 6; i++) await null;
                    return log.join();
                })();""",
                """
                        (async () => {
                            const log = [];
                            let ticks = 0;
                            const tick = () => { log.push("tick " + ticks); if (++ticks < 4) Promise.resolve().then(tick); };
                            Promise.resolve().then(tick);
                            {
                                await using a = { [Symbol.dispose]() { log.push("a"); return { then() { log.push("then"); } }; } };
                            }
                            log.push("after block");
                            for (let i = 0; i < 6; i++) await null;
                            return log.join();
                        })();""",
                """
                        (async () => {
                            const log = [];
                            let ticks = 0;
                            const tick = () => { log.push("tick " + ticks); if (++ticks < 6) Promise.resolve().then(tick); };
                            Promise.resolve().then(tick);
                            {
                                using a = { [Symbol.dispose]() { log.push("a"); } };
                                await using b = null;
                                await using c = { async [Symbol.asyncDispose]() { log.push("c"); } };
                                using d = { [Symbol.dispose]() { log.push("d"); } };
                            }
                            log.push("after block");
                            for (let i = 0; i < 8; i++) await null;
                            return log.join();
                        })();""",
                """
                        (async () => {
                            const log = [];
                            let ticks = 0;
                            const tick = () => { log.push("tick " + ticks); if (++ticks < 4) Promise.resolve().then(tick); };
                            Promise.resolve().then(tick);
                            {
                                using a = { [Symbol.dispose]() { log.push("a"); } };
                                await using b = null;
                            }
                            log.push("after block");
                            for (let i = 0; i < 6; i++) await null;
                            return log.join();
                        })();""",
                """
                        (async () => {
                            const log = [];
                            let ticks = 0;
                            const tick = () => { log.push("tick " + ticks); if (++ticks < 6) Promise.resolve().then(tick); };
                            Promise.resolve().then(tick);
                            for (await using x of [null, { async [Symbol.asyncDispose]() { log.push("x"); } }]) {
                                log.push("body");
                            }
                            log.push("after loop");
                            for (let i = 0; i < 8; i++) await null;
                            return log.join();
                        })();""",
                """
                        (async () => {
                            const log = [];
                            try {
                                await using a = { async [Symbol.asyncDispose]() { throw new Error("a"); } };
                                await using b = { [Symbol.asyncDispose]() { return Promise.reject(new Error("b")); } };
                                throw new Error("body");
                            } catch (e) {
                                log.push(e.message, e.error.message, e.suppressed.error.message, e.suppressed.suppressed.message);
                            }
                            return log.join();
                        })();""");
    }

    @Test
    public void testAwaitUsingFallsBackToSymbolDispose() {
        assertStringWithJavet("""
                (async () => {
                    const log = [];
                    {
                        await using r = {
                            [Symbol.dispose]() { log.push("s"); }
                        };
                        log.push("b");
                    }
                    return JSON.stringify(log);
                })();""");
    }

    @Test
    public void testAwaitUsingResolvesWhatItAwaitsAsV8Does() {
        // V8 resolves each value through the intrinsic Promise before awaiting it, so a returned promise's constructor
        // is read twice, where an AsyncDisposableStack reads it once.
        assertStringWithJavet("""
                (async () => {
                    const results = [];
                    const counted = () => {
                        const promise = Promise.resolve();
                        let reads = 0;
                        Object.defineProperty(promise, "constructor", {
                            get() {
                                if (++reads > 1) {
                                    throw new Error("read " + reads);
                                }
                                return Promise;
                            },
                        });
                        return promise;
                    };
                    try {
                        await using a = { [Symbol.asyncDispose]() { return counted(); } };
                        results.push("registered");
                    } catch (e) {
                        results.push(e.message);
                    }
                    const stack = new AsyncDisposableStack();
                    stack.use({ [Symbol.asyncDispose]() { return counted(); } });
                    try {
                        await stack.disposeAsync();
                        results.push("stack fulfilled");
                    } catch (e) {
                        results.push("stack " + e.message);
                    }
                    return results.join();
                })();""", """
                (async () => {
                    // A Symbol.dispose method under the async hint is called in a function that returns a promise,
                    // which is awaited: resolving it reads Promise.prototype.constructor.
                    const results = [];
                    const descriptor = Object.getOwnPropertyDescriptor(Promise.prototype, "constructor");
                    const replaceConstructor = () => Object.defineProperty(Promise.prototype, "constructor", {
                        configurable: true,
                        get() { throw new Error("constructor read"); },
                    });
                    const stack = new AsyncDisposableStack();
                    stack.use({ [Symbol.dispose]() { results.push("stack disposed"); } });
                    replaceConstructor();
                    let promise;
                    try {
                        promise = stack.disposeAsync();
                    } finally {
                        Object.defineProperty(Promise.prototype, "constructor", descriptor);
                    }
                    try {
                        await promise;
                        results.push("stack fulfilled");
                    } catch (e) {
                        results.push("stack " + e.message);
                    }
                    try {
                        await using a = { [Symbol.dispose]() { results.push("disposed"); replaceConstructor(); } };
                    } catch (e) {
                        results.push(e.message);
                    } finally {
                        Object.defineProperty(Promise.prototype, "constructor", descriptor);
                    }
                    return results.join();
                })();""");
    }

    @Test
    public void testThrowingUndefinedOrNullLeavesAUsingBlockWithIt() {
        assertStringWithJavet("""
                const results = [];
                for (const value of [undefined, null, 0]) {
                    try {
                        {
                            using a = { [Symbol.dispose]() { } };
                            throw value;
                        }
                    } catch (e) {
                        results.push(String(e));
                    }
                    try {
                        {
                            using a = { [Symbol.dispose]() { throw new Error("d"); } };
                            throw value;
                        }
                    } catch (e) {
                        results.push(e.constructor.name + " " + e.error.message + " " + String(e.suppressed));
                    }
                }
                results.join();""");
    }

    @Test
    public void testUsingDisposesOnBlockExit() {
        assertStringWithJavet("""
                const log = [];
                {
                    using r = { [Symbol.dispose]() { log.push("d"); } };
                    log.push("b");
                }
                JSON.stringify(log);""", """
                (() => {
                const log = [];
                {
                    using r = { [Symbol.dispose]() { log.push("d"); } };
                    log.push("b");
                }
                return JSON.stringify(log);
                })();""");
    }

    @Test
    public void testUsingDisposesOnBreakAndContinue() {
        assertStringWithJavet("""
                const log = [];
                for (let i = 0; i < 3; i++) {
                    using r = { [Symbol.dispose]() { log.push("d" + i); } };
                    if (i === 1) {
                        continue;
                    }
                    if (i === 2) {
                        break;
                    }
                    log.push("b" + i);
                }
                JSON.stringify(log);""");
    }

    @Test
    public void testUsingDisposesOnReturn() {
        assertStringWithJavet("""
                const log = [];
                function f() {
                    using r = { [Symbol.dispose]() { log.push("d"); } };
                    log.push("b");
                    return 7;
                }
                const value = f();
                JSON.stringify(log) + "|" + String(value);""", """
                (() => {
                const log = [];
                function f() {
                    using r = { [Symbol.dispose]() { log.push("d"); } };
                    log.push("b");
                    return 7;
                }
                const value = f();
                return JSON.stringify(log) + "|" + String(value);
                })();""");
    }

    @Test
    public void testUsingDisposesOnThrow() {
        assertStringWithJavet("""
                const log = [];
                try {
                    using r = { [Symbol.dispose]() { log.push("d"); } };
                    throw new Error("x");
                } catch (e) {
                    log.push("c");
                }
                JSON.stringify(log);""");
    }

    @Test
    public void testUsingInAnAsyncFunctionDisposesWithoutAwaiting() {
        assertStringWithJavet("""
                (async () => {
                    const log = [];
                    let ticks = 0;
                    const tick = () => { log.push("tick " + ticks); if (++ticks < 3) Promise.resolve().then(tick); };
                    Promise.resolve().then(tick);
                    {
                        using a = {
                            [Symbol.asyncDispose]() { log.push("asyncDispose"); },
                            [Symbol.dispose]() { log.push("dispose"); },
                        };
                    }
                    log.push("after block");
                    for (const x of [{ [Symbol.dispose]() { log.push("x"); } }]) {
                        using y = x;
                    }
                    log.push("after loop");
                    for (let i = 0; i < 4; i++) await null;
                    return log.join();
                })();""",
                """
                        (() => {
                            const log = [];
                            {
                                using a = { [Symbol.dispose]: new Proxy(function () { log.push("proxy " + (this === a)); }, {}) };
                            }
                            return log.join();
                        })();""");
    }
}
