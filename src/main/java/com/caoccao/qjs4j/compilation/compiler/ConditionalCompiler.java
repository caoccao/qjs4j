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

import com.caoccao.qjs4j.compilation.ast.ASTNode;
import com.caoccao.qjs4j.compilation.ast.Expression;
import com.caoccao.qjs4j.compilation.ast.ConditionalExpression;
import com.caoccao.qjs4j.compilation.ast.FunctionDeclaration;
import com.caoccao.qjs4j.compilation.ast.IfStatement;
import com.caoccao.qjs4j.compilation.ast.Statement;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.vm.Opcode;

/**
 * Compiles if-statement AST nodes into bytecode.
 */
final class ConditionalCompiler {
    private ConditionalCompiler() {
    }

    static void compile(CompilerContext compilerContext, ConditionalExpression condExpr) {
        compilerContext.pushState();
        compilerContext.emitTailCalls = false;
        compilerContext.compileExpression(condExpr.getTest());
        compilerContext.popState();
        compileBranches(compilerContext, condExpr.getConsequent(), condExpr.getAlternate());
    }

    static void compile(CompilerContext compilerContext, IfStatement ifStmt) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // In strict mode, function declarations are not allowed as direct body of if/else
        // (they must be at top level or inside a block). Per ES2024 B.3.3 Note.
        if (compilerContext.strictMode) {
            if (ifStmt.getConsequent() instanceof FunctionDeclaration
                    || ifStmt.getAlternate() instanceof FunctionDeclaration) {
                throw new JSSyntaxErrorException(
                        "In strict mode code, functions can only be declared at top level or inside a block.",
                        ifStmt.getLocation());
            }
        }

        if (compilerContext.evalReturnLocalIndex >= 0) {
            // IfStatement completion defaults to undefined before branch evaluation.
            // Branch statements that produce a completion value overwrite this slot.
            emitter.emitUndefinedLocal(compilerContext.evalReturnLocalIndex);
        }

        compilerContext.compileExpression(ifStmt.getTest());
        compileBranches(compilerContext, ifStmt.getConsequent(), ifStmt.getAlternate());
    }

    private static void compileBranch(CompilerContext context, ASTNode branch) {
        if (branch instanceof Statement statement) {
            compileImplicitBlockStatement(context, statement);
        } else {
            context.compileExpression((Expression) branch);
        }
    }

    private static void compileBranches(CompilerContext context, ASTNode consequent, ASTNode alternate) {
        BytecodeEmitter emitter = context.emitter;
        int other = emitter.emitJump(Opcode.IF_FALSE);
        compileBranch(context, consequent);
        if (alternate != null) {
            other = emitter.beginAlternate(other);
            compileBranch(context, alternate);
        }
        emitter.patchJumpToHere(other);
    }

    /**
     * Compile a statement that may be a bare function declaration in sloppy mode. Per ES2024 B.3.3, function
     * declarations in if-statement positions are treated as if wrapped in a block. This ensures the function binding is
     * block-scoped and does not overwrite outer let/const bindings when Annex B is skipped.
     */
    private static void compileImplicitBlockStatement(CompilerContext compilerContext, Statement stmt) {
        if (stmt instanceof FunctionDeclaration funcDecl && funcDecl.getId() != null) {
            // Per ES2024 B.3.3, function declarations in if-statement positions
            // are treated as if wrapped in a block scope.
            compilerContext.scopeManager.enterScope();
            compilerContext.scopeManager.currentScope().declareLocal(funcDecl.getId().getName());
            FunctionDeclarationCompiler.compile(compilerContext, funcDecl);
            UsingScopeCompiler.emitCurrentScopeUsingDisposal(compilerContext);
            compilerContext.scopeManager.exitScope();
        } else {
            StatementCompiler.compileNestedStatement(compilerContext, stmt);
        }
    }
}
