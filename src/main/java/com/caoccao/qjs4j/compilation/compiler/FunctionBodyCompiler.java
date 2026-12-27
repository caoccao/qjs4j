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

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Bytecode for block-bodied functions, including hoisting and completion. */
enum FunctionBodyCompiler {
    ARROW,
    METHOD,
    ORDINARY;

    void compile(CompilerContext context, FunctionNode function, BlockStatement block) {
        context.callSiteNames.setBody(block);
        List<Statement> statements = block.getBody();
        // V8 gives the body's vars a scope of their own for any non-simple parameter list, which only an eval in the
        // body can tell from a single scope when the parameters contain no expression.
        boolean ownVarScope = function.getFunctionParams().hasNonSimpleParameters();
        if (ownVarScope) {
            enterVarScope(context, block, statements, block.getHoistedDeclarations());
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
        if (UsingScopeCompiler.hasUsingDeclarations(statements)) {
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
            // Fallthrough has no value to preserve while the body's resources are disposed.
            UsingScopeCompiler.emitCurrentScopeUsingDisposal(context);
            ReturnStatementCompiler.emitReturnUndefined(context);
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
            context.scopeManager.exitScope();
        }
    }

    /** Compile the expression that is an arrow function's body, whose value the function returns. */
    static void compile(CompilerContext context, ArrowFunctionExpression function, Expression body) {
        // The expression declares nothing. Only eval code can tell that it has a variable scope of its own.
        boolean ownVarScope = context.mayContainDirectEval && function.getFunctionParams().hasNonSimpleParameters();
        if (ownVarScope) {
            enterVarScope(context, body, List.of(), HoistedDeclarations.EMPTY);
        }
        context.compileExpression(body);
        context.emitter.emitOpcode(function.isAsync() ? Opcode.RETURN_ASYNC : Opcode.RETURN);
        if (ownVarScope) {
            context.scopeManager.exitScope();
        }
    }

    /**
     * Enter the variable scope of a function whose parameter list is not simple (ES2024
     * FunctionDeclarationInstantiation steps 27 and 28): the body's vars are bound in a scope of their own, which a
     * closure created in the parameter list does not see, and a var named like a parameter starts with the parameter's
     * value. The function's own name, which is bound around the parameters, gives a var no value.
     */
    private static void enterVarScope(CompilerContext context, ASTNode body, List<Statement> statements,
            HoistedDeclarations declarations) {
        CompilerScope parameterScope = context.scopeManager.currentScope();
        parameterScope.markParameterScope();
        context.scopeManager.enterScope();
        CompilerScope varScope = context.scopeManager.currentScope();
        varScope.markVarScope();
        if (context.mayContainDirectEval && body.containsDirectEvalCall()) {
            context.declareEvalVariables(false, true);
        }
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
            if (parameterIndex != null && !functionNames.contains(varName) && !parameterScope.isConstLocal(varName)
                    && !parameterScope.isFunctionNameLocal(varName)) {
                context.emitter.emitGetLocal(parameterIndex);
                context.emitter.emitPutLocal(varScope.declareLocal(varName));
            }
        }
    }
}
