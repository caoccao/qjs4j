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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSBytecodeFunction;
import com.caoccao.qjs4j.vm.Opcode;

import java.util.Collection;
import java.util.LinkedHashMap;

/**
 * Manages closure variable captures across nested functions.
 */
final class CaptureResolver {
    private final BindingLookup bindingLookup;
    private final LinkedHashMap<String, CaptureBinding> capturedBindings;
    private final CaptureResolver parentResolver;
    /** The number of with objects visible where the function begins, in the functions enclosing it. */
    int withLevel;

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
     * Where the function that binds a name begins, as the number of with objects visible there: the with objects of the
     * functions enclosing it are farther than the binding, and those of its own with statements and of the functions
     * between it and this one nearer, as their levels say.
     *
     * @param name
     *            the name
     * @return the number, or -1 when no function binds the name, so every with object is nearer than its binding
     */
    int findBindingWithLevel(String name) {
        for (CaptureResolver resolver = this; resolver != null; resolver = resolver.parentResolver) {
            if (resolver.bindingLookup.findBinding(name) != null) {
                return resolver.withLevel;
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

    private CaptureBinding resolveBinding(String name) {
        CaptureBinding binding = capturedBindings.get(name);
        if (binding != null || parentResolver == null) {
            return binding;
        }
        CaptureSource captureSource = parentResolver.resolveSlot(name);
        if (captureSource == null) {
            return null;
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
                        binding.source().functionName(), binding.source().varMarker());
    }

    @FunctionalInterface
    interface BindingLookup {
        CaptureSource findBinding(String name);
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
     * @param varMarker
     *            whether the function whose own name it is has the local of
     *            {@link JSBytecodeFunction#FUNCTION_NAME_VAR_LOCAL_PREFIX}, so an eval var can take the name over
     */
    record CaptureSource(CaptureSourceType type, int index, boolean immutable, boolean functionName,
            boolean varMarker) {
        boolean isLocal() {
            return type == CaptureSourceType.LOCAL;
        }

        void emitRead(BytecodeEmitter emitter, boolean checked) {
            Opcode op = isLocal()
                    ? (checked ? Opcode.GET_LOC_CHECK : Opcode.GET_LOC)
                    : (checked ? Opcode.GET_VAR_REF_CHECK : Opcode.GET_VAR_REF);
            emitter.emitIntOperand(op, index);
        }

        void emitCheckedStore(BytecodeEmitter emitter, boolean keepValue, boolean checkLocal) {
            if (isLocal()) {
                Opcode op = keepValue
                        ? (checkLocal ? Opcode.SET_LOC_CHECK : Opcode.SET_LOC)
                        : (checkLocal ? Opcode.PUT_LOC_CHECK : Opcode.PUT_LOC);
                emitter.emitIntOperand(op, index);
            } else {
                if (keepValue) {
                    emitter.emitOpcode(Opcode.DUP);
                }
                emitter.emitIntOperand(Opcode.PUT_VAR_REF_CHECK, index);
            }
        }

        void emitConstError(BytecodeEmitter emitter, String name) {
            emitRead(emitter, true);
            emitter.emitOpcode(Opcode.DROP);
            emitter.emitConstAssignmentError(name);
        }
    }

    enum CaptureSourceType {
        LOCAL,
        VAR_REF
    }
}
