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

import java.util.*;

final class ProgramCompiler {
    private ProgramCompiler() {
    }

    static void compile(CompilerContext compilerContext, Program program) {
        if (program.isModule()) {
            compileModule(compilerContext, program);
        } else {
            compileScript(compilerContext, program);
        }
    }

    private static void compileModule(CompilerContext compilerContext, Program program) {
        BytecodeEmitter emitter = compilerContext.emitter;
        compilerContext.inGlobalScope = false;
        compilerContext.isGlobalProgram = false;
        compilerContext.strictMode = true;
        compilerContext.scopeManager.enterScope();

        List<Statement> body = program.getBody();
        CompilerScope scope = compilerContext.scopeManager.currentScope();

        // A module's function runs in three steps, each ending where the next begins: creating its variables,
        // instantiating its functions, and evaluating its statements. Other modules can have a variable once it
        // exists, and every function of a graph of modules exists before the first statement of any runs (ES2024
        // 16.2.1.7.3 InitializeEnvironment).
        for (Statement statement : body) {
            if (statement instanceof ClassDeclaration classDeclaration) {
                // Class declarations in modules create let-like bindings (mutable), not const-like.
                String className = classDeclaration.getId().getName();
                emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, scope.declareLocal(className));
                compilerContext.tdzLocals.add(className);
            } else if (statement instanceof VariableDeclaration variableDeclaration
                    && variableDeclaration.getKind() != VariableKind.VAR) {
                declareLexicals(compilerContext, variableDeclaration, true);
            }
        }
        Set<String> varNames = new LinkedHashSet<>();
        CompilerAnalysis.collectVarNames(program.getHoistedDeclarations(), varNames);
        varNames.forEach(scope::declareLocal);
        List<FunctionDeclaration> functions = body.stream().map(Statement::unwrapLabeledFunctionDeclaration)
                .filter(Objects::nonNull).toList();
        functions.forEach(function -> scope.declareLocal(function.getId().getName()));
        emitter.emitOpcode(Opcode.INITIAL_YIELD);
        functions.forEach(function -> FunctionDeclarationCompiler.compile(compilerContext, function));
        emitter.emitOpcode(Opcode.INITIAL_YIELD);

        int effectiveLastIndex = -1;
        for (int statementIndex = body.size() - 1; statementIndex >= 0; statementIndex--) {
            if (body.get(statementIndex).unwrapLabeledFunctionDeclaration() == null) {
                effectiveLastIndex = statementIndex;
                break;
            }
        }
        boolean lastProducesValue = false;

        int usingCatch = UsingScopeCompiler.beginUsingScope(compilerContext,
                UsingScopeCompiler.hasUsingDeclarations(body));
        for (int statementIndex = 0; statementIndex < body.size(); statementIndex++) {
            Statement statement = body.get(statementIndex);
            if (statement.unwrapLabeledFunctionDeclaration() != null) {
                continue;
            }

            boolean isLast = statementIndex == effectiveLastIndex;
            if (isLast && (statement instanceof ExpressionStatement || statement instanceof TryStatement)) {
                lastProducesValue = true;
            }
            compilerContext.isLastInProgram = isLast;
            compilerContext.compileStatement(statement);
        }

        if (!lastProducesValue) {
            emitter.emitOpcode(Opcode.UNDEFINED);
        }
        UsingScopeCompiler.finishUsingScope(compilerContext, usingCatch, true);

