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

package com.caoccao.qjs4j.core.realm;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Script of another realm runs in that realm, and the error it throws reaches the caller: a getter's, a proxy trap
 * reader's, a class constructor's called as a function, a promise's {@code constructor} or {@code then} getter's. Each
 * case evaluates its first script in a second context of the runtime, exposes the value as {@code foreign} to the
 * second script, and reads that script's {@code result} once the jobs of both contexts have run. The expected results
 * are V8's, with two contexts of Node's {@code vm} module as the realms.
 */
public class CrossRealmErrorTest extends BaseTest {
    /**
     * As {@link #assertResultWithForeignValue}, with an exception the host left pending in the foreign context before
     * the second script runs; the script's reads must leave it there.
     */
    private void assertResultWithAnEarlierForeignException(String foreignCode, String code, String expected) {
        JSContext mainContext = resetContext();
        JSContext foreignContext = mainContext.getRuntime().createContext();
        mainContext.getGlobalObject().set(JSPropertyKey.fromString("foreign"), foreignContext.eval(foreignCode));
        JSString earlierException = new JSString("host error");
        foreignContext.setPendingException(earlierException);
        mainContext.eval(code);
        mainContext.processMicrotasks();
        assertThat(mainContext.getGlobalObject().get(JSPropertyKey.fromString("result")).toString()).as(code)
                .isEqualTo(expected);
        assertThat(foreignContext.getPendingException()).as("the foreign context's earlier exception")
                .isSameAs(earlierException);
    }

    private void assertResultWithForeignValue(String foreignCode, String code, String expected) {
        JSContext mainContext = resetContext();
        JSContext foreignContext = mainContext.getRuntime().createContext();
        mainContext.getGlobalObject().set(JSPropertyKey.fromString("foreign"), foreignContext.eval(foreignCode));
        mainContext.eval(code);
        drainBoth(mainContext, foreignContext);
        assertThat(mainContext.getGlobalObject().get(JSPropertyKey.fromString("result")).toString()).as(code)
                .isEqualTo(expected);
        assertThat(foreignContext.hasPendingException()).as("pending in the foreign context").isFalse();
    }

    @Test
    public void testAClassConstructorOfAnotherRealmCalledAsAFunctionThrowsToTheCaller() {
        assertResultWithForeignValue("""
                ({ [Symbol.dispose]: class C { } })""", """
                var result;
                try {
                    {
                        using a = foreign;
                    }
                    result = "completed";
                } catch (e) {
                    result = "caught " + e;
                }""", "caught TypeError: Class constructor C cannot be invoked without 'new'");
        assertResultWithForeignValue("""
                class C { }
                C""",
                """
                        var result;
                        Promise.resolve().then(foreign).then(() => { result = "fulfilled"; }, (e) => { result = "rejected " + e; });""",
                "rejected TypeError: Class constructor C cannot be invoked without 'new'");
    }

    @Test
    public void testADisposeMethodGetterOfAnotherRealmThrowsToTheCaller() {
        assertResultWithForeignValue("""
                ({ get [Symbol.dispose]() { throw "getter"; } })""", """
                var result;
                try {
                    {
                        using a = foreign;
                    }
                    result = "completed";
                } catch (e) {
                    result = "caught " + e;
                }""", "caught getter");
        assertResultWithForeignValue("""
                ({ get [Symbol.dispose]() { throw "getter"; } })""", """
                var result;
                try {
                    new DisposableStack().use(foreign);
                    result = "registered";
                } catch (e) {
                    result = "caught " + e;
                }""", "caught getter");
        // The getter's error is not mistaken for a missing method, which would fall back to Symbol.dispose.
        assertResultWithForeignValue("""
                ({ get [Symbol.asyncDispose]() { throw "async getter"; }, [Symbol.dispose]() { } })""", """
                var result;
                (async () => {
                    await using a = foreign;
                })().then(() => { result = "completed"; }, (e) => { result = "rejected " + e; });""",
                "rejected async getter");
    }

