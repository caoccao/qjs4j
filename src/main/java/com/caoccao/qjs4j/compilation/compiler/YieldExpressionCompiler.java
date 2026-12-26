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

import com.caoccao.qjs4j.compilation.ast.YieldExpression;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

final class YieldExpressionCompiler {
    private YieldExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, YieldExpression yieldExpr) {
        if (yieldExpr.isDelegate()) {
            CallSiteNames names = compilerContext.callSiteNames;
            CallSiteNames.Role role = compilerContext.isInAsyncFunction
                    ? CallSiteNames.Role.ASYNC_DELEGATION
                    : CallSiteNames.Role.DELEGATION;
            names.compileIterable(compilerContext, yieldExpr.getArgument(), role);
            CallSite site = names.describeDelegation(yieldExpr, role);
            if (compilerContext.isInAsyncFunction) {
                compileAsyncDelegation(compilerContext, site);
            } else {
                compilerContext.emitter.emitCallSite(site);
                compilerContext.emitter.emitOpcode(Opcode.YIELD_STAR);
            }
            return;
        }
        if (yieldExpr.getArgument() != null) {
            compilerContext.compileExpression(yieldExpr.getArgument());
        } else {
            compilerContext.emitter.emitOpcode(Opcode.UNDEFINED);
        }
        if (compilerContext.isInAsyncFunction) {
            // Rejecting the yielded value throws at the yield expression, inside its catch/finally scope.
            compilerContext.emitter.emitOpcode(Opcode.AWAIT);
        }
        compilerContext.emitter.emitOpcode(Opcode.YIELD);
    }

    /**
     * {@code yield*} in an async generator (ES2024 15.5.5, YieldExpression : yield * AssignmentExpression), as QuickJS
     * compiles it: a loop that calls the delegate's next, throw or return, awaits each result object, and yields its
     * value without awaiting it ({@code ASYNC_YIELD_STAR}, AsyncGeneratorYield). Each await is the interpreter's own,
     * so the delegation takes the specification's microtasks. A sync iterable is wrapped by CreateAsyncFromSyncIterator
     * ({@code FOR_AWAIT_OF_START}). {@code ASYNC_YIELD_STAR} resumes with the received value and its kind: 0 for next,
     * 1 for return, 2 for throw.
     * <p>
     * Stack: iterable -> value of the yield* expression
     *
     * @param site
     *            the site of the iteration, or null
     */
    private static void compileAsyncDelegation(CompilerContext compilerContext, CallSite site) {
        BytecodeEmitter emitter = compilerContext.emitter;
        // iter next marker -> iter next placeholder received; the slot ITERATOR_NEXT and ITERATOR_CALL skip is not a
        // catch offset, since an error from the delegate does not close it.
        emitter.emitCallSite(site);
        emitter.emitOpcode(Opcode.FOR_AWAIT_OF_START);
        emitter.emitOpcode(Opcode.DROP);
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitOpcode(Opcode.UNDEFINED);

        // next: iter next placeholder received -> iter next placeholder result
        int loop = emitter.currentOffset();
        emitter.emitCallSite(site);
        emitter.emitOpcode(Opcode.ITERATOR_NEXT);
        emitter.emitOpcode(Opcode.AWAIT);
        emitter.emitOpcode(Opcode.ITERATOR_CHECK_OBJECT);
        emitter.emitOpcodeAtom(Opcode.GET_FIELD2, "done");
        int nextDone = emitter.emitJump(Opcode.IF_TRUE);

        // yield: iter next placeholder result -> iter next placeholder received kind
        int yieldValue = emitter.currentOffset();
        emitter.emitOpcodeAtom(Opcode.GET_FIELD, "value");
        emitter.emitOpcode(Opcode.ASYNC_YIELD_STAR);
        emitter.emitOpcode(Opcode.DUP);
        int abrupt = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitOpcode(Opcode.DROP);
        emitter.emitGoto(loop);

        // return or throw: iter next placeholder received kind
        emitter.patchJumpToHere(abrupt);
        emitter.emitIntOperand(Opcode.PUSH_I32, 2);
        emitter.emitOpcode(Opcode.STRICT_EQ);
        int throwing = emitter.emitJump(Opcode.IF_TRUE);

        // return: the received value arrives awaited (AsyncGeneratorUnwrapYieldResumption, in the resumption, which
        // turns a rejection into a throw), and is passed to return(). With no return method it is awaited again and
        // returned; a done result's value is returned as it is (ES2024 dropped the await there).
        emitter.emitIntOperand(Opcode.ITERATOR_CALL, 0);
        int noReturnMethod = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitOpcode(Opcode.AWAIT);
        emitter.emitOpcode(Opcode.ITERATOR_CHECK_OBJECT);
        emitter.emitOpcodeAtom(Opcode.GET_FIELD2, "done");
        int returnNotDone = emitter.emitJump(Opcode.IF_FALSE);
        emitter.patchJump(returnNotDone, yieldValue);
        emitter.emitOpcodeAtom(Opcode.GET_FIELD, "value");
        emitter.emitOpcode(Opcode.NIP);
        emitter.emitOpcode(Opcode.NIP);
        emitter.emitOpcode(Opcode.NIP);
        ReturnStatementCompiler.emitReturnOfValue(compilerContext, false);
        emitter.patchJumpToHere(noReturnMethod);
        emitter.emitOpcode(Opcode.NIP);
        emitter.emitOpcode(Opcode.NIP);
        emitter.emitOpcode(Opcode.NIP);
        ReturnStatementCompiler.emitReturnOfValue(compilerContext, true);

        // throw: a result that is not done is yielded; a done one is the value of the yield* expression.
        emitter.patchJumpToHere(throwing);
        emitter.emitIntOperand(Opcode.ITERATOR_CALL, 1);
        int noThrowMethod = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitOpcode(Opcode.AWAIT);
        emitter.emitOpcode(Opcode.ITERATOR_CHECK_OBJECT);
        emitter.emitOpcodeAtom(Opcode.GET_FIELD2, "done");
        int throwNotDone = emitter.emitJump(Opcode.IF_FALSE);
        emitter.patchJump(throwNotDone, yieldValue);
        int throwDone = emitter.emitJump(Opcode.GOTO);

        // No throw method: close the delegate (AsyncIteratorClose, awaiting its return()) and throw a TypeError.
        emitter.patchJumpToHere(noThrowMethod);
        emitter.emitIntOperand(Opcode.ITERATOR_CALL, 2);
        int noCloseMethod = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitOpcode(Opcode.AWAIT);
        emitter.emitOpcode(Opcode.ITERATOR_CHECK_OBJECT);
        emitter.patchJumpToHere(noCloseMethod);
        emitter.emitThrowError("", BytecodeOperands.THROW_ERROR_ITERATOR_THROW);

        // done: iter next placeholder result -> value
        emitter.patchJumpToHere(nextDone);
        emitter.patchJumpToHere(throwDone);
        emitter.emitOpcodeAtom(Opcode.GET_FIELD, "value");
        emitter.emitOpcode(Opcode.NIP);
        emitter.emitOpcode(Opcode.NIP);
        emitter.emitOpcode(Opcode.NIP);
    }
}
