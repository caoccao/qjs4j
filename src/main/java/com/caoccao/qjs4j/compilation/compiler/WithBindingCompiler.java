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

import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.bytecode.ScopeObject;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.ArrayList;
import java.util.List;

/**
 * Emits the lookup of a name on the scope objects that are nearer than its binding: the objects of {@code with}
 * statements, whose {@code Symbol.unscopables} counts, and the variables of functions that call eval.
 */
enum WithBindingCompiler {
    CALL,
    DELETE,
    READ,
    REFERENCE,
    /** A read that gives undefined for a name that nothing binds. */
    TYPEOF;

    /** A candidate that has the name branches past the remaining ones and the fallback. */
    private void emitCandidate(CompilerContext compilerContext, ScopeObject object, String name,
            List<Integer> resolved) {
        compilerContext.captureResolver.resolveSlot(object.binding()).emitRead(compilerContext.emitter, false);
        Fallback fallback = object.kind() != ScopeObject.Kind.WITH
                ? new Fallback(emitHasPropertyTest(compilerContext.emitter, name), -1)
                : emitHasBinding(compilerContext, name);
        switch (this) {
            case READ, CALL, TYPEOF -> emitRead(compilerContext, name, object, resolved);
            case DELETE, REFERENCE -> {
                compilerContext.emitter.emitPushConstant(new JSString(name));
                if (this == DELETE) {
                    compilerContext.emitter.emitOpcode(Opcode.DELETE);
                }
            }
        }
        resolved.add(compilerContext.emitter.emitJump(Opcode.GOTO));
        fallback.begin(compilerContext.emitter);
    }

    /**
     * Check the scope objects that are nearer than the binding of the name, innermost first. The code after this runs
     * when none of them has it.
     *
     * @return the jumps taken when one has it, to patch
     */
    List<Integer> emitCandidates(CompilerContext compilerContext, String name) {
        List<Integer> resolved = new ArrayList<>();
        int bindingLevel = compilerContext.captureResolver.findBindingWithLevel(name);
        int level = compilerContext.scopeManager.withLevel;
        for (ScopeObject object : compilerContext.scopeObjectManager.getObjects()) {
            if (--level < bindingLevel) {
                break;
            }
            emitCandidate(compilerContext, object, name, resolved);
        }
        return resolved;
    }

    /** Read the name. Stack: -> value, or, for a call, -> value receiver */
    void emitLookup(CompilerContext compilerContext, String name) {
        List<Integer> resolved = emitCandidates(compilerContext, name);
        IdentifierCompiler.emitBindingRead(compilerContext, name, this);
        if (this == CALL) {
            compilerContext.emitter.emitOpcode(Opcode.UNDEFINED);
        }
        compilerContext.emitter.patchJumps(resolved, compilerContext.emitter.currentOffset());
    }

    /**
     * Read the name from the scope object that has it. For the object of a with statement, GetBindingValue repeats
     * HasProperty because the unscopables lookup can remove the property.
     */
    private void emitRead(CompilerContext compilerContext, String name, ScopeObject object, List<Integer> resolved) {
        BytecodeEmitter emitter = compilerContext.emitter;
        if (object.kind() != ScopeObject.Kind.WITH) {
            // Finding a variable runs no code that could delete it, and a call gets no receiver.
            emitter.emitOpcodeAtom(Opcode.GET_FIELD, name);
            if (this == CALL) {
                emitter.emitOpcode(Opcode.UNDEFINED);
            }
            return;
        }
        int jumpToMissingBinding = emitHasPropertyTest(emitter, name);
        emitter.emitOpcodeAtom(this == CALL ? Opcode.GET_FIELD2 : Opcode.GET_FIELD, name);
        if (this == CALL) {
            emitter.emitOpcode(Opcode.SWAP);
        }
        resolved.add(emitter.emitJump(Opcode.GOTO));

        emitter.patchJumpToHere(jumpToMissingBinding);
        if (this == CALL && !compilerContext.strictMode) {
            // Stack: withObject -> undefined, withObject (preserve the call receiver).
            emitter.emitOpcode(Opcode.UNDEFINED);
            emitter.emitOpcode(Opcode.SWAP);
        } else {
            emitter.emitOpcode(Opcode.DROP);
            // V8 has typeof give undefined in strict code too.
            if (compilerContext.strictMode && this != TYPEOF) {
                emitter.emitThrowError(name + " is not defined", BytecodeOperands.THROW_ERROR_REFERENCE);
            } else {
                emitter.emitOpcode(Opcode.UNDEFINED);
            }
        }
    }

    static void emitDelete(CompilerContext compilerContext, String name, boolean nonDeletable) {
        // A name that no function binds has its variables of eval code deleted by DELETE_VAR.
        List<Integer> resolved = nonDeletable || hasNearerObject(compilerContext, name)
                ? DELETE.emitCandidates(compilerContext, name)
                : List.of();
        if (nonDeletable) {
            compilerContext.emitter.emitOpcode(Opcode.PUSH_FALSE);
        } else {
            compilerContext.emitter.emitOpcodeAtom(Opcode.DELETE_VAR, name);
        }
        compilerContext.emitter.patchJumps(resolved, compilerContext.emitter.currentOffset());
    }

