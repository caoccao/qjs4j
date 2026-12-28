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

import com.caoccao.qjs4j.core.promise.HandlerReaction;
import com.caoccao.qjs4j.exceptions.JSTerminationException;

import java.util.ArrayDeque;

/**
 * Manages the microtask queue for promise resolution and async operations. Based on ES2020 Jobs and Job Queues
 * specification.
 * <p>
 * Microtasks are executed after the current script completes and before returning to the event loop. This ensures
 * promise handlers run at the right time.
 * <p>
 * Some host integrations (for example, Atomics.waitAsync) enqueue microtasks from helper threads. <strong>Enqueueing is
 * the only cross-thread operation that is safe</strong>: {@link #processMicrotasks()} runs the microtasks, which touch
 * unsynchronised engine state, so it must run on the context's own thread. See {@link JSRuntime} for the full threading
 * contract.
 * <p>
 * Nearly all microtasks come from other microtasks. The thread that runs them adds those to a queue of its own, for
 * which it needs no lock. All others arrive in a second queue with a lock. They move over to the first one before
 * anything else happens there, so the microtasks run in the order in which they were added.
 */
public final class JSMicrotaskQueue {
    /**
     * How many microtasks to run between interrupt checks.
     */
    private static final int INTERRUPT_CHECK_INTERVAL = 1024;
    private final Object arrivalLock;
    /** Microtasks from outside of the drain, guarded by {@link #arrivalLock}. */
    private final ArrayDeque<Microtask> arrivals;
    private final JSContext context;
    /** Whether {@link #arrivals} has any microtask. */
    private volatile boolean hasArrivals;
    /**
     * The thread that runs the microtasks, or null. Another thread can read an outdated value, but never finds itself:
     * a thread that ends a drain sees that it has done so.
     */
    private Thread processor;
    /** The next microtasks to run. Only the thread that runs them uses this queue. */
    private final ArrayDeque<Microtask> queue;
    /** What runs the jobs of promises that call the same handler, or null before the first one. */
    private ReactionJobs reactionJobs;

    /**
     * Create a new microtask queue.
     *
     * @param context
     *            The JavaScript context
     */
    public JSMicrotaskQueue(JSContext context) {
        this.context = context;
        arrivalLock = new Object();
        arrivals = new ArrayDeque<>();
        queue = new ArrayDeque<>();
    }

    /**
     * Clear all pending microtasks. This is used for cleanup or testing.
     */
    public void clear() {
        queue.clear();
        synchronized (arrivalLock) {
            arrivals.clear();
            hasArrivals = false;
        }
    }

    /**
     * Enqueue a microtask to be executed.
     *
     * @param microtask
     *            The microtask to enqueue
     */
    public void enqueue(Microtask microtask) {
        if (processor == Thread.currentThread()) {
            if (hasArrivals) {
                moveArrivals();
            }
            queue.offer(microtask);
            return;
        }
        synchronized (arrivalLock) {
            arrivals.offer(microtask);
            hasArrivals = true;
        }
    }

    /**
     * Report a failure that escaped a microtask.
     * <p>
     * Every failure is recorded on the context and handed to the microtask failure callback, or logged when none is
     * installed, so no exception from a microtask disappears without trace — a throwing {@code .then()} handler, a
     * {@code JSVirtualMachineException}, or a {@link NullPointerException} from an engine defect.
     * <p>
     * A failure escaping a microtask is not a promise rejection — a promise rejected with no handler is reported by
     * {@link JSPromise} itself, with the promise — so it does not go to the promise reject callback, where it would
     * arrive with a {@code null} promise.
     * <p>
     * A {@link JSTerminationException} never reaches here: it is an {@link Error}, and the drain catches only
     * {@link RuntimeException} and {@link StackOverflowError}, so termination ends the drain and propagates to the
     * embedder.
     *
     * @param failure
     *            the exception that escaped the microtask
     */
    private void handleMicrotaskFailure(Throwable failure) {
        context.recordMicrotaskFailure(failure);
    }

