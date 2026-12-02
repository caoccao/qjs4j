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

package com.caoccao.qjs4j.builtins.disposable;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * Cross-engine tests for Explicit Resource Management runtime behavior.
 */
public class ExplicitResourceManagementJavetTest extends BaseJavetTest {
    @Test
    public void testAStackCallsACallableProxy() {
        assertStringWithJavet(
                """
                        const log = [];
                        const stack = new DisposableStack();
                        stack.use({ [Symbol.dispose]: new Proxy(function () { log.push("use " + (this !== undefined)); }, {}) });
                        stack.adopt(7, new Proxy((value) => { log.push("adopt " + value); }, {}));
                        stack.defer(new Proxy(() => { log.push("defer"); }, {}));
                        stack.dispose();
                        log.join();""");
    }

    @Test
    public void testAStackReportsAResourceOrCallbackItCannotCallAsV8ReportsIt() {
        assertErrorWithJavet("new DisposableStack().use(1);", "new DisposableStack().use({});",
                "new DisposableStack().use({ get [Symbol.dispose]() { throw new RangeError('getter'); } });",
                "new DisposableStack().adopt(1, 2);", "new DisposableStack().defer({});",
                "new AsyncDisposableStack().use(1);",
                "new AsyncDisposableStack().use({ [Symbol.asyncDispose]: 1, [Symbol.dispose]() { } });",
                "new AsyncDisposableStack().defer(null);");
        // A callback is described without running script: an error by its name and message data properties, a proxy
        // by its target.
        assertErrorWithJavet("new DisposableStack().defer(new Error('a'));",
                "new DisposableStack().adopt(1, new TypeError());",
                "new AsyncDisposableStack().defer(Object.defineProperty(new RangeError('r'), 'message', { get() { throw 1; } }));",
                "new DisposableStack().defer({ toString: Error.prototype.toString, name: 'N', message: 'M' });",
                "new DisposableStack().defer(new Proxy({}, {}));", "new DisposableStack().defer(new Proxy([], {}));",
                "new AsyncDisposableStack().adopt(1, new Proxy(new Error('p'), {}));",
                "const r = Proxy.revocable({}, {}); r.revoke(); new DisposableStack().defer(r.proxy);");
        // An object is an error here when it inherits the original Error.prototype.toString, not what replaced it, and
        // is named by its constructor only while it inherits the original Object.prototype.toString. The message is
        // read directly, as the replaced method would describe the TypeError itself.
        assertStringWithJavet("""
                Object.prototype.toString = function () { return "replaced"; };
                let message;
                try {
                    new DisposableStack().defer({});
                } catch (e) {
                    message = e.message;
                }
                message;""", """
                Error.prototype.toString = Object.prototype.toString;
                let message;
                try {
                    new DisposableStack().defer({});
                } catch (e) {
                    message = e.message;
                }
                message;""", """
                const original = Error.prototype.toString;
                Error.prototype.toString = function () { return "replaced"; };
                let message;
                try {
                    new DisposableStack().defer({ toString: original, name: "N", message: "M" });
                } catch (e) {
                    message = e.message;
                }
                message;""");
    }

    @Test
    public void testAsyncDisposableStackLifoAndDisposed() {
        assertStringWithJavet("""
                (async () => {
                    globalThis.__order = "";
                    const stack = new AsyncDisposableStack();
                    stack.defer(() => {
                        globalThis.__order += "d";
                    });
                    stack.defer(() => {
                        globalThis.__order += "a";
                    });
                    await stack.disposeAsync();
                    return String(
                        globalThis.__order === "da"
                        && stack.disposed
                    );
                })();""");
    }

    @Test
    public void testAThenThatThrowsRejectsOneAwaitOfDisposeAsync() {
        // Reading then of what a disposer returns throws: that await rejects, and the stack goes on to the others.
        assertStringWithJavet("""
                const log = [];
                const stack = new AsyncDisposableStack();
                stack.defer(() => { log.push("a"); });
                stack.defer(() => { log.push("b"); return new Proxy({}, { get() { throw "then trap"; } }); });
                stack.disposeAsync().then(() => "fulfilled " + log, (e) => "rejected " + e + " " + log);""", """
                const log = [];
                const stack = new AsyncDisposableStack();
                stack.defer(() => { log.push("a"); });
                stack.defer(() => { log.push("b"); return new Proxy({}, { get() { throw "then trap"; } }); });
                stack.defer(async () => { log.push("c"); });
                stack.disposeAsync().then(() => "fulfilled " + log, (e) => "rejected " + e + " " + log);""",
                """
                        const log = [];
                        const stack = new AsyncDisposableStack();
                        stack.defer(() => { log.push("a"); throw new Error("a"); });
                        stack.defer(() => { log.push("b"); return { get then() { throw new Error("then getter"); } }; });
                        stack.disposeAsync().then(() => "fulfilled " + log,
                                (e) => "rejected " + e.name + " " + e.error.message + " " + e.suppressed.message + " " + log);""");
    }

    @Test
    public void testDisposableStackLifoAndDisposed() {
        assertStringWithJavet("""
                globalThis.__log = [];
                globalThis.__stack = new DisposableStack();
                __stack.defer(() => {
                    __log.push("d");
                });
                __stack.defer(() => {
                    __log.push("a");
                });
                __stack.dispose();
                String(
                    JSON.stringify(__log) === "[\\"a\\",\\"d\\"]"
                    && __stack.disposed
                );""");
    }

