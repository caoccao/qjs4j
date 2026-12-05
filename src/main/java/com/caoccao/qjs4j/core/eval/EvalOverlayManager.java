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
import com.caoccao.qjs4j.core.JSGlobalObject;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.module.JSModuleEnvironment;

import java.util.*;

/**
 * Temporary global-object overlays used by direct eval to expose caller bindings. Frames retain displaced values and
 * descriptors for restoration. Lookup suppression lets indirect eval reach the realm's global scope. Module imports use
 * {@link JSModuleEnvironment} instead.
 */
public final class EvalOverlayManager {
    private final JSContext context;
    private final Deque<Frame> frames = new ArrayDeque<>();
    private int lookupSuppressionDepth;

    public EvalOverlayManager(JSContext context) {
        this.context = context;
        this.lookupSuppressionDepth = 0;
    }

    public void clear() {
        frames.clear();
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
        if (lookupSuppressionDepth > 0) {
            return false;
        }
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
        if (lookupSuppressionDepth > 0) {
            return false;
        }
        return !frames.isEmpty();
    }

    public void pop() {
        if (!frames.isEmpty()) {
            frames.pop();
        }
    }

    public void popLookupSuppression() {
        if (lookupSuppressionDepth > 0) {
            lookupSuppressionDepth--;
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
        push(savedGlobals, Map.of(), absentKeys, environment, Set.of());
    }

    public void pushLookupSuppression() {
        lookupSuppressionDepth++;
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

    public void resetLookupSuppression() {
        lookupSuppressionDepth = 0;
    }

    private Binding resolve(String name, JSEvalEnvironment environment) {
        if (lookupSuppressionDepth > 0 || environment == null) {
            return null;
        }
        Frame displacer = null;
        for (Frame frame : frames) {
            if (!frame.savedGlobals().containsKey(name) && !frame.absentKeys().contains(name)) {
                continue;
            }
            if (frame.environment() != null && environment.isWithin(frame.environment())) {
                return new Binding(frame, displacer);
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
                binding.displacer() != null ? binding.displacer().savedDescriptors().get(name) : null,
                binding.owner().constantBindings().contains(name), ownerEnvironment.getCallerBinding(name));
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

    public void resume(JSGlobalObject.EvalOverlaySnapshot evalOverlaySnapshot) {
        if (evalOverlaySnapshot == null) {
            return;
        }
        JSObject globalObject = context.getGlobalObject();
        for (var entry : evalOverlaySnapshot.values().entrySet()) {
            globalObject.set(JSPropertyKey.fromString(entry.getKey()), entry.getValue());
        }
        for (String absentKey : evalOverlaySnapshot.absentKeys()) {
            globalObject.delete(JSPropertyKey.fromString(absentKey));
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

    public JSGlobalObject.EvalOverlaySnapshot suspend() {
        if (frames.isEmpty()) {
            return null;
        }
        JSObject globalObject = context.getGlobalObject();
        Set<String> overlaidKeys = new HashSet<>();
        for (Frame frame : frames) {
            overlaidKeys.addAll(frame.savedGlobals().keySet());
            overlaidKeys.addAll(frame.absentKeys());
        }

        Map<String, JSValue> suspendedValues = new HashMap<>();
        Set<String> suspendedAbsentKeys = new HashSet<>();
        for (String key : overlaidKeys) {
            JSPropertyKey propertyKey = JSPropertyKey.fromString(key);
            if (globalObject.has(propertyKey)) {
                suspendedValues.put(key, globalObject.get(propertyKey));
            } else {
                suspendedAbsentKeys.add(key);
            }
        }

        Iterator<Frame> descendingIterator = frames.descendingIterator();
        while (descendingIterator.hasNext()) {
            Frame frame = descendingIterator.next();
            for (var entry : frame.savedGlobals().entrySet()) {
                JSPropertyKey overlayKey = JSPropertyKey.fromString(entry.getKey());
                JSPropertyDescriptor currentDescriptor = globalObject.getOwnPropertyDescriptor(overlayKey);
                if (currentDescriptor != null && currentDescriptor.isDataDescriptor()
                        && !currentDescriptor.isWritable()) {
                    globalObject.createDataProperty(overlayKey, entry.getValue());
                } else {
                    globalObject.set(overlayKey, entry.getValue());
                }
            }
            for (String absentKey : frame.absentKeys()) {
                globalObject.delete(JSPropertyKey.fromString(absentKey));
            }
        }
        return new JSGlobalObject.EvalOverlaySnapshot(suspendedValues, suspendedAbsentKeys);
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
            this(savedGlobals, absentKeys, null, Map.of(), Set.of());
        }
    }
}
