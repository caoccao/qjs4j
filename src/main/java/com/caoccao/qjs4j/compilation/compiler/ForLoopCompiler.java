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
import com.caoccao.qjs4j.core.disposable.JSDisposeCapability;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

final class ForLoopCompiler {
    private ForLoopCompiler() {
    }

    /** Each iteration's binding is fresh. Only a closure can keep the previous one alive. */
    private static void closeIterationBindings(CompilerContext context, ForEachStatement loop, Pattern pattern) {
        if (loop.containsClosure()) {
            PatternCompiler.emitCloseLocForPattern(context, pattern);
        }
    }

    /**
     * Give the next iteration fresh copies of the loop head's lexical bindings (CreatePerIterationEnvironment). Only a
     * closure, or a direct eval that can create one, can keep an iteration's binding alive, so a loop that contains
     * neither has nothing to copy, as QuickJS emits {@code close_loc} only for a captured variable.
     */
    private static void closeIterationBindings(CompilerContext context, ForStatement loop) {
        if (loop.getInit() instanceof VariableDeclaration declaration && declaration.getKind() != VariableKind.VAR
                && loop.containsClosure()) {
            PatternCompiler.emitCloseLocForPattern(context, declaration);
        }
    }

    static void compile(CompilerContext compilerContext, ForEachStatement statement) {
        StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);
        if (statement instanceof ForOfStatement of && of.getLeft() instanceof CallExpression call) {
            compileForOfWithCallExpressionTarget(compilerContext, of, call);
            return;
        }

