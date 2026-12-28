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

package com.caoccao.qjs4j.builtins.buffer;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSTypedArray;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * How a wait ends other than by a notification: by its timeout, by the host, or with its context.
 */
@Timeout(60)
public class AtomicsWaitTest extends BaseJavetTest {
    private static final String ARRAY = "globalThis.array = new Int32Array(new SharedArrayBuffer(8)); array";

    private AtomicsObject atomics() {
        return context.getRuntime().getAtomicsObject();
    }

    private void awaitWaiter(JSTypedArray array) {
        while (atomics().getWaiterCount(array, 0) == 0) {
            Thread.onSpinWait();
        }
    }

    private Thread interruptWhenWaiting(JSTypedArray array, Runnable interrupt) {
        Thread thread = new Thread(() -> {
            awaitWaiter(array);
            interrupt.run();
        }, "host");
        thread.start();
        return thread;
    }

    private void processMicrotasksUntil(String condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!context.eval(condition).toString().equals("true")) {
            assertThat(System.nanoTime()).as(condition).isLessThan(deadline);
            Thread.sleep(1);
            context.processMicrotasks();
        }
    }

    @Test
    public void testAnAbandonedWaitPassesItsNotificationOn() throws InterruptedException {
        JSTypedArray array = (JSTypedArray) context.eval(ARRAY);
        AtomicsObject.WaitRegistration first = atomics().registerWaiter(array, 0, () -> true);
        AtomicsObject.WaitRegistration second = atomics().registerWaiter(array, 0, () -> true);
        AtomicsObject.WaitList waitList = first.waitList();
        // The notification reaches the first waiter after its host has decided to end it.
        assertThatThrownBy(() -> waitList.await(first.waiter(), -1, () -> {
            assertThat(waitList.notifyWaiters(1)).isEqualTo(1);
            throw new JSTerminationException("execution interrupted");
        })).isInstanceOf(JSTerminationException.class);
        assertThat(waitList.await(second.waiter(), -1, () -> {
        })).isEqualTo("ok");
        assertThat(waitList.size()).isZero();
    }

    @Test
    public void testAsyncWaitsNeedNoThreads() throws InterruptedException {
        context.eval("""
                globalThis.array = new Int32Array(new SharedArrayBuffer(8));
                globalThis.order = [];
                for (let i = 0; i < 500; i++) {
                  Atomics.waitAsync(array, 0, 0, i % 2 ? 1e6 : Infinity).value.then(result => order.push(i, result));
                }""");
        assertThat(atomics().getPendingAsyncWaitCount(context.getRuntime())).isEqualTo(500);
        assertThat(Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("qjs4j-atomics")).count()).isLessThanOrEqualTo(1);
        assertThat(context.eval("Atomics.notify(array, 0, 200)").toString()).isEqualTo("200");
        assertThat(atomics().getPendingAsyncWaitCount(context.getRuntime())).isEqualTo(300);
        assertThat(context.eval("Atomics.notify(array, 0)").toString()).isEqualTo("300");
        assertThat(atomics().getPendingAsyncWaitCount(context.getRuntime())).isZero();
        assertThat(atomics().findWaitList((JSTypedArray) context.eval("array"), 0)).isNull();
        // First in, first out.
        assertThat(context.eval("""
                order.length === 1000 && order.every((entry, i) => entry === (i % 2 ? 'ok' : i / 2))""").toString())
                .isEqualTo("true");
    }

    @Test
    public void testClosingAContextEndsItsAsyncWaits() {
        JSRuntime runtime = context.getRuntime();
        JSTypedArray array = (JSTypedArray) context.eval(ARRAY);
        JSContext closing = runtime.createContext();
        closing.getGlobalObject().set("array", array);
        closing.eval("for (let i = 0; i < 12; i++) Atomics.waitAsync(array, 0, 0, i % 2 ? 1e6 : Infinity)");
        context.eval("Atomics.waitAsync(array, 0, 0).value.then(result => { globalThis.result = result; })");
        assertThat(atomics().getPendingAsyncWaitCount(runtime)).isEqualTo(13);
        closing.close();
        assertThat(atomics().getPendingAsyncWaitCount(runtime)).isEqualTo(1);
        assertThat(atomics().getWaiterCount(array, 0)).isEqualTo(1);
        // The one notification reaches the context that is still open.
        assertThat(context.eval("Atomics.notify(array, 0, 1)").toString()).isEqualTo("1");
        assertThat(context.eval("result").toString()).isEqualTo("ok");
    }

    @Test
    public void testDeadlineEndsABlockedWait() {
        JSTypedArray array = (JSTypedArray) context.eval(ARRAY);
        for (String source : new String[]{"Atomics.wait(array, 0, 0, 30000)", "Atomics.wait(array, 0, 0)",
                "try { Atomics.wait(array, 0, 0) } catch { } finally { array[1] = 1 }"}) {
            long start = System.nanoTime();
            context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() + 50);
            assertThatThrownBy(() -> context.eval(source)).as(source).isInstanceOf(JSTerminationException.class)
                    .hasMessageContaining("timeout");
            assertThat(System.nanoTime() - start).isLessThan(TimeUnit.SECONDS.toNanos(10));
            context.getVirtualMachine().setExecutionDeadline(0);
            assertThat(atomics().getWaiterCount(array, 0)).isZero();
        }
        assertThat(context.eval("array[1]").toString()).isEqualTo("0");
        assertThat(context.eval("Atomics.wait(array, 0, 0, 1)").toString()).isEqualTo("timed-out");
    }

    @Test
    public void testHostInterruptsABlockedWait() throws InterruptedException {
        JSTypedArray array = (JSTypedArray) context.eval(ARRAY);
        JSRuntime runtime = context.getRuntime();
        Thread host = interruptWhenWaiting(array, runtime::requestInterrupt);
        assertThatThrownBy(() -> context.eval("Atomics.wait(array, 0, 0)")).isInstanceOf(JSTerminationException.class)
                .hasMessageContaining("interrupted");
        host.join();
        runtime.clearInterrupt();

        Thread evaluating = Thread.currentThread();
        host = interruptWhenWaiting(array, evaluating::interrupt);
        assertThatThrownBy(() -> context.eval("Atomics.wait(array, 0, 0)")).isInstanceOf(JSTerminationException.class)
                .hasMessageContaining("interrupted");
        assertThat(Thread.interrupted()).as("the interrupt status is kept for the host").isTrue();
        host.join();
        assertThat(atomics().getWaiterCount(array, 0)).isZero();
        assertThat(context.eval("Atomics.wait(array, 0, 0, 1)").toString()).isEqualTo("timed-out");
    }

    @Test
    public void testNotificationsFromOtherThreadsRaceWithTimeouts() throws InterruptedException {
        JSTypedArray array = (JSTypedArray) context.eval(ARRAY);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        int[] notified = new int[1];
        boolean[] stop = new boolean[1];
        Thread notifier = new Thread(() -> {
            try {
                while (!stop[0]) {
                    AtomicsObject.WaitList waitList = atomics().findWaitList(array, 0);
                    if (waitList != null) {
                        notified[0] += waitList.notifyWaiters(1);
                    }
                    Thread.sleep(0, 1000);
                }
            } catch (Throwable e) {
                failure.set(e);
            }
        }, "notifier");
        notifier.start();
        context.eval("""
                globalThis.counts = { ok: 0, 'timed-out': 0 };
                for (let i = 0; i < 2000; i++) {
                  Atomics.waitAsync(array, 0, 0, i % 7 + 0.1).value.then(result => counts[result]++);
                }""");
        processMicrotasksUntil("counts.ok + counts['timed-out'] === 2000");
        stop[0] = true;
        notifier.join();
        assertThat(failure).hasNullValue();
        assertThat(context.eval("counts.ok").toString()).isEqualTo(String.valueOf(notified[0]));
        assertThat(atomics().getPendingAsyncWaitCount(context.getRuntime())).isZero();
        assertThat(atomics().getWaiterCount(array, 0)).isZero();
    }

    @Test
    public void testResultsHaveTheirOwnProperties() {
        assertStringWithJavet(
                """
                        (() => {
                          const seen = [];
                          for (const key of ['async', 'value']) {
                            Object.defineProperty(Object.prototype, key, { set(value) { seen.push(key); throw 42; }, configurable: true });
                          }
                          const array = new Int32Array(new SharedArrayBuffer(4));
                          const results = [Atomics.waitAsync(array, 0, 1), Atomics.waitAsync(array, 0, 0, 0), Atomics.waitAsync(array, 0, 0)];
                          const descriptors = results.map(result => Object.entries(Object.getOwnPropertyDescriptors(result))
                            .map(([key, { value, writable, enumerable, configurable }]) => [key, String(value), writable, enumerable, configurable]));
                          delete Object.prototype.async;
                          delete Object.prototype.value;
                          return JSON.stringify([seen, descriptors, Atomics.notify(array, 0)]);
                        })()""");
    }

    @Test
    public void testTimeoutsOfLessThanAMillisecond() throws InterruptedException {
        assertStringWithJavet("""
                [0, 1e-7, 9.9e-7, 1e-6, 0.5, 1.5, -1, -Infinity, 1e300, NaN, undefined].map(timeout => {
                  const array = new Int32Array(new SharedArrayBuffer(4));
                  const { async, value } = Atomics.waitAsync(array, 0, 0, timeout);
                  return async + ' ' + (async ? typeof value : value);
                }).join()""", """
                [0, 1e-7, 1e-6, 0.5, NaN].map(timeout => {
                  const array = new Int32Array(new SharedArrayBuffer(4));
                  return Atomics.waitAsync(array, 0, 1, timeout).value + ' ' + Atomics.wait(array, 0, 1, timeout);
                }).join()""",
                """
                        [0, 1e-7, 1e-6, 0.5].map(timeout => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, timeout)).join()""");
        long start = System.nanoTime();
        context.eval("""
                globalThis.array = new Int32Array(new SharedArrayBuffer(4));
                for (let i = 0; i < 20; i++) Atomics.wait(array, 0, 0, 0.5);""");
        assertThat(System.nanoTime() - start).as("20 waits of half a millisecond")
                .isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(10));
        context.eval("Atomics.waitAsync(array, 0, 0, 0.5).value.then(result => { globalThis.result = result; })");
        processMicrotasksUntil("globalThis.result === 'timed-out'");
    }
}
