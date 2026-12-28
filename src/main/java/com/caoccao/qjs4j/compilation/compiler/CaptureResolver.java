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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Manages closure variable captures across nested functions.
 */
final class CaptureResolver {
    private final BindingLookup bindingLookup;
    private final LinkedHashMap<String, CaptureBinding> capturedBindings;
    private final CaptureResolver parentResolver;

    /** The variables of this function that the functions in it use. */
    private final Set<SharedLocal> sharedLocals = new HashSet<>();

    CaptureResolver(CaptureResolver parentResolver, BindingLookup bindingLookup) {
        this.parentResolver = parentResolver;
        this.bindingLookup = bindingLookup;
        this.capturedBindings = new LinkedHashMap<>();
    }

    private CaptureBinding addBinding(String name, CaptureSource source) {
        CaptureBinding binding = new CaptureBinding(capturedBindings.size(), source);
        capturedBindings.put(name, binding);
        return binding;
    }

    /**
     * How many scope objects are around the nearest binding of each name that the functions enclosing this one bind,
     * for the names whose bindings have any around them.
     *
     * @return the numbers, by name
     */
    Map<String, Integer> collectOuterBindingLevels() {
        Map<String, Integer> levels = new HashMap<>();
        for (CaptureResolver resolver = parentResolver; resolver != null; resolver = resolver.parentResolver) {
            resolver.bindingLookup.collectBindingLevels(levels);
        }
        return levels;
    }

    /**
     * Where the binding of a name is, as the number of scope objects around it, in this function and those enclosing
     * it: these are farther than the binding, and any other scope object is nearer.
     *
     * @param name
     *            the name
     * @return the number, or -1 when no function binds the name, so every scope object is nearer than its binding
     */
    int findBindingWithLevel(String name) {
        for (CaptureResolver resolver = this; resolver != null; resolver = resolver.parentResolver) {
            int level = resolver.bindingLookup.findBindingWithLevel(name);
            if (level >= 0) {
                return level;
            }
        }
        return -1;
    }

    Integer findCapturedBindingIndex(String name) {
        CaptureBinding binding = capturedBindings.get(name);
        return binding != null ? binding.slot() : null;
    }

    int getCapturedBindingCount() {
        return capturedBindings.size();
    }

    String[] getCapturedBindingNamesBySlot() {
        if (capturedBindings.isEmpty()) {
            return null;
        }
        String[] capturedBindingNames = new String[capturedBindings.size()];
        for (var entry : capturedBindings.entrySet()) {
            capturedBindingNames[entry.getValue().slot()] = entry.getKey();
        }
        return capturedBindingNames;
    }

    Collection<CaptureBinding> getCapturedBindings() {
        return capturedBindings.values();
    }

    /**
     * The names of the captured bindings that source text can name, of one kind.
     *
     * @param kind
     *            the test for the kind
     * @return the names
     */
    Set<String> getCapturedNames(Predicate<CaptureSource> kind) {
        Set<String> names = Set.of();
        for (var entry : capturedBindings.entrySet()) {
            if (kind.test(entry.getValue().source()) && !entry.getKey().startsWith("#")) {
                if (names.isEmpty()) {
                    names = new HashSet<>();
                }
                names.add(entry.getKey());
            }
        }
        return names;
    }

    /**
     * Build capture source info and set it on the template function. Instead of emitting GET_LOCAL/GET_VAR_REF opcodes
     * to push values onto the stack, we store the capture source information in the template function so FCLOSURE can
     * create VarRef objects directly from the parent frame at runtime. This enables reference-based closure capture
     * (mutations visible across closures).
     */
    void initializeTemplate(JSBytecodeFunction templateFunction) {
        int captureCount = getCapturedBindingCount();
        if (captureCount == 0) {
            return;
        }
        int[] captureSourceInfos = new int[captureCount];
        int i = 0;
        for (CaptureResolver.CaptureBinding binding : getCapturedBindings()) {
            if (binding.source().type() == CaptureResolver.CaptureSourceType.LOCAL) {
                // Positive value = LOCAL capture at this index
                captureSourceInfos[i] = binding.source().index();
            } else {
                // Negative value = VAR_REF capture, encoded as -(index + 1)
                captureSourceInfos[i] = -(binding.source().index() + 1);
            }
            i++;
        }
        templateFunction.setCaptureSourceInfos(captureSourceInfos);
        templateFunction.setCapturedVarNames(getCapturedBindingNamesBySlot());
    }

