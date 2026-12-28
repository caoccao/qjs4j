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

import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.List;

/**
 * A reference to a variable that a scope object nearer than its binding may have, such as the object of a {@code with}
 * statement. Evaluating the reference finds the object, and the reference keeps it: what runs before the assignment,
 * such as its right-hand side, can delete the property.
 * <p>
 * On the operand stack the reference is an object and the name. When no scope object has the name, the object stands
 * for the binding, or is undefined when nothing binds it. For a binding that cannot change it is undefined too, and the
 * code tells the two apart, as it knows the binding.
 */
final class WithReference {
    private final CompilerContext compilerContext;
    private final BytecodeEmitter emitter;
    /** The binding, when a write to it throws or is ignored. */
    private final CaptureResolver.CaptureSource fixedBinding;
    private final String name;

    private WithReference(CompilerContext compilerContext, String name) {
        this.compilerContext = compilerContext;
        this.emitter = compilerContext.emitter;
        this.name = name;
        var slot = compilerContext.captureResolver.resolveSlot(name);
        fixedBinding = slot != null && (slot.immutable() || slot.functionName()) ? slot : null;
    }

    /** Evaluate the reference. Stack: -> object name */
    void emit() {
        List<Integer> resolved = WithBindingCompiler.REFERENCE.emitCandidates(compilerContext, name);
        if (fixedBinding != null) {
            emitter.emitOpcode(Opcode.UNDEFINED);
            emitter.emitOpcodeAtom(Opcode.PUSH_ATOM_VALUE, name);
        } else {
            AssignmentExpressionCompiler.emitIdentifierReference(compilerContext, name);
        }
        emitter.patchJumps(resolved, emitter.currentOffset());
    }

    /** Evaluate the reference after the value it is assigned. Stack: value -> */
    void emitAssignment() {
        emit();
        emitter.emitOpcode(Opcode.ROT3L);
        emitWrite(false);
    }

    /** Stack: object name -> object name value */
    void emitRead() {
        if (fixedBinding == null) {
            emitter.emitOpcode(Opcode.GET_REF_VALUE);
            return;
        }
        emitter.emitOpcode(Opcode.SWAP);
        emitter.emitOpcode(Opcode.DUP);
        emitter.emitOpcode(Opcode.IS_UNDEFINED);
        int jumpToBinding = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitOpcode(Opcode.SWAP);
        emitter.emitOpcode(Opcode.GET_REF_VALUE);
        int jumpToEnd = emitter.beginAlternate(jumpToBinding);
        emitter.emitOpcode(Opcode.SWAP);
        fixedBinding.emitRead(emitter, fixedBinding.immutable());
        emitter.patchJumpToHere(jumpToEnd);
    }

    private void emitStore(boolean keepValue) {
        // QuickJS folds INSERT3, PUT_REF_VALUE, DROP into PUT_REF_VALUE when the result is unused.
        if (keepValue) {
            emitter.emitOpcode(Opcode.INSERT3);
        }
        emitter.emitOpcode(Opcode.PUT_REF_VALUE);
    }

    /** Assign the value. Stack: object name value -> value when it is kept, object name value -> otherwise */
    void emitWrite(boolean keepValue) {
        if (fixedBinding == null) {
            emitStore(keepValue);
            return;
        }
        emitter.emitOpcode(Opcode.ROT3L);
        emitter.emitOpcode(Opcode.DUP);
        emitter.emitOpcode(Opcode.IS_UNDEFINED);
        int jumpToBinding = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitOpcode(Opcode.ROT3R);
        emitStore(keepValue);
        int jumpToEnd = emitter.beginAlternate(jumpToBinding);
        // Stack: name value undefined
        emitter.emitOpcode(Opcode.DROP);
        emitter.emitOpcode(Opcode.NIP);
        if (fixedBinding.functionName()) {
            AssignmentExpressionCompiler.emitFunctionNameStore(compilerContext, fixedBinding, name, keepValue);
        } else {
            fixedBinding.emitConstError(emitter, name);
        }
        emitter.patchJumpToHere(jumpToEnd);
    }

    /**
     * The reference to assign a name through, when a scope object is nearer than the binding of the name.
     *
     * @return the reference, or null when the name can only be its binding
     */
    static WithReference find(CompilerContext compilerContext, String name) {
        return WithBindingCompiler.hasNearerObject(compilerContext, name)
                ? new WithReference(compilerContext, name)
                : null;
    }
}
