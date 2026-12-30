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
import com.caoccao.qjs4j.core.disposable.JSDisposeCapability;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.bytecode.CallSites;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

final class ForLoopCompiler {
    /** The variable that V8 passes the elements through, unless the target is an expression. */
    private static final CallSite ELEMENT = new CallSite(".for", CallSites.Kind.ITERATION);

    private ForLoopCompiler() {
    }

    /** Each iteration's binding is fresh. Only a closure can keep the previous one alive. */
    private static void closeIterationBindings(CompilerContext compilerContext, ForEachStatement loop,
            Pattern pattern) {
        if (loop.containsClosure()) {
            PatternCompiler.emitCloseLocForPattern(compilerContext, pattern);
        }
    }

    /**
     * Give the next iteration fresh copies of the loop head's lexical bindings (CreatePerIterationEnvironment). Only a
     * closure, or a direct eval that can create one, can keep an iteration's binding alive, so a loop that contains
     * neither has nothing to copy, as QuickJS emits {@code close_loc} only for a captured variable.
     */
    private static void closeIterationBindings(CompilerContext compilerContext, ForStatement loop) {
        if (loop.getInitializer() instanceof VariableDeclaration declaration
                && declaration.getKind() != VariableKind.VAR && loop.containsClosure()) {
            PatternCompiler.emitCloseLocForPattern(compilerContext, declaration);
        }
    }

    static void compile(CompilerContext compilerContext, ForEachStatement statement) {
        StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);

        VariableDeclaration declaration = statement.getLeft() instanceof VariableDeclaration variable ? variable : null;
        Pattern pattern = null;
        if (declaration != null) {
            if (declaration.getDeclarations().size() != 1) {
                String loop = statement instanceof ForInStatement ? "for-in" : "for-of";
                throw new JSCompilerException(loop + " loop must have exactly one variable", declaration);
            }
            pattern = declaration.getDeclarations().get(0).getId();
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
            compileForInInitializer(compilerContext, pattern, declaration.getDeclarations().get(0).getInitializer());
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

    static void compile(CompilerContext compilerContext, ForStatement forStatement) {
        StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);

        boolean initializerCompiled = false;
        if (forStatement.getInitializer() instanceof VariableDeclaration variableDeclaration
                && variableDeclaration.getKind() == VariableKind.VAR) {
            VariableDeclarationCompiler.compile(compilerContext, variableDeclaration);
            initializerCompiled = true;
        }

        compilerContext.scopeManager.enterScope();

        boolean hasUsingInitializer = !initializerCompiled
                && forStatement.getInitializer() instanceof VariableDeclaration usingCheck
                && usingCheck.getKind().isUsing();

        int forUsingCatchJump = UsingScopeCompiler.beginUsingScope(compilerContext, hasUsingInitializer);

        if (!initializerCompiled && forStatement.getInitializer() != null) {
            if (forStatement.getInitializer() instanceof VariableDeclaration variableDeclaration) {
                compilerContext.pushState();
                compilerContext.inGlobalScope = false;
                compileHead(compilerContext, variableDeclaration);
                compilerContext.popState();
            } else if (forStatement.getInitializer() instanceof ExpressionStatement expressionStatement) {
                compilerContext.emitter.emitSourcePosition(expressionStatement.getLocation());
                ExpressionCompiler.compileForEffect(compilerContext, expressionStatement.getExpression());
            }
        }

        closeIterationBindings(compilerContext, forStatement);

        int loopStart = compilerContext.emitter.currentOffset();
        LoopContext loop = enterForLoop(compilerContext, loopStart);

        int jumpToEnd = -1;
        if (forStatement.getTest() != null) {
            jumpToEnd = ConditionalCompiler.compileJumpIfFalse(compilerContext, forStatement.getTest());
        }
        StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);

        StatementCompiler.compileNestedStatement(compilerContext, forStatement.getBody());

        // A continue ends the iteration here as well.
        int iterationEnd = compilerContext.emitter.currentOffset();
        closeIterationBindings(compilerContext, forStatement);

