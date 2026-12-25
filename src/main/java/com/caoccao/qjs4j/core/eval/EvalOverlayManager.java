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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.module.JSModuleEnvironment;
import com.caoccao.qjs4j.vm.VarRef;

import java.util.*;

/**
 * Temporary global-object overlays used by direct eval to expose caller bindings. Frames retain displaced values and
 * descriptors for restoration. An indirect eval suspends them, so that its code runs in the realm's global scope.
 * Module imports use {@link JSModuleEnvironment} instead.
 */
public final class EvalOverlayManager {
    private final JSContext context;
    private final Deque<Frame> frames = new ArrayDeque<>();

    public EvalOverlayManager(JSContext context) {
        this.context = context;
    }

    public void clear() {
        frames.clear();
    }

    /**
     * Delete the property the global object has for an overlaid name under its overlays, for code that sees none of
     * them.
     *
     * @param name
     *            an overlaid name
     * @return false when the property cannot be deleted
     */
    public boolean deleteHiddenGlobal(String name) {
        Frame frame = firstOverlay(name);
        JSPropertyDescriptor descriptor = frame.savedDescriptors().get(name);
        if (descriptor != null && !descriptor.isConfigurable()) {
            return false;
        }
        frame.savedGlobals().remove(name);
        frame.savedDescriptors().remove(name);
        frame.absentKeys().add(name);
        return true;
    }

    /**
     * Take a var of eval code that was deleted off the overlays, so that the eval code sees what the var hid: another
     * binding of its caller, or what is beneath the overlay. The evals that code of an eval calls can have the same
     * var, so this goes on to older overlays until one has a binding of its caller under the name, which is not the
     * var.
     *
     * @param name
     *            the name
     */
    public void deleteVar(String name) {
        for (Frame frame : frames) {
            if (!frame.savedGlobals().containsKey(name) && !frame.absentKeys().contains(name)) {
                continue;
            }
            JSEvalEnvironment environment = frame.environment();
            if (environment == null || environment.isBoundToCaller(name)) {
                return;
            }
            JSPropertyKey key = JSPropertyKey.fromString(name);
            VarRef home = environment.restoreCallerBinding(name);
            if (home != null) {
                EvalGlobalOverlay.setProperty(context.getGlobalObject(), key, home.get(),
                        environment.isFunctionName(name)
                                ? JSPropertyDescriptor.DataState.EnumerableConfigurable
                                : JSPropertyDescriptor.DataState.All);
                return;
            }
            JSValue value = frame.savedGlobals().remove(name);
            JSPropertyDescriptor descriptor = frame.savedDescriptors().remove(name);
            frame.absentKeys().remove(name);
            if (descriptor == null && value != null) {
                descriptor = JSPropertyDescriptor.dataDescriptor(value, JSPropertyDescriptor.DataState.All);
            }
            setGlobalProperty(key, descriptor);
        }
    }

    /**
     * The overlay of {@code name} that went on first, which keeps the property the global object had before any overlay
     * of it. The name must be overlaid.
     */
    private Frame firstOverlay(String name) {
        Iterator<Frame> iterator = frames.descendingIterator();
        Frame frame = iterator.next();
        while (!frame.savedGlobals().containsKey(name) && !frame.absentKeys().contains(name)) {
            frame = iterator.next();
        }
        return frame;
    }

    /**
     * The property the global object has for an overlaid name under its overlays, which code that sees none of them
     * reads: a function an eval calls does not see the caller's bindings the eval code sees.
     *
     * @param name
     *            an overlaid name
     * @return the value, or null when the global object has no such property
     */
    public JSValue getHiddenGlobal(String name) {
        return firstOverlay(name).savedGlobals().get(name);
    }