    /** On success, the with-object remains on the stack. Both failure paths enter the same fallback. */
    static Fallback emitHasBinding(CompilerContext compilerContext, String name) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int jumpToFallback = emitHasPropertyTest(emitter, name);
        emitter.emitOpcode(Opcode.DUP);
        emitter.emitPushConstant(JSSymbol.UNSCOPABLES);
        emitter.emitOpcode(Opcode.GET_ARRAY_EL);
        int[] jumpToResolveWithoutUnscopables = emitWithUnscopablesSkipJumps(compilerContext);
        emitter.emitPushConstant(new JSString(name));
        emitter.emitOpcode(Opcode.GET_ARRAY_EL);
        int jumpToFallbackWhenBlocked = emitter.emitJump(Opcode.IF_TRUE);

        int jumpToGetBindingValue = emitter.emitJump(Opcode.GOTO);

        int resolveWithoutUnscopablesOffset = emitter.currentOffset();
        for (int jumpOffset : jumpToResolveWithoutUnscopables) {
            emitter.patchJump(jumpOffset, resolveWithoutUnscopablesOffset);
        }
        emitter.emitOpcode(Opcode.DROP);

        emitter.patchJumpToHere(jumpToGetBindingValue);
        return new Fallback(jumpToFallback, jumpToFallbackWhenBlocked);
    }

    static int emitHasPropertyTest(BytecodeEmitter emitter, String name) {
        emitter.emitOpcode(Opcode.DUP);
        emitter.emitPushConstant(new JSString(name));
        emitter.emitOpcode(Opcode.ROT3L);
        emitter.emitOpcode(Opcode.IN);
        return emitter.emitJump(Opcode.IF_FALSE);
    }

    private static int[] emitWithUnscopablesSkipJumps(CompilerContext compilerContext) {
        compilerContext.emitter.emitOpcode(Opcode.DUP);
        compilerContext.emitter.emitOpcode(Opcode.IS_UNDEFINED_OR_NULL);
        int jumpToResolveWithoutUnscopablesOnNullish = compilerContext.emitter.emitJump(Opcode.IF_TRUE);

        compilerContext.emitter.emitOpcode(Opcode.DUP);
        compilerContext.emitter.emitOpcode(Opcode.TYPEOF);
        compilerContext.emitter.emitPushConstant(new JSString("object"));
        compilerContext.emitter.emitOpcode(Opcode.STRICT_EQ);
        int jumpToCheckBlockedWhenObject = compilerContext.emitter.emitJump(Opcode.IF_TRUE);

        compilerContext.emitter.emitOpcode(Opcode.DUP);
        compilerContext.emitter.emitOpcode(Opcode.TYPEOF);
        compilerContext.emitter.emitPushConstant(new JSString("function"));
        compilerContext.emitter.emitOpcode(Opcode.STRICT_EQ);
        int jumpToResolveWithoutUnscopablesOnPrimitive = compilerContext.emitter.emitJump(Opcode.IF_FALSE);

        compilerContext.emitter.patchJumpToHere(jumpToCheckBlockedWhenObject);
        return new int[]{jumpToResolveWithoutUnscopablesOnNullish, jumpToResolveWithoutUnscopablesOnPrimitive};
    }

    /**
     * Whether a scope object is nearer than the binding of a name, so that the name has to be looked up on it.
     * <p>
     * The variables of eval code do not always count. The lookup of a name that no function binds finds them itself,
     * except those of a parameter list, and so do the instructions that name a captured variable for those of the
     * running function. They do count for a local that they hide, a parameter or the function's own name, and for a
     * binding that cannot change, as it is known when the code is compiled that a write to it fails.
     */
    static boolean hasNearerObject(CompilerContext compilerContext, String name) {
        int level = compilerContext.scopeManager.withLevel;
        if (level == 0) {
            return false;
        }
        int bindingLevel = compilerContext.captureResolver.findBindingWithLevel(name);
        for (ScopeObject object : compilerContext.scopeObjectManager.getObjects()) {
            if (--level < bindingLevel) {
                return false;
            }
            boolean ownVariables = object.kind() != ScopeObject.Kind.WITH && level >= compilerContext.outerWithLevel;
            if (object.kind() == ScopeObject.Kind.WITH
                    || object.kind() == ScopeObject.Kind.PARAMETER_VARIABLES && !ownVariables) {
                return true;
            }
            CaptureResolver.CaptureSource slot = compilerContext.captureResolver.resolveSlot(name);
            if (slot != null && (!ownVariables || slot.isLocal() || slot.immutable() || slot.functionName())) {
                return true;
            }
        }
        return false;
    }

    /** The jumps taken when an object does not have a name, the second one -1 when unscopables do not matter. */
    record Fallback(int missingProperty, int blockedByUnscopables) {
        void begin(BytecodeEmitter emitter) {
            emitter.patchJumpToHere(missingProperty);
            if (blockedByUnscopables >= 0) {
                emitter.patchJumpToHere(blockedByUnscopables);
            }
            emitter.emitOpcode(Opcode.DROP);
        }
    }
}
