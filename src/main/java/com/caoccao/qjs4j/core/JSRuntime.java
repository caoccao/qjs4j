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

import com.caoccao.qjs4j.builtins.buffer.AtomicsObject;
import com.caoccao.qjs4j.core.collection.JSWeakEntryTable;

import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Represents a JavaScript runtime environment. Based on QuickJS JSRuntime structure.
 * <p>
 * The runtime creates contexts and holds what they share: the registry of {@code Symbol.for}, the options and limits,
 * the agents and waits of {@code Atomics}, and a queue of host jobs. Unlike in QuickJS, there is no table of atoms;
 * strings and property keys are ordinary Java objects. Each context has a global object, a cache of modules, a call
 * stack and a queue of microtasks of its own.
 * <h2>Jobs</h2> There are two kinds of queues, and draining one of them leaves the other alone.
 * <ul>
 * <li>The reactions of promises and {@code queueMicrotask} go to the queue of their context.
 * {@link JSContext#eval(String)} drains it before it returns, {@link JSContext#processMicrotasks()} at any other
 * time.</li>
 * <li>Jobs of the host, which only {@link #enqueueJob(Job)} adds, go to the queue of the runtime. {@link #runJobs()}
 * drains it.</li>
 * </ul>
 * So a host that settles a promise outside of an evaluation has to run the reactions itself:
 *
 * <pre>{@code
 * try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
 *     JSPromise promise = context.createJSPromise();
 *     context.getGlobalObject().set("answer", promise);
 *     context.eval("answer.then((value) => { globalThis.result = value; });");
 *     promise.fulfill(JSNumber.of(42));
 *     context.processMicrotasks();
 *     context.eval("result"); // 42
 * }
 * }</pre>
 *
 * <h2>Threading</h2> <strong>A {@link JSContext} is confined to one thread.</strong> {@code JSContext},
 * {@code JSObject}, {@code JSArray}, {@code VirtualMachine} and {@code JSShape} have no synchronisation at all, and
 * {@code JSShape} in particular carries a mutable single-entry lookup memo that concurrent readers would tear.
 * Evaluating on two threads against one context — or against two contexts that share values — is undefined behaviour.
 * <p>
 * Only three things on a {@code JSRuntime} are safe to touch from another thread:
 * <ul>
 * <li>{@link #requestInterrupt()} and {@link #clearInterrupt()}, which is the supported way to stop a running
 * evaluation;</li>
 * <li>the global symbol registry ({@link #getOrCreateGlobalSymbol(String)}, {@link #getGlobalSymbolKey(JSSymbol)}),
 * which is synchronised;</li>
 * <li>enqueueing work — {@link #enqueueJob(Job)} and {@code JSContext.enqueueMicrotask}, which some host integrations
 * (for example {@code Atomics.waitAsync}) call from helper threads. Enqueueing is safe; <em>draining</em> the queue
 * must happen on the owning thread.</li>
 * </ul>
 * The collections here are concurrent so those three paths are sound. That is the whole extent of the guarantee: it
 * does not make the engine thread-safe.
 */
public final class JSRuntime implements AutoCloseable {
    /**
     * The {@link AtomicsObject} this runtime's contexts coordinate through, fixed at construction.
     * <p>
     * A snapshot rather than a look-up through {@link #options}, because the options object is mutable and shared:
     * reading it again at shutdown could close an instance this runtime never used while leaking the one it did, and
     * two contexts of one runtime created either side of a mutation would have stopped coordinating with each other.
     */
    private final AtomicsObject atomicsObject;
    /**
     * Terminal: once set, the runtime refuses every operation that would create or accept new work.
     */
    private final AtomicBoolean closed = new AtomicBoolean();
    private final List<JSContext> contexts;
    /**
     * The realm whose code is running: written on the evaluating thread when bytecode of a realm starts running, a
     * native function of another realm is called and a context drains its microtasks, and read by proxy traps and
     * getters, which run without being told which realm called them. Declared volatile so a reader never observes a
     * stale context.
     */
    private volatile JSContext currentExecutingContext;
    private final Map<String, JSSymbol> globalSymbolRegistry;
    private final Map<JSSymbol, String> globalSymbolReverseRegistry;
    /**
     * Set from any thread by {@link #requestInterrupt()} and polled by the interpreter loop.
     */
    private volatile boolean interruptRequested;
    private final Queue<Job> jobQueue;
    /**
     * Serialises admission against shutdown.
     * <p>
     * Setting {@link #closed} and clearing what the runtime owns were two independent steps, so a producer that had
     * already passed the closed check could be suspended, let {@code close()} clear the queue, and then deposit its job
     * into a runtime that had finished letting go of it. The registry had the same window, because it tested
     * {@code closed} outside its own monitor. Every accepted mutation now happens under this lock, and {@code close()}
     * clears under it — after sealing intake, so a producer either gets in before the clear or is refused.
     */
    private final Object lifecycleLock = new Object();
    private final JSMemoryAccounting memoryAccounting;
    private final JSRuntimeOptions options;
    /**
     * Whether {@link #close()} is responsible for closing the runtime's {@link AtomicsObject}.
     */
    private final boolean ownsAtomicsObject;
    private PendingEvaluation pendingEvaluation;
    /**
     * The weak collections this runtime's keys have outlived.
     * <p>
     * A {@code WeakMap}/{@code WeakSet} entry lives on its key and holds its value strongly, so a collection that dies
     * while its keys live has to be noticed somewhere or the value is retained for as long as the key is. Each entry is
     * a weak reference registered here, and the weak collection operations — and {@link #gc()} — drain the queue on the
     * calling thread. Owning the queue rather than sharing a process-wide {@code Cleaner} keeps reclamation on the
     * thread that is using the engine, which is the only thread allowed to touch anything reachable from a
     * {@link JSContext}.
     */
    private final JSWeakEntryTable.OwnerQueue weakCollectionOwners = new JSWeakEntryTable.OwnerQueue();

    /**
     * Create a new runtime with default options.
     */
    public JSRuntime() {
        this(new JSRuntimeOptions());
    }

    /**
     * Create a new runtime with custom options.
     * <p>
     * When {@link JSRuntimeOptions#setAtomicsObject(AtomicsObject)} injected a shared instance, this runtime uses it
     * and never closes it — that is how the members of an agent cluster coordinate through
     * {@code Atomics.wait}/{@code notify}. Otherwise this runtime constructs its own and closes it on shutdown, so
     * handing one options object to several runtimes gives each of them an executor of its own rather than one they all
     * take turns shutting down.
     *
     * @param options
     *            the configuration to snapshot
     */
    public JSRuntime(JSRuntimeOptions options) {
        this.contexts = Collections.synchronizedList(new ArrayList<>());
        this.jobQueue = new ConcurrentLinkedQueue<>();
        this.globalSymbolRegistry = new HashMap<>();
        this.globalSymbolReverseRegistry = new HashMap<>();
        this.options = options;
        this.memoryAccounting = new JSMemoryAccounting(options.getMaxDataBlockBytes());
        // An AtomicsObject this runtime made belongs to it alone, and its waitAsync executor is a
        // resource nothing else will release; one the embedder injected is an agent cluster's
        // shared object, and shutting it down here would break the other members.
        AtomicsObject injectedAtomicsObject = options.getAtomicsObject();
        this.ownsAtomicsObject = injectedAtomicsObject == null;
        this.atomicsObject = ownsAtomicsObject ? new AtomicsObject() : injectedAtomicsObject;
    }

    /**
     * Clear a pending interrupt request so evaluation can resume.
     */
    public void clearInterrupt() {
        this.interruptRequested = false;
    }

    /**
     * Close the runtime. Terminal and idempotent.
     * <p>
     * Closing is not advisory. Shutdown is an ownership boundary — {@link #createContext()}, {@link #enqueueJob(Job)}
     * and {@link #getOrCreateGlobalSymbol(String)} refuse afterwards, and everything the runtime owns is released — so
     * after {@code close()} an embedder cannot create a context and evaluate in it, enqueue jobs or drain them, and the
     * global symbol registries do not keep whatever they held.
     * <p>
     * Asynchronous producers are stopped before the queues are cleared, so nothing can be deposited into a runtime that
     * has already let go of it: {@code Atomics.waitAsync} operations this runtime started are cancelled, which also
     * releases the promises and contexts an unbounded wait would otherwise have pinned for the life of the process.
     * Waits belonging to other runtimes in the same agent cluster are untouched.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        // Intake is sealed by the line above; from here nothing new is admitted. Stop asynchronous
        // producers before clearing anything they could still write to.
        if (atomicsObject != null) {
            if (ownsAtomicsObject) {
                // Nothing else shares this one, so its waitAsync executor goes with the runtime
                // rather than keeping a daemon thread alive for the cached pool's idle timeout.
                atomicsObject.close();
            } else {
                atomicsObject.cancelAsyncWaits(this);
            }
        }
        List<JSContext> contextSnapshot;
        synchronized (lifecycleLock) {
            // A producer that passed the closed check holds this lock, so its job lands before the
            // clear rather than after it. Only the fast clears happen here.
            jobQueue.clear();
            globalSymbolRegistry.clear();
            globalSymbolReverseRegistry.clear();
            contextSnapshot = getContextSnapshot();
            contexts.clear();
        }
        // Context teardown is slow and reaches back into the runtime, so it stays outside the lock.
        for (JSContext context : contextSnapshot) {
            if (context != null) {
                context.close();
            }
        }
        currentExecutingContext = null;
        gc();
    }

    /**
     * Create a new execution context.
     *
     * @return the new context
     * @throws IllegalStateException
     *             when the runtime is closed
     */
    public JSContext createContext() {
        synchronized (lifecycleLock) {
            requireOpen();
            JSContext context = new JSContext(this);
            contexts.add(context);
            return context;
        }
    }

    /**
     * Remove a context from this runtime.
     */
    public void destroyContext(JSContext context) {
        contexts.remove(context);
    }

    /**
     * Enqueue a host job to run on the next {@link #runJobs()} drain.
     * <p>
     * This is the embedder's entry point for scheduling work alongside the engine's own promise reactions. It is
     * <em>not</em> where those reactions live: promise reactions and {@code queueMicrotask} go to the owning context's
     * microtask queue, which {@link #runJobs()} deliberately does <strong>not</strong> drain. Settling promises
     * requires {@link JSContext#processMicrotasks()} on the context that owns them.
     *
     * @param job
     *            the job to enqueue; {@code null} is ignored
     * @throws IllegalStateException
     *             when the runtime is closed
     */
    public void enqueueJob(Job job) {
        synchronized (lifecycleLock) {
            requireOpen();
            if (job != null) {
                jobQueue.offer(job);
            }
        }
    }

    /**
     * Poll every context's finalization registries.
     * <p>
     * This does <strong>not</strong> ask the JVM to collect, despite the name — it drains {@code FinalizationRegistry}
     * callbacks for objects the JVM has <em>already</em> collected, which is all an engine can usefully do. Deciding
     * when to collect belongs to the embedder: call {@link System#gc()} yourself if you want that, then call this to
     * drain the callbacks it makes eligible.
     * <p>
     * Calling {@code System.gc()} here would be wrong: {@link #close()} calls this method, so an embedder that creates
     * a runtime per unit of work would pay a full JVM collection every time.
     */
    public void gc() {
        releaseDeadWeakCollectionEntries();
        List<JSContext> contextSnapshot = getContextSnapshot();
        for (JSContext context : contextSnapshot) {
            if (context != null) {
                context.pollFinalizationRegistries();
            }
        }
    }

    /**
     * The {@link AtomicsObject} this runtime's contexts coordinate through.
     * <p>
     * Fixed when the runtime was constructed: either the instance the embedder injected, or one this runtime made and
     * will close. Mutating the options object afterwards does not change it.
     *
     * @return this runtime's instance, never null
     */
    public AtomicsObject getAtomicsObject() {
        return atomicsObject;
    }

    /**
     * Get all contexts in this runtime.
     */
    public List<JSContext> getContexts() {
        return getContextSnapshot();
    }

    private List<JSContext> getContextSnapshot() {
        synchronized (contexts) {
            return new ArrayList<>(contexts);
        }
    }

    /**
     * The realm whose code is running.
     *
     * @return the context, or null when no code of this runtime is running
     */
    public JSContext getCurrentExecutingContext() {
        return currentExecutingContext;
    }

    /**
     * Get the key for a runtime-global symbol, or null if the symbol is not in the runtime registry.
     */
    public String getGlobalSymbolKey(JSSymbol symbol) {
        synchronized (lifecycleLock) {
            return globalSymbolReverseRegistry.get(symbol);
        }
    }

    /**
     * Accounting for the binary data blocks guest code sizes directly.
     * <p>
     * This is what makes {@link JSRuntimeOptions#setMaxDataBlockBytes(long)} an enforced limit rather than a stored
     * number. See {@link JSMemoryAccounting} for exactly what it does and does not bound.
     *
     * @return this runtime's accounting, never {@code null}
     */
    public JSMemoryAccounting getMemoryAccounting() {
        return memoryAccounting;
    }

    /**
     * Get runtime options.
     */
    public JSRuntimeOptions getOptions() {
        return options;
    }

    /**
     * Get or create a runtime-global symbol by key.
     */
    public JSSymbol getOrCreateGlobalSymbol(String key) {
        synchronized (lifecycleLock) {
            requireOpen();
            JSSymbol existing = globalSymbolRegistry.get(key);
            if (existing != null) {
                return existing;
            }
            JSSymbol symbol = new JSSymbol(key, true);
            globalSymbolRegistry.put(key, symbol);
            globalSymbolReverseRegistry.put(symbol, key);
            return symbol;
        }
    }

    /**
     * The evaluation that the running code belongs to.
     *
     * @return the evaluation, or null for code that belongs to none, or to one that is complete
     */
    public PendingEvaluation getPendingEvaluation() {
        PendingEvaluation evaluation = pendingEvaluation;
        return evaluation != null && evaluation.isPending() ? evaluation : null;
    }

    /**
     * Check whether any host job is pending on this runtime.
     * <p>
     * This covers the host queue only. Promise reactions and {@code queueMicrotask} live on the owning
     * {@link JSContext}'s microtask queue — ask {@code context.getMicrotaskQueue().hasPendingMicrotasks()} for those.
     *
     * @return true when a host job enqueued with {@link #enqueueJob(Job)} is waiting
     */
    public boolean hasPendingJobs() {
        return !jobQueue.isEmpty();
    }

    /**
     * Whether {@link #close()} has run.
     *
     * @return true when the runtime is closed
     */
    public boolean isClosed() {
        return closed.get();
    }

    /**
     * Clear the values of weak-collection entries whose collection has been collected.
     * <p>
     * Cheap when there is nothing to do: an empty queue poll and no allocation.
     */
    public void releaseDeadWeakCollectionEntries() {
        weakCollectionOwners.releaseDeadEntries();
    }

    /**
     * Ask any evaluation running on this runtime to stop.
     * <p>
     * Safe to call from another thread. The interpreter polls this every {@code INTERRUPT_CHECK_INTERVAL} jumps back,
     * calls and handled instructions, or instructions of code that runs straight through, and terminates with an
     * exception that JavaScript {@code try}/{@code catch} cannot intercept, so a script cannot keep itself alive by
     * swallowing the signal. The flag stays set until {@link #clearInterrupt()} is called, so a later evaluation on
     * this runtime would also stop immediately.
     */
    public void requestInterrupt() {
        this.interruptRequested = true;
    }

    private void requireOpen() {
        if (closed.get()) {
            throw new IllegalStateException("JSRuntime is closed");
        }
    }

    /**
     * Run all pending host jobs on this runtime.
     * <p>
     * <strong>This drains the host queue only.</strong> It deliberately does <em>not</em> touch any context's microtask
     * queue, for two reasons: a microtask queue belongs to one {@link JSContext} and must be drained on that context's
     * own thread (see the threading contract on this class), and draining it here would be unbounded — a microtask that
     * re-enqueues itself would spin forever with no deadline to stop it.
     * <p>
     * To settle promises, call {@link JSContext#processMicrotasks()} on the context that owns them.
     * {@link JSContext#eval} already does so before returning.
     *
     * @return the number of host jobs executed
     */
    public int runJobs() {
        requireOpen();
        int count = 0;
        while (!jobQueue.isEmpty()) {
            Job job = jobQueue.poll();
            if (job != null) {
                job.run();
                count++;
            }
        }
        return count;
    }

    /**
     * Record the realm whose code is running. A caller that sets it puts back the value it found when that code is
     * done.
     *
     * @param context
     *            the executing context, or {@code null} when execution has finished
     */
    public void setCurrentExecutingContext(JSContext context) {
        this.currentExecutingContext = context;
    }

    /** Record the evaluation that the running code belongs to, or null; see {@link PendingEvaluation#run}. */
    void setPendingEvaluation(PendingEvaluation evaluation) {
        pendingEvaluation = evaluation;
    }

    /**
     * Check if execution should be interrupted. Called periodically during bytecode execution.
     *
     * @return true when a host thread has called {@link #requestInterrupt()}
     */
    public boolean shouldInterrupt() {
        return interruptRequested;
    }

    /**
     * The queue a new weak-collection entry registers itself with.
     *
     * @return this runtime's queue of collected weak collections
     */
    public JSWeakEntryTable.OwnerQueue weakCollectionOwners() {
        return weakCollectionOwners;
    }

    /**
     * A job of the host for {@link JSRuntime#enqueueJob(Job)}. The reactions of promises and {@code queueMicrotask} are
     * microtasks of a context instead.
     */
    @FunctionalInterface
    public interface Job {
        void run();
    }

}
