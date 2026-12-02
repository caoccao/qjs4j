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

package com.caoccao.qjs4j.core.promise;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

import java.util.ArrayList;
import java.util.List;

/**
 * Represents a JavaScript Promise object. Based on ES2020 Promise specification (simplified). Promises represent the
 * eventual result of an asynchronous operation.
 * <p>
 * A promise is confined to its context's thread, like the rest of the engine, so its state needs no lock. It used to
 * lock on every operation because {@code Atomics.waitAsync} settled its promise from a helper thread; that thread now
 * enqueues a job that settles it on the context's thread (EnqueueResolveInAgentJob), and enqueueing a microtask is the
 * one cross-thread operation the engine supports.
 */
public final class JSPromise extends JSObject {
    public static final String NAME = "Promise";
    // A pending promise usually has at most one observer. Grow the lists only for additional reactions.
    private ReactionRecord firstFulfill;
    private ReactionRecord firstReject;
    /**
     * {@code [[PromiseIsHandled]]}: whether a handler has ever been attached, which decides whether a rejection is
     * reported to the host as unhandled.
     */
    private boolean handled;
    private List<ReactionRecord> moreFulfill;
    private List<ReactionRecord> moreReject;
    private JSValue result;
    private PromiseState state;

    /**
     * Create a new Promise in pending state.
     */
    public JSPromise(JSContext context) {
        super(context);
        this.state = PromiseState.PENDING;
        this.result = JSUndefined.INSTANCE;
        this.handled = false;
    }

    /**
     * Add reactions to be called when promise is fulfilled or rejected.
     */
    public void addReactions(ReactionRecord onFulfill, ReactionRecord onReject) {
        // PerformPromiseThen: attaching reactions is what handles a rejection.
        markHandled();
        if (state == PromiseState.PENDING) {
            if (firstFulfill == null) {
                firstFulfill = onFulfill;
            } else if (onFulfill != null) {
                moreFulfill = appendReaction(moreFulfill, onFulfill);
            }
            if (firstReject == null) {
                firstReject = onReject;
            } else if (onReject != null) {
                moreReject = appendReaction(moreReject, onReject);
            }
        } else if (state == PromiseState.FULFILLED && onFulfill != null) {
            // Already fulfilled, trigger immediately
            triggerReaction(onFulfill, result);
        } else if (state == PromiseState.REJECTED && onReject != null) {
            // Already rejected, trigger immediately
            triggerReaction(onReject, result);
        }
    }

    /** Forward settlement in a reaction job without resolving the value a second time. */
    public void forwardTo(JSContext context, JSPromise target, String onFulfill, String onReject) {
        observe(context, target.fulfillHandler(context, onFulfill), target.rejectHandler(context, onReject));
    }

    /**
     * Fulfill the promise with a value. ES2020 25.6.1.4
     */
    public void fulfill(JSValue value) {
        settle(PromiseState.FULFILLED, value);
    }

    public JSNativeFunction fulfillHandler(JSContext context, String name) {
        return new JSNativeFunction(context, name, 1, (childContext, thisArg, args) -> {
            fulfill(JSValue.argumentOrUndefined(args, 0));
            return JSUndefined.INSTANCE;
        });
    }

    /**
     * Get the result value (only meaningful when fulfilled or rejected).
     */
    public JSValue getResult() {
        return result;
    }

    /**
     * Get the current state of the promise.
     */
    public PromiseState getState() {
        return state;
    }

    /**
     * Whether a handler has been attached to this promise, or its result otherwise consumed:
     * {@code [[PromiseIsHandled]]}.
     *
     * @return true when a rejection of this promise is handled
     */
    public boolean isHandled() {
        return handled;
    }

    /**
     * Record that this promise's rejection is handled: the {@code [[PromiseIsHandled]]} step of PerformPromiseThen,
     * also taken by any engine path that consumes a settled promise's result without attaching a reaction, such as an
     * {@code await} that finds the promise already settled.
     * <p>
     * A promise that was already rejected with no handler was reported to the host as
     * {@link PromiseRejectEvent#PromiseRejectWithNoHandler}; it is now reported as
     * {@link PromiseRejectEvent#PromiseHandlerAddedAfterReject} (HostPromiseRejectionTracker with {@code "handle"}).
     */
    public void markHandled() {
        boolean handlerAddedAfterReject = state == PromiseState.REJECTED && !handled;
        handled = true;
        if (handlerAddedAfterReject) {
            trackRejection(PromiseRejectEvent.PromiseHandlerAddedAfterReject);
        }
    }

