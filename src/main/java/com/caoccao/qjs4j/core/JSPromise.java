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
import com.caoccao.qjs4j.core.promise.PromiseReaction;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

/**
 * Represents a JavaScript Promise object. Based on ES2020 Promise specification (simplified). Promises represent the
 * eventual result of an asynchronous operation.
 * <p>
 * A promise is confined to its context's thread, like the rest of the engine, so its state needs no lock. Even
 * {@code Atomics.waitAsync}, which waits on a helper thread, does not settle its promise from there: the helper thread
 * enqueues a job that settles it on the context's thread (EnqueueResolveInAgentJob), and enqueueing a microtask is the
 * one cross-thread operation the engine supports.
 */
public final class JSPromise extends JSObject implements JSNativeCallback.Linked {
    public static final String NAME = "Promise";
    /**
     * {@code [[PromiseIsHandled]]}: whether a handler has ever been attached, which decides whether a rejection is
     * reported to the host as unhandled.
     */
    private boolean handled;
    /** The last reaction that a pending promise has got, which knows the ones before it, or null. */
    private PromiseReaction reactions;
    private boolean rejected;
    private JSValue result;
    private boolean settled;

    /**
     * Create a new Promise in pending state.
     */
    public JSPromise(JSContext context) {
        super(context);
        result = JSUndefined.INSTANCE;
    }

    /**
     * PerformPromiseThen: react to the settlement of this promise in a later job. A promise that has settled gets the
     * job at once.
     *
     * @param reaction
     *            the reaction, which waits for no other promise
     */
    public void addReaction(PromiseReaction reaction) {
        // Attaching a reaction is what handles a rejection.
        markHandled();
        if (settled) {
            reaction.enqueue(rejected, result);
        } else {
            reaction.append(reactions);
            reactions = reaction;
        }
    }

