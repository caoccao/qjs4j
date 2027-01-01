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
package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseTest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The order of microtasks, whichever thread adds them. */
public class JSMicrotaskQueueTest extends BaseTest {
    private void enqueueElsewhere(JSMicrotaskQueue.Microtask microtask) {
        Thread thread = new Thread(() -> context.enqueueMicrotask(microtask));
        thread.start();
        try {
            thread.join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    public void testArrivalDuringAwait() {
        List<String> log = new ArrayList<>();
        context.getGlobalObject().set("record", new JSNativeFunction(context, "record", 1, (caller, receiver, args) -> {
            log.add(args[0].toString());
            enqueueElsewhere(() -> log.add("arrival"));
            return JSUndefined.INSTANCE;
        }));
        context.eval("""
                (async () => {
                  await 0;
                  record('first');
                  await 1;
                  record('second');
                })()""");
        context.processMicrotasks();
        assertThat(log).containsExactly("first", "arrival", "second", "arrival");
    }

    @Test
    public void testClear() {
        List<String> log = new ArrayList<>();
        JSMicrotaskQueue queue = context.getMicrotaskQueue();
        context.enqueueMicrotask(() -> {
            context.enqueueMicrotask(() -> log.add("own"));
            enqueueElsewhere(() -> log.add("other"));
            assertThat(queue.size()).isEqualTo(2);
            queue.clear();
            assertThat(queue.hasPendingMicrotasks()).isFalse();
            log.add("cleared");
            context.enqueueMicrotask(() -> log.add("later"));
        });
        assertThat(queue.size()).isEqualTo(1);
        context.processMicrotasks();
        assertThat(log).containsExactly("cleared", "later");
        assertThat(queue.size()).isZero();
    }

    @Test
    @Timeout(60)
    public void testManyThreads() throws InterruptedException {
        int[] count = new int[1];
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            threads.add(new Thread(() -> {
                for (int j = 0; j < 10000; j++) {
                    context.enqueueMicrotask(() -> count[0]++);
                }
            }));
        }
        threads.forEach(Thread::start);
        while (count[0] < 40000) {
            context.enqueueMicrotask(() -> context.enqueueMicrotask(() -> {
            }));
            context.processMicrotasks();
            assertThat(context.getMicrotaskQueue().isProcessing()).isFalse();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertThat(count[0]).isEqualTo(40000);
    }

    @Test
    @Timeout(60)
    public void testOrder() {
        List<String> log = new ArrayList<>();
        context.enqueueMicrotask(() -> {
            context.enqueueMicrotask(() -> log.add("first"));
            enqueueElsewhere(() -> {
                log.add("second");
                context.enqueueMicrotask(() -> log.add("fifth"));
            });
            context.enqueueMicrotask(() -> log.add("third"));
            enqueueElsewhere(() -> log.add("fourth"));
        });
        context.processMicrotasks();
        assertThat(log).containsExactly("first", "second", "third", "fourth", "fifth");
        assertThat(context.getMicrotaskQueue().hasPendingMicrotasks()).isFalse();
    }
}