        compilerContext.moduleVariables = Map.copyOf(scope.getLocals());
        finishProgram(compilerContext);
    }

    private static void compileScript(CompilerContext compilerContext, Program program) {
        BytecodeEmitter emitter = compilerContext.emitter;
        compilerContext.strictMode = program.isStrict(); // Set strict mode from program directive
        boolean useLocalProgramScope = compilerContext.predeclareProgramLexicalsAsLocals && compilerContext.strictMode;
        compilerContext.inGlobalScope = !useLocalProgramScope;
        compilerContext.isGlobalProgram = !useLocalProgramScope;
        compilerContext.scopeManager.enterScope();

        List<Statement> body = program.getBody();

        // Single pass: pre-declare TDZ locals, register global bindings, and hoist functions
        Set<String> hoistedFunctionNames = new LinkedHashSet<>();
        for (Statement statement : body) {
            // Pre-declare class declarations as locals with TDZ (ES spec EvalDeclarationInstantiation step 14)
            if (statement instanceof ClassDeclaration classDeclaration && classDeclaration.getId() != null) {
                String className = classDeclaration.getId().getName();
                int localIndex = compilerContext.scopeManager.currentScope().declareLocal(className);
                emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, localIndex);
                compilerContext.tdzLocals.add(className);
                if (compilerContext.predeclareProgramLexicalsAsLocals) {
                    compilerContext.captureResolver.shareLocal(localIndex, className);
                }
            } else if (statement instanceof VariableDeclaration variableDeclaration) {
                if (compilerContext.predeclareProgramLexicalsAsLocals
                        && variableDeclaration.getKind() != VariableKind.VAR) {
                    declareLexicals(compilerContext, variableDeclaration, false);
                }
            } else {
                FunctionDeclaration functionDeclaration = statement.unwrapLabeledFunctionDeclaration();
                if (functionDeclaration != null) {
                    if (functionDeclaration.getId() != null) {
                        hoistedFunctionNames.add(functionDeclaration.getId().getName());
                    }
                    if (!useLocalProgramScope) {
                        FunctionDeclarationCompiler.compile(compilerContext, functionDeclaration);
                    }
                }
            }
        }
        if (useLocalProgramScope) {
            // The var names of the whole script, including those nested in blocks. Any other script or eval code finds
            // its vars created: as global variables, or by the function that eval code is in.
            Set<String> varNames = new HashSet<>();
            CompilerAnalysis.collectVarNames(program.getHoistedDeclarations(), varNames);
            varNames.removeAll(hoistedFunctionNames);
            for (String varName : varNames) {
                Integer localIndex = compilerContext.scopeManager.currentScope().getLocal(varName);
                if (localIndex == null) {
                    localIndex = compilerContext.scopeManager.currentScope().declareLocal(varName);
                }
                emitter.emitUndefinedLocal(localIndex);
            }

            // Every function is a binding of the eval code's own variable environment before the first is created, so
            // a function can refer to one declared after it.
            for (String functionName : hoistedFunctionNames) {
                compilerContext.scopeManager.currentScope().declareLocal(functionName);
            }
            for (Statement statement : body) {
                FunctionDeclaration deferredFunctionDeclaration = statement.unwrapLabeledFunctionDeclaration();
                if (deferredFunctionDeclaration != null) {
                    FunctionDeclarationCompiler.compile(compilerContext, deferredFunctionDeclaration);
                }
            }
        }

        // Annex B.3.3.3: function declarations nested inside blocks, if-statements, catch clauses, etc. have vars too.
        CompilerAnalysis.scanAnnexBFunctions(compilerContext, program);

        {
            // Scripts and eval share ECMAScript statement completion semantics.
            if (!body.isEmpty()) {
                emitter.emitSourcePosition(body.get(0).getLocation());
            }
            // Every expression statement stores its result here (like QuickJS's eval_ret_idx).
            int evalReturnLocalIndex = compilerContext.scopeManager.currentScope().declareLocal("#eval_ret");
            compilerContext.evalReturnLocalIndex = evalReturnLocalIndex;
            emitter.emitUndefinedLocal(evalReturnLocalIndex);

            // Phase 2: Compile all non-FunctionDeclaration statements in source order.
            for (int i = 0; i < body.size(); i++) {
                Statement statement = body.get(i);
                if (statement.unwrapLabeledFunctionDeclaration() != null) {
                    continue; // Already hoisted in Phase 1
                }
                compilerContext.compileStatement(statement);
            }

            compilerContext.evalReturnLocalIndex = -1;

            emitter.emitGetLocal(evalReturnLocalIndex);
        }
        finishProgram(compilerContext);
    }

    private static void declareLexicals(CompilerContext compilerContext, VariableDeclaration declaration,
            boolean onlyInitializeNew) {
        CompilerScope scope = compilerContext.scopeManager.currentScope();
        Set<String> names = new HashSet<>();
        declaration.collectBoundNames(names);
        for (String name : names) {
            if (!onlyInitializeNew || scope.getLocal(name) == null) {
                int localIndex = scope.declareLocal(name);
                compilerContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, localIndex);
                if (compilerContext.predeclareProgramLexicalsAsLocals) {
                    compilerContext.captureResolver.shareLocal(localIndex, name);
                }
            }
            if (declaration.getKind().isImmutable()) {
                scope.markConstLocal(name);
            }
            compilerContext.tdzLocals.add(name);
        }
    }

    /**
     * Return the program's completion value. A module's top-level resources are disposed by then; a script, eval code
     * included, has none, as a {@code using} declaration at its top level is a syntax error.
     */
    private static void finishProgram(CompilerContext compilerContext) {
        compilerContext.emitter.emitOpcode(Opcode.RETURN);

        int localCount = compilerContext.scopeManager.currentScope().getLocalCount();
        compilerContext.scopeManager.updateMaxLocalCount(localCount);
        compilerContext.inGlobalScope = false;
    }
}
