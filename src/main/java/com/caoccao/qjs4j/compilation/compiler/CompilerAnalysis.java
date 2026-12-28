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
import com.caoccao.qjs4j.core.JSArguments;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Delegate compiler for hoisting: declaring a function body's {@code var}, lexical and Annex B bindings before its
 * statements are compiled. The declarations come from the {@link HoistedDeclarations} the parser recorded; nothing here
 * walks into nested statements.
 */
final class CompilerAnalysis {

    private CompilerAnalysis() {
    }

    /**
     * Whether a function body declares a binding with the given name.
     * <p>
     * Used to decide whether a named function expression's own name binding is shadowed. Per ES2024 15.2.5 the name
     * lives in a separate environment that wraps the function's variable environment, so a {@code var}, {@code let},
     * {@code const}, {@code class} or {@code function} declaration of the same name in the body creates a
     * <em>different</em> binding that hides it.
     *
     * @param body
     *            the function body
     * @param name
     *            the name to look for
     * @param strict
     *            whether the function is strict mode code, where block-level functions declare nothing in the body
     * @return true when the body declares that name
     */
    static boolean bodyDeclaresBinding(BlockStatement body, String name, boolean strict) {
        Set<String> declaredNames = new HashSet<>();
        for (Statement statement : body.getBody()) {
            FunctionDeclaration functionDeclaration = statement.unwrapLabeledFunctionDeclaration();
            if (functionDeclaration != null) {
                if (functionDeclaration.getId() != null) {
                    declaredNames.add(functionDeclaration.getId().getName());
                }
            } else if (statement instanceof VariableDeclaration variableDeclaration
                    && variableDeclaration.getKind() != VariableKind.VAR) {
                variableDeclaration.collectBoundNames(declaredNames);
            } else if (statement instanceof ClassDeclaration classDeclaration && classDeclaration.getId() != null) {
                declaredNames.add(classDeclaration.getId().getName());
            }
        }
        collectVarNames(body.getHoistedDeclarations(), declaredNames);
        if (!strict) {
            declaredNames.addAll(body.getHoistedDeclarations().annexBFunctionNames());
        }
        return declaredNames.contains(name);
    }

    /**
     * Collect the names of a variable scope's {@code var} declarations, in source order.
     *
     * @param declarations
     *            the scope's hoisted declarations
     * @param varNames
     *            receives the names
     */
    static void collectVarNames(HoistedDeclarations declarations, Set<String> varNames) {
        for (VariableDeclarator declarator : declarations.varDeclarators()) {
            declarator.collectBoundNames(varNames);
        }
    }

