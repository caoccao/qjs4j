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

package com.caoccao.qjs4j.core.disposable;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.error.JSSuppressedError;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.vm.VirtualMachine;

/**
 * A DisposeCapability Record (ES2026 explicit resource management): the resources a scope or a stack has registered,
 * and DisposeResources, which calls them in reverse order and folds their errors into the completion.
 * <p>
 * Disposal with no resource of the async hint runs in one call, {@link #dispose}. Disposal that may await runs in
 * steps: {@link #beginAsync} takes the resources, each {@link #nextAwait} runs them up to the next await the algorithm
 * makes and returns the value to await, and the caller awaits it, reports a rejection with {@link #addError}, and asks
 * for the next step until there is none. An async function's code drives it with its own {@code await}, so every await
 * is one of the algorithm's and takes one job, as in V8; an {@code AsyncDisposableStack} drives it with promise
 * reactions.
 * <p>
 * Disposal takes the resources, so disposing again finds none.
 */
final class DisposeCapability {
    private static final DisposableResource[] NONE = new DisposableResource[0];

    private int count;
    private boolean disposing;
    /** The completion of the disposal in progress: its error, or null for a normal completion. */
    private JSValue error;
    private boolean hasAwaited;
    private int index;
    private boolean needsAwait;
    private DisposableResource[] pending = NONE;
    private DisposableResource[] resources = NONE;

    /**
     * Register a resource.
     *
     * @param resource
     *            the resource; the null resource of the async hint is kept once for a run of them, which disposal
     *            awaits once as it would for each
     */
    void add(DisposableResource resource) {
        if (resource == DisposableResource.ASYNC_EMPTY && count > 0
                && resources[count - 1] == DisposableResource.ASYNC_EMPTY) {
            return;
        }
        if (count == resources.length) {
            DisposableResource[] grown = new DisposableResource[Math.max(2, count * 2)];
            System.arraycopy(resources, 0, grown, 0, count);
            resources = grown;
        }
        resources[count++] = resource;
    }

    /**
     * Fold an error into the completion of the disposal in progress.
     *
     * @param context
     *            the execution context
     * @param error
     *            the error, a disposer's or an awaited value's rejection
     */
    void addError(JSContext context, JSValue error) {
        this.error = mergeError(context, error, this.error);
    }

    /**
     * Start disposal that may await: take the resources, and start from the completion.
     *
     * @param error
     *            the completion's error, or null for a normal completion
     */
    void beginAsync(JSValue error) {
        pending = resources;
        index = count - 1;
        resources = NONE;
        count = 0;
        this.error = error;
        needsAwait = false;
        hasAwaited = false;
        disposing = true;
    }

    /**
     * DisposeResources for resources of the sync hint: call each, newest first.
     *
     * @param context
     *            the execution context
     * @param error
     *            the completion's error, or null for a normal completion
     * @return the error of the resulting completion, or null for a normal completion
     */
    JSValue dispose(JSContext context, JSValue error) {
        DisposableResource[] list = resources;
        int size = count;
        resources = NONE;
        count = 0;
        for (int i = size - 1; i >= 0; i--) {
            if (list[i].call(context) == null) {
                error = mergeError(context, context.takePendingException(), error);
            }
        }
        return error;
    }

    /**
     * End the disposal {@link #nextAwait} has completed.
     *
     * @return the error of the resulting completion, or null for a normal completion
     */
    JSValue finishAsync() {
        JSValue result = error;
        error = null;
        pending = NONE;
        disposing = false;
        return result;
    }

    boolean isDisposing() {
        return disposing;
    }

    /**
     * Hand every resource to another capability, leaving this one empty ({@code move}).
     *
     * @param target
     *            the new stack's capability, which has none
     */
    void moveTo(DisposeCapability target) {
        target.resources = resources;
        target.count = count;
        resources = NONE;
        count = 0;
    }

    /**
     * Run the disposal {@link #beginAsync} started up to its next await (DisposeResources steps 3 and 4).
     *
     * @param context
     *            the execution context
     * @return the value to await, or null when disposal is complete and {@link #finishAsync} gives its completion
     */
    JSValue nextAwait(JSContext context) {
        while (index >= 0) {
            DisposableResource resource = pending[index];
            if (resource.kind() == DisposableResource.Kind.SYNC && needsAwait && !hasAwaited) {
                // An earlier null resource of the async hint is awaited before a sync resource runs.
                needsAwait = false;
                return JSUndefined.INSTANCE;
            }
            pending[index--] = null;
            switch (resource.kind()) {
                case ASYNC_EMPTY -> needsAwait = true;
                case ASYNC -> {
                    JSValue result = resource.call(context);
                    if (result != null) {
                        hasAwaited = true;
                        return result;
                    }
                    addError(context, context.takePendingException());
                }
                case ASYNC_FROM_SYNC -> {
                    // The specification calls the method in a function that returns a promise of the realm that
                    // registered the resource, fulfilled with undefined or rejected with the method's error, and
                    // awaits that promise.
                    JSPromise promise = resource.realm().createJSPromise();
                    if (resource.call(context) == null) {
                        promise.reject(context.takePendingException());
                    } else {
                        promise.fulfill(JSUndefined.INSTANCE);
                    }
                    hasAwaited = true;
                    return promise;
                }
                case SYNC -> {
                    if (resource.call(context) == null) {
                        addError(context, context.takePendingException());
                    }
                }
            }
        }
        if (needsAwait && !hasAwaited) {
            needsAwait = false;
            return JSUndefined.INSTANCE;
        }
        return null;
    }

    /**
     * Fold a disposer's error into a completion: it becomes the completion's error, or a SuppressedError that
     * suppresses the earlier one.
     *
     * @param context
     *            the execution context
     * @param currentError
     *            the disposer's error
     * @param accumulatedError
     *            the completion's error, or null for a normal completion
     * @return the new completion's error
     */
    static JSValue mergeError(JSContext context, JSValue currentError, JSValue accumulatedError) {
        // A generator's return completion is not an error: a disposer's error replaces it rather than suppressing it.
        if (accumulatedError == null || VirtualMachine.isGeneratorReturnSignal(accumulatedError)) {
            return currentError;
        }
        return JSSuppressedError.create(context, currentError, accumulatedError,
                new JSString("An error was suppressed during disposal"));
    }
}
