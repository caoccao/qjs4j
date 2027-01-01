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

package com.caoccao.qjs4j.vm.codegen;

import com.caoccao.qjs4j.vm.loop.BranchingValueLoop;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.BitSet;

/** Takes the registers that a step of a plan reads, and learns which form of their values it reads. */
interface StepOperands {
    void readNumber(int register);

    /** Take a register whose reference the step reads. */
    void readValue(int register);

    /** Pass on an operand that the step takes as a number only if it is marked as unboxed. */
    private static void argument(ValueLoop.Step step, StepOperands operands, int register) {
        if (step.unboxed()) {
            operands.readNumber(register);
        } else {
            operands.readValue(register);
        }
    }

    /** Only a temporary with a single definition can change its representation within an iteration. */
    static BitSet nonTemporaries(ValueLoop plan) {
        BitSet excluded = new BitSet();
        for (ValueLoop.Input input : plan.inputs) {
            excluded.set(input.register());
        }
        for (ValueLoop.Output output : plan.outputs) {
            excluded.set(output.register);
        }
        BitSet written = new BitSet();
        for (ValueLoop.Step step : plan.steps) {
            if (LoopCompiler.writesValue(step)) {
                if (written.get(step.output())) {
                    excluded.set(step.output());
                }
                written.set(step.output());
            }
        }
        return excluded;
    }

    /** Pass on the registers whose number or whose reference a step reads. */
    static void visit(ValueLoop plan, ValueLoop.Step step, StepOperands operands) {
        int opcode = step.opcode();
        switch (opcode == BranchingValueLoop.TEST ? step.site() : opcode) {
            case ValueLoop.ADD, ValueLoop.AND, ValueLoop.DIV, ValueLoop.MOD, ValueLoop.MUL, ValueLoop.OR, ValueLoop.SAR,
                    ValueLoop.SHL, ValueLoop.SHR, ValueLoop.SUB, ValueLoop.XOR, BranchingValueLoop.EQUAL,
                    BranchingValueLoop.LESS, BranchingValueLoop.LESS_EQUAL -> {
                operands.readNumber(step.left());
                operands.readNumber(step.right());
            }
            case ValueLoop.BOX, ValueLoop.INT32, BranchingValueLoop.MOVE, BranchingValueLoop.NONZERO ->
                operands.readNumber(step.left());
            case ValueLoop.CALL -> {
                operands.readValue(step.left());
                if (step.callee() >= 0) {
                    operands.readValue(step.callee());
                }
                argument(step, operands, step.right());
                argument(step, operands, step.second());
            }
            case ValueLoop.COMPUTED, BranchingValueLoop.SAME, GeneralValueLoop.DISTINCT, GeneralValueLoop.LINK -> {
                operands.readValue(step.left());
                operands.readValue(step.right());
            }
            case ValueLoop.ELEMENT -> {
                operands.readValue(step.left());
                operands.readNumber(step.right());
            }
            case ValueLoop.EVALUATE -> {
                int arity = step.intrinsic().numberFunction().form().arity;
                if (arity > 0) {
                    operands.readNumber(step.left());
                }
                if (arity > 1) {
                    operands.readNumber(step.right());
                }
            }
            case ValueLoop.FIELD, ValueLoop.LENGTH, BranchingValueLoop.COPY, BranchingValueLoop.NULLISH,
                    BranchingValueLoop.REQUIRE, BranchingValueLoop.TRUTHY, BranchingValueLoop.TYPEOF,
                    BranchingValueLoop.UNBOX, BranchingValueLoop.UNDETECTABLE ->
                operands.readValue(step.left());
            case GeneralValueLoop.CREATE -> {
                if (step.left() >= 0) {
                    operands.readValue(step.left());
                }
                for (int register : ((GeneralValueLoop) plan).creations[step.site()].sources()) {
                    argument(step, operands, register);
                }
            }
            case GeneralValueLoop.PUT_ELEMENT -> {
                operands.readValue(step.left());
                operands.readNumber(step.right());
                argument(step, operands, step.second());
            }
            case GeneralValueLoop.PUT_COMPUTED, GeneralValueLoop.PUT_ITEM -> {
                operands.readValue(step.left());
                argument(step, operands, step.right());
                operands.readValue(step.second());
            }
            case GeneralValueLoop.APPEND, GeneralValueLoop.PUT_VALUE -> {
                operands.readValue(step.left());
                argument(step, operands, step.right());
            }
            default -> {
                // A jump, an exit, the next value of an iterator and the end of the stores have no operands.
            }
        }
    }
}
