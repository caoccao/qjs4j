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
import com.caoccao.qjs4j.vm.Opcode;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Bytecode for block-bodied functions, including hoisting and completion. */
enum FunctionBodyCompiler {
    ARROW("#arrow_return_"),
    METHOD("#method_return_"),
    ORDINARY("#function_return_");

    private final String returnLocalPrefix;

    FunctionBodyCompiler(String returnLocalPrefix) {
        this.returnLocalPrefix = returnLocalPrefix;
    }

    void compile(CompilerContext context, FunctionNode function, BlockStatement block, boolean async) {
        List<Statement> statements = block.getBody();
        // V8 gives the body's vars a scope of their own for any non-simple parameter list, which only an eval in the
        // body can tell from a single scope when the parameters contain no expression.
        boolean ownVarScope = function.getFunctionParams().hasNonSimpleParameters();
        CompilerScope savedVarDeclarationScopeOverride = context.varDeclarationScopeOverride;
        if (ownVarScope) {
            enterVarScope(context, statements, block.getHoistedDeclarations());
        }
        // Declare all var slots, the Annex B ones included, before compiling the functions that may capture them.
        CompilerAnalysis.hoistAllDeclarationsAsLocals(context, statements, block.getHoistedDeclarations());
        if (this != METHOD) {
            CompilerAnalysis.hoistFunctionBodyAnnexBDeclarations(context, block, function.getParameterNames());
        }
        // The top-level functions, labelled or not, are bound before the first statement runs.
        for (Statement statement : statements) {
            FunctionDeclaration declaration = statement.unwrapLabeledFunctionDeclaration();
            if (declaration != null) {
                FunctionDeclarationCompiler.compile(context, declaration);
            }
        }

        int usingCatch = -1;
        if (this == ORDINARY && UsingScopeCompiler.hasUsingDeclarations(statements)) {
            usingCatch = context.emitter.emitJump(Opcode.CATCH);
            context.scopeManager.currentScope().setUsingCatchJumpPosition(usingCatch);
        }
        for (Statement statement : statements) {
            if (statement.unwrapLabeledFunctionDeclaration() == null) {
                context.compileStatement(statement);
            }
        }
        if (statements.isEmpty() || !(statements.get(statements.size() - 1) instanceof ReturnStatement)) {
            if (usingCatch >= 0) {
                context.emitter.emitOpcode(Opcode.UNDEFINED);
                context.emitter.emitOpcode(Opcode.NIP_CATCH);
                context.emitter.emitOpcode(Opcode.DROP);
            }
            context.emitter.emitOpcode(Opcode.UNDEFINED);
            emitReturn(context, async);
        }
        if (usingCatch >= 0) {
            int end = context.emitter.emitJump(Opcode.GOTO);
            context.emitter.patchJumpToHere(usingCatch);
            // A generator's return() disposes the body's resources as it runs finally blocks.
            context.emitter.markCatchAsFinally(usingCatch);
            UsingScopeCompiler.emitScopeUsingDisposalWithException(context, context.scopeManager.currentScope());
            context.emitter.patchJumpToHere(end);
        }
        if (ownVarScope) {
            context.varDeclarationScopeOverride = savedVarDeclarationScopeOverride;
            context.scopeManager.exitScope();
        }
    }

    void emitReturn(CompilerContext context, boolean async) {
        int result = context.scopeManager.currentScope()
                .declareLocal(returnLocalPrefix + context.emitter.currentOffset());
        context.emitter.emitPutLocal(result);
        UsingScopeCompiler.emitCurrentScopeUsingDisposal(context);
        context.emitter.emitGetLocal(result);
        context.emitter.emitOpcode(async ? Opcode.RETURN_ASYNC : Opcode.RETURN);
    }

    /**
     * Enter the variable scope of a function whose parameter list is not simple (ES2024
     * FunctionDeclarationInstantiation steps 27 and 28): the body's vars are bound in a scope of their own, which a
     * closure created in the parameter list does not see, and a var named like a parameter starts with the parameter's
     * value.
     */
    private static void enterVarScope(CompilerContext context, List<Statement> statements,
            HoistedDeclarations declarations) {
        CompilerScope parameterScope = context.scopeManager.currentScope();
        parameterScope.markParameterScope();
        context.scopeManager.enterScope();
        CompilerScope varScope = context.scopeManager.currentScope();
        varScope.markVarScope();
        context.varDeclarationScopeOverride = varScope;
        Set<String> functionNames = new HashSet<>();
        for (Statement statement : statements) {
            FunctionDeclaration declaration = statement.unwrapLabeledFunctionDeclaration();
            if (declaration != null) {
                functionNames.add(declaration.getId().getName());
            }
        }
        Set<String> varNames = new LinkedHashSet<>();
        CompilerAnalysis.collectVarNames(declarations, varNames);
        for (String varName : varNames) {
            Integer parameterIndex = parameterScope.getLocal(varName);
            if (parameterIndex != null && !functionNames.contains(varName)) {
                context.emitter.emitGetLocal(parameterIndex);
                context.emitter.emitPutLocal(varScope.declareLocal(varName));
            }
        }
    }
}
