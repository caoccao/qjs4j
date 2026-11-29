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
import com.caoccao.qjs4j.core.JSArguments;
import com.caoccao.qjs4j.vm.Opcode;

/**
 * Compiles Identifier destructuring assignment targets into bytecode.
 */
final class IdentifierDestructuringAssignmentCompiler {

    private IdentifierDestructuringAssignmentCompiler() {
    }

    static void compile(CompilerContext compilerContext, Identifier id) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // Stack: [value]
        // Assign value to identifier and pop value from stack
        String name = id.getName();
        if (JSArguments.NAME.equals(name) && compilerContext.hasEnclosingArgumentsBinding
                && compilerContext.scopeManager.findLocalInScopes(name) == null) {
            compilerContext.scopeManager.currentScope().declareLocal(name);
        }
        var slot = compilerContext.captureResolver.resolveSlot(name);
        if (slot == null) {
            emitter.emitOpcodeAtom(Opcode.MAKE_VAR_REF, name);
            emitter.emitStoreValueBelowReference();
        } else if (slot.immutable()) {
            slot.emitConstError(emitter, name);
        } else {
            slot.emitCheckedStore(emitter, false, compilerContext.tdzLocals.contains(name));
        }
    }
}
