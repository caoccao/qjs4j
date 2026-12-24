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

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

/**
 * Handles compilation of identifier expressions and with-scope-aware identifier resolution for reads, calls, and
 * deletes.
 */
final class IdentifierCompiler {
    private IdentifierCompiler() {
    }

    static void compile(CompilerContext compilerContext, Identifier identifier) {
        compile(compilerContext, identifier, WithBindingCompiler.READ);
    }

    /**
     * Read an identifier.
     *
     * @param lookup
     *            {@link WithBindingCompiler#READ}, or {@link WithBindingCompiler#TYPEOF} for the operand of
     *            {@code typeof}
     */
    static void compile(CompilerContext compilerContext, Identifier identifier, WithBindingCompiler lookup) {
        BytecodeEmitter emitter = compilerContext.emitter;
        String name = identifier.getName();
        // Handle 'this' keyword
        if (JSKeyword.THIS.equals(name)) {
            emitter.emitOpcode(Opcode.PUSH_THIS);
            return;
        }

        // Handle 'new.target' meta-property
        if ("new.target".equals(name)) {
            if (compilerContext.classFieldEvalContext || compilerContext.inClassFieldInitializer) {
                // ES2024: eval in class field initializer treats new.target as undefined
                emitter.emitOpcode(Opcode.UNDEFINED);
            } else {
                emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_NEW_TARGET);
            }
            return;
        }

        // Handle 'import.meta' meta-property
        if ("import.meta".equals(name)) {
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_IMPORT_META);
            return;
        }

        // A read that can throw a ReferenceError — of a global, a captured binding or a binding still in its
        // temporal dead zone — reports the identifier's position in a stack trace, as V8 does. A plain local
        // read cannot throw, so it records nothing.
        if (compilerContext.scopeManager.findLocalInScopes(name) == null || compilerContext.tdzLocals.contains(name)) {
            emitter.emitSourcePosition(identifier.getLocation());
        }

        if (compilerContext.withObjectManager.hasActiveWithObject()) {
            lookup.emitLookup(compilerContext, name);
            return;
        }

        emitIdentifierLookupWithoutWith(compilerContext, name, lookup);
    }

    /**
     * Emit the Annex B.3.3 var-scope store for a function declaration. In global scope, uses PUT_VAR (global object
     * property). In function scope, uses PUT_LOCAL to the function-scope local (bypassing the block-scoped lexical
     * binding).
     */
    static void emitAnnexBVarStore(CompilerContext compilerContext, String functionName) {
        BytecodeEmitter emitter = compilerContext.emitter;
        Integer local = compilerContext.inGlobalScope
                ? null
                : compilerContext.annexBFunctionScopeLocals.get(functionName);
        if (local == null) {
            compilerContext.emitTopLevelFunctionStore(functionName);
        } else {
            emitter.emitPutLocal(local);
        }
    }

    static void emitCapturedOrGlobalIdentifierLookup(CompilerContext compilerContext, String name,
            Opcode globalOpcode) {
        BytecodeEmitter emitter = compilerContext.emitter;
        Integer capturedIndex = compilerContext.captureResolver.resolveCapturedBindingIndex(name);
        if (capturedIndex != null) {
            emitter.emitIntOperand(Opcode.GET_VAR_REF_CHECK, capturedIndex);
        } else {
            // Not found in local scopes, use global variable
            emitter.emitOpcodeAtom(globalOpcode, name);
        }
    }

    /**
     * Emit the Annex B.3.3 var store at the function declaration's source position. This copies the block-scoped
     * function value to the enclosing var-scope binding. Per spec, this happens when the FunctionDeclaration is
     * evaluated, not when hoisted.
     */
    static void emitDeferredAnnexBVarStore(CompilerContext compilerContext, FunctionDeclaration functionDeclaration) {
        if (functionDeclaration.getId() == null) {
            return;
        }
        String functionName = functionDeclaration.getId().getName();
        boolean isAnnexB = compilerContext.annexBFunctionNames.contains(functionName) && !functionDeclaration.isAsync()
                && !functionDeclaration.isGenerator()
                && !compilerContext.scopeManager.hasEnclosingBlockScopeLocal(functionName);
        if (!isAnnexB) {
            return;
        }
        // Load the function from its block-scope local, then store in var scope
        Integer blockLocalIndex = compilerContext.scopeManager.findLocalInScopes(functionName);
        if (blockLocalIndex != null) {
            compilerContext.emitter.emitGetLocal(blockLocalIndex);
            emitAnnexBVarStore(compilerContext, functionName);
        }
    }

    static void emitIdentifierLookupWithoutWith(CompilerContext compilerContext, String name,
            WithBindingCompiler lookup) {

        // Always check local scopes first, even in global scope (for nested blocks/loops)
        // This must happen BEFORE the 'arguments' special handling so that
        // explicit `var arguments` or `let arguments` declarations take precedence.
        // Following QuickJS: arguments is resolved through normal variable lookup first.
        Integer localIndex = compilerContext.scopeManager.findLocalInScopes(name);

        if (localIndex != null) {
            emitLocalRead(compilerContext, name, localIndex);
            return;
        }

        // An arrow function has no arguments binding of its own: like QuickJS, it resolves the name as any other, to a
        // capture of the arguments binding of the function it is in, or by name where none is.

        if (!compilerContext.withObjectManager.getInheritedBindingNames().isEmpty()) {
            lookup.emitInheritedLookup(compilerContext, name);
            return;
        }

        lookup.emitFallback(compilerContext, name);
    }

    static void emitLocalRead(CompilerContext compilerContext, String name, int index) {
        Opcode opcode = compilerContext.tdzLocals.contains(name) ? Opcode.GET_LOC_CHECK : Opcode.GET_LOC;
        compilerContext.emitter.emitOpcodeU16(opcode, index);
    }

    /**
     * Whether {@link #emitIdentifierLookupWithoutWith} resolves the name in the function itself, as a local, before an
     * enclosing function's with objects.
     */
    static boolean resolvesInFunction(CompilerContext compilerContext, String name) {
        return compilerContext.scopeManager.findLocalInScopes(name) != null;
    }
}
