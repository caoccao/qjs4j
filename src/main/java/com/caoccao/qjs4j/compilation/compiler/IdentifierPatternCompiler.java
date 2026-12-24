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

import com.caoccao.qjs4j.compilation.ast.Identifier;
import com.caoccao.qjs4j.vm.opcode.Opcode;

/**
 * Compiles Identifier pattern assignments into bytecode. Handles var/let/const declarations, global scope, TDZ and
 * with-objects.
 */
final class IdentifierPatternCompiler {

    private IdentifierPatternCompiler() {
    }

    /**
     * Give the value to the variable a {@code var} declaration names. It exists already, a local of the function or a
     * global variable, and the name can also be a scope object's property or a catch parameter in between.
     * <p>
     * Stack: value ->
     */
    private static void assignVariable(CompilerContext compilerContext, String name) {
        WithReference reference = WithReference.find(compilerContext, name);
        if (reference != null) {
            reference.emitAssignment();
            return;
        }
        Integer local = compilerContext.scopeManager.findLocalInScopes(name);
        if (local != null) {
            compilerContext.emitter.emitPutLocal(local);
        } else {
            compilerContext.emitter.emitOpcodeAtom(Opcode.PUT_VAR, name);
        }
    }

    /** Stack: value -> */
    static void compile(CompilerContext compilerContext, Identifier id) {
        String name = id.getName();
        if (compilerContext.useExistingBindingInParentScopes) {
            assignVariable(compilerContext, name);
            return;
        }
        // A lexical declaration names a binding of the current scope, whatever the scopes around it bind.
        Integer local;
        if (!compilerContext.inGlobalScope) {
            local = compilerContext.scopeManager.currentScope().declareLocal(name);
        } else {
            // A let or const of a script is a local only where it was declared as one for its temporal dead zone.
            local = compilerContext.tdzLocals.contains(name)
                    ? compilerContext.scopeManager.findLocalInScopes(name)
                    : null;
        }
        if (local != null) {
            compilerContext.emitter.emitPutLocal(local);
        } else {
            compilerContext.emitter.emitOpcodeAtom(Opcode.PUT_VAR, name);
        }
    }
}