        if (forStatement.getUpdate() != null) {
            ExpressionCompiler.compileForEffect(compilerContext, forStatement.getUpdate());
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
        if (pattern instanceof ArrayPattern) {
            compilerContext.arrayPatternSite = ELEMENT;
        } else if (pattern instanceof ObjectPattern) {
            compilerContext.objectPatternSource = new CallSiteNames.PatternSource(ELEMENT.name(), null, false);
        }
        if (statement.getLeft() instanceof Expression expression) {
            ExpressionDestructuringAssignmentCompiler.compileIterationTarget(compilerContext, expression);
        } else if (lexical) {
            compilerContext.compilePattern(pattern);
        } else {
            PatternCompiler.compileVarPatternAssignment(compilerContext, pattern);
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
        ExpressionCompiler.compileInitializer(compilerContext, pattern, initializer);
        PatternCompiler.compileVarPatternAssignment(compilerContext, pattern);
    }

    private static void compileForInLoop(CompilerContext compilerContext, ForEachStatement forInStatement,
            Pattern pattern, boolean lexical) {
        BytecodeEmitter emitter = compilerContext.emitter;
        int loopStart = emitter.currentOffset();
        LoopContext loop = enterForLoop(compilerContext, loopStart);
        loop.hasEnumerator = true;

        emitter.emitOpcode(Opcode.FOR_IN_NEXT);
        emitter.emitOpcode(Opcode.DUP);
        emitter.emitOpcode(Opcode.IS_UNDEFINED_OR_NULL);
        int jumpToEnd = emitter.emitJump(Opcode.IF_TRUE);
        StatementCompiler.emitEvalReturnUndefinedIfNeeded(compilerContext);

        int iterationEnd = compileBody(compilerContext, forInStatement, pattern, lexical);

        emitter.emitGoto(loopStart);

        emitter.patchJumpToHere(jumpToEnd);
        emitter.emitOpcode(Opcode.DROP);

        loop.patchJumps(emitter, emitter.currentOffset(), iterationEnd);

        emitter.emitOpcode(Opcode.DROP);

        compilerContext.loopManager.popLoop();
        UsingScopeCompiler.emitCurrentScopeUsingDisposal(compilerContext);
        compilerContext.scopeManager.exitScope();
    }

    private static void compileForOfLoop(CompilerContext compilerContext, ForOfStatement forOfStatement,
            VariableDeclaration variableDeclaration, Pattern pattern, boolean lexical) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean isUsingForOf = variableDeclaration != null && variableDeclaration.getKind().isUsing();
        boolean isAwaitUsingForOf = variableDeclaration != null
                && variableDeclaration.getKind() == VariableKind.AWAIT_USING;
        // Declare a local for the per-iteration dispose capability if needed
        int forOfUsingStackLocal = -1;
        if (isUsingForOf) {
            forOfUsingStackLocal = compilerContext.declareTemporary("#forof_using_stack_");
            compilerContext.scopeManager.currentScope().setUsingStackLocal(forOfUsingStackLocal, isAwaitUsingForOf);
        }

        // A for-await loop keeps its iterator in a local too, for the awaited return() of a break or a return.
        // Stack: iter next marker -> iter next marker iter next marker -> iter next marker iter -> iter next marker
        int asyncIteratorLocal = -1;
        if (forOfStatement.isAsync()) {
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

        // V8 puts the step at the position of the variable that gets the element, which gives an array pattern its
        // value.
        if (pattern instanceof ArrayPattern) {
            emitter.emitCallSite(ELEMENT);
        }
        if (forOfStatement.isAsync()) {
            emitter.emitOpcode(Opcode.FOR_AWAIT_OF_NEXT);
            // An error from awaiting next(), or reading its result, does not close the iterator.
            // Catch it above the iterator marker, discard that record, and rethrow. Body errors
            // still reach the marker and perform AsyncIteratorClose.
            int nextError = emitter.emitJump(Opcode.CATCH);
            emitter.emitOpcode(Opcode.SWAP);
            emitter.emitOpcode(Opcode.AWAIT);
            emitter.emitOpcode(Opcode.ITERATOR_CHECK_OBJECT);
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
        int iterationEnd = compileBody(compilerContext, forOfStatement, pattern, lexical);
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

    /**
     * Declare the lexical variables of a {@code for} loop. They are new ones each time the loop starts, because the
     * last iteration of an earlier pass can have ended with a jump out of the loop, and its closures keep the variables
     * that they have. Only the initializers can find them in their temporal dead zone.
     */
    private static void compileHead(CompilerContext compilerContext, VariableDeclaration declaration) {
        Set<String> names = new LinkedHashSet<>();
        declaration.getDeclarations().forEach(declarator -> names.addAll(declarator.getId().getBoundNames()));
        List<String> added = names.stream().filter(name -> !compilerContext.tdzLocals.contains(name))
                .collect(Collectors.toList());
        for (String name : names) {
            StatementCompiler.initializeLexicalBinding(compilerContext, name, declaration.getKind().isImmutable());
        }
        VariableDeclarationCompiler.compile(compilerContext, declaration);
        added.forEach(compilerContext.tdzLocals::remove);
    }

    private static LoopContext enterForLoop(CompilerContext compilerContext, int startOffset) {
        int depth = compilerContext.scopeManager.getScopeDepth();
        return compilerContext.loopManager.enterLoop(startOffset, depth - 1, depth);
    }

    private static void startIteration(CompilerContext compilerContext, ForEachStatement statement) {
        BytecodeEmitter emitter = compilerContext.emitter;
        Expression iterable = statement.getRight();
        compilerContext.callSiteNames.setStatementPosition(iterable);
        if (statement instanceof ForInStatement) {
            compilerContext.compileExpression(iterable);
            emitter.emitOpcode(Opcode.FOR_IN_START);
        } else {
            CallSiteNames.Role role = statement.isAsync() ? CallSiteNames.Role.ASYNC_LOOP : CallSiteNames.Role.LOOP;
            compilerContext.callSiteNames.compileIterable(compilerContext, iterable, role);
            emitter.emitSourcePosition(iterable.getLocation());
            emitter.emitCallSite(compilerContext.callSiteNames.describeIteration(iterable, role, true));
            emitter.emitOpcode(statement.isAsync() ? Opcode.FOR_AWAIT_OF_START : Opcode.FOR_OF_START);
        }
    }
}