    /** Attach handlers without creating a chained promise. */
    public void observe(JSContext context, JSFunction fulfilled, JSFunction rejected) {
        addReactions(new ReactionRecord(fulfilled, null, context), new ReactionRecord(rejected, null, context));
    }

    /**
     * Reject the promise with a reason. ES2020 25.6.1.7
     */
    public void reject(JSValue reason) {
        settle(PromiseState.REJECTED, reason);
    }

    public JSNativeFunction rejectHandler(JSContext context, String name) {
        return new JSNativeFunction(context, name, 1, (childContext, thisArg, args) -> {
            reject(JSValue.argumentOrUndefined(args, 0));
            return JSUndefined.INSTANCE;
        });
    }

    public boolean rejectPendingException(JSContext context) {
        if (!context.hasPendingException()) {
            return false;
        }
        reject(context.takeExecutionException());
        return true;
    }

    private void rejectVmException(JSContext context, ResolveState state, JSVirtualMachineException exception,
            String prefix) {
        if (!state.alreadyResolved) {
            state.alreadyResolved = true;
            JSValue error = exception.getJsValue();
            if (error == null) {
                error = exception.getJsError();
            }
            if (error == null && context.hasPendingException()) {
                error = context.takePendingException();
            }
            if (error == null) {
                error = new JSString(
                        prefix + (exception.getMessage() == null ? "Unhandled exception" : exception.getMessage()));
            }
            reject(error);
        }
        if (context.hasPendingException()) {
            context.clearPendingException();
        }
    }

    /**
     * Resolve the promise using the Promise Resolution Procedure.
     */
    public void resolve(JSContext context, JSValue resolution) {
        if (state != PromiseState.PENDING) {
            return;
        }

        if (resolution == this) {
            JSValue error = context.throwTypeError("promise self resolution");
            context.clearPendingException();
            reject(error);
            return;
        }

        if (!(resolution instanceof JSObject resolutionObject)) {
            fulfill(resolution);
            return;
        }

        JSValue thenValue;
        try {
            thenValue = resolutionObject.get(PropertyKey.THEN);
        } catch (RuntimeException exception) {
            // A proxy's get trap can throw as a Java exception rather than leave its error pending.
            reject(context.takeRejectionReason(exception));
            return;
        }
        if (context.hasPendingException()) {
            JSValue error = context.takePendingException();
            reject(error);
            return;
        }
        if (!JSTypeChecking.isCallable(thenValue)) {
            fulfill(resolution);
            return;
        }
        resolveThenable(context, resolutionObject, thenValue);
    }

    /**
     * The thenable half of the Promise Resolution Procedure, for a caller that has already read a callable
     * {@code then}: NewPromiseResolveThenableJob calls it in a later job with this promise's resolving functions, so
     * the first settlement wins and a throw after it is ignored.
     *
     * @param context
     *            the context
     * @param resolutionObject
     *            the object whose {@code then} was read
     * @param thenValue
     *            the callable {@code then}, a function or a callable proxy
     */
    public void resolveThenable(JSContext context, JSObject resolutionObject, JSValue thenValue) {
        ResolveState resolveState = new ResolveState();
        context.enqueueMicrotask(() -> {
            JSValue[] resolvingFunctions = resolvingFunctions(context, resolveState, false);
            try {
                JSCall.call(context, thenValue, resolutionObject, resolvingFunctions);
                if (context.hasPendingException() && !resolveState.alreadyResolved) {
                    JSValue error = context.takePendingException();
                    resolveState.alreadyResolved = true;
                    reject(error);
                }
            } catch (JSException e) {
                if (!resolveState.alreadyResolved) {
                    resolveState.alreadyResolved = true;
                    reject(e.getErrorValue());
                }
                if (context.hasPendingException()) {
                    context.clearPendingException();
                }
            } catch (JSVirtualMachineException e) {
                rejectVmException(context, resolveState, e, "Error in promise resolution: ");
            } catch (JSErrorException e) {
                JSValue error = context.takeRejectionReason(e);
                if (!resolveState.alreadyResolved) {
                    resolveState.alreadyResolved = true;
                    reject(error);
                }
            }
        });
    }

