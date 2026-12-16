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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSBigInt;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The interpreter on instruction sequences the compiler does not emit but the instruction set allows.
 */
public class InterpreterBytecodeTest extends OpcodeTest {
    @Test
    public void testBackwardConditionalBranches() {
        // Loops of 100,000 turns, more jumps back than one interrupt check covers, which finish.
        // while (--n) as a backward IF_TRUE.
        BytecodeEmitter countdown = new BytecodeEmitter();
        countdown.emitIntOperand(Opcode.PUSH_I32, 100_000);
        countdown.emitIntOperand(Opcode.PUT_LOC, 0);
        int countdownLoop = countdown.currentOffset();
        countdown.emitIntOperand(Opcode.GET_LOC, 0);
        countdown.emitIntOperand(Opcode.PUSH_I32, 1);
        countdown.emitOpcode(Opcode.SUB);
        countdown.emitIntOperand(Opcode.SET_LOC, 0);
        countdown.patchJump(countdown.emitJump(Opcode.IF_TRUE), countdownLoop);
        countdown.emitIntOperand(Opcode.GET_LOC, 0);
        countdown.emitOpcode(Opcode.RETURN);
        assertNumberValue(execute(countdown, 1), 0);

        // while (++i < 100000) as a comparison feeding a backward IF_TRUE.
        BytecodeEmitter countUp = new BytecodeEmitter();
        countUp.emitIntOperand(Opcode.PUSH_I32, 0);
        countUp.emitIntOperand(Opcode.PUT_LOC, 0);
        int countUpLoop = countUp.currentOffset();
        countUp.emitIntOperand(Opcode.GET_LOC, 0);
        countUp.emitIntOperand(Opcode.PUSH_I32, 1);
        countUp.emitOpcode(Opcode.ADD);
        countUp.emitIntOperand(Opcode.SET_LOC, 0);
        countUp.emitIntOperand(Opcode.PUSH_I32, 100_000);
        countUp.emitOpcode(Opcode.LT);
        countUp.patchJump(countUp.emitJump(Opcode.IF_TRUE), countUpLoop);
        countUp.emitIntOperand(Opcode.GET_LOC, 0);
        countUp.emitOpcode(Opcode.RETURN);
        assertNumberValue(execute(countUp, 1), 100_000);

        // while (--n) as IF_TRUE8, which no inline case runs: the handler jumps back.
        BytecodeEmitter shortForm = new BytecodeEmitter();
        shortForm.emitIntOperand(Opcode.PUSH_I32, 100_000);
        shortForm.emitIntOperand(Opcode.PUT_LOC, 0);
        shortForm.emitIntOperand(Opcode.GET_LOC, 0);
        shortForm.emitIntOperand(Opcode.PUSH_I32, 1);
        shortForm.emitOpcode(Opcode.SUB);
        shortForm.emitIntOperand(Opcode.SET_LOC, 0);
        shortForm.emitOpcode(Opcode.IF_TRUE8);
        // Back over SET_LOC, SUB, PUSH_I32, GET_LOC and itself.
        shortForm.emitU8(-14);
        shortForm.emitIntOperand(Opcode.GET_LOC, 0);
        shortForm.emitOpcode(Opcode.RETURN);
        assertNumberValue(execute(shortForm, 1), 0);
    }

    @Test
    public void testCatchAtStackCapacityKeepsCompletion() {
        CallStack stack = context.getVirtualMachine().valueStack;
        int capacity = stack.stack.length;
        BytecodeEmitter emitter = new BytecodeEmitter();
        for (int i = 0; i < capacity; i++) {
            emitter.emitIntOperand(Opcode.PUSH_I32, i);
        }
        int handler = emitter.emitJump(Opcode.CATCH);
        emitter.emitIntOperand(Opcode.PUSH_I32, 42);
        emitter.emitOpcode(Opcode.NIP_CATCH);
        int exit = emitter.emitJump(Opcode.GOTO);
        emitter.patchJump(handler, emitter.currentOffset());
        emitter.emitOpcode(Opcode.RETURN_UNDEF);
        emitter.patchJump(exit, emitter.currentOffset());
        emitter.emitOpcode(Opcode.RETURN);
        assertNumberValue(execute(emitter, 0), 42);
        assertThat(stack.stack.length).isGreaterThan(capacity);
        assertThat(stack.getStackTop()).isZero();
    }

    @Test
    public void testClosedLocalReadThroughAClosureVariableIndex() {
        // An index past the frame's own closure variables reads the value the local had when CLOSE_LOC closed it.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, 7);
        emitter.emitIntOperand(Opcode.PUT_LOC, 0);
        emitter.emitIntOperand(Opcode.CLOSE_LOC, 0);
        emitter.emitIntOperand(Opcode.PUSH_I32, 8);
        emitter.emitIntOperand(Opcode.PUT_LOC, 0);
        emitter.emitIntOperand(Opcode.GET_VAR_REF, 0);
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitOpcode(Opcode.ADD);
        emitter.emitOpcode(Opcode.RETURN);
        assertNumberValue(execute(emitter, 1), 15);
    }

