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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.utils.ByteArrayAtomics;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Implementation of Atomics object methods. Based on ES2017 Atomics specification.
 * <p>
 * The Atomics object provides atomic operations on SharedArrayBuffer and TypedArray views. These operations guarantee
 * atomic read-modify-write sequences and memory ordering.
 * <p>
 * Each JSRuntime owns an AtomicsObject instance so that wait/notify coordination is scoped to the agent cluster
 * (runtime), not shared globally across the JVM.
 */
public final class AtomicsObject implements AutoCloseable {
    private static final double NANOS_PER_MILLISECOND = 1_000_000;
    /**
     * The timeout of a wait that only a notification ends.
     */
    private static final long NO_TIMEOUT = -1;
    /**
     * How long an idle timer thread stays.
     */
    private static final long TIMER_KEEP_ALIVE_SECONDS = 60;
    /**
     * How long {@link #close()} waits for the timer thread to stop.
     */
    private static final long TIMER_SHUTDOWN_TIMEOUT_MILLIS = 5_000L;
    /**
     * The {@code Atomics.waitAsync} operations in flight, of all runtimes that share this object. Each knows the
     * context whose script started it, so closing a context or a runtime can end its own waits and no others.
     */
    private final Set<AsyncWait> asyncWaits = ConcurrentHashMap.newKeySet();
    // Atomic access to the backing byte[] goes through ByteArrayAtomics, which keeps the lock-free
    // VarHandle path where the JDK offers it and falls back to a striped lock where it does not.
    // Calling byteArrayViewVarHandle directly from here would break every 16-, 32- and 64-bit
    // Atomics operation on JDK 25, where those view handles support no atomic mode.
    private volatile boolean closed;
    /**
     * Ends the {@code Atomics.waitAsync} operations whose timeout has passed. A wait needs no thread of its own: it is
     * a node in the queue of its location, which a notification, this timer or a cancellation takes out. The one thread
     * starts with the first finite timeout.
     */
    private final ScheduledThreadPoolExecutor timer;
    /**
     * Wait lists, keyed by the identity of the data block and then by the byte offset within it.
     * <p>
     * The key is not a string such as {@code System.identityHashCode(bytes) + ":" + offset}. Identity hash codes are
     * not unique, so two live and unrelated {@code SharedArrayBuffer}s could share a wait list and
     * {@code Atomics.notify} on one would wake — and count — waiters on the other. The outer map compares the
     * {@code byte[]} itself, which is identity because arrays do not override {@code equals}; it holds the array weakly
     * so a collected buffer takes its wait lists with it.
     */
    private final Map<byte[], Map<Integer, WaitList>> waitLists = Collections.synchronizedMap(new WeakHashMap<>());