    private JSValue[] resolvingFunctions(JSContext context, ResolveState state, boolean useCallerContext) {
        JSNativeFunction resolve = new JSNativeFunction(context, "", 1, (caller, receiver, args) -> {
            if (!state.alreadyResolved) {
                state.alreadyResolved = true;
                resolve(useCallerContext ? caller : context, JSValue.argumentOrUndefined(args, 0));
            }
            return JSUndefined.INSTANCE;
        });
        JSNativeFunction reject = new JSNativeFunction(context, "", 1, (caller, receiver, args) -> {
            if (!state.alreadyResolved) {
                state.alreadyResolved = true;
                reject(JSValue.argumentOrUndefined(args, 0));
            }
            return JSUndefined.INSTANCE;
        });
        context.transferPrototype(resolve, JSFunction.NAME);
        context.transferPrototype(reject, JSFunction.NAME);
        return new JSValue[]{resolve, reject};
    }

    private void settle(PromiseState outcome, JSValue value) {
        if (state != PromiseState.PENDING) {
            return;
        }
        state = outcome;
        result = value;
        // Subsequent observers use the settled result directly, including a reentrant host rejection tracker.
        ReactionRecord first = outcome == PromiseState.FULFILLED ? firstFulfill : firstReject;
        List<ReactionRecord> remaining = outcome == PromiseState.FULFILLED ? moreFulfill : moreReject;
        firstFulfill = null;
        firstReject = null;
        moreFulfill = null;
        moreReject = null;
        if (outcome == PromiseState.REJECTED && !handled) {
            trackRejection(PromiseRejectEvent.PromiseRejectWithNoHandler);
        }
        if (first != null) {
            triggerReaction(first, value);
        }
        if (remaining != null) {
            for (ReactionRecord reaction : remaining) {
                triggerReaction(reaction, value);
            }
        }
    }

    @Override
    public String toString() {
        return "[object Promise]";
    }

    /**
     * HostPromiseRejectionTracker: report a rejection event to the host's promise reject callback, if one is installed.
     * <p>
     * The callback used to be invoked only when an {@code await} found a rejected promise — which is exactly the case
     * where a handler exists — and never for a rejection that nothing handled.
     */
    private void trackRejection(PromiseRejectEvent event) {
        IJSPromiseRejectCallback callback = context.getPromiseRejectCallback();
        if (callback != null) {
            callback.callback(event, this, result);
        }
    }

    /**
     * Trigger a reaction by queueing a microtask. ES2020 requires promise reactions to run as microtasks.
     */
    private void triggerReaction(ReactionRecord reaction, JSValue value) {
        // Enqueue a microtask to execute the reaction
        reaction.context.enqueueMicrotask(() -> {
            if (reaction.handler != null) {
                try {
                    JSValue[] args = new JSValue[]{value};
                    JSValue handlerResult = reaction.handler.call(reaction.context, JSUndefined.INSTANCE, args);
                    if (reaction.context.hasPendingException()) {
                        JSValue error = reaction.context.takePendingException();
                        rejectReactionTarget(reaction, error);
                        return;
                    }

                    // If the handler returned a value, resolve the chained promise.
                    resolveReactionTarget(reaction, handlerResult);
                } catch (JSException e) {
                    rejectReactionTarget(reaction, e.getErrorValue());
                    if (reaction.context.hasPendingException()) {
                        reaction.context.clearPendingException();
                    }
                } catch (RuntimeException e) {
                    // A handler that throws rejects the chained promise with the thrown value; an engine defect
                    // propagates instead (JSContext.takeRejectionReason).
                    rejectReactionTarget(reaction, reaction.context.takeRejectionReason(e));
                }
            } else {
                // No handler, just pass the value through
                if (state == PromiseState.FULFILLED) {
                    resolveReactionTarget(reaction, value);
                } else {
                    rejectReactionTarget(reaction, value);
                }
            }
        });
    }

    private static List<ReactionRecord> appendReaction(List<ReactionRecord> list, ReactionRecord reaction) {
        if (list == null) {
            list = new ArrayList<>();
        }
        list.add(reaction);
        return list;
    }