    /** Whether a function in this one uses a variable, among those that have been compiled. */
    boolean isLocalShared(int index, String name) {
        return sharedLocals.contains(new SharedLocal(index, name));
    }

    private CaptureBinding resolveBinding(String name) {
        CaptureBinding binding = capturedBindings.get(name);
        if (binding != null || parentResolver == null) {
            return binding;
        }
        CaptureSource captureSource = parentResolver.resolveSlot(name);
        if (captureSource == null) {
            return null;
        }
        if (captureSource.isLocal()) {
            parentResolver.shareLocal(captureSource.index(), name);
        }
        return addBinding(name, captureSource);
    }

    Integer resolveCapturedBindingIndex(String name) {
        CaptureBinding binding = resolveBinding(name);
        return binding == null ? null : binding.slot();
    }

    /** Resolve a slot in this function, capturing from the parent only when there is no local. */
    CaptureSource resolveSlot(String name) {
        CaptureSource local = bindingLookup.findBinding(name);
        if (local != null) {
            return local;
        }
        CaptureBinding binding = resolveBinding(name);
        return binding == null
                ? null
                : new CaptureSource(CaptureSourceType.VAR_REF, binding.slot(), binding.source().immutable(),
                        binding.source().functionName(), binding.source().imported());
    }

    /** Record that a variable is one that V8 keeps in a context instead of a register. */
    void shareLocal(int index, String name) {
        sharedLocals.add(new SharedLocal(index, name));
    }

    /** The bindings of one function. */
    interface BindingLookup {
        /** Add the bindings with scope objects around them to the map, unless a nearer one of the name is there. */
        void collectBindingLevels(Map<String, Integer> levels);

        CaptureSource findBinding(String name);

        /** The number of scope objects around the nearest binding of the name, or -1 when the function has none. */
        int findBindingWithLevel(String name);
    }

    record CaptureBinding(int slot, CaptureSource source) {
    }

    /**
     * Where a binding lives, as the function compiled sees it.
     *
     * @param type
     *            a local of the function or one of its captures
     * @param index
     *            the local slot or capture index
     * @param immutable
     *            a {@code const}, {@code using} or strict named function expression's own name, which a write throws
     *            for
     * @param functionName
     *            a sloppy named function expression's own name, which a write leaves alone, or throws for in strict
     *            code
     * @param imported
     *            an import of a module, which a write throws for even when the variable has no value yet
     */
    record CaptureSource(CaptureSourceType type, int index, boolean immutable, boolean functionName, boolean imported) {
        CaptureSource(CaptureSourceType type, int index, boolean immutable, boolean functionName) {
            this(type, index, immutable, functionName, false);
        }

        boolean isLocal() {
            return type == CaptureSourceType.LOCAL;
        }

        void emitRead(BytecodeEmitter emitter, boolean checked) {
            Opcode opcode = isLocal()
                    ? (checked ? Opcode.GET_LOC_CHECK : Opcode.GET_LOC)
                    : (checked ? Opcode.GET_VAR_REF_CHECK : Opcode.GET_VAR_REF);
            emitter.emitIntOperand(opcode, index);
        }

        void emitCheckedStore(BytecodeEmitter emitter, boolean keepValue, boolean checkLocal) {
            if (isLocal()) {
                Opcode opcode = keepValue
                        ? (checkLocal ? Opcode.SET_LOC_CHECK : Opcode.SET_LOC)
                        : (checkLocal ? Opcode.PUT_LOC_CHECK : Opcode.PUT_LOC);
                emitter.emitIntOperand(opcode, index);
            } else {
                if (keepValue) {
                    emitter.emitOpcode(Opcode.DUP);
                }
                emitter.emitIntOperand(Opcode.PUT_VAR_REF_CHECK, index);
            }
        }

        void emitConstError(BytecodeEmitter emitter, String name) {
            if (!imported) {
                emitRead(emitter, true);
                emitter.emitOpcode(Opcode.DROP);
            }
            emitter.emitConstAssignmentError(name);
        }
    }

    enum CaptureSourceType {
        LOCAL,
        VAR_REF
    }

    /** A variable of a function. Variables of separate scopes can have the same slot. */
    private record SharedLocal(int index, String name) {
    }
}
