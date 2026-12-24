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

import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.ArrayList;
import java.util.List;

/** Emits the HasBinding checks for a with environment, including Symbol.unscopables. */
enum WithBindingCompiler {
    CALL,
    DELETE,
    READ,
    REFERENCE;

    private void emitActive(CompilerContext ctx, String name, List<Integer> resolved) {
        for (int local : ctx.withObjectManager.getActiveLocals()) {
            ctx.emitter.emitGetLocal(local);
            emitCandidate(ctx, name, resolved);
        }
    }

    /** Each successful candidate branches past the remaining environments and the fallback. */
    private void emitCandidate(CompilerContext ctx, String name, List<Integer> resolved) {
        Fallback fallback = emitHasBinding(ctx, name);
        switch (this) {
            case READ, CALL -> emitRead(ctx, name, this == CALL, resolved);
            case DELETE, REFERENCE -> {
                ctx.emitter.emitPushConstant(new JSString(name));
                if (this == DELETE) {
                    ctx.emitter.emitOpcode(Opcode.DELETE);
                }
            }
        }
        resolved.add(ctx.emitter.emitJump(Opcode.GOTO));
        fallback.begin(ctx.emitter);
    }

    private void emitDefaultReceiver(BytecodeEmitter emitter) {
        if (this == CALL) {
            emitter.emitOpcode(Opcode.UNDEFINED);
        }
    }

    /**
     * Check the with objects of enclosing functions that are nearer than the binding of the name: those of the
     * functions from the one that binds it inwards. A function's arguments binding, say, comes before the with objects
     * around the function.
     */
    private void emitInherited(CompilerContext ctx, String name, List<Integer> resolved) {
        int bindingLevel = ctx.captureResolver.findBindingWithLevel(name);
        for (String binding : ctx.withObjectManager.getInheritedBindingNames()) {
            if (WithObjectManager.levelOf(binding) < bindingLevel) {
                continue;
            }
            if (emitInheritedWithObject(ctx, binding)) {
                emitCandidate(ctx, name, resolved);
            }
        }
    }

    void emitInheritedLookup(CompilerContext ctx, String name) {
        List<Integer> resolved = new ArrayList<>();
        emitInherited(ctx, name, resolved);
        IdentifierCompiler.emitCapturedOrGlobalIdentifierLookup(ctx, name, Opcode.GET_VAR);
        emitDefaultReceiver(ctx.emitter);
        ctx.emitter.patchJumps(resolved, ctx.emitter.currentOffset());
    }

    void emitLookup(CompilerContext ctx, String name) {
        if (!ctx.withObjectManager.hasActiveWithObject()) {
            emitInheritedLookup(ctx, name);
            return;
        }
        List<Integer> resolved = new ArrayList<>();
        emitActive(ctx, name, resolved);
        if (this == CALL && !ctx.withObjectManager.getInheritedBindingNames().isEmpty()
                && !IdentifierCompiler.resolvesInFunction(ctx, name)) {
            // An enclosing function's with object is the receiver too when the name resolves on it.
            emitInherited(ctx, name, resolved);
            IdentifierCompiler.emitCapturedOrGlobalIdentifierLookup(ctx, name, Opcode.GET_VAR);
        } else {
            IdentifierCompiler.emitIdentifierLookupWithoutWith(ctx, name);
        }
        emitDefaultReceiver(ctx.emitter);
        ctx.emitter.patchJumps(resolved, ctx.emitter.currentOffset());
    }

    void emitReference(CompilerContext ctx, String name) {
        List<Integer> resolved = new ArrayList<>();
        emitActive(ctx, name, resolved);
        emitInherited(ctx, name, resolved);
        AssignmentExpressionCompiler.emitDirectIdentifierReference(ctx, name);
        ctx.emitter.patchJumps(resolved, ctx.emitter.currentOffset());
    }

    static void emitDelete(CompilerContext ctx, String name, boolean nonDeletable) {
        if (!ctx.withObjectManager.hasVisibleWithObject()) {
            emitDeleteFallback(ctx.emitter, name, nonDeletable);
            return;
        }
        List<Integer> resolved = new ArrayList<>();
        if (ctx.withObjectManager.hasActiveWithObject()) {
            DELETE.emitActive(ctx, name, resolved);
        } else {
            DELETE.emitInherited(ctx, name, resolved);
        }
        emitDeleteFallback(ctx.emitter, name, nonDeletable);
        ctx.emitter.patchJumps(resolved, ctx.emitter.currentOffset());
    }

    private static void emitDeleteFallback(BytecodeEmitter emitter, String name, boolean nonDeletable) {
        if (nonDeletable) {
            emitter.emitOpcode(Opcode.PUSH_FALSE);
        } else {
            emitter.emitOpcodeAtom(Opcode.DELETE_VAR, name);
        }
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

    private static boolean emitInheritedWithObject(CompilerContext compilerContext, String bindingName) {
        BytecodeEmitter emitter = compilerContext.emitter;
        Integer localIndex = compilerContext.scopeManager.findLocalInScopes(bindingName);
        if (localIndex != null) {
            emitter.emitGetLocal(localIndex);
            return true;
        }
        Integer capturedIndex = compilerContext.captureResolver.resolveCapturedBindingIndex(bindingName);
        if (capturedIndex != null) {
            emitter.emitIntOperand(Opcode.GET_VAR_REF, capturedIndex);
            return true;
        }
        return false;
    }

    /** GetBindingValue repeats HasProperty because the unscopables lookup can remove the property. */
    private static void emitRead(CompilerContext compilerContext, String name, boolean forCall,
            List<Integer> resolved) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int jumpToMissingBinding = emitHasPropertyTest(emitter, name);
        emitter.emitOpcodeAtom(forCall ? Opcode.GET_FIELD2 : Opcode.GET_FIELD, name);
        if (forCall) {
            emitter.emitOpcode(Opcode.SWAP);
        }
        resolved.add(emitter.emitJump(Opcode.GOTO));

        emitter.patchJumpToHere(jumpToMissingBinding);
        if (forCall && !compilerContext.strictMode) {
            // Stack: withObject -> undefined, withObject (preserve the call receiver).
            emitter.emitOpcode(Opcode.UNDEFINED);
            emitter.emitOpcode(Opcode.SWAP);
        } else {
            emitter.emitOpcode(Opcode.DROP);
            if (compilerContext.strictMode) {
                emitter.emitThrowError(name + " is not defined", BytecodeOperands.THROW_ERROR_REFERENCE);
            } else {
                emitter.emitOpcode(Opcode.UNDEFINED);
            }
        }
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

    record Fallback(int missingProperty, int blockedByUnscopables) {
        void begin(BytecodeEmitter emitter) {
            emitter.patchJumpToHere(missingProperty);
            emitter.patchJumpToHere(blockedByUnscopables);
            emitter.emitOpcode(Opcode.DROP);
        }
    }
}