    public static JSObject create(JSContext context, JSValue... args) {
        // Promise requires an executor function, which V8 calls the resolver.
        if (args.length == 0 || !JSTypeChecking.isCallable(args[0])) {
            return context.throwTypeError("Promise resolver "
                    + JSCall.describeValue(JSValue.argumentOrUndefined(args, 0)) + " is not a function");
        }
        JSValue executor = args[0];
        // Create Promise object
        JSPromise jsPromise = context.createJSPromise();
        final ResolveState resolveState = new ResolveState();
        JSValue[] executorArgs = jsPromise.resolvingFunctions(context, resolveState, true);
        try {
            JSCall.call(context, executor, JSUndefined.INSTANCE, executorArgs);
            if (context.hasPendingException()) {
                JSValue error = context.takePendingException();
                if (!resolveState.alreadyResolved) {
                    resolveState.alreadyResolved = true;
                    jsPromise.reject(error);
                }
            }
        } catch (JSException e) {
            if (!resolveState.alreadyResolved) {
                resolveState.alreadyResolved = true;
                jsPromise.reject(e.getErrorValue());
            }
            if (context.hasPendingException()) {
                context.clearPendingException();
            }
        } catch (JSVirtualMachineException e) {
            jsPromise.rejectVmException(context, resolveState, e, "");
        } catch (JSErrorException e) {
            // An executor that throws rejects the promise
            JSValue error = context.takeRejectionReason(e);
            if (!resolveState.alreadyResolved) {
                resolveState.alreadyResolved = true;
                jsPromise.reject(error);
            }
        }
        context.transferPrototype(jsPromise, NAME);
        return jsPromise;
    }

    /**
     * PromiseResolve(%Promise%, value), the step {@code await} and the async iteration operations take: the value
     * itself when it is a promise whose {@code constructor} is the realm's intrinsic {@code %Promise%}, and otherwise a
     * new promise resolved with it. A promise subclass, or a promise from another realm, is therefore adopted through
     * its own observable {@code then}, in a later job.
     *
     * @param context
     *            the context
     * @param value
     *            the value to await
     * @return the promise to wait on, or null with the exception pending when reading {@code constructor} threw; a
     *         value whose {@code then} cannot be read gives a rejected promise
     */
    public static JSPromise promiseResolve(JSContext context, JSValue value) {
        if (value instanceof JSPromise promise) {
            JSValue constructor;
            try {
                constructor = promise.get(PropertyKey.CONSTRUCTOR);
            } catch (RuntimeException exception) {
                // A proxy on the prototype chain can throw as a Java exception rather than leave its error pending.
                context.setPendingException(context.takeRejectionReason(exception));
                return null;
            }
            if (context.hasPendingException()) {
                return null;
            }
            if (constructor == context.getIntrinsicPromiseConstructor()) {
                return promise;
            }
        }
        JSPromise resolved = context.createJSPromise();
        resolved.resolve(context, value);
        return resolved;
    }

    private static void rejectReactionTarget(ReactionRecord reaction, JSValue reason) {
        if (reaction.promise != null) {
            reaction.promise.reject(reason);
            return;
        }
        if (reaction.capabilityReject != null) {
            JSCall.call(reaction.context, reaction.capabilityReject, JSUndefined.INSTANCE, reason);
        }
    }

    private static void resolveReactionTarget(ReactionRecord reaction, JSValue value) {
        if (reaction.promise != null) {
            reaction.promise.resolve(reaction.context, value);
            return;
        }
        if (reaction.capabilityResolve != null) {
            JSCall.call(reaction.context, reaction.capabilityResolve, JSUndefined.INSTANCE, value);
        }
    }

    /**
     * Promise states as defined in ES2020.
     */
    public enum PromiseState {
        FULFILLED,
        PENDING,
        REJECTED
    }

    /**
     * A reaction record stores a callback and the promise it will affect.
     */
    public record ReactionRecord(JSFunction handler, JSPromise promise, JSContext context, JSValue capabilityResolve,
            JSValue capabilityReject) {
        public ReactionRecord(JSFunction handler, JSPromise promise, JSContext context) {
            this(handler, promise, context, null, null);
        }

        public ReactionRecord(JSFunction handler, JSContext context, JSValue capabilityResolve,
                JSValue capabilityReject) {
            this(handler, null, context, capabilityResolve, capabilityReject);
        }
    }

    public static final class ResolveState {
        public boolean alreadyResolved;
    }
}