    @Test
    public void testDisposableStackMove() {
        assertStringWithJavet("""
                (() => {
                    globalThis.__counter = 0;
                    const stack1 = new DisposableStack();
                    stack1.defer(() => {
                        globalThis.__counter += 1;
                    });
                    const stack2 = stack1.move();
                    let movedThrows = false;
                    try {
                        stack1.defer(() => {});
                    } catch (e) {
                        movedThrows = e instanceof TypeError;
                    }
                    stack2.dispose();
                    return String(
                        stack1.disposed
                        && stack2.disposed
                        && movedThrows
                        && globalThis.__counter === 1
                    );
                })()""");
    }

    @Test
    public void testDisposableStackTopLevelCallback() {
        assertStringWithJavet("""
                globalThis.__log = [];
                globalThis.__stack = new DisposableStack();
                __stack.defer(() => {
                    __log.push("x");
                });
                __stack.dispose();
                String(JSON.stringify(__log) === "[\\"x\\"]");""");
    }

    @Test
    public void testDisposableStackUsePreservesThis() {
        assertStringWithJavet("""
                globalThis.__log = [];
                globalThis.__stack = new DisposableStack();
                __stack.use({
                    value: "ok",
                    [Symbol.dispose]() {
                        __log.push(this.value);
                    },
                });
                __stack.dispose();
                String(JSON.stringify(__log) === "[\\"ok\\"]");""");
    }

    @Test
    public void testDisposeAndDisposeAsyncIgnoreTheirArguments() {
        assertStringWithJavet("""
                const stack = new DisposableStack();
                stack.dispose(new Error("ignored"));
                String(stack.disposed);""", """
                (async () => {
                    const stack = new AsyncDisposableStack();
                    await stack.disposeAsync(new Error("ignored"));
                    return String(stack.disposed);
                })();""");
    }

    @Test
    public void testDisposeAsyncAwaitsAsOftenAsV8() {
        // A ticker counts the jobs between the disposals and the code after disposeAsync() settles.
        assertStringWithJavet(
                """
                        (async () => {
                            const results = [];
                            async function count(name, fill) {
                                const log = [];
                                let ticks = 0;
                                const tick = () => { log.push("t" + ticks); if (++ticks < 6) Promise.resolve().then(tick); };
                                Promise.resolve().then(tick);
                                const stack = new AsyncDisposableStack();
                                fill(stack, log);
                                await stack.disposeAsync();
                                log.push("done");
                                for (let i = 0; i < 8; i++) await null;
                                results.push(name + ": " + log.join());
                            }
                            await count("async method", (stack, log) => stack.use({ [Symbol.asyncDispose]() { log.push("a"); } }));
                            await count("sync method", (stack, log) => stack.use({ [Symbol.dispose]() { log.push("a"); } }));
                            await count("null", (stack) => stack.use(null));
                            await count("callbacks", (stack, log) => {
                                stack.defer(() => { log.push("defer"); });
                                stack.adopt(1, (value) => { log.push("adopt " + value); });
                            });
                            await count("none", () => { });
                            await count("promise", (stack) => stack.defer(() => Promise.resolve(1)));
                            await count("null then sync", (stack, log) => {
                                stack.use({ [Symbol.dispose]() { log.push("s"); } });
                                stack.use(null);
                            });
                            await count("moved null", (stack) => {
                                const original = new AsyncDisposableStack();
                                original.use(null);
                                stack.use(original.move());
                            });
                            await count("runs of null", (stack, log) => {
                                stack.use(null);
                                stack.use(undefined);
                                stack.use({ [Symbol.dispose]() { log.push("s"); } });
                                stack.use(null);
                                stack.use(null);
                                stack.use(undefined);
                            });
                            return results.join("|");
                        })();""");
    }

    @Test
    public void testSuppressedErrorShape() {
        assertStringWithJavet("""
                (() => {
                    const stack = new DisposableStack();
                    stack.defer(() => {
                        throw new Error("first");
                    });
                    stack.defer(() => {
                        throw new Error("second");
                    });
                    try {
                        stack.dispose();
                        return "false";
                    } catch (e) {
                        return String(
                            e.name === "SuppressedError"
                            && typeof e.error === "object"
                            && typeof e.suppressed === "object"
                        );
                    }
                })()""");
    }

    @Test
    public void testTypeErrorPropagationFromAsyncDisposer() {
        assertStringWithJavet("""
                (async () => {
                    const stack = new AsyncDisposableStack();
                    stack.defer(() => {
                        globalThis.__missing();
                    });
                    try {
                        await stack.disposeAsync();
                        return "false";
                    } catch (e) {
                        return String(e instanceof TypeError);
                    }
                })();""");
    }

    @Test
    public void testTypeErrorPropagationFromDisposer() {
        assertStringWithJavet("""
                (() => {
                    const stack = new DisposableStack();
                    stack.defer(() => {
                        globalThis.__missing();
                    });
                    try {
                        stack.dispose();
                        return "false";
                    } catch (e) {
                        return String(e instanceof TypeError);
                    }
                })()""");
    }

    @Test
    public void testWellKnownSymbols() {
        assertStringWithJavet("""
                String(
                    typeof Symbol.dispose === "symbol"
                    && typeof Symbol.asyncDispose === "symbol"
                    && Symbol.dispose !== Symbol.asyncDispose
                )""");
    }
}
