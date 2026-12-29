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
package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What an import is of when the host has ended code that a module waited for at a top-level await: V8 leaves that to
 * its embedder. The modules call functions of the host. {@code ran(name)} records that a module runs, {@code pause()}
 * is where the host ends the code the first time, {@code setTimeout(callback)} has the host call a function later, and
 * {@code runJobs()} runs the jobs in the queue.
 */
public class ModuleInterruptionTest extends ModuleFileTest {
    private Deque<JSFunction> timers;

    private void assertImported(String expectedValue, String expectedRuns) {
        assertThat(read(importModule("./main.mjs"))).isEqualTo(expectedValue);
        assertThat(runs()).as("how often each module has run").isEqualTo(expectedRuns);
    }

    private void assertInterrupted() {
        assertThatThrownBy(() -> importModule("./main.mjs")).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
    }

    /** Import a module that is interrupted, and import it again. */
    private void assertRecovers(String source, String expectedRuns) throws IOException {
        setUpHost();
        writeModule("main.mjs", source);
        assertInterrupted();
        assertImported("done", expectedRuns);
    }

    private JSObject importModule(String specifier) {
        return context.loadDynamicImportModule(specifier, moduleDirectory.resolve("host.mjs").toString());
    }

    private String read(JSObject namespace) {
        return namespace.get(JSPropertyKey.fromString("x")).toString();
    }

    private String runs() {
        return context.eval("Object.entries(runs).map(entry => entry.join(':')).join()").toString();
    }

    private void runTimer() {
        timers.remove().call(context, JSUndefined.INSTANCE);
        context.processMicrotasks();
    }

