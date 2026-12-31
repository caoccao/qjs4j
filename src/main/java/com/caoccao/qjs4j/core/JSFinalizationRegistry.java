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

import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

import java.lang.ref.PhantomReference;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.util.HashMap;
import java.util.Map;

/**
 * Represents a FinalizationRegistry object in JavaScript. Based on QuickJS JS_CLASS_FINALIZATION_REGISTRY
 * implementation.
 * <p>
 * FinalizationRegistry allows you to register cleanup callbacks that are called when registered objects are garbage
 * collected.
 * <p>
 * Prototype methods (register, unregister) are defined on the prototype in JSGlobalObject, not on each instance.
 */
public final class JSFinalizationRegistry extends JSObject {
    public static final String NAME = "FinalizationRegistry";
    private final JSObject cleanupCallback;
    private final JSContext context;
    private final ReferenceQueue<Object> referenceQueue;
    private final Map<PhantomReference<Object>, RegistrationRecord> registrations;

    /**
     * Create a new FinalizationRegistry.
     *
     * @param context
     *            The execution context
     * @param cleanupCallback
     *            Callback called with held values, a function or a proxy of one
     */
    public JSFinalizationRegistry(JSContext context, JSObject cleanupCallback) {
        super(context);
        this.cleanupCallback = cleanupCallback;
        this.context = context;
        this.referenceQueue = new ReferenceQueue<>();
        this.registrations = new HashMap<>();
        context.registerFinalizationRegistry(this);
    }

    /**
     * Enqueue every current registration as though its target had been collected, so that the next
     * {@link #pollCleanups()} runs its cleanup. Tests drive the cleanup path through this rather than waiting on the
     * collector, which {@code System.gc()} does not oblige to enqueue anything.
     */
    void enqueueAllRegistrations() {
        for (PhantomReference<Object> reference : registrations.keySet()) {
            reference.enqueue();
        }
    }

    /**
     * Get the number of active registrations. For debugging/testing purposes.
     *
     * @return The number of registered objects
     */
    public int getRegistrationCount() {
        return registrations.size();
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /**
     * Poll the reference queue for collected targets and invoke cleanup callbacks. Called lazily from
     * processMicrotasks() and runtime.gc() — no background thread needed.
     */
    public void pollCleanups() {
        Reference<?> reference;
        while ((reference = referenceQueue.poll()) != null) {
            RegistrationRecord record = registrations.remove(reference);
            if (record != null) {
                try {
                    JSCall.call(context, cleanupCallback, JSUndefined.INSTANCE, record.heldValue);
                    if (context.hasPendingException()) {
                        context.recordMicrotaskFailure(new JSException(context.takePendingException()));
                    }
                } catch (JSException | JSVirtualMachineException | JSErrorException e) {
                    // A cleanup callback that throws is reported like a failing microtask, and the remaining
                    // cleanups still run. An engine defect propagates.
                    context.recordMicrotaskFailure(e);
                }
            }
            reference.clear();
        }
    }

    /**
     * Register a target for finalization. Called by FinalizationRegistryPrototype.register() after validation. Target
     * can be a JSObject or a non-registered JSSymbol (CanBeHeldWeakly).
     *
     * @param target
     *            The value to monitor (JSObject or JSSymbol)
     * @param heldValue
     *            Value passed to cleanup callback
     * @param unregisterToken
     *            Optional token for manual unregistration (null if none)
     */
    public void register(JSValue target, JSValue heldValue, JSValue unregisterToken) {
        // Create phantom reference to track when target is collected
        // Both JSObject and JSSymbol are Java objects that can be tracked by PhantomReference
        PhantomReference<Object> phantomRef = new PhantomReference<>(target, referenceQueue);

        // Store registration
        RegistrationRecord record = new RegistrationRecord(heldValue, unregisterToken);
        registrations.put(phantomRef, record);
    }

    @Override
    public String toString() {
        return "[object FinalizationRegistry]";
    }

    /**
     * Unregister all entries matching the given token. Following QuickJS behavior, removes ALL entries with matching
     * token, not just the first one. Called by FinalizationRegistryPrototype.unregister() after validation.
     *
     * @param unregisterToken
     *            The token provided during registration
     * @return True if at least one registration was removed
     */
    public boolean unregister(JSValue unregisterToken) {
        boolean removed = false;
        var iterator = registrations.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            RegistrationRecord record = entry.getValue();
            if (record.unregisterToken != null && record.unregisterToken == unregisterToken) {
                iterator.remove();
                entry.getKey().clear();
                removed = true;
            }
        }
        return removed;
    }

    public static JSObject create(JSContext context, JSValue... args) {
        JSValue callbackArg = JSValue.argumentOrUndefined(args, 0);
        if (!(callbackArg instanceof JSObject callback) || !JSTypeChecking.isCallable(callback)) {
            return context.throwTypeError("FinalizationRegistry: cleanup must be callable");
        }
        JSObject jsObject = new JSFinalizationRegistry(context, callback);
        context.transferPrototype(jsObject, NAME);
        return jsObject;
    }

    /**
     * Record for a registered object.
     */
    private record RegistrationRecord(JSValue heldValue, JSValue unregisterToken) {
    }
}