    public AtomicsObject() {
        timer = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "qjs4j-atomics-timer");
            thread.setDaemon(true);
            return thread;
        });
        timer.setKeepAliveTime(TIMER_KEEP_ALIVE_SECONDS, TimeUnit.SECONDS);
        timer.allowCoreThreadTimeOut(true);
        // A wait that was notified leaves nothing behind, however long its timeout was.
        timer.setRemoveOnCancelPolicy(true);
    }

    /**
     * Atomics.add(typedArray, index, value) ES2017 24.4.3 Atomically adds value to the element at index and returns the
     * old value.
     */
    public JSValue add(JSContext context, JSValue thisArg, JSValue[] args) {
        return AtomicOperation.ADD.apply(context, args);
    }

    /**
     * Atomics.and(typedArray, index, value) ES2017 24.4.4 Atomically computes bitwise AND and returns the old value.
     */
    public JSValue and(JSContext context, JSValue thisArg, JSValue[] args) {
        return AtomicOperation.AND.apply(context, args);
    }

    /**
     * End the {@code Atomics.waitAsync} operations that a context started.
     * <p>
     * Called from {@link JSContext#close()}. The promises cannot settle in a closed context, and a waiter that stayed
     * in the queue of a location would take a notification that another context is waiting for. Once this returns, no
     * wait of the context enqueues a job any more.
     *
     * @param context
     *            the closing context
     * @return how many waits were cancelled
     */
    public int cancelAsyncWaits(JSContext context) {
        return cancelAsyncWaits(wait -> wait.context == context);
    }

    /**
     * End every {@code Atomics.waitAsync} a runtime started, without touching any other runtime's.
     * <p>
     * Called from {@link JSRuntime#close()}. The promises of cancelled waits stay pending: the contexts that they
     * belong to are about to close.
     *
     * @param runtime
     *            the closing runtime
     * @return how many waits were cancelled
     */
    public int cancelAsyncWaits(JSRuntime runtime) {
        return cancelAsyncWaits(wait -> wait.context.getRuntime() == runtime);
    }

    private int cancelAsyncWaits(Predicate<AsyncWait> filter) {
        int count = 0;
        for (AsyncWait wait : asyncWaits) {
            if (filter.test(wait) && endAsyncWait(wait, WaitList.Waiter.State.CANCELLED)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Release this object's own resources: cancel every wait it is holding and stop its timer.
     * <p>
     * {@link JSRuntime#close()} calls this only for an object that the runtime made for itself. One that was injected
     * through {@link JSRuntimeOptions#setAtomicsObject(AtomicsObject)} can be shared by a whole agent cluster, so the
     * first runtime to close is not entitled to shut it down: the embedder that owns it calls this.
     */
    @Override
    public void close() {
        // From here on, a waitAsync that has just joined a queue ends itself.
        closed = true;
        cancelAsyncWaits(wait -> true);
        timer.shutdownNow();
        // The timer runs nothing that blocks; waiting makes close a point after which the object
        // holds no thread, rather than a request that it stop soon.
        try {
            if (!timer.awaitTermination(TIMER_SHUTDOWN_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) {
                // The thread is a daemon, so it cannot outlive the JVM.
                Logger.getLogger(AtomicsObject.class.getName()).log(Level.WARNING,
                        "The Atomics timer did not stop within " + TIMER_SHUTDOWN_TIMEOUT_MILLIS + " ms");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Atomics.compareExchange(typedArray, index, expectedValue, replacementValue) ES2017 24.4.5 Atomically compares and
     * exchanges if equal, returns the old value.
     */
    public JSValue compareExchange(JSContext context, JSValue thisArg, JSValue[] args) {
        return AtomicOperation.COMPARE_EXCHANGE.apply(context, args);
    }

    /**
     * Take a wait that nothing has notified out of its queue.
     *
     * @param wait
     *            the wait
     * @param state
     *            what ends it: its timeout, which settles the promise, or a cancellation, which does not
     * @return false when the wait had ended already
     */
    private boolean endAsyncWait(AsyncWait wait, WaitList.Waiter.State state) {
        WaitRegistration registration = wait.registration;
        boolean ended = registration.waitList().end(registration.waiter(), state);
        releaseWaitList(registration);
        forgetAsyncWait(wait);
        return ended;
    }

    /**
     * Atomics.exchange(typedArray, index, value) ES2017 24.4.6 Atomically exchanges the value at index and returns the
     * old value.
     */
    public JSValue exchange(JSContext context, JSValue thisArg, JSValue[] args) {
        return AtomicOperation.EXCHANGE.apply(context, args);
    }

    /**
     * The wait list for one location, or {@code null} when nobody has ever waited there.
     *
     * @param typedArray
     *            the view
     * @param index
     *            the element index
     * @return the wait list, or {@code null}
     */
    WaitList findWaitList(JSTypedArray typedArray, long index) {
        Map<Integer, WaitList> byOffset = waitLists.get(AtomicOperation.requireAtomicArray(typedArray, index));
        return byOffset == null ? null : byOffset.get(AtomicOperation.byteOffset(typedArray, index));
    }

    private void forgetAsyncWait(AsyncWait wait) {
        asyncWaits.remove(wait);
        Future<?> timeout = wait.timeout;
        if (timeout != null) {
            timeout.cancel(false);
        }
    }

    /**
     * How many {@code Atomics.waitAsync} operations a runtime still has in flight.
     *
     * @param runtime
     *            the runtime
     * @return the count
     */
    public int getPendingAsyncWaitCount(JSRuntime runtime) {
        return (int) asyncWaits.stream().filter(wait -> wait.context.getRuntime() == runtime).count();
    }

    /**
     * How many agents wait at an element now.
     *
     * @param typedArray
     *            the shared Int32Array or BigInt64Array
     * @param index
     *            the element index
     * @return the number of registered waiters
     */
    int getWaiterCount(JSTypedArray typedArray, long index) {
        WaitList waitList = findWaitList(typedArray, index);
        return waitList == null ? 0 : waitList.size();
    }

    /**
     * Whether a runtime has an {@code Atomics.waitAsync} in flight that ends by itself, as it has a timeout. For a host
     * that has nothing else left to run and would exit.
     *
     * @param runtime
     *            the runtime
     * @return true when one of its promises is about to settle
     */
    public boolean hasTimedAsyncWait(JSRuntime runtime) {
        return asyncWaits.stream().anyMatch(wait -> wait.timeout != null && wait.context.getRuntime() == runtime);
    }

    /**
     * Atomics.isLockFree(size) ES2017 24.4.2 Returns whether operations on a given size are lock-free.
     * <p>
     * This is a capability query, so it has to report the path the engine actually took. {@link ByteArrayAtomics}
     * detects that JDK 25 withdrew the atomic access modes from byte-array view {@code VarHandle}s and routes every
     * width through striped locks there — one flag for all widths, because operations of different widths overlap on
     * the same data block and must agree on a protocol. Answering from the width alone told guest code the
     * implementation guarantees lock-free progress when it does not, which is exactly the premise an algorithm chooses
     * itself on.
     */
    public JSValue isLockFree(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return JSBoolean.FALSE;
        }

        int size;
        try {
            size = (int) JSTypeConversions.toInteger(context, args[0]);
        } catch (JSErrorException e) {
            return context.throwError(e);
        }

        boolean supportedWidth = size == 1 || size == 2 || size == 4 || size == 8;
        return JSBoolean.valueOf(supportedWidth && ByteArrayAtomics.isLockFree());
    }

    /**
     * Whether the timer of {@code Atomics.waitAsync} has stopped.
     *
     * @return true when this object has been closed and no thread of it remains
     */
    public boolean isWaitExecutorTerminated() {
        return timer.isTerminated();
    }

    /**
     * Atomics.load(typedArray, index) ES2017 24.4.7 Atomically loads and returns the value at index.
     */
    public JSValue load(JSContext context, JSValue thisArg, JSValue[] args) {
        return AtomicOperation.load(context, args);
    }

    /**
     * Atomics.notify(typedArray, index, count) ES2017 24.4.11 Notifies some agents that are sleeping in a wait on the
     * given index. Returns the number of agents that were awoken.
     */
    public JSValue notify(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = AtomicOperation.requireWaitableArray(context, args, "Atomics.notify");
        if (typedArray == null) {
            return context.getPendingException();
        }
        try {
            long index = AtomicOperation.getAtomicIndex(context, typedArray, JSValue.argumentOrUndefined(args, 1),
                    true);
            double countNumber = args.length >= 3 && !(args[2] instanceof JSUndefined)
                    ? JSTypeConversions.toInteger(context, args[2])
                    : Double.POSITIVE_INFINITY;
            double clampedCount = Math.max(countNumber, 0.0);

            IJSArrayBuffer buffer = typedArray.getBuffer();
            if (!buffer.isShared()) {
                return JSNumber.of(0);
            }

            int count = Double.isInfinite(clampedCount)
                    ? Integer.MAX_VALUE
                    : (int) Math.min(clampedCount, Integer.MAX_VALUE);

            WaitList waitList = findWaitList(typedArray, index);
            if (waitList == null) {
                return JSNumber.of(0);
            }

            int notified = waitList.notifyWaiters(count);
            releaseWaitList(new WaitRegistration(waitList, null, AtomicOperation.requireAtomicArray(typedArray, index),
                    AtomicOperation.byteOffset(typedArray, index)));
            return JSNumber.of(notified);
        } catch (JSErrorException e) {
            return context.throwError(e);
        }
    }

    /**
     * Atomics.or(typedArray, index, value) ES2017 24.4.8 Atomically computes bitwise OR and returns the old value.
     */
    public JSValue or(JSContext context, JSValue thisArg, JSValue[] args) {
        return AtomicOperation.OR.apply(context, args);
    }

    /**
     * Atomics.pause() ES2024 Proposal Provides a hint to the runtime that it may be a good time to yield. Useful in
     * spin-wait loops.
     */
    public JSValue pause(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length > 0) {
            JSValue iterationNumber = args[0];
            if (!(iterationNumber instanceof JSUndefined)) {
                if (iterationNumber instanceof JSNumber jsNumber) {
                    double value = jsNumber.value();
                    if (!Double.isFinite(value) || value != Math.rint(value)) {
                        return context.throwTypeError("Atomics.pause argument must be undefined or an integer");
                    }
                } else {
                    return context.throwTypeError("Atomics.pause argument must be undefined or an integer");
                }
            }
        }
        // Java 9+ Thread.onSpinWait() provides a hint to the JVM that we're in a spin-wait loop
        Thread.onSpinWait();
        return JSUndefined.INSTANCE;
    }

    /**
     * Take a place in the wait list for one location, creating the list if needed.
     * <p>
     * Looking the list up and joining it are one operation from the caller's point of view: a list that was retired
     * between the two refuses the registration, and the loop then takes the successor that is actually in the lookup.
     * That is what makes a waiter reachable by {@code Atomics.notify} the moment it exists.
     *
     * @param typedArray
     *            the view
     * @param index
     *            the element index
     * @param condition
     *            whether to wait at all, which is asked under the list's lock (see {@link WaitList#registerIf})
     * @return the caller's registration, or {@code null} when the condition does not hold
     */
    WaitRegistration registerWaiter(JSTypedArray typedArray, long index, BooleanSupplier condition) {
        return registerWaiter(typedArray, index, condition, null);
    }

    private WaitRegistration registerWaiter(JSTypedArray typedArray, long index, BooleanSupplier condition,
            AsyncWait asyncWait) {
        byte[] block = AtomicOperation.requireAtomicArray(typedArray, index);
        int offset = AtomicOperation.byteOffset(typedArray, index);
        while (true) {
            Map<Integer, WaitList> byOffset = waitLists.computeIfAbsent(block, key -> new ConcurrentHashMap<>());
            WaitList waitList = byOffset.computeIfAbsent(offset, key -> new WaitList());
            WaitList.Waiter waiter = waitList.registerIf(condition, asyncWait);
            WaitRegistration registration = new WaitRegistration(waitList, waiter, block, offset);
            if (waiter != null) {
                return registration;
            }
            if (!waitList.isRetired()) {
                releaseWaitList(registration);
                return null;
            }
        }
    }

    /**
     * Drop a wait list once its last waiter has gone.
     * <p>
     * Emptiness, retirement and removal from the lookup happen under the wait list's own lock, so they are one step as
     * far as {@link #registerWaiter} is concerned. Testing emptiness and then removing as two steps left a window in
     * which an agent that had already looked the list up could join it after it stopped being reachable: a later
     * {@code Atomics.notify} would look in the map, find nothing or a fresh list, report zero, and leave that agent
     * blocked — forever, for a wait with no timeout.
     *
     * @param registration
     *            the registration returned by {@link #registerWaiter}
     */
    void releaseWaitList(WaitRegistration registration) {
        registration.waitList().retireIfEmpty(() -> {
            Map<Integer, WaitList> byOffset = waitLists.get(registration.block());
            if (byOffset != null) {
                byOffset.remove(registration.offset(), registration.waitList());
            }
        });
    }

    /**
     * Atomics.store(typedArray, index, value) ES2017 24.4.11 Atomically stores value at index and returns the value.
     */
    public JSValue store(JSContext context, JSValue thisArg, JSValue[] args) {
        return AtomicOperation.store(context, args);
    }

    /**
     * Atomics.sub(typedArray, index, value) ES2017 24.4.12 Atomically subtracts value from the element at index and
     * returns the old value.
     */
    public JSValue sub(JSContext context, JSValue thisArg, JSValue[] args) {
        return AtomicOperation.SUB.apply(context, args);
    }

    /**
     * Atomics.wait(typedArray, index, value, timeout) ES2017 24.4.13 Puts the agent to sleep until woken by notify or
     * timeout expires. Returns "ok" if woken by notify, "not-equal" if value doesn't match, or "timed-out" if timeout
     * expired.
     */
    public JSValue wait(JSContext context, JSValue thisArg, JSValue[] args) {
        return waitForValue(context, args, false);
    }

    /**
     * Start waiting without blocking.
     * <p>
     * The result and its promise exist before the wait can be seen, so nothing that fails afterwards leaves a waiter
     * behind that takes notifications.
     */
    private JSValue waitAsync(JSContext context, JSTypedArray typedArray, long index, BooleanSupplier isExpected,
            long timeoutNanos) {
        JSPromise promise = context.createJSPromise();
        JSObject result = createWaitAsyncResult(context, true, promise);
        AsyncWait wait = new AsyncWait(context, promise, this::forgetAsyncWait);
        WaitRegistration registration = registerWaiter(typedArray, index, isExpected, wait);
        if (registration == null) {
            return createWaitAsyncResult(context, false, new JSString("not-equal"));
        }
        wait.registration = registration;
        asyncWaits.add(wait);
        try {
            if (timeoutNanos != NO_TIMEOUT) {
                wait.timeout = timer.schedule(() -> endAsyncWait(wait, WaitList.Waiter.State.TIMED_OUT), timeoutNanos,
                        TimeUnit.NANOSECONDS);
            }
        } catch (RejectedExecutionException e) {
            // Closed: the check below ends the wait.
        }
        if (closed) {
            endAsyncWait(wait, WaitList.Waiter.State.TIMED_OUT);
        } else if (!registration.waitList().isWaiting(registration.waiter())) {
            // Another agent's notification came before the wait was recorded here.
            forgetAsyncWait(wait);
        }
        return result;
    }

    /**
     * Atomics.waitAsync(typedArray, index, value, timeout) ES2024 Proposal Async version of wait that returns a result
     * object with async property. Returns {async: false, value: "not-equal"} if value doesn't match, or {async: true,
     * value: Promise} if waiting.
     */
    public JSValue waitAsync(JSContext context, JSValue thisArg, JSValue[] args) {
        return waitForValue(context, args, true);
    }

    private JSValue waitForValue(JSContext context, JSValue[] args, boolean async) {
        // V8 has one name for both methods.
        JSTypedArray typedArray = AtomicOperation.requireWaitableArray(context, args, "Atomics.wait");
        if (typedArray == null) {
            return context.getPendingException();
        }

        try {
            if (!typedArray.getBuffer().isShared()) {
                return context.throwTypeError(JSCall.describeValue(typedArray) + " is not a shared typed array.");
            }

            long index = AtomicOperation.getAtomicIndex(context, typedArray, JSValue.argumentOrUndefined(args, 1),
                    true);
            boolean int32 = typedArray instanceof JSInt32Array;
            long expected = AtomicOperation.toAtomicOperand(context, typedArray.getBytesPerElement(),
                    JSValue.argumentOrUndefined(args, 2));
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            // Converting the timeout can run script that changes the element, so the element is read afterwards.
            // An agent that must not wait gets its error whatever the element is.
            long timeoutNanos = getAtomicsWaitTimeout(context, args, 3);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!async && !context.isWaitable()) {
                return context.throwTypeError("Atomics.wait cannot be called in this context");
            }

            byte[] bytes = AtomicOperation.requireAtomicArray(typedArray, index);
            int offset = AtomicOperation.byteOffset(typedArray, index);
            BooleanSupplier isExpected = () -> expected == (int32
                    ? ByteArrayAtomics.getVolatileInt(bytes, offset)
                    : ByteArrayAtomics.getVolatileLong(bytes, offset));
            if (timeoutNanos == 0) {
                JSString result = new JSString(isExpected.getAsBoolean() ? "timed-out" : "not-equal");
                return async ? createWaitAsyncResult(context, false, result) : result;
            }
            if (async) {
                return waitAsync(context, typedArray, index, isExpected, timeoutNanos);
            }
            WaitRegistration registration = registerWaiter(typedArray, index, isExpected);
            if (registration == null) {
                return new JSString("not-equal");
            }
            try {
                return new JSString(registration.waitList().await(registration.waiter(), timeoutNanos,
                        context.getVirtualMachine()::checkExecutionInterrupt));
            } finally {
                releaseWaitList(registration);
            }
        } catch (InterruptedException e) {
            // The host has interrupted the thread, which is no timeout: it wants the evaluation to end.
            Thread.currentThread().interrupt();
            throw new JSTerminationException("execution interrupted");
        } catch (JSErrorException e) {
            return context.throwError(e);
        }
    }

    /**
     * Atomics.xor(typedArray, index, value) ES2017 24.4.14 Atomically computes bitwise XOR and returns the old value.
     */
    public JSValue xor(JSContext context, JSValue thisArg, JSValue[] args) {
        return AtomicOperation.XOR.apply(context, args);
    }

    private static JSObject createWaitAsyncResult(JSContext context, boolean async, JSValue value) {
        JSObject result = context.createJSObject();
        result.createDataProperty(JSPropertyKey.ASYNC, JSBoolean.valueOf(async));
        result.createDataProperty(JSPropertyKey.VALUE, value);
        return result;
    }

    /**
     * The timeout in nanoseconds, or {@link #NO_TIMEOUT}. As in V8, a fraction of a nanosecond is dropped, so that a
     * shorter timeout is none at all, and one of more than 292 years never ends.
     */
    private static long getAtomicsWaitTimeout(JSContext context, JSValue[] args, int timeoutArgIndex) {
        double nanos = JSTypeConversions.toDouble(context, JSValue.argumentOrUndefined(args, timeoutArgIndex))
                * NANOS_PER_MILLISECOND;
        return Double.isNaN(nanos) || nanos >= Long.MAX_VALUE ? NO_TIMEOUT : (long) Math.max(nanos, 0);
    }

    /**
     * An {@code Atomics.waitAsync} in flight, owned by the context whose script started it.
     */
    private static final class AsyncWait {
        private final JSContext context;
        private final Consumer<AsyncWait> onSettled;
        private final JSPromise promise;
        private WaitRegistration registration;
        private volatile Future<?> timeout;

        private AsyncWait(JSContext context, JSPromise promise, Consumer<AsyncWait> onSettled) {
            this.context = context;
            this.promise = promise;
            this.onSettled = onSettled;
        }

        /**
         * EnqueueResolveInAgentJob: a job on the context's own thread settles the promise, never the agent that
         * notifies. Enqueueing is the one cross-thread operation the engine supports, so the promise needs no lock of
         * its own.
         */
        private void settle(String result) {
            context.enqueueMicrotask(() -> promise.fulfill(new JSString(result)));
            onSettled.accept(this);
        }
    }

    /**
     * The agents waiting on one {@code SharedArrayBuffer} location.
     * <p>
     * Each wait is its own queued node, so {@code Atomics.notify} ends exactly the waits it selected, oldest first. A
     * count of notifications that any waiter could spend would let one that arrives after the notification take it from
     * the agent that it was meant for. A blocked agent waits for the {@link Condition} of its node; the node of an
     * {@code Atomics.waitAsync} has the promise to settle instead.
     */
    static final class WaitList {
        /**
         * The longest that a blocked agent goes without asking whether the host wants the evaluation to stop. The host
         * has no way to wake the thread, so this bounds how late an interrupt or a deadline is noticed.
         */
        private static final long INTERRUPT_POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(10);
        private final Lock lock = new ReentrantLock();
        private boolean retired;
        private final Set<Waiter> waiters = new LinkedHashSet<>();

        /**
         * Leave the queue without a result. A notification that has just come in goes to the next waiter: the agent
         * that sent it counts on having woken one that goes on.
         */
        private void abandon(Waiter waiter) {
            lock.lock();
            try {
                waiters.remove(waiter);
                if (waiter.state == Waiter.State.NOTIFIED) {
                    notifyWaiters(1);
                }
            } finally {
                lock.unlock();
            }
        }

        /**
         * Block on a node until it is notified, cancelled, or the timeout expires.
         *
         * @param waiter
         *            the node from {@link #registerIf}
         * @param timeoutNanos
         *            the timeout, or {@link #NO_TIMEOUT}
         * @param interruptCheck
         *            called again and again while the agent is blocked, without the lock; what it throws ends the wait
         * @return {@code "ok"} or {@code "timed-out"}
         * @throws InterruptedException
         *             if the waiting thread is interrupted
         */
        String await(Waiter waiter, long timeoutNanos, Runnable interruptCheck) throws InterruptedException {
            long startNanos = System.nanoTime();
            boolean completed = false;
            try {
                while (true) {
                    lock.lock();
                    try {
                        long remainingNanos = timeoutNanos == NO_TIMEOUT
                                ? INTERRUPT_POLL_NANOS
                                : timeoutNanos - (System.nanoTime() - startNanos);
                        if (waiter.state == Waiter.State.WAITING && remainingNanos <= 0) {
                            waiter.state = Waiter.State.TIMED_OUT;
                        }
                        if (waiter.state != Waiter.State.WAITING) {
                            waiters.remove(waiter);
                            completed = true;
                            return waiter.state == Waiter.State.NOTIFIED ? "ok" : "timed-out";
                        }
                        waiter.condition.awaitNanos(Math.min(remainingNanos, INTERRUPT_POLL_NANOS));
                        if (waiter.state != Waiter.State.WAITING) {
                            continue;
                        }
                    } finally {
                        lock.unlock();
                    }
                    interruptCheck.run();
                }
            } finally {
                if (!completed) {
                    abandon(waiter);
                }
            }
        }

        /**
         * Wake a node without notifying it, so its wait ends as a timeout.
         *
         * @param waiter
         *            the node to cancel
         */
        void cancel(Waiter waiter) {
            end(waiter, Waiter.State.CANCELLED);
        }

        /**
         * End a wait that nothing has notified.
         *
         * @param waiter
         *            the node
         * @param state
         *            why it ends
         * @return false when it had ended already
         */
        private boolean end(Waiter waiter, Waiter.State state) {
            lock.lock();
            try {
                boolean waiting = waiter.state == Waiter.State.WAITING;
                if (waiting) {
                    waiter.state = state;
                    waiter.wake();
                }
                waiters.remove(waiter);
                return waiting;
            } finally {
                lock.unlock();
            }
        }

        /** Whether this list has left the lookup, so that no notification can reach a waiter in it. */
        boolean isRetired() {
            lock.lock();
            try {
                return retired;
            } finally {
                lock.unlock();
            }
        }

        private boolean isWaiting(Waiter waiter) {
            lock.lock();
            try {
                return waiter.state == Waiter.State.WAITING;
            } finally {
                lock.unlock();
            }
        }

        /**
         * Wake the given number of waiters, oldest first.
         *
         * @param count
         *            how many to wake
         * @return how many were woken
         */
        int notifyWaiters(int count) {
            lock.lock();
            try {
                int notified = 0;
                Iterator<Waiter> iterator = waiters.iterator();
                while (notified < count && iterator.hasNext()) {
                    Waiter waiter = iterator.next();
                    if (waiter.state == Waiter.State.WAITING) {
                        waiter.state = Waiter.State.NOTIFIED;
                        waiter.wake();
                        notified++;
                        if (waiter.asyncWait != null) {
                            // Nobody comes back for this node; a blocked agent takes its own out.
                            iterator.remove();
                        }
                    }
                }
                return notified;
            } finally {
                lock.unlock();
            }
        }

        /**
         * Join the queue if a condition holds, unless this list has already been retired from the lookup.
         * <p>
         * The condition compares the element with the value the agent expects, and asking it under the lock is the
         * critical section of ECMAScript's DoWait. An agent that stores another value and then notifies has either
         * stored it before the comparison, or its notification waits for the lock and finds the waiter. Between a
         * comparison without the lock and the registration, the notification would reach nobody.
         *
         * @param condition
         *            whether to wait
         * @return the caller's node, or {@code null} when the condition does not hold or the list is
         *         {@linkplain #isRetired retired} and the caller must take the one that replaced it
         */
        Waiter registerIf(BooleanSupplier condition) {
            return registerIf(condition, null);
        }

        private Waiter registerIf(BooleanSupplier condition, AsyncWait asyncWait) {
            lock.lock();
            try {
                if (retired || !condition.getAsBoolean()) {
                    return null;
                }
                Waiter waiter = new Waiter(asyncWait == null ? lock.newCondition() : null, asyncWait);
                waiters.add(waiter);
                return waiter;
            } finally {
                lock.unlock();
            }
        }

        /**
         * Retire this list and remove it from the lookup, but only while it is still empty.
         * <p>
         * The removal runs under this list's lock so that retirement and unreachability are one step: a registration
         * that arrives in between blocks on the lock and is then refused, rather than joining a list nothing can find
         * any more.
         *
         * @param removeFromLookup
         *            removes this list from the wait-list map
         */
        void retireIfEmpty(Runnable removeFromLookup) {
            lock.lock();
            try {
                if (retired || !waiters.isEmpty()) {
                    return;
                }
                retired = true;
                removeFromLookup.run();
            } finally {
                lock.unlock();
            }
        }

        /**
         * How many agents are registered to wait here. A registered waiter cannot miss a notification, so once this
         * counts it, a notify reaches it.
         *
         * @return the number of waiters
         */
        int size() {
            lock.lock();
            try {
                return waiters.size();
            } finally {
                lock.unlock();
            }
        }

        /**
         * One agent's place in the queue.
         */
        static final class Waiter {
            private final AsyncWait asyncWait;
            private final Condition condition;
            private State state = State.WAITING;

            private Waiter(Condition condition, AsyncWait asyncWait) {
                this.condition = condition;
                this.asyncWait = asyncWait;
            }

            /** Let the agent know that the state has changed. The caller holds the lock of the list. */
            private void wake() {
                if (asyncWait == null) {
                    condition.signal();
                } else if (state != State.CANCELLED) {
                    asyncWait.settle(state == State.NOTIFIED ? "ok" : "timed-out");
                }
            }

            private enum State {
                CANCELLED,
                NOTIFIED,
                TIMED_OUT,
                WAITING
            }
        }
    }

    /**
     * One agent's place in a wait list, together with what it takes to drop that list again.
     *
     * @param waitList
     *            the list the waiter joined
     * @param waiter
     *            the waiter's node
     * @param block
     *            the data block the list belongs to
     * @param offset
     *            the byte offset within that block
     */
    record WaitRegistration(WaitList waitList, WaitList.Waiter waiter, byte[] block, int offset) {
    }
}