    @Test
    public void testClosureVariableIndexesTheCodeUses() {
        // Every instruction that names a closure variable, short forms included, and the captures of the closures
        // the code creates: CLOSE_LOC keeps a closed local for an index below the limit past the frame's own.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.GET_VAR_REF3);
        emitter.emitOpcode(Opcode.PUT_VAR_REF0);
        emitter.emitOpcode(Opcode.SET_VAR_REF1);
        emitter.emitOpcode(Opcode.GET_VAR_REF2);
        emitter.emitOpcodeAtom(Opcode.MAKE_VAR_REF_REF, "reference");
        emitter.emitU16(6);
        emitter.emitOpcode(Opcode.RETURN_UNDEF);
        assertThat(BytecodeAnalysis.analyze(emitter.build(0)).varRefOperandLimit()).isEqualTo(7);

        // middle names no closure variable itself; the arrow function it creates captures middle's first.
        JSBytecodeFunction middle = (JSBytecodeFunction) context.eval("""
                (function outer() {
                  let a = 1;
                  return function middle() {
                    return () => a;
                  };
                })()""");
        assertThat(middle.getTemplate().getAnalysis().varRefOperandLimit()).isEqualTo(1);
    }

    @Test
    public void testDefiningAFieldOnAnArray() {
        // The definition cache serves only plain objects; the handler defines the field on anything else.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.ARRAY_FROM, 0);
        emitter.emitIntOperand(Opcode.PUSH_I32, 7);
        emitter.emitOpcodeAtom(Opcode.DEFINE_FIELD, "tag");
        emitter.emitOpcode(Opcode.RETURN);
        JSValue result = execute(emitter, 0);
        assertThat(result).isInstanceOf(JSArray.class);
        assertNumberValue(((JSArray) result).get("tag"), 7);
    }

    @Test
    public void testFailureInAnInlineInstructionReportsItsProgramCounter() {
        // A local the frame does not have: an engine defect, reported at the instruction that failed.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitIntOperand(Opcode.GET_LOC, 200);
        emitter.emitOpcode(Opcode.RETURN);
        assertThatThrownBy(() -> execute(emitter, 1)).isInstanceOf(JSTerminationException.class)
                .hasMessageStartingWith("Internal engine error at pc=6 in test: ");
    }

    @Test
    public void testGlobalReferenceWithOneFreeOperandSlot() {
        // MAKE_VAR_REF pushes two values. Some depth in this range leaves one slot of the operand stack's first
        // allocation free, and there the handler runs the instruction and grows the stack.
        context.eval("var x = 41");
        for (int depth = 8150; depth <= 8200; depth++) {
            BytecodeEmitter emitter = new BytecodeEmitter();
            for (int i = 0; i < depth; i++) {
                emitter.emitOpcode(Opcode.UNDEFINED);
            }
            emitter.emitOpcodeAtom(Opcode.MAKE_VAR_REF, "x");
            emitter.emitOpcode(Opcode.GET_REF_VALUE);
            emitter.emitOpcode(Opcode.RETURN);
            assertNumberValue(execute(emitter, 0), 41);
        }
    }

    @Test
    public void testGlobalUpdateGrowsStackForRightOperand() {
        context.eval("var sum = 40");
        CallStack stack = context.getVirtualMachine().valueStack;
        int capacity = stack.stack.length;
        BytecodeEmitter emitter = new BytecodeEmitter();
        // Warm the cache, then leave room for the reference and the read but not the right operand.
        emitter.emitOpcodeAtom(Opcode.GET_VAR, "sum");
        emitter.emitOpcode(Opcode.DROP);
        for (int i = 0; i < capacity - 3; i++) {
            emitter.emitOpcode(Opcode.UNDEFINED);
        }
        emitter.emitOpcodeAtom(Opcode.MAKE_VAR_REF, "sum");
        emitter.emitOpcodeAtom(Opcode.GET_VAR, "sum");
        emitter.emitIntOperand(Opcode.PUSH_I32, 2);
        emitter.emitOpcode(Opcode.ADD);
        emitter.emitOpcode(Opcode.PUT_REF_VALUE);
        emitter.emitOpcodeAtom(Opcode.GET_VAR, "sum");
        emitter.emitOpcode(Opcode.RETURN);
        assertNumberValue(execute(emitter, 0), 42);
        assertThat(stack.stack.length).isGreaterThan(capacity);
        assertThat(stack.getStackTop()).isZero();
    }

    @Test
    public void testSignedBigIntLiterals() {
        // Negative immediates exercise the signed operands directly, without a separate NEG instruction.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, Integer.MIN_VALUE);
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, -1);
        emitter.emitOpcode(Opcode.DIV);
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, Integer.MIN_VALUE);
        emitOpcodes(emitter, Opcode.SUB, Opcode.RETURN);
        assertThat(execute(emitter, 0)).isEqualTo(new JSBigInt(4294967296L));
    }
}
