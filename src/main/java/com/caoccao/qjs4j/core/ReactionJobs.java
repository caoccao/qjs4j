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
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.loop.CallbackLoop;

import java.util.ArrayDeque;

/**
 * The jobs of a microtask queue as the source of a {@link CallbackLoop}. A chain of promises leads to one job after the
 * other that calls the same handler. Such a run of jobs is a loop, and the handler can be a part of its code.
 * <p>
 * The loop reads the handler and the argument of the next job with methods of this object, and settles the promise of
 * the job with another. No script can reach the object.
 */
final class ReactionJobs extends JSObject implements CallbackLoop.Jobs, JSNativeCallback.Linked {
    /** The jobs with the same handler that run in the ordinary way first. They cost as much as the start of a loop. */
    private static final int MIN_REPEATS = 8;
    /** The handler of the last job, or null if that was one of another kind. */
    private JSBytecodeFunction handler;
    private final ArrayDeque<JSMicrotaskQueue.Microtask> queue;
    /** The jobs in a row that have run in the ordinary way with the same handler. */
    private int repeats;
    /** What the handler has returned for the next job. */
    private JSValue result;
    /** Whether the loop takes any closure of the code, rather than one function. */
    private boolean takesClosures;
    /** The loop for the handler, or null as long as only a few jobs have called it. */
    private CallbackLoop.Traversal traversal;

    /**
     * @param queue
     *            the jobs that the running thread owns
     */
    ReactionJobs(JSContext context, ArrayDeque<JSMicrotaskQueue.Microtask> queue) {
        // A layout of its own, apart from those of the objects of scripts.
        super(context, null, JSShape.createRoot(), JSValue.NO_ARGS);
        this.queue = queue;
        for (Method method : Method.values()) {
            createDataProperty(JSPropertyKey.fromString(method.name), new JSNativeFunction(context, "", 1, method));
        }
        createDataProperty(JSPropertyKey.fromString(CallbackLoop.SETTLE_JOB),
                new JSNativeFunction(context, "", 1, Settlement.SETTLE));
    }

    /** The handler of the next job if it is a function that the loop can call, or null. */
    private JSBytecodeFunction getNextHandler() {
        JSBytecodeFunction function = queue.peek() instanceof HandlerReaction reaction ? getHandler(reaction) : null;
        return function != null && (function == handler || takesClosures && isSimilar(function, handler))
                ? function
                : null;
    }

    @Override
    public boolean hasNext() {
        return getNextHandler() != null;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /** Settle the promise of the next job, which is done then. */
    @Override
    public void link(JSValue receiver) {
        ((HandlerReaction) queue.poll()).fulfillTarget(result);
        result = null;
    }

    /** Forget the handler of the last job. */
    void release() {
        handler = null;
        traversal = null;
    }

    /**
     * Run the next jobs as far as they call the same handler and the plan of the loop covers it. The first ones run in
     * the ordinary way, because most handlers have only a few jobs in a row.
     *
     * @param reaction
     *            the next job
     * @return the number of jobs that are done, or 0 if the next one has to run in the ordinary way
     */
    int run(HandlerReaction reaction) {
        JSBytecodeFunction last = handler;
        JSBytecodeFunction next = getHandler(reaction);
        handler = next;
        if (next == null || next != last && (last == null || !isSimilar(next, last))) {
            repeats = 0;
            takesClosures = false;
            traversal = null;
            return 0;
        }
        if (next != last && !takesClosures) {
            takesClosures = true;
            traversal = null;
        }
        if (traversal == null) {
            if (++repeats < MIN_REPEATS) {
                return 0;
            }
            traversal = CallbackLoop.startJobs(context, this, next, takesClosures);
        }
        try {
            return traversal.runJobs();
        } catch (JSTerminationException e) {
            // The host has ended the job that was running. The ones after it stay there for the next drain.
            if (hasNext()) {
                queue.poll();
            }
            throw e;
        }
    }

    /**
     * The function that a job calls if a loop can have its code, or null. One that belongs to an evaluation tells it
     * when the host ends the job, which takes an activation of its own.
     */
    private static JSBytecodeFunction getHandler(HandlerReaction reaction) {
        return reaction.getHandler() instanceof JSBytecodeFunction function && function.getPendingEvaluation() == null
                ? function
                : null;
    }

    /** Whether a function does the same as another one, because it has the same code and nothing else. */
    private static boolean isSimilar(JSBytecodeFunction function, JSBytecodeFunction other) {
        return function.getTemplate() == other.getTemplate() && !function.hasCaptures();
    }

    /** What the loop reads. */
    private enum Method implements JSNativeCallback.Pure {
        ARGUMENT(CallbackLoop.JOB_ARGUMENT),
        HANDLER(CallbackLoop.JOB_HANDLER);

        private final String name;

        Method(String name) {
            this.name = name;
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, args.length, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            ReactionJobs jobs = (ReactionJobs) receiver;
            JSBytecodeFunction handler = jobs.getNextHandler();
            if (handler == null) {
                return null;
            }
            return switch (this) {
                case ARGUMENT -> ((HandlerReaction) jobs.queue.peek()).getArgument();
                case HANDLER -> handler;
            };
        }

        @Override
        public JSValue sample(JSContext context, JSValue receiver, JSValue first, JSValue second) {
            return evaluate(context, receiver, 0, first, second);
        }
    }

    /** Settle the promise of the next job with a result, once the iteration is certain to complete. */
    private enum Settlement implements JSNativeCallback.Linking {
        SETTLE;

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return tryCall(context, thisArg, args.length, args[0], JSUndefined.INSTANCE);
        }

        /** A number has no {@code then}. */
        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
            ((ReactionJobs) receiver).result = JSNumber.of(first);
            return receiver;
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (!JSPromise.isPlainResult(first)) {
                return null;
            }
            ((ReactionJobs) receiver).result = first;
            return receiver;
        }
    }
}