    public boolean hasBinding(String name) {
        for (Frame frame : frames) {
            if (frame.savedGlobals().containsKey(name) || frame.absentKeys().contains(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether an overlay that {@code environment} can see binds {@code name}: one installed by the eval that owns the
     * environment, or by an eval that code is nested in. Overlays of unrelated evals, even while active, do not count.
     */
    public boolean hasBinding(String name, JSEvalEnvironment environment) {
        return resolve(name, environment) != null;
    }

    public boolean hasFrames() {
        return !frames.isEmpty();
    }

    /** Whether the eval that an environment belongs to has not ended. */
    public boolean isRunning(JSEvalEnvironment environment) {
        for (Frame frame : frames) {
            if (frame.environment() == environment) {
                return true;
            }
        }
        return false;
    }

    public void pop() {
        if (!frames.isEmpty()) {
            frames.pop();
        }
    }

    public void push(Map<String, JSValue> savedGlobals, Map<String, JSPropertyDescriptor> savedDescriptors,
            Set<String> absentKeys, JSEvalEnvironment environment, Set<String> constantBindings) {
        frames.push(new Frame(savedGlobals, absentKeys, environment, savedDescriptors, constantBindings));
    }

    void push(Map<String, JSValue> savedGlobals, Set<String> absentKeys) {
        push(savedGlobals, absentKeys, null);
    }

    public void push(Map<String, JSValue> savedGlobals, Set<String> absentKeys, JSEvalEnvironment environment) {
        push(savedGlobals, new HashMap<>(), absentKeys, environment, Set.of());
    }

    /**
     * Restore an overlay frame after an asynchronous operation settles.
     * <p>
     * Kept as the deferred counterpart of synchronous frame restoration; module imports do not use overlays.
     *
     * @param asyncModulePromise
     *            the module's evaluation promise
     * @param frame
     *            the frame to restore when it settles
     */
    void registerDeferredRestore(JSPromise asyncModulePromise, Frame frame) {
        if (asyncModulePromise == null || frame == null) {
            return;
        }
        JSNativeFunction onFulfill = new JSNativeFunction(context, "", 0, (ctx, thisArg, args) -> {
            restoreFrame(frame);
            return JSUndefined.INSTANCE;
        });
        onFulfill.initializePrototypeChain(context);
        JSNativeFunction onReject = new JSNativeFunction(context, "", 1, (ctx, thisArg, args) -> {
            restoreFrame(frame);
            return JSUndefined.INSTANCE;
        });
        onReject.initializePrototypeChain(context);
        asyncModulePromise.addReactions(new JSPromise.ReactionRecord(onFulfill, context, null, null),
                new JSPromise.ReactionRecord(onReject, context, null, null));
    }

    private Binding resolve(String name, JSEvalEnvironment environment) {
        if (environment == null) {
            return null;
        }
        Frame displacer = null;
        for (Frame frame : frames) {
            if (!frame.savedGlobals().containsKey(name) && !frame.absentKeys().contains(name)) {
                continue;
            }
            if (frame.environment() != null && environment.isWithin(frame.environment())) {
                return environment.hasNearerCallerBinding(name, frame.environment())
                        ? null
                        : new Binding(frame, displacer);
            }
            displacer = frame;
        }
        return null;
    }

    /**
     * The binding of {@code name} that code in {@code environment} sees, or null. Frames are walked newest first; an
     * overlay of the name that the code cannot see is remembered, because the nearest such overlay above the owner is
     * the one that took the name's global property over and keeps the owner's value in its saved globals.
     */
    public JSEvalOverlayBinding resolveEvalOverlayBinding(String name, JSEvalEnvironment environment) {
        Binding binding = resolve(name, environment);
        if (binding == null) {
            return null;
        }
        JSEvalEnvironment ownerEnvironment = binding.owner().environment();
        return new JSEvalOverlayBinding(context, name,
                binding.displacer() != null ? binding.displacer().savedGlobals() : null,
                binding.owner().constantBindings().contains(name), ownerEnvironment.isFunctionName(name),
                ownerEnvironment.getCallerBinding(name));
    }

    void restoreFrame(Frame frame) {
        if (frame == null) {
            return;
        }
        JSObject globalObject = context.getGlobalObject();
        for (var entry : frame.savedGlobals().entrySet()) {
            JSPropertyKey key = JSPropertyKey.fromString(entry.getKey());
            // Use defineProperty to restore data properties, overwriting any accessor
            // properties that were set up for live import bindings.
            globalObject.createDataProperty(key, entry.getValue());
        }
        for (String absentKey : frame.absentKeys()) {
            globalObject.delete(JSPropertyKey.fromString(absentKey));
        }
    }

    /**
     * Put the overlays back. What the code that ran in between did to a global they overlay stays under them, and is on
     * the global object once their evals have ended.
     *
     * @param suspension
     *            what {@link #suspend()} returned
     */
    public void resume(Suspension suspension) {
        if (suspension == null) {
            return;
        }
        frames.addAll(suspension.frames());
        for (var entry : suspension.overlays().entrySet()) {
            JSPropertyKey key = JSPropertyKey.fromString(entry.getKey());
            saveHiddenGlobal(entry.getKey(), key);
            setGlobalProperty(key, entry.getValue());
        }
    }

    /** Record the property the global object has now as the one under every overlay of the name. */
    private void saveHiddenGlobal(String name, JSPropertyKey key) {
        Frame frame = firstOverlay(name);
        JSPropertyDescriptor descriptor = context.getGlobalObject().getOwnPropertyDescriptor(key);
        if (descriptor != null) {
            frame.absentKeys().remove(name);
            if (descriptor.isDataDescriptor()) {
                frame.savedGlobals().put(name, descriptor.getValue());
            } else {
                // The value the getter returned when the name was overlaid. Calling it again would be observable.
                frame.savedGlobals().putIfAbsent(name, JSUndefined.INSTANCE);
            }
            frame.savedDescriptors().put(name, descriptor);
        } else {
            frame.savedGlobals().remove(name);
            frame.savedDescriptors().remove(name);
            frame.absentKeys().add(name);
        }
    }

    private void setGlobalProperty(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        if (descriptor == null) {
            context.getGlobalObject().delete(key);
        } else {
            context.getGlobalObject().defineProperty(key, descriptor);
        }
    }

    /**
     * Assign the property the global object has for an overlaid name under its overlays, from code that sees none of
     * them. The first overlay puts the value on the global object when its eval ends.
     *
     * @param name
     *            an overlaid name
     * @param value
     *            the value
     */
    public void setHiddenGlobal(String name, JSValue value) {
        Frame frame = firstOverlay(name);
        frame.absentKeys().remove(name);
        frame.savedGlobals().put(name, value);
    }

    /**
     * Take every overlay away, for code that runs in the global scope while direct evals are active. The global object
     * has its own properties again, and an eval the code makes starts with no overlay under it.
     *
     * @return what {@link #resume(Suspension)} needs to put them back, or null when there is none
     */
    public Suspension suspend() {
        if (frames.isEmpty()) {
            return null;
        }
        Map<String, JSPropertyDescriptor> overlays = new HashMap<>();
        for (Frame frame : frames) {
            for (Set<String> names : List.of(frame.savedGlobals().keySet(), frame.absentKeys())) {
                for (String name : names) {
                    overlays.put(name,
                            context.getGlobalObject().getOwnPropertyDescriptor(JSPropertyKey.fromString(name)));
                }
            }
        }
        for (String name : overlays.keySet()) {
            // The oldest overlay of the name displaced the global object's own property.
            Frame frame = firstOverlay(name);
            JSPropertyDescriptor descriptor = frame.savedDescriptors().get(name);
            JSValue value = frame.savedGlobals().get(name);
            if (descriptor == null && value != null) {
                descriptor = JSPropertyDescriptor.dataDescriptor(value, JSPropertyDescriptor.DataState.All);
            } else if (descriptor != null && descriptor.isDataDescriptor()) {
                descriptor.setValue(value);
            }
            setGlobalProperty(JSPropertyKey.fromString(name), descriptor);
        }
        List<Frame> suspendedFrames = List.copyOf(frames);
        frames.clear();
        return new Suspension(overlays, suspendedFrames);
    }

    /**
     * Where a visible binding lives: in {@code owner}'s overlay on the global object, unless {@code displacer}, a later
     * overlay of the same name that the code cannot see, holds the global property and keeps the value in its saved
     * globals.
     */
    private record Binding(Frame owner, Frame displacer) {
    }

    /**
     * What one overlay displaced on the global object.
     *
     * @param savedGlobals
     *            the values the overlaid names held before the overlay was installed
     * @param absentKeys
     *            the overlaid names that had no value at all, so restoring means deleting
     * @param environment
     *            the eval that installed the overlay, which only code in its lexical environment may consult
     */
    record Frame(Map<String, JSValue> savedGlobals, Set<String> absentKeys, JSEvalEnvironment environment,
            Map<String, JSPropertyDescriptor> savedDescriptors, Set<String> constantBindings) {
        Frame(Map<String, JSValue> savedGlobals, Set<String> absentKeys) {
            this(savedGlobals, absentKeys, null, new HashMap<>(), Set.of());
        }
    }

    /**
     * Overlays taken off the global object.
     *
     * @param overlays
     *            the properties the overlaid names had on the global object, or null for a name that had none
     * @param frames
     *            the overlays, newest first
     */
    public record Suspension(Map<String, JSPropertyDescriptor> overlays, List<Frame> frames) {
    }
}
