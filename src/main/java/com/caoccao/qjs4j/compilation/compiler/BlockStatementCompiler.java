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

import java.util.Set;

final class BlockStatementCompiler {
    private BlockStatementCompiler() {
    }

    static void compile(CompilerContext compilerContext, BlockStatement block) {
        if (block.getBody().isEmpty()) {
            return;
        }
        compilerContext.pushState();
        compilerContext.scopeManager.enterScope();
        compilerContext.inGlobalScope = false;

        boolean hasUsingDeclarations = StatementCompiler.predeclareLexicalBindings(compilerContext, block.getBody(),
                false);

        // Phase 2: hoist function declarations after lexical bindings exist,
        // so nested function bodies resolve captures against block-scoped names.
        // Also handles labeled function declarations (e.g., "l: function f() {}")
        // per Annex B.3.2.
        // Suppress Annex B var store during hoisting — it's deferred to the source position.
        compilerContext.suppressAnnexBVarStore = true;
        StatementCompiler.hoistBlockFunctions(compilerContext, block.getBody());
        compilerContext.suppressAnnexBVarStore = false;

        // Set up CATCH handler for exception-safe using disposal.
        // The CATCH is emitted BEFORE Phase 3 so the CatchOffset is below all
        // statement values. Each statement is net-zero stack effect, so the
        // CatchOffset stays at the bottom.
        int usingCatchJump = UsingScopeCompiler.beginUsingScope(compilerContext, hasUsingDeclarations);

        // Phase 3: compile non-function statements in source order.
        // For function declarations, emit the Annex B var store at the source position
        // (the function itself was already hoisted in Phase 2).
        StatementCompiler.compileBlockStatements(compilerContext, block.getBody());

        UsingScopeCompiler.finishUsingScope(compilerContext, usingCatchJump, false);
        compilerContext.scopeManager.exitScope();
        compilerContext.popState();
    }
}