    /**
     * Pre-declare top-level function declaration names as locals in the current function scope before compiling any
     * hoisted function declarations.
     * <p>
     * This ensures sibling function declarations are visible to closure capture resolution while compiling earlier
     * hoisted functions (e.g. function A capturing function B declared later in the same function body).
     *
     * @param statements
     *            the top-level statements of a function body or class static block
     * @param declarations
     *            the declarations they hoist
     */
    static void hoistAllDeclarationsAsLocals(CompilerContext compilerContext, List<Statement> statements,
            HoistedDeclarations declarations) {
        Set<String> varNames = new HashSet<>();
        Set<String> lexicalNames = new HashSet<>();
        Set<String> constLexicalNames = new HashSet<>();
        for (Statement statement : statements) {
            // A top-level function, labelled or not.
            FunctionDeclaration functionDeclaration = statement.unwrapLabeledFunctionDeclaration();
            if (functionDeclaration != null) {
                if (functionDeclaration.getId() != null) {
                    String functionName = functionDeclaration.getId().getName();
                    if (compilerContext.scopeManager.currentScope().getLocal(functionName) == null) {
                        compilerContext.scopeManager.currentScope().declareLocal(functionName);
                    }
                }
                continue;
            }
            // Collect top-level let/const names (don't recurse — they're block-scoped)
            if (statement instanceof VariableDeclaration variableDeclaration
                    && variableDeclaration.getKind() != VariableKind.VAR) {
                Set<String> declarationNames = new HashSet<>();
                variableDeclaration.collectBoundNames(declarationNames);
                lexicalNames.addAll(declarationNames);
                if (variableDeclaration.getKind().isImmutable()) {
                    constLexicalNames.addAll(declarationNames);
                }
            } else if (statement instanceof ClassDeclaration classDeclaration && classDeclaration.getId() != null) {
                lexicalNames.add(classDeclaration.getId().getName());
            }
        }
        // var is function-scoped: these include the declarations nested in blocks.
        collectVarNames(declarations, varNames);
        for (String varName : varNames) {
            if (compilerContext.scopeManager.currentScope().getLocal(varName) == null) {
                compilerContext.scopeManager.currentScope().declareLocal(varName);
            }
        }
        for (String lexicalName : lexicalNames) {
            Integer localIndex = compilerContext.scopeManager.currentScope().getLocal(lexicalName);
            if (localIndex == null) {
                localIndex = compilerContext.scopeManager.currentScope().declareLocal(lexicalName);
            }
            if (constLexicalNames.contains(lexicalName)) {
                compilerContext.scopeManager.currentScope().markConstLocal(lexicalName);
            }
            compilerContext.scopeManager.currentScope().markLexicalLocal(lexicalName);
            compilerContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, localIndex);
            compilerContext.tdzLocals.add(lexicalName);
        }
    }

    /**
     * Annex B.3.3.1: Hoist eligible function declarations from blocks/if-statements to the function scope as var
     * bindings (initialized to undefined).
     *
     * @param body
     *            the function body
     * @param parameterNames
     *            the names that the parameter list binds, without an implicit "arguments"
     */
    static void hoistFunctionBodyAnnexBDeclarations(CompilerContext compilerContext, BlockStatement body,
            Set<String> parameterNames) {
        if (compilerContext.strictMode) {
            return; // Annex B does not apply in strict mode
        }

        Set<String> candidates = body.getHoistedDeclarations().annexBFunctionNames();
        if (candidates.isEmpty()) {
            return;
        }
        Set<String> alreadyDeclared = new HashSet<>();
        for (Statement statement : body.getBody()) {
            FunctionDeclaration functionDeclaration = statement.unwrapLabeledFunctionDeclaration();
            if (functionDeclaration != null) {
                alreadyDeclared.add(functionDeclaration.getId().getName());
            }
        }
        collectVarNames(body.getHoistedDeclarations(), alreadyDeclared);

        for (String name : candidates) {
            // Per B.3.3.1 step ii: skip if F is an element of BoundNames of argumentsList.
            if (parameterNames.contains(name)) {
                continue;
            }
            compilerContext.annexBFunctionNames.add(name);
            // The function's own name, which is bound around the parameters, is not a variable of the body.
            Integer existingLocal = compilerContext.scopeManager.currentScope().getLocal(name);
            if (existingLocal != null) {
                // Already exists (e.g., explicit var declaration)
                compilerContext.annexBFunctionScopeLocals.put(name, existingLocal);
            } else if (!alreadyDeclared.contains(name)) {
                // Create new local in function scope, initialized to undefined, or to the implicit arguments object
                // that the parameters' scope binds.
                Integer argumentsIndex = name.equals(JSArguments.NAME)
                        ? compilerContext.scopeManager.findLocalInScopes(name)
                        : null;
                int localIndex = compilerContext.scopeManager.currentScope().declareLocal(name);
                compilerContext.annexBFunctionScopeLocals.put(name, localIndex);
                if (argumentsIndex == null) {
                    compilerContext.emitter.emitUndefinedLocal(localIndex);
                } else {
                    compilerContext.emitter.emitGetLocal(argumentsIndex);
                    compilerContext.emitter.emitPutLocal(localIndex);
                }
            }
        }
    }

    static void scanAnnexBFunctions(CompilerContext compilerContext, Program program) {
        if (compilerContext.strictMode) {
            return; // Annex B does not apply in strict mode
        }
        for (String name : program.getHoistedDeclarations().annexBFunctionNames()) {
            if (!compilerContext.blockedAnnexBFunctionNames.contains(name)) {
                compilerContext.annexBFunctionNames.add(name);
            }
        }
    }
}
