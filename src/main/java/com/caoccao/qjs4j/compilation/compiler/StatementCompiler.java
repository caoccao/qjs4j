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
import java.util.List;
import java.util.Set;

/**
 * Compiles statement AST nodes into bytecode. Extracted from BytecodeCompiler to separate statement compilation
 * concerns.
 */
final class StatementCompiler {
    private StatementCompiler() {
    }

    static void compile(CompilerContext compilerContext, Statement statement) {
        if (statement == null) {
            // An absent statement, such as the hoisted-away body of an Annex B `else function f() {}`.
            return;
        }
        // The fallback position of everything the statement emits, for stack traces.
        compilerContext.emitter.emitSourcePosition(statement.getLocation());
        compilerContext.callSiteNames.setStatementPosition(statement.getLocation());
        if (statement instanceof ExpressionStatement expressionStatement) {
            compileExpressionStatement(compilerContext, expressionStatement.getExpression());
        } else if (statement instanceof BlockStatement block) {
            BlockStatementCompiler.compile(compilerContext, block);
        } else if (statement instanceof IfStatement ifStatement) {
            ConditionalCompiler.compile(compilerContext, ifStatement);
        } else if (statement instanceof WhileLoop loop) {
            WhileStatementCompiler.compile(compilerContext, loop);
        } else if (statement instanceof ForStatement forStatement) {
            ForLoopCompiler.compile(compilerContext, forStatement);
        } else if (statement instanceof ForEachStatement forEach) {
            ForLoopCompiler.compile(compilerContext, forEach);
        } else if (statement instanceof ReturnStatement returnStatement) {
            ReturnStatementCompiler.compile(compilerContext, returnStatement);
        } else if (statement instanceof JumpStatement jump) {
            JumpStatementCompiler.compile(compilerContext, jump);
        } else if (statement instanceof ThrowStatement throwStatement) {
            ThrowStatementCompiler.compile(compilerContext, throwStatement);
        } else if (statement instanceof TryStatement tryStatement) {
            TryStatementCompiler.compile(compilerContext, tryStatement);
        } else if (statement instanceof SwitchStatement switchStatement) {
            SwitchStatementCompiler.compile(compilerContext, switchStatement);
        } else if (statement instanceof WithStatement withStatement) {
            WithStatementCompiler.compile(compilerContext, withStatement);
        } else if (statement instanceof DebuggerStatement) {
            // No-op in runtime unless a debugger is attached.
        } else if (statement instanceof VariableDeclaration variableDeclaration) {
            VariableDeclarationCompiler.compile(compilerContext, variableDeclaration);
        } else if (statement instanceof FunctionDeclaration functionDeclaration) {
            FunctionDeclarationCompiler.compile(compilerContext, functionDeclaration);
        } else if (statement instanceof ClassDeclaration classDeclaration) {
            ClassExpressionCompiler.compile(compilerContext, classDeclaration);
        } else if (statement instanceof LabeledStatement labeledStatement) {
            LabeledStatementCompiler.compile(compilerContext, labeledStatement);
        }
    }

    static void compileBlockStatements(CompilerContext compilerContext, List<Statement> statements) {
        boolean savedIsLastInProgram = compilerContext.isLastInProgram;
        compilerContext.isLastInProgram = false;
        for (Statement statement : statements) {
            FunctionDeclaration hoistedFunction = statement.unwrapLabeledFunctionDeclaration();
            if (hoistedFunction != null) {
                // Per Annex B.3.3: emit the var store at the source position
                IdentifierCompiler.emitDeferredAnnexBVarStore(compilerContext, hoistedFunction);
                continue;
            }
            compilerContext.compileStatement(statement);
        }
        compilerContext.isLastInProgram = savedIsLastInProgram;
    }

