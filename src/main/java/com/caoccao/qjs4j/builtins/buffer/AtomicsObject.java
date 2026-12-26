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
import com.caoccao.qjs4j.utils.ByteArrayAtomics;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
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
    /**
     * How long {@link #close()} waits for the {@code waitAsync} executor to stop.
     */
    private static final long WAIT_EXECUTOR_SHUTDOWN_TIMEOUT_MS = 5_000L;
    /**
     * In-flight {@code Atomics.waitAsync} operations, grouped by the runtime that started them, so closing a runtime
     * can end its own waits and no others. The map holds runtimes weakly: a shared {@code AtomicsObject} outlives any
     * one member of its agent cluster.
     */
    private final Map<JSRuntime, Set<AsyncWaitRegistration>> asyncWaits = Collections
            .synchronizedMap(new WeakHashMap<>());
    // Atomic access to the backing byte[] goes through ByteArrayAtomics, which keeps the lock-free
    // VarHandle path where the JDK offers it and falls back to a striped lock where it does not.
    // Calling byteArrayViewVarHandle directly from here would break every 16-, 32- and 64-bit
    // Atomics operation on JDK 25, where those view handles support no atomic mode.
    // Shared thread pool for Atomics.waitAsync() — reuses threads instead of creating one per call.
    // Cached pool: idle threads are terminated after 60s, new threads created on demand.
    private final ExecutorService waitAsyncExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "qjs4j-atomics-waitAsync");
        t.setDaemon(true);
        return t;
    });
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
     * End every {@code Atomics.waitAsync} a runtime started, without touching any other runtime's.
     * <p>
     * Called from {@link JSRuntime#close()}. A cancelled wait settles as {@code "timed-out"} if its promise is still
     * worth settling, and is dropped otherwise, so an infinite wait does not pin a daemon thread, a promise and a
     * closed context for the life of the process.
     *
     * @param runtime
     *            the closing runtime
     * @return how many waits were cancelled
     */
    public int cancelAsyncWaits(JSRuntime runtime) {
        Set<AsyncWaitRegistration> registrations = asyncWaits.remove(runtime);
        if (registrations == null) {
            return 0;
        }
        List<AsyncWaitRegistration> snapshot;
        synchronized (registrations) {
            snapshot = new ArrayList<>(registrations);
        }
        for (AsyncWaitRegistration registration : snapshot) {
            registration.cancel();
        }
        return snapshot.size();
    }

    /**
     * Release this object's own resources: cancel every wait it is holding and stop its executor.
     * <p>
     * Deliberately <em>not</em> called by {@link JSRuntime#close()}, which cancels only its own waits: an
     * {@code AtomicsObject} can be shared by a whole agent cluster through
     * {@link JSRuntimeOptions#setAtomicsObject(AtomicsObject)}, so the first runtime to close is not entitled to shut
     * it down. An embedder that owns one exclusively calls this.
     */
    @Override
    public void close() {
        List<Set<AsyncWaitRegistration>> allRegistrations;
        synchronized (asyncWaits) {
            allRegistrations = new ArrayList<>(asyncWaits.values());
            asyncWaits.clear();
        }
        for (Set<AsyncWaitRegistration> registrations : allRegistrations) {
            List<AsyncWaitRegistration> snapshot;
            synchronized (registrations) {
                snapshot = new ArrayList<>(registrations);
            }
            for (AsyncWaitRegistration registration : snapshot) {
                registration.cancel();
            }
        }
        waitAsyncExecutor.shutdownNow();
        // Every waiter has been cancelled, so the tasks unwind immediately; waiting makes close a
        // point after which the object holds no thread, rather than a request that it stop soon.
        try {
            if (!waitAsyncExecutor.awaitTermination(WAIT_EXECUTOR_SHUTDOWN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                // The threads are daemons, so a wait that will not unwind cannot outlive the JVM.
                Logger.getLogger(AtomicsObject.class.getName()).log(Level.WARNING,
                        "Atomics waitAsync executor did not stop within " + WAIT_EXECUTOR_SHUTDOWN_TIMEOUT_MS + " ms");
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

    private JSValue enqueueWait(JSContext context, WaitRegistration waitRegistration, long timeoutMillis) {
        JSPromise promise = context.createJSPromise();
        JSObject result = context.createJSObject();
        result.set(JSPropertyKey.ASYNC, JSBoolean.TRUE);
        result.set(JSPropertyKey.VALUE, promise);
        JSRuntime owningRuntime = context.getRuntime();
        AsyncWaitRegistration registration = new AsyncWaitRegistration(waitRegistration.waitList(),
                waitRegistration.waiter());
        Set<AsyncWaitRegistration> registrations = asyncWaits.computeIfAbsent(owningRuntime,
                key -> Collections.synchronizedSet(new LinkedHashSet<>()));
        registrations.add(registration);
        try {
            waitAsyncExecutor.execute(() -> {
                String waitResult;
                try {
                    waitResult = waitRegistration.waitList().await(waitRegistration.waiter(), timeoutMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    waitResult = "timed-out";
                } finally {
                    registrations.remove(registration);
                    releaseWaitList(waitRegistration);
                }
                // A wait cancelled because its runtime closed must not touch that runtime's
                // promise: the context it belongs to is gone.
                if (!registration.isCancelled()) {
                    // EnqueueResolveInAgentJob: the promise is settled by a job on the context's own
                    // thread, never here. Enqueueing is the one cross-thread operation the engine
                    // supports, so the promise needs no lock of its own.
                    // Closing the context clears its queue, so a job enqueued for a closing runtime
                    // is dropped rather than run.
                    String settledResult = waitResult;
                    context.enqueueMicrotask(() -> promise.fulfill(new JSString(settledResult)));
                }
            });
        } catch (RejectedExecutionException e) {
            registrations.remove(registration);
            waitRegistration.waitList().cancel(waitRegistration.waiter());
            releaseWaitList(waitRegistration);
            promise.fulfill(new JSString("timed-out"));
        }
        return result;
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

    /**
     * How many {@code Atomics.waitAsync} operations a runtime still has in flight.
     *
     * @param runtime
     *            the runtime
     * @return the count
     */
    public int getPendingAsyncWaitCount(JSRuntime runtime) {
        Set<AsyncWaitRegistration> registrations = asyncWaits.get(runtime);
        if (registrations == null) {
            return 0;
        }
        synchronized (registrations) {
            return registrations.size();
        }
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
     * Whether the {@code waitAsync} executor has stopped.
     *
     * @return true when no wait thread remains
     */
    public boolean isWaitExecutorTerminated() {
        return waitAsyncExecutor.isTerminated();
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
        if (!(JSValue.argumentOrUndefined(args, 0) instanceof JSTypedArray typedArray)) {
            return context.throwTypeError("Atomics.notify requires a TypedArray");
        }

        if (!typedArray.isAtomicsWriteable()) {
            return context.throwTypeError(typedArray.getObjectTag() + " is not an int32 or BigInt64 typed array.");
        }
        try {
            long index = AtomicOperation.getAtomicIndex(context, typedArray, JSValue.argumentOrUndefined(args, 1));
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
                        return context.throwTypeError("not an integral number");
                    }
                } else {
                    return context.throwTypeError("not an integral number");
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
        byte[] block = AtomicOperation.requireAtomicArray(typedArray, index);
        int offset = AtomicOperation.byteOffset(typedArray, index);
        while (true) {
            Map<Integer, WaitList> byOffset = waitLists.computeIfAbsent(block, key -> new ConcurrentHashMap<>());
            WaitList waitList = byOffset.computeIfAbsent(offset, key -> new WaitList());
            WaitList.Waiter waiter = waitList.registerIf(condition);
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
     * Atomics.waitAsync(typedArray, index, value, timeout) ES2024 Proposal Async version of wait that returns a result
     * object with async property. Returns {async: false, value: "not-equal"} if value doesn't match, or {async: true,
     * value: Promise} if waiting.
     */
    public JSValue waitAsync(JSContext context, JSValue thisArg, JSValue[] args) {
        return waitForValue(context, args, true);
    }

    private JSValue waitForValue(JSContext context, JSValue[] args, boolean async) {
        String method = async ? "Atomics.waitAsync" : "Atomics.wait";
        if (!(JSValue.argumentOrUndefined(args, 0) instanceof JSTypedArray typedArray)) {
            return context.throwTypeError(method + " requires a TypedArray");
        }

        try {
            if (!(typedArray instanceof JSInt32Array) && !(typedArray instanceof JSBigInt64Array)) {
                return context.throwTypeError(method + " only works on Int32Array or BigInt64Array");
            }
            if (!typedArray.getBuffer().isShared()) {
                return context.throwTypeError(method + " requires a SharedArrayBuffer");
            }

            long index = AtomicOperation.getAtomicIndex(context, typedArray, JSValue.argumentOrUndefined(args, 1));
            boolean int32 = typedArray instanceof JSInt32Array;
            long expected = AtomicOperation.toAtomicOperand(context, typedArray.getBytesPerElement(),
                    JSValue.argumentOrUndefined(args, 2));
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            // Converting the timeout can run script that changes the element, so the element is read afterwards.
            // An agent that must not wait gets its error whatever the element is.
            double timeoutDouble = getAtomicsWaitTimeout(context, args, 3);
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
            WaitRegistration registration = timeoutDouble > 0 ? registerWaiter(typedArray, index, isExpected) : null;
            if (registration == null) {
                String result = timeoutDouble > 0 || !isExpected.getAsBoolean() ? "not-equal" : "timed-out";
                return async ? createWaitAsyncSyncResult(context, result) : new JSString(result);
            }

            long timeout = Double.isInfinite(timeoutDouble) ? -1L : (long) timeoutDouble;
            if (async) {
                return enqueueWait(context, registration, timeout);
            }
            String result;
            try {
                result = registration.waitList().await(registration.waiter(), timeout);
            } finally {
                releaseWaitList(registration);
            }
            return new JSString(result);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new JSString("timed-out");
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

    private static JSObject createWaitAsyncSyncResult(JSContext context, String value) {
        JSObject result = context.createJSObject();
        result.set(JSPropertyKey.ASYNC, JSBoolean.FALSE);
        result.set(JSPropertyKey.VALUE, new JSString(value));
        return result;
    }

    private static double getAtomicsWaitTimeout(JSContext context, JSValue[] args, int timeoutArgIndex) {
        JSValue timeoutValue = args.length > timeoutArgIndex ? args[timeoutArgIndex] : JSUndefined.INSTANCE;
        double timeoutNumber = JSTypeConversions.toDouble(context, timeoutValue);
        if (Double.isNaN(timeoutNumber)) {
            return Double.POSITIVE_INFINITY;
        }
        return Math.max(timeoutNumber, 0.0);
    }

    /**
     * An {@code Atomics.waitAsync} in flight, owned by the runtime whose script started it.
     * <p>
     * Registration is what lets {@link #cancelAsyncWaits(JSRuntime)} end an unbounded wait when its runtime closes.
     * Without it, {@code Atomics.waitAsync(i, 0, 0)} with no timeout held a daemon thread, a promise and that promise's
     * context for the life of the JVM, and closing the runtime changed nothing.
     */
    private static final class AsyncWaitRegistration {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final WaitList.Waiter waiter;
        private final WaitList waitList;

        private AsyncWaitRegistration(WaitList waitList, WaitList.Waiter waiter) {
            this.waitList = waitList;
            this.waiter = waiter;
        }

        private void cancel() {
            if (cancelled.compareAndSet(false, true)) {
                waitList.cancel(waiter);
            }
        }

        private boolean isCancelled() {
            return cancelled.get();
        }
    }

    /**
     * The agents waiting on one {@code SharedArrayBuffer} location.
     * <p>
     * Each wait is its own queued node with its own {@link Condition}, so {@code Atomics.notify} wakes exactly the
     * waiters it selected. The previous design counted notifications in a shared {@code pendingSignals} field, which
     * made a notification a token any waiter could spend: after {@code notifyWaiters} signalled an existing waiter and
     * released the lock, a waiter that arrived in between could take the lock first, see the token, consume it and
     * return {@code "ok"} — leaving the agent the notification was actually meant for still blocked.
     */
    static final class WaitList {
        private final Lock lock = new ReentrantLock();
        private boolean retired;
        private final List<Waiter> waiters = new ArrayList<>();

        /**
         * Block on a node until it is notified, cancelled, or the timeout expires.
         *
         * @param waiter
         *            the node from {@link #register()}
         * @param timeoutMs
         *            the timeout, or a negative value to wait forever
         * @return {@code "ok"} or {@code "timed-out"}
         * @throws InterruptedException
         *             if the waiting thread is interrupted
         */
        String await(Waiter waiter, long timeoutMs) throws InterruptedException {
            lock.lock();
            try {
                if (timeoutMs < 0) {
                    while (waiter.state == Waiter.State.WAITING) {
                        waiter.condition.await();
                    }
                } else {
                    long remainingNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMs);
                    while (waiter.state == Waiter.State.WAITING) {
                        if (remainingNanos <= 0) {
                            break;
                        }
                        remainingNanos = waiter.condition.awaitNanos(remainingNanos);
                    }
                }
                return waiter.state == Waiter.State.NOTIFIED ? "ok" : "timed-out";
            } finally {
                waiters.remove(waiter);
                lock.unlock();
            }
        }

        /**
         * Wake a node without notifying it, so its wait ends as a timeout. Used when the owning runtime closes.
         *
         * @param waiter
         *            the node to cancel
         */
        void cancel(Waiter waiter) {
            lock.lock();
            try {
                if (waiter.state == Waiter.State.WAITING) {
                    waiter.state = Waiter.State.CANCELLED;
                    waiter.condition.signal();
                }
                waiters.remove(waiter);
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
                for (Waiter waiter : waiters) {
                    if (notified >= count) {
                        break;
                    }
                    if (waiter.state == Waiter.State.WAITING) {
                        waiter.state = Waiter.State.NOTIFIED;
                        waiter.condition.signal();
                        notified++;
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
            lock.lock();
            try {
                if (retired || !condition.getAsBoolean()) {
                    return null;
                }
                Waiter waiter = new Waiter(lock.newCondition());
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
            private final Condition condition;
            private State state = State.WAITING;

            private Waiter(Condition condition) {
                this.condition = condition;
            }

            private enum State {
                CANCELLED,
                NOTIFIED,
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