        VariableDeclaration declaration = statement.getLeft() instanceof VariableDeclaration variable ? variable : null;
        Pattern pattern = null;
        if (declaration != null) {
            if (declaration.getDeclarations().size() != 1) {
                String loop = statement instanceof ForInStatement ? "for-in" : "for-of";
                throw new JSCompilerException(loop + " loop must have exactly one variable", declaration);
            }
            pattern = declaration.getDeclarations().get(0).getId();
            if (declaration.getKind() == VariableKind.VAR && !compilerContext.inGlobalScope) {
                PatternCompiler.declarePatternVariables(compilerContext, pattern);
            }
        }
        boolean lexical = declaration != null && declaration.getKind() != VariableKind.VAR;
        if (lexical) {
            // The RHS sees the loop names in their temporal dead zone.
            compilerContext.scopeManager.enterScope();
            PatternCompiler.declarePatternVariables(compilerContext, pattern);
            for (String name : pattern.getBoundNames()) {
                Integer local = compilerContext.scopeManager.currentScope().getLocal(name);
                if (local != null) {
                    compilerContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, local);
                    compilerContext.tdzLocals.add(name);
                }
            }
            startIteration(compilerContext, statement);
            compilerContext.scopeManager.exitScope();
        }
        compilerContext.scopeManager.enterScope();
        if (lexical) {
            PatternCompiler.declarePatternVariables(compilerContext, pattern);
            boolean immutable = statement instanceof ForInStatement
                    ? declaration.getKind() == VariableKind.CONST
                    : declaration.getKind().isImmutable();
            if (immutable) {
                PatternCompiler.markPatternConstBindings(compilerContext, pattern);
            }
            // The last iteration can have ended with a jump out of the loop. Its closures keep that binding.
            closeIterationBindings(compilerContext, statement, pattern);
        }
        if (statement instanceof ForInStatement && declaration != null) {
            compileForInInitializer(compilerContext, pattern, declaration.getDeclarations().get(0).getInit());
        }
        if (!lexical) {
            startIteration(compilerContext, statement);
        }
        if (statement instanceof ForOfStatement of) {
            compileForOfLoop(compilerContext, of, declaration, pattern, lexical);
        } else {
            compileForInLoop(compilerContext, statement, pattern, lexical);
        }
    }

    static void compile(CompilerContext compilerContext, ForStatement forStmt) {
        StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);

        boolean initCompiled = false;
        if (forStmt.getInit() instanceof VariableDeclaration varDecl && varDecl.getKind() == VariableKind.VAR) {
            VariableDeclarationCompiler.compile(compilerContext, varDecl);
            initCompiled = true;
        }

        compilerContext.scopeManager.enterScope();

        boolean hasUsingInit = !initCompiled && forStmt.getInit() instanceof VariableDeclaration usingCheck
                && usingCheck.getKind().isUsing();

        int forUsingCatchJump = UsingScopeCompiler.beginUsingScope(compilerContext, hasUsingInit);

        if (!initCompiled && forStmt.getInit() != null) {
            if (forStmt.getInit() instanceof VariableDeclaration varDecl) {
                compilerContext.pushState();
                if (compilerContext.inGlobalScope && varDecl.getKind() != VariableKind.VAR) {
                    compilerContext.inGlobalScope = false;
                }
                VariableDeclarationCompiler.compile(compilerContext, varDecl);
                compilerContext.popState();
            } else if (forStmt.getInit() instanceof ExpressionStatement exprStmt) {
                compilerContext.emitter.emitSourcePosition(exprStmt.getLocation());
                ExpressionCompiler.compileForEffect(compilerContext, exprStmt.getExpression());
            }
        }

        closeIterationBindings(compilerContext, forStmt);

        int loopStart = compilerContext.emitter.currentOffset();
        LoopContext loop = enterForLoop(compilerContext, loopStart);

        int jumpToEnd = -1;
        if (forStmt.getTest() != null) {
            jumpToEnd = ConditionalCompiler.compileJumpIfFalse(compilerContext, forStmt.getTest());
        }
        StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);

        StatementCompiler.compileNestedStatement(compilerContext, forStmt.getBody());

        // A continue ends the iteration here as well.
        int iterationEnd = compilerContext.emitter.currentOffset();
        closeIterationBindings(compilerContext, forStmt);

        if (forStmt.getUpdate() != null) {
            ExpressionCompiler.compileForEffect(compilerContext, forStmt.getUpdate());
        }

        compilerContext.emitter.emitGoto(loopStart);

        int loopEnd = compilerContext.emitter.currentOffset();

        if (jumpToEnd != -1) {
            compilerContext.emitter.patchJump(jumpToEnd, loopEnd);
        }

        compilerContext.emitter.patchJumps(loop.continuePositions, iterationEnd);

        compilerContext.loopManager.popLoop();

        UsingScopeCompiler.finishUsingScope(compilerContext, forUsingCatchJump, false);

        // Patch break positions AFTER disposal code, since a break disposes the scope's resources itself
        // (UnwindCompiler)
        int exitPoint = compilerContext.emitter.currentOffset();
        compilerContext.emitter.patchJumps(loop.breakPositions, exitPoint);

        compilerContext.scopeManager.exitScope();
    }

    /**
     * Compile one iteration.
     *
     * @return where a {@code continue} goes on, in front of the instructions that end the iteration's bindings
     */
    private static int compileBody(CompilerContext compilerContext, ForEachStatement statement, Pattern pattern,
            boolean lexical) {
        if (statement.getLeft() instanceof Expression expression) {
            ExpressionDestructuringAssignmentCompiler.compileIterationTarget(compilerContext, expression);
        } else if (pattern != null) {
            PatternCompiler.compileForOfValueAssignment(compilerContext, pattern, !lexical);
        }
        StatementCompiler.compileNestedStatement(compilerContext, statement.getBody());
        int iterationEnd = compilerContext.emitter.currentOffset();
        if (lexical) {
            closeIterationBindings(compilerContext, statement, pattern);
        }
        return iterationEnd;
    }

    private static void compileForInInitializer(CompilerContext compilerContext, Pattern pattern,
            Expression initializer) {
        if (initializer == null || pattern == null) {
            return;
        }
        if (pattern instanceof Identifier id && initializer instanceof ClassExpression cls && cls.getId() == null) {
            compilerContext.inferredClassName = id.getName();
        }
        compilerContext.compileExpression(initializer);
        if (pattern instanceof Identifier id && initializer.isAnonymousFunction()) {
            compilerContext.emitter.emitOpcodeAtom(Opcode.SET_NAME, id.getName());
        }
        compilerContext.inferredClassName = null;
        PatternCompiler.compileForOfValueAssignment(compilerContext, pattern, true);
    }

    private static void compileForInLoop(CompilerContext compilerContext, ForEachStatement forInStmt, Pattern pattern,
            boolean lexical) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int loopStart = emitter.currentOffset();
        LoopContext loop = enterForLoop(compilerContext, loopStart);

        emitter.emitOpcode(Opcode.FOR_IN_NEXT);
        emitter.emitOpcode(Opcode.DUP);
        emitter.emitOpcode(Opcode.IS_UNDEFINED_OR_NULL);
        int jumpToEnd = emitter.emitJump(Opcode.IF_TRUE);
        StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);

        int iterationEnd = compileBody(compilerContext, forInStmt, pattern, lexical);

        emitter.emitGoto(loopStart);

        emitter.patchJumpToHere(jumpToEnd);
        emitter.emitOpcode(Opcode.DROP);

        loop.patchJumps(emitter, emitter.currentOffset(), iterationEnd);

        emitter.emitOpcode(Opcode.DROP);

        compilerContext.loopManager.popLoop();
        UsingScopeCompiler.emitCurrentScopeUsingDisposal(compilerContext);
        compilerContext.scopeManager.exitScope();
    }

    private static void compileForOfLoop(CompilerContext compilerContext, ForOfStatement forOfStmt,
            VariableDeclaration varDecl, Pattern pattern, boolean lexical) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean isUsingForOf = varDecl != null && varDecl.getKind().isUsing();
        boolean isAwaitUsingForOf = varDecl != null && varDecl.getKind() == VariableKind.AWAIT_USING;
        // Declare a local for the per-iteration dispose capability if needed
        int forOfUsingStackLocal = -1;
        if (isUsingForOf) {
            forOfUsingStackLocal = compilerContext.declareTemporary("#forof_using_stack_");
            compilerContext.scopeManager.currentScope().setUsingStackLocal(forOfUsingStackLocal, isAwaitUsingForOf);
        }

        // A for-await loop keeps its iterator in a local too, for the awaited return() of a break or a return.
        // Stack: iter next marker -> iter next marker iter next marker -> iter next marker iter -> iter next marker
        int asyncIteratorLocal = -1;
        if (forOfStmt.isAsync()) {
            asyncIteratorLocal = compilerContext.declareTemporary("#for_await_iterator_");
            emitter.emitOpcode(Opcode.DUP3);
            emitter.emitDrops(2);
            emitter.emitPutLocal(asyncIteratorLocal);
        }

        int loopStart = emitter.currentOffset();
        LoopContext loop = enterForLoop(compilerContext, loopStart);
        loop.hasIterator = true;
        loop.asyncIteratorLocal = asyncIteratorLocal;

        int jumpToEnd;

        if (forOfStmt.isAsync()) {
            emitter.emitOpcode(Opcode.FOR_AWAIT_OF_NEXT);
            // An error from awaiting next(), or reading its result, does not close the iterator.
            // Catch it above the iterator marker, discard that record, and rethrow. Body errors
            // still reach the marker and perform AsyncIteratorClose.
            int nextError = emitter.emitJump(Opcode.CATCH);
            emitter.emitOpcode(Opcode.SWAP);
            emitter.emitOpcode(Opcode.AWAIT);
            emitter.emitOpcodeAtom(Opcode.GET_FIELD2, "done");
            int doneJump = emitter.emitJump(Opcode.IF_TRUE);
            emitter.emitOpcodeAtom(Opcode.GET_FIELD, "value");
            emitter.emitOpcode(Opcode.NIP_CATCH);
            int bodyJump = emitter.beginAlternate(nextError);
            int errorLocal = compilerContext.storeTemporary("#for_await_next_error_");
            emitter.emitDrops(3);
            emitter.emitGetLocal(errorLocal);
            emitter.emitOpcode(Opcode.THROW);

            emitter.patchJumpToHere(doneJump);
            emitter.emitOpcode(Opcode.NIP_CATCH);
            jumpToEnd = emitter.emitJump(Opcode.GOTO);
            emitter.patchJumpToHere(bodyJump);
            StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);
        } else {
            emitter.emitIntOperand(Opcode.FOR_OF_NEXT, 0);
            jumpToEnd = emitter.emitJump(Opcode.IF_TRUE);
            StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);
        }

        int iterationCatch = -1;
        CompilerScope loopScope = compilerContext.scopeManager.currentScope();
        if (isUsingForOf) {
            // Create a NEW dispose capability for each iteration
            UsingScopeCompiler.emitCreateStack(emitter, forOfUsingStackLocal);

            // The iteration's resource is disposed however the iteration ends: a throw, a generator's return() and
            // a jump out reach this handler, which sits above the iterator's marker on the stack, so it unwinds before
            // the loop's iterator is closed. It covers registering the value too, whose error it rethrows after
            // disposing the still empty capability.
            // Stack: iter next marker value -> iter next marker catch value
            int argument = compilerContext.storeTemporary("#using_arg_");
            iterationCatch = emitter.emitJump(Opcode.CATCH);
            loopScope.setUsingCatchJumpPosition(iterationCatch);
            loopScope.setUnwindOrdinal(compilerContext.unwindOrder.take());
            emitter.emitLocalMethodCall(forOfUsingStackLocal,
                    isAwaitUsingForOf ? JSDisposeCapability.USE_ASYNC_METHOD : JSDisposeCapability.USE_METHOD,
                    argument);
        }

        // A continue ends the iteration there, so its resource is disposed as at the end of the body.
        int iterationEnd = compileBody(compilerContext, forOfStmt, pattern, lexical);
        if (isUsingForOf) {
            emitter.emitOpcode(Opcode.UNDEFINED);
            emitter.emitOpcode(Opcode.NIP_CATCH);
            emitter.emitOpcode(Opcode.DROP);
            UsingScopeCompiler.emitScopeUsingDisposal(compilerContext, loopScope);
        }

        emitter.emitGoto(loopStart);
        if (isUsingForOf) {
            emitter.patchJumpToHere(iterationCatch);
            emitter.markCatchAsFinally(iterationCatch);
            UsingScopeCompiler.emitScopeUsingDisposalWithException(compilerContext, loopScope);
        }

        int loopEnd = emitter.currentOffset();
        emitter.patchJump(jumpToEnd, loopEnd);

        emitter.emitOpcode(Opcode.DROP);

        // A for-await loop that ran to the end has nothing to close; one left by a break awaits its iterator's
        // return(). Stack: iter next marker -> (empty)
        int jumpOverBreakTarget = -1;
        if (asyncIteratorLocal >= 0) {
            emitter.emitOpcode(Opcode.ITERATOR_CLOSE);
            jumpOverBreakTarget = emitter.emitJump(Opcode.GOTO);
        }
        int breakTarget = emitter.currentOffset();
        IteratorCompiler.emitLoopIteratorClose(compilerContext, loop);
        if (jumpOverBreakTarget >= 0) {
            emitter.patchJumpToHere(jumpOverBreakTarget);
        }

        loop.patchJumps(emitter, breakTarget, iterationEnd);

        compilerContext.loopManager.popLoop();

        if (!isUsingForOf) {
            UsingScopeCompiler.emitCurrentScopeUsingDisposal(compilerContext);
        }
        compilerContext.scopeManager.exitScope();
    }

    private static void compileForOfWithCallExpressionTarget(CompilerContext compilerContext, ForOfStatement forOfStmt,
            CallExpression callExpr) {
        BytecodeEmitter emitter = compilerContext.emitter;
        compilerContext.scopeManager.enterScope();

        startIteration(compilerContext, forOfStmt);
        // FOR_OF_NEXT to get next value
        if (forOfStmt.isAsync()) {
            emitter.emitOpcode(Opcode.FOR_AWAIT_OF_NEXT);
            emitter.emitOpcode(Opcode.AWAIT);
            emitter.emitOpcodeAtom(Opcode.GET_FIELD2, "done");
        } else {
            emitter.emitIntOperand(Opcode.FOR_OF_NEXT, 0);
        }

        // Stack: iter, next, catch_offset, value, done
        int jumpToEnd = emitter.emitJump(Opcode.IF_TRUE);
        // Stack: iter, next, catch_offset, value (or result for async)

        if (forOfStmt.isAsync()) {
            emitter.emitOpcodeAtom(Opcode.GET_FIELD, "value");
        }

        // Drop the value - we can't assign it
        emitter.emitOpcode(Opcode.DROP);
        // Evaluate the call expression (f() is called at runtime)
        compilerContext.compileExpression(callExpr);
        emitter.emitOpcode(Opcode.DROP);
        // Throw ReferenceError
        emitter.emitThrowError("invalid assignment left-hand side", BytecodeOperands.THROW_ERROR_REFERENCE);

        // End label (when done=true)
        emitter.patchJumpToHere(jumpToEnd);
        // Drop remaining value on stack
        emitter.emitOpcode(Opcode.DROP);

        // Clean up iterator: drop catch_offset, next, iter
        emitter.emitDrops(3);

        UsingScopeCompiler.emitCurrentScopeUsingDisposal(compilerContext);
        compilerContext.scopeManager.exitScope();
    }

    private static LoopContext enterForLoop(CompilerContext context, int startOffset) {
        int depth = context.scopeManager.getScopeDepth();
        return context.loopManager.enterLoop(startOffset, depth - 1, depth);
    }

    private static void startIteration(CompilerContext compilerContext, ForEachStatement statement) {
        BytecodeEmitter emitter = compilerContext.emitter;
        compilerContext.compileExpression(statement.getRight());
        if (statement instanceof ForInStatement) {
            emitter.emitOpcode(Opcode.FOR_IN_START);
        } else {
            emitter.emitSourcePosition(statement.getRight().getLocation());
            if (!statement.isAsync()) {
                emitter.emitCallDescription(CallPrinter.describeNotIterable(statement.getRight()));
            }
            emitter.emitOpcode(statement.isAsync() ? Opcode.FOR_AWAIT_OF_START : Opcode.FOR_OF_START);
        }
    }
}
