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
package com.caoccao.qjs4j.core.promise;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSMicrotaskQueue;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.PendingEvaluation;

/**
 * What happens when a promise settles, and the job that does it. The specification has one record for each of the two
 * outcomes, and makes a job of one of them. A single object is all of that here, as in V8.
 * <p>
 * It waits for one promise at a time. After its job has begun, it can wait for the next one.
 */
public abstract class PromiseReaction implements JSMicrotaskQueue.Microtask {
    /** The result of the promise, from its settlement until the job begins. */
    private JSValue argument;
    protected final JSContext context;
    /** The evaluation that the job belongs to, or null. */
    private final PendingEvaluation evaluation;
    /** The reaction to the same promise that was added before this one, or null. */
    private PromiseReaction previous;
    private boolean rejected;

    /**
     * Create a reaction whose job belongs to the evaluation that the running code belongs to.
     *
     * @param context
     *            the context that runs the job
     */
    protected PromiseReaction(JSContext context) {
        this(context, context.getRuntime().getPendingEvaluation());
    }

    /**
     * @param context
     *            the context that runs the job
     * @param evaluation
     *            the evaluation that the job belongs to, or null for none
     */
    protected PromiseReaction(JSContext context, PendingEvaluation evaluation) {
        this.context = context;
        this.evaluation = evaluation;
    }

    /** Take the place at the end of a list that is given by its last reaction, or null. */
    public final void append(PromiseReaction last) {
        previous = last;
    }

    /** Whether the job belongs to an evaluation that is not complete. */
    protected final boolean belongsToEvaluation() {
        return evaluation != null && evaluation.isPending();
    }

    /**
     * Add the job for a promise that has settled to the queue.
     *
     * @param rejected
     *            whether the promise is rejected
     * @param argument
     *            its result
     */
    public final void enqueue(boolean rejected, JSValue argument) {
        this.rejected = rejected;
        this.argument = argument;
        context.enqueueMicrotask(this);
    }

    @Override
    public final void execute() {
        if (belongsToEvaluation()) {
            evaluation.run(context.getRuntime(), this::react);
        } else {
            react();
        }
    }

    /** The result of the promise that has settled. */
    public final JSValue getArgument() {
        return argument;
    }

    /** Whether the promise that has settled is rejected. */
    protected final boolean isRejected() {
        return rejected;
    }

    private void react() {
        JSValue argument = this.argument;
        this.argument = null;
        react(rejected, argument);
    }

    /**
     * React to the settlement.
     *
     * @param rejected
     *            whether the promise is rejected
     * @param argument
     *            its result
     */
    protected abstract void react(boolean rejected, JSValue argument);

    /**
     * Add the jobs of a list of reactions to the queue, the first one first.
     *
     * @param last
     *            the last reaction, or null
     */
    public static void enqueueAll(PromiseReaction last, boolean rejected, JSValue argument) {
        PromiseReaction first = null;
        while (last != null) {
            PromiseReaction previous = last.previous;
            last.previous = first;
            first = last;
            last = previous;
        }
        while (first != null) {
            PromiseReaction next = first.previous;
            first.previous = null;
            first.enqueue(rejected, argument);
            first = next;
        }
    }
}
