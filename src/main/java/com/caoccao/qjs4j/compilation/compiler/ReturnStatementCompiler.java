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

import com.caoccao.qjs4j.compilation.ast.CallExpression;
import com.caoccao.qjs4j.compilation.ast.ReturnStatement;
import com.caoccao.qjs4j.vm.opcode.Opcode;

/**
 * Compiles return-statement AST nodes into bytecode.
 */
final class ReturnStatementCompiler {
    private ReturnStatementCompiler() {
    }

    static void compile(CompilerContext compilerContext, ReturnStatement returnStatement) {
        if (returnStatement.getArgument() == null) {
            // A bare return leaves the same boundaries as a value return, with no value to save.
            UnwindCompiler.emitUnwind(compilerContext, 0, null);
            emitReturnUndefined(compilerContext);
            return;
        }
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
        if (tailCallsAllowed && returnStatement.getArgument() instanceof CallExpression callExpression
                && !callExpression.isPartOfOptionalChain() && callExpression.hasTailCallInTailPosition()) {
            // Direct call in tail position: TAIL_CALL handles the return entirely
            compilerContext.emitTailCalls = true;
            compilerContext.compileExpression(returnStatement.getArgument());
            compilerContext.emitTailCalls = false;
            return;
        }

        // For non-direct-call expressions with tail calls in sub-positions
        // (e.g., return a ?? f(), return 0, f(), return a ? f() : g()),
        // set emitTailCalls and fall through to emit RETURN for non-tail paths.
        compilerContext.emitTailCalls = tailCallsAllowed && returnStatement.getArgument().hasTailCallInTailPosition();
        compilerContext.compileExpression(returnStatement.getArgument());
        compilerContext.emitTailCalls = false;
        emitReturnOfValue(compilerContext, true);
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
        Opcode returnOpcode = compilerContext.isInAsyncFunction ? Opcode.RETURN_ASYNC : Opcode.RETURN;
        if (!UnwindCompiler.hasBoundaries(compilerContext, 0, null)) {
            // Nothing to leave: the value on the stack is returned as it is.
            compilerContext.emitter.emitOpcode(returnOpcode);
            return;
        }
        // The value is kept in a local while the unwinding code runs, which uses the operand stack.
        int returnValueIndex = compilerContext.storeTemporary("#return_value_");

        // Dispose resources, run finally blocks and close loop iterators, innermost first in the order they nest.
        UnwindCompiler.emitUnwind(compilerContext, 0, null);

        compilerContext.emitter.emitGetLocal(returnValueIndex);
        compilerContext.emitter.emitOpcode(returnOpcode);
    }

    /** Complete a fallthrough or a bare return after cleanup. Async completion consumes a stack value. */
    static void emitReturnUndefined(CompilerContext compilerContext) {
        if (compilerContext.isInAsyncFunction) {
            compilerContext.emitter.emitOpcode(Opcode.UNDEFINED);
            compilerContext.emitter.emitOpcode(Opcode.RETURN_ASYNC);
        } else {
            compilerContext.emitter.emitOpcode(Opcode.RETURN_UNDEF);
        }
    }
}