    @Test
    public void testAGetterOfAnotherRealmThrowsToTheCodeThatReadsIt() {
        String foreignCode = """
                ({ get x() { throw "x getter"; } })""";
        assertResultWithForeignValue(foreignCode, """
                var result;
                try {
                    foreign.x;
                    result = "completed";
                } catch (e) {
                    result = "caught " + e;
                }""", "caught x getter");
        assertResultWithForeignValue(foreignCode, """
                var result;
                try {
                    ({ ...foreign });
                    result = "completed";
                } catch (e) {
                    result = "caught " + e;
                }""", "caught x getter");
        assertResultWithForeignValue(foreignCode, """
                var result;
                try {
                    Object.assign({}, foreign);
                    result = "completed";
                } catch (e) {
                    result = "caught " + e;
                }""", "caught x getter");
        assertResultWithForeignValue(foreignCode, """
                var result;
                try {
                    JSON.stringify(foreign);
                    result = "completed";
                } catch (e) {
                    result = "caught " + e;
                }""", "caught x getter");
    }

    @Test
    public void testAnAsyncFunctionOfAnotherRealmRunsInItsRealm() {
        assertResultWithForeignValue("""
                globalThis.originName = "foreign";
                (async function () {
                    await null;
                    return globalThis.originName;
                })""", """
                var result;
                globalThis.originName = "main";
                const promise = foreign();
                const isMainPromise = promise instanceof Promise;
                promise.then((value) => { result = "fulfilled " + value + ", main promise " + isMainPromise; },
                        (e) => { result = "rejected " + e; });""", "fulfilled foreign, main promise false");
        assertResultWithForeignValue("""
                globalThis.originName = "foreign";
                new Proxy(async function () { throw globalThis.originName; }, {})""", """
                var result;
                globalThis.originName = "main";
                const stack = new AsyncDisposableStack();
                stack.defer(foreign);
                stack.disposeAsync().then(() => { result = "fulfilled"; }, (e) => { result = "rejected " + e; });""",
                "rejected foreign");
    }

    @Test
    public void testAProxyHandlerOfAnotherRealmThrowsWhenATrapIsRead() {
        // The proxy is this realm's, its handler the other's: reading a trap runs the handler's getter there.
        assertResultWithForeignValue("""
                ({ get get() { throw "get trap getter"; } })""", """
                var result;
                try {
                    {
                        using x = new Proxy({ [Symbol.dispose]() { } }, foreign);
                    }
                    result = "completed";
                } catch (e) {
                    result = "caught " + e;
                }""", "caught get trap getter");
        assertResultWithForeignValue("""
                ({ get apply() { throw "apply trap getter"; } })""", """
                var result;
                try {
                    {
                        using x = { [Symbol.dispose]: new Proxy(function () { }, foreign) };
                    }
                    result = "completed";
                } catch (e) {
                    result = "caught " + e;
                }""", "caught apply trap getter");
        assertResultWithForeignValue("""
                ({
                    get get() { throw "get"; },
                    get has() { throw "has"; },
                    get set() { throw "set"; },
                    get apply() { throw "apply"; },
                    get ownKeys() { throw "ownKeys"; }
                })""", """
                var result;
                const log = [];
                const proxy = new Proxy(function () { }, foreign);
                for (const [name, operation] of [
                    ["get", () => proxy.x],
                    ["has", () => "x" in proxy],
                    ["set", () => { proxy.x = 1; }],
                    ["apply", () => proxy()],
                    ["ownKeys", () => Object.keys(proxy)]]) {
                    try {
                        operation();
                        log.push(name + " completed");
                    } catch (e) {
                        log.push(name + " caught " + e);
                    }
                }
                result = log.join();""",
                "get caught get,has caught has,set caught set,apply caught apply,ownKeys caught ownKeys");
    }

    @Test
    public void testAReadLeavesAnExceptionTheOtherContextHeldAlone() {
        assertResultWithAnEarlierForeignException("""
                ({ [Symbol.dispose]() { } })""", """
                var result;
                try {
                    {
                        using x = foreign;
                    }
                    result = "completed";
                } catch (e) {
                    result = "caught " + e;
                }""", "completed");
        assertResultWithAnEarlierForeignException("""
                ({ get x() { return "getter value"; } })""", """
                var result;
                try {
                    result = "read " + foreign.x;
                } catch (e) {
                    result = "caught " + e;
                }""", "read getter value");
        // Awaiting the other realm's promise calls its then, whose reaction is a job of that realm.
        assertResultWithAnEarlierForeignException("""
                Promise.resolve(1)""",
                """
                        var result = "pending";
                        (async () => await foreign)().then((value) => { result = "fulfilled " + value; }, (e) => { result = "rejected " + e; });""",
                "pending");
    }

