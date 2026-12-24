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

import com.caoccao.qjs4j.vm.opcode.Opcode;

/** Emits iterator advancement and close sequences for loops and destructuring. */
final class IteratorCompiler {
    private IteratorCompiler() {
    }

    /**
     * AsyncIteratorClose for a {@code for await} loop left by a {@code break}, a {@code continue} to an outer loop or a
     * {@code return}: call the iterator's {@code return()}, await the result and require an object. Calling
     * {@code return()} without awaiting it, as for a sync iterator, would make the loop complete ticks before V8's.
     * <p>
     * Runs after {@code ITERATOR_CLOSE} has taken the loop's iterator off the stack, so a {@code return()} that throws
     * is not called a second time by exception unwinding.
     * <p>
     * Stack: unchanged
     */
    static void emitAsyncIteratorReturn(CompilerContext compilerContext, int iteratorLocal) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitGetLocal(iteratorLocal);
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitOpcode(Opcode.UNDEFINED);
        // Stack: iter undefined undefined undefined -> iter undefined undefined result noReturnMethod
        emitter.emitIntOperand(Opcode.ITERATOR_CALL, 2);
        int jumpWithoutReturnMethod = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitOpcode(Opcode.AWAIT);
        emitter.emitOpcode(Opcode.ITERATOR_CHECK_OBJECT);
        emitter.patchJumpToHere(jumpWithoutReturnMethod);
        emitter.emitDrops(4);
    }

    static void emitIteratorRestArray(CompilerContext compilerContext, int targetDepth) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitIntOperand(Opcode.ARRAY_FROM, 0);
        emitter.emitIntOperand(Opcode.PUSH_I32, 0);

        // Stack above the iterator: pre-evaluated target, result array, next index.
        int loopStart = emitter.currentOffset();
        emitter.emitIntOperand(Opcode.FOR_OF_NEXT, 2 + targetDepth);
        int doneJump = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitArrayElement();
        emitter.emitGoto(loopStart);
        emitter.patchJumpToHere(doneJump);
        emitter.emitOpcode(Opcode.DROP); // final value
        emitter.emitOpcode(Opcode.DROP); // next index
    }

    /**
     * Close a loop's iterator: {@code ITERATOR_CLOSE}, followed for a {@code for await} loop by the awaited
     * {@code return()}.
     */
    static void emitLoopIteratorClose(CompilerContext compilerContext, LoopContext loopContext) {
        compilerContext.emitter.emitOpcode(Opcode.ITERATOR_CLOSE);
        if (loopContext.asyncIteratorLocal >= 0) {
            emitAsyncIteratorReturn(compilerContext, loopContext.asyncIteratorLocal);
        }
    }

    /**
     * Read the next value of an array pattern. The iterator record itself remembers that the iterator is done, so the
     * flag that the step also reports is not needed.
     * <p>
     * Stack: iterator next close [operands] -> iterator next close [operands] value
     */
    static void emitNextDestructuringValue(CompilerContext compilerContext, int depth) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitIntOperand(Opcode.FOR_OF_NEXT, depth);
        emitter.emitOpcode(Opcode.DROP);
    }

    static void startArrayDestructuring(CompilerContext compilerContext) {
        BytecodeEmitter emitter = compilerContext.emitter;
        emitter.emitCallDescription(compilerContext.arrayPatternNotIterable);
        compilerContext.arrayPatternNotIterable = null;
        emitter.emitOpcode(Opcode.FOR_OF_START);
    }
}
