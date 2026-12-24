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
    REFERENCE,
    /** A read that gives undefined for a name that nothing binds. */
    TYPEOF;

    /** Check the function's own with objects that are nearer than the binding of the name, innermost first. */
    private void emitActive(CompilerContext ctx, String name, List<Integer> resolved) {
        int bindingLevel = ctx.captureResolver.findBindingWithLevel(name);
        int level = ctx.scopeManager.withLevel;
        for (int local : ctx.withObjectManager.getActiveLocals()) {
            if (--level < bindingLevel) {
                break;
            }
            ctx.emitter.emitGetLocal(local);
            emitCandidate(ctx, name, resolved);
        }
    }

    /** Each successful candidate branches past the remaining environments and the fallback. */
    private void emitCandidate(CompilerContext ctx, String name, List<Integer> resolved) {
        Fallback fallback = emitHasBinding(ctx, name);
        switch (this) {
            case READ, CALL, TYPEOF -> emitRead(ctx, name, resolved);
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

    /** Read the name as a captured or a global variable, once no with object has it. */
    void emitFallback(CompilerContext ctx, String name) {
        IdentifierCompiler.emitCapturedOrGlobalIdentifierLookup(ctx, name,
                this == TYPEOF ? Opcode.GET_VAR_UNDEF : Opcode.GET_VAR);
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
        emitFallback(ctx, name);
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
            emitFallback(ctx, name);
        } else {
            IdentifierCompiler.emitIdentifierLookupWithoutWith(ctx, name, this == CALL ? READ : this);
        }
        emitDefaultReceiver(ctx.emitter);
        ctx.emitter.patchJumps(resolved, ctx.emitter.currentOffset());
    }

    /** GetBindingValue repeats HasProperty because the unscopables lookup can remove the property. */
    private void emitRead(CompilerContext compilerContext, String name, List<Integer> resolved) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean forCall = this == CALL;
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
            // V8 has typeof give undefined in strict code too.
            if (compilerContext.strictMode && this != TYPEOF) {
                emitter.emitThrowError(name + " is not defined", BytecodeOperands.THROW_ERROR_REFERENCE);
            } else {
                emitter.emitOpcode(Opcode.UNDEFINED);
            }
        }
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

    /** Whether a with object is nearer than the binding of a name, so the name can resolve on it. */
    static boolean hasNearerObject(CompilerContext ctx, String name) {
        int level = ctx.scopeManager.withLevel;
        return level > 0 && level > ctx.captureResolver.findBindingWithLevel(name);
    }

    record Fallback(int missingProperty, int blockedByUnscopables) {
        void begin(BytecodeEmitter emitter) {
            emitter.patchJumpToHere(missingProperty);
            emitter.patchJumpToHere(blockedByUnscopables);
            emitter.emitOpcode(Opcode.DROP);
        }
    }
}
