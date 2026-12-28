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

import com.caoccao.qjs4j.compilation.ast.WithStatement;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.vm.bytecode.ScopeObject;
import com.caoccao.qjs4j.vm.opcode.Opcode;

/**
 * Compiles with-statement AST nodes into bytecode.
 */
final class WithStatementCompiler {
    private WithStatementCompiler() {
    }

    static void compile(CompilerContext compilerContext, WithStatement withStatement) {
        if (compilerContext.strictMode) {
            throw new JSSyntaxErrorException("Strict mode code may not include a with statement",
                    withStatement.getLocation());
        }

        if (compilerContext.evalReturnLocalIndex >= 0) {
            // Default with completion value is undefined.
            compilerContext.emitter.emitUndefinedLocal(compilerContext.evalReturnLocalIndex);
        }

        compilerContext.scopeManager.enterScope();
        compilerContext.compileExpression(withStatement.getObject());
        compilerContext.emitter.emitOpcode(Opcode.TO_OBJECT);
        compilerContext.enterScopeObject(ScopeObject.Kind.WITH, withStatement.containsClosure());
        boolean savedIsLastInProgram = compilerContext.isLastInProgram;
        compilerContext.isLastInProgram = false;
        try {
            if (withStatement.getBody() != null) {
                compilerContext.compileStatement(withStatement.getBody());
            }
        } finally {
            compilerContext.isLastInProgram = savedIsLastInProgram;
            // The local keeps the object: closures that the body created resolve names on it later.
            compilerContext.scopeManager.withLevel--;
            compilerContext.scopeObjectManager.pop();
        }

        UsingScopeCompiler.emitCurrentScopeUsingDisposal(compilerContext);
        compilerContext.scopeManager.exitScope();
    }
}
