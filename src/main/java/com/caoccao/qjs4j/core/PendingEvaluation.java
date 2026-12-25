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
package com.caoccao.qjs4j.core;

/**
 * An evaluation that goes on in later jobs, as that of a module with a top-level await does. What its code leaves for
 * later belongs to it as well, whichever function has left it: promise reactions and other jobs, as V8 preserves a
 * value of the embedder in continuations, and functions that its code creates, which the host can call when a timer is
 * due.
 * <p>
 * The host can end any code, and whatever waits for that code waits for ever then. No promise tells of it, since
 * JavaScript cannot observe that the host ends code. The evaluation does.
 */
public abstract class PendingEvaluation {
    /** Code that the evaluation can be waiting for has been ended. */
    final void interrupt() {
        if (isPending()) {
            onInterrupted();
        }
    }

    /** Whether the evaluation is not complete. What happens to its code has no effect on a complete one. */
    public abstract boolean isPending();

    /** Learn that the host has ended code of the evaluation, which may never complete. */
    protected abstract void onInterrupted();

    /**
     * Run code that belongs to the evaluation. A host that calls a function some time after it was given it can use
     * this with the {@link JSRuntime#getPendingEvaluation()} of that time.
     *
     * @param runtime
     *            the runtime of the code
     * @param code
     *            the code
     */
    public final void run(JSRuntime runtime, Runnable code) {
        PendingEvaluation caller = runtime.getPendingEvaluation();
        runtime.setPendingEvaluation(this);
        try {
            code.run();
        } catch (Error ended) {
            // An error that JavaScript has thrown is a RuntimeException.
            interrupt();
            throw ended;
        } finally {
            runtime.setPendingEvaluation(caller);
        }
    }
}