    @Test
    public void testASyncResourceThatAnotherRealmRegistersIsWrappedInThatRealmsPromise() {
        // The wrapper is the other realm's promise, whose constructor that realm's Promise.prototype supplies.
        assertResultWithForeignValue("""
                Object.defineProperty(Promise.prototype, "constructor", { get() { throw "foreign constructor"; } });
                AsyncDisposableStack.prototype.use""", """
                var result;
                const stack = new AsyncDisposableStack();
                foreign.call(stack, { [Symbol.dispose]() { } });
                stack.disposeAsync().then(() => { result = "fulfilled"; }, (e) => { result = "rejected " + e; });""",
                "rejected foreign constructor");
    }

    @Test
    public void testAThenGetterOfAnotherRealmThrowsToTheCaller() {
        String foreignCode = """
                ({ get then() { throw "foreign then"; } })""";
        assertResultWithForeignValue(foreignCode, """
                var result;
                (async () => {
                    await using a = { [Symbol.asyncDispose]() { return foreign; } };
                })().then(() => { result = "completed"; }, (e) => { result = "rejected " + e; });""",
                "rejected foreign then");
        assertResultWithForeignValue(foreignCode, """
                var result;
                const stack = new AsyncDisposableStack();
                stack.defer(() => foreign);
                stack.disposeAsync().then(() => { result = "fulfilled"; }, (e) => { result = "rejected " + e; });""",
                "rejected foreign then");
        assertResultWithForeignValue(foreignCode,
                """
                        var result;
                        const log = [];
                        (async () => {
                            try {
                                await foreign;
                                log.push("await completed");
                            } catch (e) {
                                log.push("await caught " + e);
                            }
                            await Promise.resolve(foreign).then(() => log.push("resolve fulfilled"), (e) => log.push("resolve rejected " + e));
                            await new Promise((resolve) => resolve(foreign)).then(() => log.push("executor fulfilled"),
                                    (e) => log.push("executor rejected " + e));
                        })().then(() => { result = log.join(); }, (e) => { result = "rejected " + e; });""",
                "await caught foreign then,resolve rejected foreign then,executor rejected foreign then");
    }

    @Test
    public void testThePromiseConstructorGetterOfAnotherRealmThrowsToTheCaller() {
        // The getter throws before the promise's own then is called.
        String foreignCode = """
                const promise = Promise.resolve();
                Object.defineProperty(promise, "constructor", { get() { throw "constructor getter"; } });
                promise.then = function (onFulfilled) { onFulfilled(); };
                promise""";
        assertResultWithForeignValue(foreignCode, """
                var result;
                (async () => {
                    await foreign;
                })().then(() => { result = "completed"; }, (e) => { result = "rejected " + e; });""",
                "rejected constructor getter");
        assertResultWithForeignValue(foreignCode, """
                var result;
                (async () => {
                    await using a = { [Symbol.asyncDispose]() { return foreign; } };
                })().then(() => { result = "completed"; }, (e) => { result = "rejected " + e; });""",
                "rejected constructor getter");
        assertResultWithForeignValue(foreignCode, """
                var result;
                const stack = new AsyncDisposableStack();
                stack.defer(() => foreign);
                stack.disposeAsync().then(() => { result = "fulfilled"; }, (e) => { result = "rejected " + e; });""",
                "rejected constructor getter");
    }

    /** Each context has its own job queue, and a job of one can queue jobs in the other. */
    private static void drainBoth(JSContext mainContext, JSContext foreignContext) {
        while (mainContext.getMicrotaskQueue().hasPendingMicrotasks()
                || foreignContext.getMicrotaskQueue().hasPendingMicrotasks()) {
            mainContext.processMicrotasks();
            foreignContext.processMicrotasks();
        }
    }
}
