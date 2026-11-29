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

import com.caoccao.qjs4j.compilation.ast.CallExpression;
import com.caoccao.qjs4j.compilation.ast.ReturnStatement;
import com.caoccao.qjs4j.vm.Opcode;

/**
 * Compiles return-statement AST nodes into bytecode.
 */
final class ReturnStatementCompiler {
    private ReturnStatementCompiler() {
    }

    static void compile(CompilerContext compilerContext, ReturnStatement retStmt) {
        // Tail call optimization: when the return argument has a call in tail position in strict mode, emit TAIL_CALL
        // instead of CALL + RETURN (ES2015 14.6.1 HasCallInTailPosition). Nothing may be left to run after the call:
        // no finally block, try handler, iterator to close, resource to dispose, or async completion.
        boolean tailCallsAllowed = compilerContext.strictMode && compilerContext.isProperTailCallsEnabled()
                && !compilerContext.isInAsyncFunction && compilerContext.activeFinallyHandlers.isEmpty()
                && compilerContext.tryBlockDepth == 0 && !compilerContext.loopManager.hasActiveIteratorLoops()
                && !UsingScopeCompiler.hasActiveUsingScope(compilerContext);
        // Exclude spread calls (which use APPLY, not CALL) and super calls from TCO.
        // A call in an optional chain is not excluded, but cannot take this path: when the chain
        // short-circuits, the call never runs, and the RETURN emitted below is what returns.
        if (tailCallsAllowed && retStmt.getArgument() instanceof CallExpression callExpression
                && !callExpression.isPartOfOptionalChain() && callExpression.hasTailCallInTailPosition()) {
            // Direct call in tail position: TAIL_CALL handles the return entirely
            compilerContext.emitTailCalls = true;
            compilerContext.compileExpression(retStmt.getArgument());
            compilerContext.emitTailCalls = false;
            return;
        }

        // For non-direct-call expressions with tail calls in sub-positions
        // (e.g., return a ?? f(), return 0, f(), return a ? f() : g()),
        // set emitTailCalls and fall through to emit RETURN for non-tail paths.
        boolean enableTco = tailCallsAllowed && retStmt.getArgument() != null
                && retStmt.getArgument().hasTailCallInTailPosition();

        if (retStmt.getArgument() != null) {
            if (enableTco) {
                compilerContext.emitTailCalls = true;
            }
            compilerContext.compileExpression(retStmt.getArgument());
            compilerContext.emitTailCalls = false;
        } else {
            compilerContext.emitter.emitOpcode(Opcode.UNDEFINED);
        }
        emitReturnOfValue(compilerContext, retStmt.getArgument() != null);
    }

    /**
     * Return the value on top of the stack from the current function: dispose its resources, run the active finally
     * blocks, close its iterator loops and return. Stack: value -> (returns)
     *
     * @param explicitValue
     *            whether the value is a return expression's, which an async generator awaits; an implicit
     *            {@code undefined} is not
     */
    static void emitReturnOfValue(CompilerContext compilerContext, boolean explicitValue) {
        // ES2024 ReturnStatement step 3: in an async generator an explicit return value is awaited, before the
        // completion leaves any block, so a rejection is thrown inside the enclosing try and finally blocks run after
        // the await (QuickJS emit_return). An implicit return is not awaited.
        if (compilerContext.isInAsyncFunction && compilerContext.isInGeneratorFunction && explicitValue) {
            compilerContext.emitter.emitOpcode(Opcode.AWAIT);
        }
        int returnValueIndex = compilerContext.storeTemporary("#return_value_");

        UsingScopeCompiler.emitUsingDisposalsForScopeDepthGreaterThan(compilerContext, 0);

        // Execute active finally blocks via GOSUB before returning.
        // Walk from innermost to outermost finally context.
        TryStatementCompiler.emitActiveFinallyGosubs(compilerContext);

        if (compilerContext.finallySubroutineDepth > 0) {
            // Return from a finally subroutine must discard the caller completion value
            // and GOSUB return address after nested finally chains are processed.
            compilerContext.emitter.emitDrops(2);
        }

        if (compilerContext.loopManager.hasActiveIteratorLoops()) {
            IteratorCompiler.emitIteratorCloseForLoopsUntil(compilerContext, null);
        }

        compilerContext.emitter.emitGetLocal(returnValueIndex);
        // Emit RETURN_ASYNC for async functions, RETURN for sync functions
        compilerContext.emitter.emitOpcode(compilerContext.isInAsyncFunction ? Opcode.RETURN_ASYNC : Opcode.RETURN);
    }
}