    /**
     * CreateResolvingFunctions: the functions that resolve and reject this promise, of which only the first call has an
     * effect.
     *
     * @param context
     *            the realm of the functions
     * @param state
     *            what the functions share. It belongs to this promise alone.
     * @return the function that resolves the promise and the one that rejects it
     */
    public JSValue[] createResolvingFunctions(JSContext context, ResolveState state) {
        JSNativeFunction resolve = new JSNativeFunction(context, "", 1, (caller, receiver, args) -> {
            if (!state.alreadyResolved) {
                state.alreadyResolved = true;
                resolve(caller, JSValue.argumentOrUndefined(args, 0));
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
        resolve.setPrototype(context.getFunctionPrototype());
        reject.setPrototype(context.getFunctionPrototype());
        resolve.belongToRunningEvaluation();
        reject.belongToRunningEvaluation();
        return new JSValue[]{resolve, reject};
    }

    /**
     * Fulfill the promise with a value. ES2020 25.6.1.4
     */
    public void fulfill(JSValue value) {
        settle(false, value);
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
        return settled ? rejected ? PromiseState.REJECTED : PromiseState.FULFILLED : PromiseState.PENDING;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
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
     * Whether the host learns of it when this promise gets a reaction, because it has been told of the rejection.
     */
    public boolean isHandledLate() {
        return rejected && !handled && context.getPromiseRejectCallback() != null;
    }

    /** Add the reaction that this promise, which {@link #createChained} has created, waits for. */
    @Override
    public void link(JSValue receiver) {
        PromiseReaction reaction = reactions;
        reactions = null;
        ((JSPromise) receiver).addReaction(reaction);
    }

    /**
     * Record that this promise's rejection is handled: the {@code [[PromiseIsHandled]]} step of PerformPromiseThen,
     * also taken by any engine path that consumes a settled promise's result without attaching a reaction, such as an
     * {@code await} that finds the promise already settled.
     * <p>
     * A promise that was already rejected with no handler was reported to the host as
     * {@link JSPromiseRejectEvent#PromiseRejectWithNoHandler}; it is now reported as
     * {@link JSPromiseRejectEvent#PromiseHandlerAddedAfterReject} (HostPromiseRejectionTracker with {@code "handle"}).
     */
    public void markHandled() {
        boolean handlerAddedAfterReject = rejected && !handled;
        handled = true;
        if (handlerAddedAfterReject) {
            trackRejection(JSPromiseRejectEvent.PromiseHandlerAddedAfterReject);
        }
    }

    /**
     * Attach handlers without creating a chained promise.
     *
     * @param context
     *            the context that runs the handlers
     * @param onFulfilled
     *            the function to call with the value, or null
     * @param onRejected
     *            the function to call with the reason, or null
     */
    public void observe(JSContext context, JSFunction onFulfilled, JSFunction onRejected) {
        addReaction(new HandlerReaction(context, onFulfilled, onRejected, null));
    }

    /**
     * Reject the promise with a reason. ES2020 25.6.1.7
     */
    public void reject(JSValue reason) {
        settle(true, reason);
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
        if (settled) {
            return;
        }

        if (resolution == this) {
            JSValue error = context.throwTypeError("Chaining cycle detected for promise " + JSCall.describeValue(this));
            context.clearPendingException();
            reject(error);
            return;
        }

        if (!(resolution instanceof JSObject resolutionObject)
                || PROPERTY_LAYOUT.lacks(resolutionObject, JSPropertyKey.THEN)) {
            fulfill(resolution);
            return;
        }

        JSValue thenValue;
        try {
            thenValue = resolution instanceof JSPromise promise && context.hasIntrinsicThen(promise)
                    ? context.getIntrinsicThen()
                    : resolutionObject.get(JSPropertyKey.THEN);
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
        context.enqueueMicrotask(context.getRuntime().getPendingEvaluation(), () -> {
            if (thenValue == context.getIntrinsicThen() && resolutionObject instanceof JSPromise promise
                    && context.hasIntrinsicSpecies(promise)) {
                // The method would call the resolving functions, and nobody can see the promise that it returns.
                promise.addReaction(new HandlerReaction(context, null, null, this));
                return;
            }
            JSValue[] resolvingFunctions = createResolvingFunctions(context, resolveState);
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

    private void settle(boolean rejected, JSValue value) {
        if (settled) {
            return;
        }
        settled = true;
        this.rejected = rejected;
        result = value;
        // Later observers use the result directly, including a host rejection tracker that adds one.
        PromiseReaction last = reactions;
        reactions = null;
        if (rejected && !handled) {
            trackRejection(JSPromiseRejectEvent.PromiseRejectWithNoHandler);
        }
        PromiseReaction.enqueueAll(last, rejected, value);
    }

    @Override
    public String toString() {
        return "[object Promise]";
    }

    /**
     * HostPromiseRejectionTracker: report a rejection event to the host's promise reject callback, if one is installed.
     * <p>
     * The callback hears of a rejection that nothing handles, not only of an {@code await} finding a rejected promise —
     * which is exactly the case where a handler exists.
     */
    private void trackRejection(JSPromiseRejectEvent event) {
        IJSPromiseRejectCallback callback = context.getPromiseRejectCallback();
        if (callback != null) {
            callback.callback(event, this, result);
        }
    }

    public static JSObject create(JSContext context, JSValue... args) {
        // Promise requires an executor function, which V8 calls the resolver.
        if (args.length == 0 || !JSTypeChecking.isCallable(args[0])) {
            return context.throwTypeError("Promise resolver "
                    + JSCall.describeValue(JSValue.argumentOrUndefined(args, 0)) + " is not a function");
        }
        JSValue executor = args[0];
        JSObject prototype = JSCall.newTargetPrototype(context, NAME);
        if (context.hasPendingException()) {
            return null;
        }
        JSPromise jsPromise = context.createJSPromise();
        jsPromise.setPrototype(prototype);
        final ResolveState resolveState = new ResolveState();
        JSValue[] executorArgs = jsPromise.createResolvingFunctions(context, resolveState);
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
        return jsPromise;
    }

    /**
     * Create the promise that {@code then} returns. The promise whose method it is does not know of it yet: the new one
     * keeps the reaction until {@link #link}.
     *
     * @param context
     *            the realm of the method
     * @param onFulfilled
     *            the handler to call, a function or a proxy of one, or null
     * @param onRejected
     *            the handler to call, a function or a proxy of one, or null
     * @return the new promise
     */
    public static JSPromise createChained(JSContext context, JSObject onFulfilled, JSObject onRejected) {
        JSPromise chained = context.createJSPromise();
        chained.reactions = new HandlerReaction(context, onFulfilled, onRejected, chained);
        return chained;
    }

    /**
     * Whether a promise that is resolved with a value is fulfilled with it, and no script runs to find out.
     *
     * @param value
     *            the value
     * @return false for an object that has, or can have, a {@code then}
     */
    static boolean isPlainResult(JSValue value) {
        return !(value instanceof JSObject object) || PROPERTY_LAYOUT.lacks(object, JSPropertyKey.THEN);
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
            if (context.hasIntrinsicConstructor(promise)) {
                return promise;
            }
            JSValue constructor;
            try {
                constructor = promise.get(JSPropertyKey.CONSTRUCTOR);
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

    /**
     * Promise states as defined in ES2020.
     */
    public enum PromiseState {
        FULFILLED,
        PENDING,
        REJECTED
    }

    public static final class ResolveState {
        public boolean alreadyResolved;
    }
}