    private static void compileExpressionStatement(CompilerContext compilerContext, Expression expression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        if (compilerContext.evalReturnLocalIndex < 0 && !compilerContext.isLastInProgram) {
            ExpressionCompiler.compileForEffect(compilerContext, expression);
            return;
        }
        compilerContext.compileExpression(expression);
        if (compilerContext.evalReturnLocalIndex >= 0) {
            emitter.emitPutLocal(compilerContext.evalReturnLocalIndex);
        } else if (!compilerContext.isLastInProgram) {
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    static void compileNestedStatement(CompilerContext compilerContext, Statement statement) {
        boolean saved = compilerContext.isLastInProgram;
        compilerContext.isLastInProgram = false;
        try {
            compile(compilerContext, statement);
        } finally {
            compilerContext.isLastInProgram = saved;
        }
    }

    /**
     * Bind the name of a function in the current block scope. The binding is a new one on every entry, so a closure
     * from an earlier pass through the block, in a loop, keeps its own function.
     */
    static void declareBlockFunctionName(CompilerContext compilerContext, String name) {
        int index = compilerContext.scopeManager.currentScope().declareLocal(name);
        compilerContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, index);
    }

    /**
     * Bind, in the current block scope, every function the statements declare, before the first of them is created: a
     * function can refer to one declared after it in the same block.
     */
    private static void declareBlockFunctionNames(CompilerContext compilerContext, List<Statement> statements) {
        CompilerScope scope = compilerContext.scopeManager.currentScope();
        for (Statement statement : statements) {
            FunctionDeclaration function = statement.unwrapLabeledFunctionDeclaration();
            if (function != null && scope.getLocal(function.getId().getName()) == null) {
                declareBlockFunctionName(compilerContext, function.getId().getName());
            }
        }
    }

    static void emitEvalReturnUndefinedIfNeeded(CompilerContext compilerContext) {
        if (compilerContext.evalReturnLocalIndex >= 0) {
            compilerContext.emitter.emitUndefinedLocal(compilerContext.evalReturnLocalIndex);
        }
    }

    static void hoistBlockFunctions(CompilerContext compilerContext, List<Statement> statements) {
        boolean namesDeclared = false;
        for (int index = 0; index < statements.size(); index++) {
            FunctionDeclaration functionDeclaration = statements.get(index).unwrapLabeledFunctionDeclaration();
            if (functionDeclaration != null) {
                if (!namesDeclared) {
                    declareBlockFunctionNames(compilerContext, statements.subList(index, statements.size()));
                    namesDeclared = true;
                }
                FunctionDeclarationCompiler.compile(compilerContext, functionDeclaration);
            }
        }
    }

    /** Start a new binding in the current scope, which is in its temporal dead zone until something initializes it. */
    static void initializeLexicalBinding(CompilerContext compilerContext, String name, boolean immutable) {
        var scope = compilerContext.scopeManager.currentScope();
        int index = scope.declareLocal(name);
        if (immutable) {
            scope.markConstLocal(name);
        }
        compilerContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, index);
        compilerContext.tdzLocals.add(name);
    }

    static boolean predeclareLexicalBindings(CompilerContext compilerContext, List<Statement> statements,
            boolean includeFunctions) {
        boolean hasUsing = false;
        for (Statement statement : statements) {
            if (statement instanceof VariableDeclaration declaration && declaration.getKind() != VariableKind.VAR) {
                hasUsing |= declaration.getKind().isUsing();
                boolean immutable = declaration.getKind().isImmutable();
                for (VariableDeclarator declarator : declaration.getDeclarations()) {
                    if (declarator.getId() instanceof Identifier identifier) {
                        initializeLexicalBinding(compilerContext, identifier.getName(), immutable);
                        continue;
                    }
                    Set<String> names = new HashSet<>();
                    declarator.collectBoundNames(names);
                    for (String name : names) {
                        initializeLexicalBinding(compilerContext, name, immutable);
                    }
                }
            } else if (statement instanceof ClassDeclaration declaration && declaration.getId() != null) {
                initializeLexicalBinding(compilerContext, declaration.getId().getName(), false);
            } else if (includeFunctions) {
                FunctionDeclaration function = statement.unwrapLabeledFunctionDeclaration();
                if (function != null && function.getId() != null) {
                    initializeLexicalBinding(compilerContext, function.getId().getName(), false);
                }
            }
        }
        return hasUsing;
    }
}