    /**
     * Check if there are pending microtasks.
     *
     * @return true if the queue is not empty
     */
    public boolean hasPendingMicrotasks() {
        return !queue.isEmpty() || hasArrivals;
    }

    /**
     * Whether a drain is already in progress on this queue.
     *
     * @return true when {@link #processMicrotasks()} is running
     */
    public boolean isProcessing() {
        return processor != null;
    }

    /** Take over the microtasks from outside. */
    private void moveArrivals() {
        synchronized (arrivalLock) {
            queue.addAll(arrivals);
            arrivals.clear();
            hasArrivals = false;
        }
    }

    /**
     * Process all pending microtasks. This should be called at the end of each task in the event loop.
     * <p>
     * Microtasks can enqueue more microtasks, so this runs until the queue is empty. A microtask that keeps
     * re-enqueueing itself would otherwise loop forever, so the host interrupt and the execution deadline are polled
     * every {@link #INTERRUPT_CHECK_INTERVAL} microtasks; both raise a {@link JSTerminationException} that ends the
     * drain.
     * <p>
     * A nested call returns immediately and drains nothing. That is deliberate rather than a partial drain: the outer
     * loop still owns the queue and continues past whatever the nested call would have run, so the queue is fully
     * drained by the time the outer call returns. Use {@link #isProcessing()} to tell the two situations apart.
     */
    public void processMicrotasks() {
        if (processor != null) {
            return;
        }
        processor = Thread.currentThread();
        // The jobs are this realm's code: a getter or a proxy trap a job reaches leaves its error in this context.
        JSRuntime runtime = context.getRuntime();
        JSContext previousExecutingContext = runtime.getCurrentExecutingContext();
        runtime.setCurrentExecutingContext(context);
        // Each job has the evaluation that it belongs to, whatever the code that runs the jobs belongs to.
        PendingEvaluation previousEvaluation = runtime.getPendingEvaluation();
        runtime.setPendingEvaluation(null);
        try {
            int processedCount = 0;
            while (true) {
                if (hasArrivals) {
                    moveArrivals();
                }
                Microtask microtask = queue.peek();
                if (microtask == null) {
                    break;
                }
                if (processedCount >= INTERRUPT_CHECK_INTERVAL) {
                    // The jobs in the queue stay there for the next drain.
                    processedCount = 0;
                    context.getVirtualMachine().checkExecutionInterrupt();
                }
                if (microtask instanceof HandlerReaction reaction && runReactions(reaction)) {
                    continue;
                }
                queue.poll();
                processedCount++;
                try {
                    microtask.execute();
                } catch (RuntimeException | StackOverflowError e) {
                    handleMicrotaskFailure(e);
                }
            }
        } finally {
            runtime.setCurrentExecutingContext(previousExecutingContext);
            runtime.setPendingEvaluation(previousEvaluation);
            processor = null;
            if (reactionJobs != null) {
                reactionJobs.release();
            }
        }
    }

    /**
     * Run the next jobs in a loop of their own, if they call the same handler. The loop looks for interrupts itself.
     *
     * @return false if the next job has to run in the ordinary way
     */
    private boolean runReactions(HandlerReaction reaction) {
        if (reactionJobs == null) {
            reactionJobs = new ReactionJobs(context, queue);
        }
        try {
            return reactionJobs.run(reaction) > 0;
        } catch (StackOverflowError e) {
            // The drain has started near the end of the stack. A job that needs as much reports that itself.
            return queue.peek() != reaction;
        }
    }

    /**
     * Get the number of pending microtasks.
     *
     * @return The queue size
     */
    public int size() {
        synchronized (arrivalLock) {
            return queue.size() + arrivals.size();
        }
    }

    /**
     * Functional interface for microtask callbacks.
     */
    @FunctionalInterface
    public interface Microtask {
        /**
         * Execute the microtask.
         */
        void execute();
    }
}
