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
import java.util.Set;

/**
 * Compiles variable declaration AST nodes into bytecode.
 */
final class VariableDeclarationCompiler {
    private VariableDeclarationCompiler() {
    }

    static void compile(CompilerContext compilerContext, VariableDeclaration varDecl) {
        boolean isUsingDeclaration = varDecl.getKind().isUsing();
        boolean isAwaitUsingDeclaration = varDecl.getKind() == VariableKind.AWAIT_USING;
        if ((varDecl.getKind() == VariableKind.CONST || varDecl.getKind() == VariableKind.LET || isUsingDeclaration)
                && !compilerContext.inGlobalScope) {
            for (VariableDeclarator declarator : varDecl.getDeclarations()) {
                Set<String> bindingNames = new HashSet<>();
                declarator.collectBoundNames(bindingNames);
                for (String bindingName : bindingNames) {
                    if (varDecl.getKind() == VariableKind.CONST || isUsingDeclaration) {
                        compilerContext.scopeManager.currentScope().declareConstLocal(bindingName);
                    } else {
                        compilerContext.scopeManager.currentScope().declareLocal(bindingName);
                    }
                }
            }
        }
        boolean global = compilerContext.inGlobalScope
                || compilerContext.isGlobalProgram && varDecl.getKind() == VariableKind.VAR;
        for (VariableDeclarator declarator : varDecl.getDeclarations()) {
            if (isUsingDeclaration) {
                ExpressionCompiler.compileInitializer(compilerContext, declarator.getId(), declarator.getInit());
                int usingStackLocalIndex = UsingScopeCompiler.ensureUsingStackLocal(compilerContext,
                        isAwaitUsingDeclaration);
                UsingScopeCompiler.emitRegisterResource(compilerContext, usingStackLocalIndex, isAwaitUsingDeclaration);
                compilerContext.compilePattern(declarator.getId());
                continue;
            }

            // var declarations without an initializer are handled during declaration
            // instantiation (binding remains unchanged if already initialized).
            if (varDecl.getKind() == VariableKind.VAR && declarator.getInit() == null) {
                if (declarator.getId() instanceof Identifier identifier
                        && compilerContext.scopeManager.isLocalBindingFunctionName(identifier.getName())) {
                    // Named function expressions create an immutable name binding in an outer
                    // function-name environment. A same-name `var` declaration in the body
                    // must initialize the function-scope binding to undefined.
                    compilerContext.emitter.emitOpcode(Opcode.UNDEFINED);
                    PatternCompiler.compileVarPatternAssignment(compilerContext, declarator.getId());
                }
                continue;
            }

            if (declarator.getInit() != null) {
                compilerContext.callSiteNames.setStatementPosition(declarator.getInitLocation());
            }
            if (varDecl.getKind() == VariableKind.VAR && declarator.getId() instanceof Identifier identifier) {
                WithReference reference = WithReference.find(compilerContext, identifier.getName());
                if (reference != null) {
                    // Resolve binding before evaluating initializer (ES VariableDeclaration semantics).
                    reference.emit();
                    ExpressionCompiler.compileInitializer(compilerContext, declarator.getId(), declarator.getInit());
                    reference.emitWrite(false);
                    continue;
                }
            }

            // Compile the initializer. Of a let without one, which the parser allows for a name only, it is undefined.
            if (declarator.getInit() != null && declarator.getId() instanceof ArrayPattern) {
                compilerContext.callSiteNames.compileIterable(compilerContext, declarator.getInit(),
                        CallSiteNames.Role.ITERATION);
            } else if (declarator.getInit() != null) {
                ExpressionCompiler.compileInitializer(compilerContext, declarator.getId(), declarator.getInit());
            } else {
                compilerContext.emitter.emitOpcode(Opcode.UNDEFINED);
            }
            // Assign to pattern (handles Identifier, ObjectPattern, ArrayPattern)
            if (declarator.getId() instanceof ArrayPattern) {
                compilerContext.arrayPatternSite = compilerContext.callSiteNames.describeDeclaredArray(compilerContext,
                        declarator);
            } else if (declarator.getId() instanceof ObjectPattern) {
                compilerContext.objectPatternSource = new CallSiteNames.PatternSource(
                        CallPrinter.print(declarator.getInit()), null, false);
            }
            if (varDecl.getKind() == VariableKind.VAR) {
                PatternCompiler.compileVarPatternAssignment(compilerContext, declarator.getId());
            } else {
                compilerContext.compilePattern(declarator.getId());
            }
        }
    }
}
