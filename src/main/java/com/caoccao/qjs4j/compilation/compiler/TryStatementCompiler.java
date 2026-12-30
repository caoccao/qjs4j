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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class TryStatementCompiler {
    private TryStatementCompiler() {
    }

    static void compile(CompilerContext compilerContext, TryStatement tryStatement) {
        if (tryStatement.getFinalizer() == null) {
            compileTryCatchWithoutFinally(compilerContext, tryStatement);
        } else {
            compileTryStatementWithFinally(compilerContext, tryStatement);
        }
        compileFinalizeTryStatementCompletion(compilerContext);
    }

    private static void compileFinalizeTryStatementCompletion(CompilerContext compilerContext) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // Try statements produce a value on the stack (the try/catch result).
        // When eval_ret_idx is active, store the completion value first.
        if (compilerContext.evalReturnLocalIndex >= 0) {
            emitter.emitOpcode(Opcode.DUP);
            emitter.emitPutLocal(compilerContext.evalReturnLocalIndex);
            emitter.emitOpcode(Opcode.DROP);
        } else if (!compilerContext.isLastInProgram) {
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    /**
     * Compile the body of a finally block as statements with net-zero stack effect. Used for the GOSUB/RET path where
     * the return address must remain on top of the stack.
     */
    private static void compileFinallyBlockBody(CompilerContext compilerContext, BlockStatement block) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean savedIsLastInProgram = compilerContext.isLastInProgram;
        compilerContext.isLastInProgram = false;
        compilerContext.finallySubroutineOrdinals.push(compilerContext.unwindOrder.take());
        compilerContext.scopeManager.enterScope();
        int savedEvalReturnLocalIndex = -1;
        if (compilerContext.evalReturnLocalIndex >= 0) {
            savedEvalReturnLocalIndex = compilerContext.declareTemporary("#finally_eval_ret_");
            emitter.emitGetLocal(compilerContext.evalReturnLocalIndex);
            emitter.emitPutLocal(savedEvalReturnLocalIndex);
            emitter.emitUndefinedLocal(compilerContext.evalReturnLocalIndex);
        }
        int usingCatch;
        try {
            // The finally block is a block: its lexical bindings and functions exist before its first statement runs.
            StatementCompiler.predeclareLexicalBindings(compilerContext, block.getBody(), false);
            compilerContext.suppressAnnexBVarStore = true;
            StatementCompiler.hoistBlockFunctions(compilerContext, block.getBody());
            compilerContext.suppressAnnexBVarStore = false;
            usingCatch = UsingScopeCompiler.beginUsingScope(compilerContext,
                    UsingScopeCompiler.hasUsingDeclarations(block.getBody()));
            StatementCompiler.compileBlockStatements(compilerContext, block.getBody());
        } finally {
            compilerContext.finallySubroutineOrdinals.pop();
        }
        if (savedEvalReturnLocalIndex >= 0) {
            emitter.emitGetLocal(savedEvalReturnLocalIndex);
            emitter.emitPutLocal(compilerContext.evalReturnLocalIndex);
        }
        UsingScopeCompiler.finishUsingScope(compilerContext, usingCatch, false);
        compilerContext.scopeManager.exitScope();
        compilerContext.isLastInProgram = savedIsLastInProgram;
    }

    /**
     * Compile a try block. A strict-mode {@code return f()} inside it is not compiled as a tail call, which would
     * discard the frame and its catch handler: the exception would escape {@code try { return f() } catch (e) {}}.
     */
    private static void compileTryBlock(CompilerContext compilerContext, BlockStatement block) {
        compilerContext.tryBlockDepth++;
        try {
            compileTryFinallyBlock(compilerContext, block);
        } finally {
            compilerContext.tryBlockDepth--;
        }
    }

    private static void compileTryCatchWithoutFinally(CompilerContext compilerContext, TryStatement tryStatement) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int catchJump = -1;
        if (tryStatement.getHandler() != null) {
            catchJump = emitter.emitJump(Opcode.CATCH);
            // A return, break or continue that leaves the try block removes its handler before anything outside the
            // block runs, so the catch clause does not catch what a finally block, an iterator's return() or a
            // disposer outside it throws.
            compilerContext.catchHandlerOrdinals.push(compilerContext.unwindOrder.take());
        }

        try {
            compileTryBlock(compilerContext, tryStatement.getBlock());
        } finally {
            if (tryStatement.getHandler() != null) {
                compilerContext.catchHandlerOrdinals.pop();
            }
        }

        if (tryStatement.getHandler() != null) {
            emitter.emitOpcode(Opcode.NIP_CATCH);
        }

        int jumpOverCatch = emitter.emitJump(Opcode.GOTO);

        if (tryStatement.getHandler() != null) {
            emitter.patchJumpToHere(catchJump);
            TryStatement.CatchClause handler = tryStatement.getHandler();

            if (handler.getParameter() != null) {
                enterCatchScope(compilerContext, handler.getParameter(), tryStatement.getBlock());
            } else {
                emitter.emitOpcode(Opcode.DROP);
            }
            compileTryFinallyBlock(compilerContext, handler.getBody());
            if (handler.getParameter() != null) {
                exitCatchScope(compilerContext);
            }
        }

        emitter.patchJumpToHere(jumpOverCatch);
    }

    private static void compileTryFinallyBlock(CompilerContext compilerContext, BlockStatement block) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean savedIsLastInProgram = compilerContext.isLastInProgram;
        compilerContext.isLastInProgram = false;
        compilerContext.pushState();
        compilerContext.scopeManager.enterScope();
        compilerContext.inGlobalScope = false;

        List<Statement> body = block.getBody();

        // Phase 1: pre-declare lexical bindings for TDZ.
        boolean blockHasUsing = StatementCompiler.predeclareLexicalBindings(compilerContext, body, false);

        // Phase 2: hoist function declarations. The Annex B var store belongs to their source position.
        compilerContext.suppressAnnexBVarStore = true;
        StatementCompiler.hoistBlockFunctions(compilerContext, body);
        compilerContext.suppressAnnexBVarStore = false;

        // Set up CATCH for exception-safe using disposal
        int usingCatchJump = UsingScopeCompiler.beginUsingScope(compilerContext, blockHasUsing);

        if (compilerContext.evalReturnLocalIndex >= 0) {
            // The shared completion local handles every statement kind with net-zero stack effect.
            // Leave exactly one result above the catch marker, including when the last statement
            // is another try. A missing result here would make NIP_CATCH corrupt the handler stack.
            emitter.emitUndefinedLocal(compilerContext.evalReturnLocalIndex);
            for (Statement statement : body) {
                FunctionDeclaration function = statement.unwrapLabeledFunctionDeclaration();
                if (function != null) {
                    IdentifierCompiler.emitDeferredAnnexBVarStore(compilerContext, function);
                } else {
                    compilerContext.compileStatement(statement);
                }
            }
            emitter.emitGetLocal(compilerContext.evalReturnLocalIndex);
        } else {
            // Phase 3: compile non-function statements and preserve block completion value.
            int effectiveLastIndex = -1;
            for (int index = body.size() - 1; index >= 0; index--) {
                if (body.get(index).unwrapLabeledFunctionDeclaration() == null) {
                    effectiveLastIndex = index;
                    break;
                }
            }

            for (int index = 0; index < body.size(); index++) {
                Statement statement = body.get(index);
                FunctionDeclaration function = statement.unwrapLabeledFunctionDeclaration();
                if (function != null) {
                    IdentifierCompiler.emitDeferredAnnexBVarStore(compilerContext, function);
                    continue;
                }
                boolean isLast = index == effectiveLastIndex;

                if (statement instanceof ExpressionStatement expressionStatement) {
                    emitter.emitSourcePosition(statement.getLocation());
                    compilerContext.compileExpression(expressionStatement.getExpression());
                    if (compilerContext.evalReturnLocalIndex >= 0) {
                        emitter.emitOpcode(Opcode.DUP);
                        emitter.emitPutLocal(compilerContext.evalReturnLocalIndex);
                    }
                    if (!isLast) {
                        emitter.emitOpcode(Opcode.DROP);
                    }
                } else if (statement instanceof TryStatement tryStatement) {
                    boolean saved = compilerContext.isLastInProgram;
                    compilerContext.isLastInProgram = isLast;
                    emitter.emitSourcePosition(statement.getLocation());
                    compile(compilerContext, tryStatement);
                    compilerContext.isLastInProgram = saved;
                } else {
                    compilerContext.compileStatement(statement);
                    if (isLast) {
                        emitUndefinedCompletion(compilerContext);
                    }
                }
            }

            if (effectiveLastIndex < 0) {
                emitUndefinedCompletion(compilerContext);
            }
        }

        UsingScopeCompiler.finishUsingScope(compilerContext, usingCatchJump, true);
        compilerContext.scopeManager.exitScope();
        compilerContext.popState();
        compilerContext.isLastInProgram = savedIsLastInProgram;
    }

    private static void compileTryStatementWithFinally(CompilerContext compilerContext, TryStatement tryStatement) {
        BytecodeEmitter emitter = compilerContext.emitter;
        FinallyHandler finallyHandler = new FinallyHandler(tryStatement.getHandler() == null ? 1 : 2,
                compilerContext.unwindOrder.take());
        compilerContext.activeFinallyHandlers.push(finallyHandler);

        int finallyCatchJump = tryStatement.getHandler() != null ? emitter.emitJump(Opcode.CATCH) : -1;
        int catchFromTryJump = emitter.emitJump(Opcode.CATCH);

        compileTryBlock(compilerContext, tryStatement.getBlock());
        emitter.emitOpcode(Opcode.NIP_CATCH);
        if (tryStatement.getHandler() != null) {
            emitter.emitOpcode(Opcode.NIP_CATCH);
        }
        finallyHandler.emitCall(emitter);
        int tryExit = emitter.emitJump(Opcode.GOTO);
        int catchExit = -1;

        if (tryStatement.getHandler() != null) {
            emitter.patchJumpToHere(catchFromTryJump);

            TryStatement.CatchClause handler = tryStatement.getHandler();
            if (handler.getParameter() != null) {
                enterCatchScope(compilerContext, handler.getParameter(), tryStatement.getBlock());
            } else {
                emitter.emitOpcode(Opcode.DROP);
            }
            int catchBodyCatchJump = emitter.emitJump(Opcode.CATCH);
            compileTryFinallyBlock(compilerContext, handler.getBody());
            emitter.emitOpcode(Opcode.NIP_CATCH);
            emitter.emitOpcode(Opcode.NIP_CATCH);
            finallyHandler.emitCall(emitter);
            catchExit = emitter.emitJump(Opcode.GOTO);
            emitter.patchJumpToHere(catchBodyCatchJump);
            emitter.emitOpcode(Opcode.NIP_CATCH);
            finallyHandler.emitCall(emitter);
            emitter.emitOpcode(Opcode.THROW);
            if (handler.getParameter() != null) {
                exitCatchScope(compilerContext);
            }
        }
        int exceptionHandler = finallyCatchJump >= 0 ? finallyCatchJump : catchFromTryJump;
        emitter.patchJumpToHere(exceptionHandler);
        emitter.markCatchAsFinally(exceptionHandler);
        finallyHandler.emitCall(emitter);
        emitter.emitOpcode(Opcode.THROW);

        compilerContext.activeFinallyHandlers.pop();

        int finallyOffset = emitter.currentOffset();
        compileFinallyBlockBody(compilerContext, tryStatement.getFinalizer());
        emitter.emitOpcode(Opcode.RET);

        emitter.patchJumps(finallyHandler.calls, finallyOffset);
        emitter.patchJumpToHere(tryExit);
        if (catchExit >= 0) {
            emitter.patchJumpToHere(catchExit);
        }
    }

    /** Run a finally block on the way out of its try statement: remove its handlers, then call it as a subroutine. */
    static void emitFinallyGosub(CompilerContext compilerContext, FinallyHandler handler) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitOpcode(Opcode.UNDEFINED);
        for (int i = 0; i < handler.catchMarkers; i++) {
            emitter.emitOpcode(Opcode.NIP_CATCH);
        }
        handler.emitCall(emitter);
        emitter.emitOpcode(Opcode.DROP);
    }

    /**
     * Start fresh bindings for a destructuring catch parameter: new on every entry, and in their temporal dead zone
     * until the pattern initializes them.
     */
    private static void emitFreshCatchBindings(CompilerContext compilerContext, Pattern catchParameter) {
        Set<String> names = new LinkedHashSet<>();
        names.addAll(catchParameter.getBoundNames());
        // declarePatternVariables has just declared every one of these names in the catch scope.
        for (String name : names) {
            int localIndex = compilerContext.scopeManager.currentScope().getLocal(name);
            compilerContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, localIndex);
            compilerContext.tdzLocals.add(name);
        }
    }

    private static void emitUndefinedCompletion(CompilerContext compilerContext) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitOpcode(Opcode.UNDEFINED);
        if (compilerContext.evalReturnLocalIndex >= 0) {
            emitter.emitOpcode(Opcode.DUP);
            emitter.emitPutLocal(compilerContext.evalReturnLocalIndex);
        }
    }

    private static void enterCatchScope(CompilerContext compilerContext, Pattern catchParameter,
            BlockStatement tryBlock) {
        BytecodeEmitter emitter = compilerContext.emitter;
        compilerContext.pushState();
        compilerContext.scopeManager.enterScope();
        compilerContext.inGlobalScope = false;

        if (catchParameter instanceof Identifier id) {
            int localIndex = compilerContext.scopeManager.currentScope().declareLocal(id.getName());
            compilerContext.scopeManager.currentScope().markSimpleCatchParameter(id.getName());
            compilerContext.captureResolver.shareLocal(localIndex, id.getName());
            // A new binding on every entry, so a closure from an earlier pass through this catch, in a loop,
            // keeps its own exception.
            emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, localIndex);
            emitter.emitPutLocal(localIndex);
        } else {
            PatternCompiler.declarePatternVariables(compilerContext, catchParameter);
            emitFreshCatchBindings(compilerContext, catchParameter);
            if (catchParameter instanceof ObjectPattern) {
                compilerContext.objectPatternSource = new CallSiteNames.PatternSource(".catch", null, false);
            } else {
                List<Statement> body = tryBlock.getBody();
                compilerContext.arrayPatternSite = CallSiteNames.describeLeftover(
                        !body.isEmpty() && body.get(body.size() - 1) instanceof ExpressionStatement last
                                ? last.getExpression()
                                : null);
            }
            compilerContext.compilePattern(catchParameter);
        }
    }

    private static void exitCatchScope(CompilerContext compilerContext) {
        UsingScopeCompiler.emitCurrentScopeUsingDisposal(compilerContext);
        compilerContext.scopeManager.exitScope();
        compilerContext.popState();
    }
    static final class FinallyHandler {
        private final List<Integer> calls = new ArrayList<>();
        private final int catchMarkers;
        /** When the try statement was entered among the function's unwind boundaries; see {@link UnwindOrder}. */
        final int unwindOrdinal;

        FinallyHandler(int catchMarkers, int unwindOrdinal) {
            this.catchMarkers = catchMarkers;
            this.unwindOrdinal = unwindOrdinal;
        }

        void emitCall(BytecodeEmitter emitter) {
            calls.add(emitter.emitJump(Opcode.GOSUB));
        }
    }
}