    private void setHostFunction(String name, JSNativeCallback callback) {
        context.getGlobalObject().set(JSPropertyKey.fromString(name), new JSNativeFunction(context, name, 1, callback));
    }

    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        setUpHost();
    }

    private void setUpHost() {
        resetContext();
        timers = new ArrayDeque<>();
        setHostFunction("interrupt", (childContext, thisArg, args) -> {
            context.getRuntime().requestInterrupt();
            return JSUndefined.INSTANCE;
        });
        setHostFunction("runJobs", (childContext, thisArg, args) -> {
            context.processMicrotasks();
            return JSUndefined.INSTANCE;
        });
        setHostFunction("setTimeout", (childContext, thisArg, args) -> {
            timers.add((JSFunction) args[0]);
            return JSUndefined.INSTANCE;
        });
        context.eval("""
                var paused = false, runs = {};
                function pause() { if (!paused) { paused = true; interrupt(); while (true); } }
                function pauseAndCall(callback) { pause(); callback(); }
                async function waitForTwoJobs() { await null; await null; pause(); }
                function ran(name) { runs[name] = (runs[name] || 0) + 1; }""");
    }

    @Test
    public void testAnInterruptedCallbackOfALibrary() throws IOException {
        writeModule("library.mjs", """
                export const sleep = () => new Promise(resolve => setTimeout(() => { pause(); resolve(); }));""");
        writeModule("main.mjs", """
                import { sleep } from './library.mjs';
                ran('main');
                await sleep();
                export const x = 'done';""");
        importModule("./main.mjs");
        assertThatThrownBy(this::runTimer).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        importModule("./main.mjs");
        runTimer();
        assertImported("done", "main:2");
    }

    /** A run of jobs with the same handler, and a built-in that the host calls, know whose function it is. */
    @Test
    public void testAnInterruptedCallbackOfALoop() throws IOException {
        for (String start : new String[]{"""
                let chain = Promise.resolve(0);
                for (let i = 0; i < 4000; i++) chain = chain.then(step);""", """
                visit = [].forEach.bind(Array.from({ length: 4000 }, (_, i) => i), step);"""}) {
            setUpHost();
            writeModule("main.mjs", """
                    ran('main');
                    const ready = Promise.resolve();
                    let release;
                    const gate = new Promise(resolve => { release = resolve; });
                    globalThis.step = v => { if (v === 3500) ready.then(pauseAndRelease); return v + 1; };
                    globalThis.release = () => release();
                    await gate;
                    export const x = 'done';""");
            context.eval("var visit = () => {}; function pauseAndRelease() { pause(); release(); }");
            importModule("./main.mjs");
            context.eval("""
                    {
                      let warm = Promise.resolve(4000);
                      for (let i = 0; i < 200000; i++) warm = warm.then(step);
                      const numbers = Array.from({ length: 1000 }, (_, i) => i);
                      for (let i = 0; i < 100; i++) numbers.forEach(step);
                    }""");
            assertThatThrownBy(() -> {
                context.eval(start);
                ((JSFunction) context.eval("visit")).call(context, JSUndefined.INSTANCE);
                context.processMicrotasks();
            }).as(start).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            importModule("./main.mjs");
            context.eval("release()");
            assertImported("done", "main:2");
        }
    }

    @Test
    public void testAnInterruptedCallbackThatIsNative() throws IOException {
        // The host asks for the interrupt before it calls the function, which the engine does not begin then.
        writeModule("main.mjs", "ran('main'); await new Promise(setTimeout); export const x = 'done';");
        importModule("./main.mjs");
        context.getRuntime().requestInterrupt();
        assertThatThrownBy(this::runTimer).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        importModule("./main.mjs");
        runTimer();
        assertImported("done", "main:2");
    }

    @Test
    public void testAnInterruptedCallbackThatTheHostQueues() throws IOException {
        setHostFunction("queueMicrotask", (childContext, thisArg, args) -> {
            context.enqueueMicrotask(() -> ((JSFunction) args[0]).call(context, JSUndefined.INSTANCE));
            return JSUndefined.INSTANCE;
        });
        writeModule("main.mjs", """
                ran('main');
                await new Promise(resolve => queueMicrotask(() => { pause(); resolve(); }));
                export const x = 'done';""");
        assertInterrupted();
        assertImported("done", "main:2");
    }

    @Test
    public void testAnInterruptedDynamicImport() throws IOException {
        writeModule("lazy.mjs", "ran('lazy'); await null; pause(); export const y = 'done';");
        assertRecovers("ran('main'); const { y } = await import('./lazy.mjs'); export const x = y;", "main:2,lazy:2");

        writeModule("lazy.mjs", "ran('lazy'); pause(); export const y = 'done';");
        assertRecovers("ran('main'); const { y } = await import('./lazy.mjs'); export const x = y;", "main:2,lazy:2");

        writeModule("lazy.mjs", "import './leaf.mjs'; ran('lazy'); export const y = 'done';");
        writeModule("leaf.mjs", "ran('leaf'); await null; pause();");
        assertRecovers("ran('main'); const { y } = await import('./lazy.mjs'); export const x = y;",
                "main:2,leaf:2,lazy:1");

        writeModule("lazy.mjs", """
                ran('lazy');
                import('./main.mjs');
                await null;
                await null;
                pause();
                export const y = 'done';""");
        assertRecovers("ran('main'); const { y } = await import('./lazy.mjs'); export const x = y;", "main:2,lazy:2");

        // The module that is imported is in a cycle that another one of it has begun.
        setUpHost();
        writeModule("first.mjs", """
                import './second.mjs';
                ran('first');
                await new Promise(resolve => setTimeout(() => { pause(); resolve(); }));""");
        writeModule("second.mjs", "import './first.mjs'; ran('second'); export const y = 'done';");
        writeModule("main.mjs", "ran('main'); const { y } = await import('./second.mjs'); export const x = y;");
        importModule("./first.mjs");
        importModule("./main.mjs");
        assertThatThrownBy(this::runTimer).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        importModule("./main.mjs");
        runTimer();
        assertImported("done", "second:2,first:2,main:2");
    }

    @Test
    public void testAnInterruptedModuleOfAGraph() throws IOException {
        writeModule("leaf.mjs", "ran('leaf'); await null; pause(); export const y = 'done';");
        assertRecovers("import { y } from './leaf.mjs'; ran('main'); export const x = y;", "leaf:2,main:1");

        // What the leaf has done is done.
        writeModule("leaf.mjs", "ran('leaf'); await null; export const y = 'done';");
        assertRecovers("import { y } from './leaf.mjs'; ran('main'); pause(); export const x = y;", "leaf:1,main:2");

        // The leaf releases both modules in one job, which ends with the first.
        writeModule("first.mjs", "import './leaf.mjs'; ran('first'); pause();");
        writeModule("second.mjs", "import './leaf.mjs'; ran('second'); export const y = 'done';");
        assertRecovers("import './first.mjs'; import { y } from './second.mjs'; ran('main'); export const x = y;",
                "leaf:1,first:2,second:1,main:1");

        writeModule("cycle.mjs", "import './main.mjs'; ran('cycle'); await null; pause(); export const y = 'done';");
        assertRecovers("import { y } from './cycle.mjs'; ran('main'); export const x = y;", "cycle:2,main:1");

        // The first module of the cycle completes in a job after the interrupt, but the cycle does not.
        writeModule("cycle.mjs", "import './main.mjs'; ran('cycle'); await null; export const y = 'done';");
        writeModule("other.mjs", "ran('other'); pause();");
        assertRecovers("import { y } from './cycle.mjs'; import './other.mjs'; ran('main'); export const x = y;",
                "cycle:2,other:2,main:1");
    }

    @Test
    public void testAnInterruptedModuleThatTheHostEvaluates() throws IOException {
        String source = "ran('main'); await null; pause(); export const x = 'done';";
        String name = writeModule("main.mjs", source).toString();
        assertThatThrownBy(() -> context.eval(source, name, true)).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        assertThat(context.eval(source, name, true)).isEqualTo(JSUndefined.INSTANCE);
        assertImported("done", "main:2");
    }

    @Test
    public void testAnInterruptedModuleThatTheHostReplaces() throws IOException {
        // The host evaluates the source of the module between the others again, while it waits.
        writeModule("leaf.mjs", """
                ran('leaf');
                await new Promise(resolve => setTimeout(() => { pause(); resolve(); }));""");
        String source = "import './leaf.mjs'; ran('between');";
        String name = writeModule("between.mjs", source).toString();
        writeModule("main.mjs", "import './between.mjs'; ran('main'); export const x = 'done';");
        importModule("./main.mjs");
        context.eval(source, name, true);
        assertThatThrownBy(this::runTimer).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        importModule("./main.mjs");
        runTimer();
        assertImported("done", "leaf:2,between:1,main:1");
    }

    @Test
    public void testInterruptsOfCodeFromElsewhere() throws IOException {
        // The code runs for the module that waits for it, whoever has written it.
        writeModule("library.mjs", """
                ran('library');
                export async function wait() { await null; await null; pause(); }""");
        assertRecovers("""
                import { wait } from './library.mjs';
                ran('main');
                await wait();
                export const x = 'done';""", "library:1,main:2");

        writeModule("library.mjs",
                """
                        ran('library');
                        export const values = (async function* () { yield 1; await null; yield 2; await null; pause(); })();""");
        writeModule("reader.mjs", """
                import { values } from './library.mjs';
                ran('reader');
                await values.next();
                export const first = (await values.next()).value;""");
        assertRecovers("""
                import { first } from './reader.mjs';
                import { values } from './library.mjs';
                ran('main');
                if (globalThis.paused) values.next = async () => ({ value: 3 });
                export const x = first + (await values.next()).value === 5 ? 'done' : 'failed';""",
                "library:1,reader:1,main:2");

        // The functions of a script belong to no module.
        assertRecovers("ran('main'); await waitForTwoJobs(); export const x = 'done';", "main:2");
        assertRecovers("ran('main'); await Promise.resolve().then(pause); export const x = 'done';", "main:2");
        assertRecovers("""
                ran('main');
                const jobs = Promise.resolve();
                jobs.constructor = {
                  [Symbol.species]: function (executor) {
                    const promise = new Promise(executor);
                    this.then = (...callbacks) => promise.then(...callbacks);
                  }
                };
                await jobs.then(pause);
                export const x = 'done';""", "main:2");
        assertRecovers("ran('main'); await { then: pauseAndCall }; export const x = 'done';", "main:2");
    }

    @Test
    public void testInterruptsWhereverAModuleWaits() throws IOException {
        assertRecovers("ran('main'); await null; pause(); export const x = 'done';", "main:2");
        assertRecovers("ran('main'); pause(); await null; export const x = 'done';", "main:2");
        assertRecovers("""
                ran('main');
                async function wait() { await null; pause(); }
                await wait();
                export const x = 'done';""", "main:2");
        assertRecovers("""
                ran('main');
                await new Promise(resolve => Promise.resolve().then(() => { pause(); resolve(); }));
                export const x = 'done';""", "main:2");
        assertRecovers("""
                ran('main');
                await Promise.reject().catch(() => pause());
                export const x = 'done';""", "main:2");
        assertRecovers("""
                ran('main');
                await { then(resolve) { pause(); resolve(); } };
                export const x = 'done';""", "main:2");
        assertRecovers("""
                ran('main');
                await Promise.all([1, (async () => { await null; pause(); })()]);
                export const x = 'done';""", "main:2");
        assertRecovers("""
                ran('main');
                async function* generate() { yield 1; await null; pause(); yield 2; }
                for await (const value of generate());
                export const x = 'done';""", "main:2");
        assertRecovers("""
                ran('main');
                await Array.fromAsync([1, 2], async value => { await null; pause(); return value; });
                export const x = 'done';""", "main:2");
        assertRecovers("""
                ran('main');
                { await using resource = { async [Symbol.asyncDispose]() { await null; pause(); } }; }
                export const x = 'done';""", "main:2");
    }

    @Test
    public void testJobsThatRunWhileAModuleDoes() throws IOException {
        // What the module does after the jobs is its own again.
        writeModule("main.mjs", "ran('main'); runJobs(); await waitForTwoJobs(); export const x = 'done';");
        assertInterrupted();
        assertImported("done", "main:2");

        // The jobs are of a script, which the host interrupts later.
        setUpHost();
        writeModule("waiting.mjs", "ran('waiting'); runJobs(); export const x = await answer;");
        JSPromise answer = context.createJSPromise();
        context.getGlobalObject().set(JSPropertyKey.fromString("answer"), answer);
        JSFunction later = (JSFunction) context.eval("""
                (async () => {
                  await null;
                  await new Promise(resolve => { globalThis.resume = resolve; });
                  await null;
                  interrupt();
                  while (true);
                })""");
        context.enqueueMicrotask(() -> later.call(context, JSUndefined.INSTANCE));
        JSObject namespace = importModule("./waiting.mjs");
        assertThatThrownBy(() -> context.eval("resume()")).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        assertThat(importModule("./waiting.mjs")).isSameAs(namespace);
        answer.fulfill(new JSString("answered"));
        assertThat(read(importModule("./waiting.mjs"))).isEqualTo("answered");
        assertThat(runs()).isEqualTo("waiting:1");
    }

    @Test
    public void testModulesThatAnErrorDoesNotEnd() throws IOException {
        JSPromise answer = context.createJSPromise();
        context.getGlobalObject().set(JSPropertyKey.fromString("answer"), answer);
        context.setPromiseRejectCallback((event, promise, reason) -> {
        });
        writeModule("main.mjs", """
                ran('main');
                setTimeout(() => { throw new Error('of a callback'); });
                setTimeout(async () => { throw new Error('of an async callback'); });
                setTimeout(async () => { await null; throw new Error('of a job'); });
                globalThis.fail = () => { throw new Error('of a reaction'); };
                export const x = await answer;""");
        JSObject namespace = importModule("./main.mjs");
        assertThatThrownBy(this::runTimer).hasMessageContaining("of a callback");
        context.clearPendingException();
        runTimer();
        runTimer();
        context.eval("Promise.resolve().then(fail).catch(() => {})");
        assertThat(importModule("./main.mjs")).isSameAs(namespace);
        answer.fulfill(new JSString("done"));
        context.processMicrotasks();
        assertImported("done", "main:1");
    }

    @Test
    public void testModulesThatDoNotNeedAnInterruptedOne() throws IOException {
        writeModule("deferred.mjs", "ran('deferred'); pause(); export const y = 'deferred';");
        writeModule("main.mjs", """
                import defer * as deferred from './deferred.mjs';
                ran('main');
                export const x = 'done';
                globalThis.use = () => deferred.y;""");
        JSObject namespace = importModule("./main.mjs");
        assertThatThrownBy(() -> context.eval("use()")).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        assertThat(importModule("./main.mjs")).isSameAs(namespace);
        assertImported("done", "main:1,deferred:1");

        // The deferred module waits for a use of its namespace, and not the other way round.
        setUpHost();
        JSPromise answer = context.createJSPromise();
        context.getGlobalObject().set(JSPropertyKey.fromString("answer"), answer);
        writeModule("deferred.mjs", "ran('deferred'); pause(); export const x = 'deferred';");
        writeModule("main.mjs", """
                import defer * as deferred from './deferred.mjs';
                ran('main');
                export const x = await answer;""");
        namespace = importModule("./main.mjs");
        assertThatThrownBy(() -> importModule("./deferred.mjs")).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        assertThat(importModule("./main.mjs")).isSameAs(namespace);
        assertThat(read(importModule("./deferred.mjs"))).isEqualTo("deferred");
        answer.fulfill(new JSString("done"));
        context.processMicrotasks();
        assertImported("done", "main:1,deferred:2");

        // Nothing waits for the import.
        setUpHost();
        answer = context.createJSPromise();
        context.getGlobalObject().set(JSPropertyKey.fromString("answer"), answer);
        writeModule("other.mjs", "ran('other'); await null; pause();");
        writeModule("main.mjs", "ran('main'); import('./other.mjs'); export const x = await answer;");
        assertInterrupted();
        namespace = importModule("./main.mjs");
        answer.fulfill(new JSString("done"));
        context.processMicrotasks();
        assertThat(importModule("./main.mjs")).isSameAs(namespace);
        assertImported("done", "main:1,other:1");

        // The host has imported the other module, and the module goes on without it.
        setUpHost();
        setHostFunction("load", (childContext, thisArg, args) -> importModule("./other.mjs"));
        answer = context.createJSPromise();
        context.getGlobalObject().set(JSPropertyKey.fromString("answer"), answer);
        writeModule("other.mjs", """
                ran('other');
                await new Promise(resolve => setTimeout(() => { pause(); resolve(); }));""");
        writeModule("main.mjs", "ran('main'); load(); export const x = await answer;");
        namespace = importModule("./main.mjs");
        assertThatThrownBy(this::runTimer).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        assertThat(importModule("./main.mjs")).isSameAs(namespace);
        answer.fulfill(new JSString("done"));
        context.processMicrotasks();
        assertImported("done", "main:1,other:1");
    }

    @Test
    public void testModulesThatWaitForSomethingElse() throws IOException {
        JSPromise answer = context.createJSPromise();
        context.getGlobalObject().set(JSPropertyKey.fromString("answer"), answer);
        writeModule("main.mjs", "ran('main'); export const x = await answer;");
        writeModule("other.mjs", "ran('other'); await null; pause(); export const x = 'other';");
        importModule("./main.mjs");
        assertThatThrownBy(() -> context.eval("while (true) { interrupt(); }"))
                .isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        assertThatThrownBy(() -> importModule("./other.mjs")).isInstanceOf(JSTerminationException.class);
        context.getRuntime().clearInterrupt();
        assertThat(read(importModule("./other.mjs"))).isEqualTo("other");
        JSObject namespace = importModule("./main.mjs");
        answer.fulfill(new JSString("done"));
        context.processMicrotasks();
        assertThat(importModule("./main.mjs")).isSameAs(namespace);
        assertImported("done", "main:1,other:2");
    }

    @Test
    public void testModulesThatWereNotEvaluatedYet() throws IOException {
        // The other module is linked with the one that is interrupted, whose code cannot run again.
        writeModule("slow.mjs", "ran('slow'); pause(); export const y = 'done';");
        writeModule("other.mjs", "import { y } from './slow.mjs'; ran('other'); export const x = y;");
        writeModule("main.mjs", "import './slow.mjs'; import './other.mjs'; ran('main'); export const x = 'done';");
        assertInterrupted();
        assertThat(read(importModule("./other.mjs"))).isEqualTo("done");
        assertImported("done", "slow:2,other:1,main:1");

        // The module that it depends on completes in a job after the interrupt, but the cycle of that one does not.
        setUpHost();
        writeModule("cycle.mjs", "import './main.mjs'; ran('cycle'); await null; export const y = 'done';");
        writeModule("slow.mjs", "ran('slow'); pause();");
        writeModule("other.mjs", "import { y } from './cycle.mjs'; ran('other'); export const x = y;");
        writeModule("main.mjs", """
                import './cycle.mjs';
                import './slow.mjs';
                import './other.mjs';
                ran('main');
                export const x = 'done';""");
        assertInterrupted();
        assertThat(read(importModule("./other.mjs"))).isEqualTo("done");
        assertImported("done", "cycle:2,slow:2,main:1,other:1");
    }

    @Test
    public void testTheJobsThatAreLeftCanCompleteAModule() throws IOException {
        assertRecovers("""
                ran('main');
                (async () => { await null; pause(); })();
                for (let i = 0; i < 9; i++) await null;
                export const x = 'done';""", "main:1");

        // One of the jobs is an import.
        writeModule("lazy.mjs", "ran('lazy'); export const y = 'done';");
        assertRecovers("""
                ran('main');
                (async () => { await null; pause(); })();
                for (let i = 0; i < 9; i++) await null;
                const { y } = await import('./lazy.mjs');
                for (let i = 0; i < 9; i++) await null;
                export const x = y;""", "main:1,lazy:1");

        // The host imports the module while code is running, which has the jobs run since the module waits.
        setUpHost();
        setHostFunction("load", (childContext, thisArg, args) -> importModule("./main.mjs"));
        writeModule("main.mjs", """
                ran('main');
                (async () => { await null; pause(); })();
                for (let i = 0; i < 9; i++) await null;
                export const x = 'done';""");
        assertInterrupted();
        assertThat(context.eval("load().x").toString()).isEqualTo("done");
        assertImported("done", "main:1");

        setUpHost();
        String source = """
                ran('main');
                (async () => { await null; pause(); })();
                for (let i = 0; i < 9; i++) await null;
                export const x = 'done';""";
        String name = writeModule("main.mjs", source).toString();
        assertInterrupted();
        context.eval(source, name, true);
        assertImported("done", "main:1");
    }

    @Test
    public void testTheJobsThatAreLeftWaitForRunningCode() throws IOException {
        setHostFunction("load", (childContext, thisArg, args) -> importModule("./other.mjs"));
        writeModule("other.mjs", "ran('other'); export const x = 'other';");
        writeModule("main.mjs", "ran('main'); await null; pause(); export const x = 'done';");
        assertInterrupted();
        assertThat(context.eval("""
                const texts = [];
                Promise.resolve().then(() => texts.push('job'));
                texts.push(load().x);
                texts.join()""").toString()).isEqualTo("other");
        assertThat(context.eval("texts.join()").toString()).isEqualTo("other,job");
        assertImported("done", "main:2,other:1");
    }

    @Test
    public void testTheLastStatementCompletesAModule() throws IOException {
        // The host asks for the interrupt when the module has nothing left to do, so nothing of it is ended.
        writeModule("main.mjs", """
                ran('main');
                export const x = 'done';
                await null;
                interrupt();""");
        importModule("./main.mjs");
        context.getRuntime().clearInterrupt();
        assertImported("done", "main:1");
    }
}
