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

package com.caoccao.qjs4j.vm.numeric;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.ArrayList;

/**
 * The two arms of a short recursive numeric conditional. Each term supplies a number and, after the first term, an
 * operator to combine it with the running result. A null arm still needs a frame. Only instruction operands are shared
 * between closures.
 */
public final class NumericRecursion {
    private static final int BRANCH = OpcodeCodes.SIZE_U16 + OpcodeCodes.SIZE_I32 + 1;
    private static final int FALL_THROUGH = BRANCH + OpcodeCodes.SIZE_I32;
    /** GET_VAR_REF[_CHECK], UNDEFINED, GET_LOC, PUSH_I32, binary operator, CALL. */
    private static final int SELF_CALL_BYTES = 3 * OpcodeCodes.SIZE_U16 + OpcodeCodes.SIZE_I32 + 2;
    private final int charge;
    private final int comparison;
    private final Term[] fallThrough;
    private final boolean jumpIfTrue;
    private final int limit;
    private final Term[] taken;

    /** Called after matching GET_LOC 0, PUSH_I32, comparison and conditional jump. */
    public NumericRecursion(Bytecode code) {
        charge = 1 + code.getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        limit = code.readI32(OpcodeCodes.SIZE_U16 + 1);
        comparison = code.readOpcode(BRANCH - 1);
        jumpIfTrue = code.readOpcode(BRANCH) == OpcodeCodes.IF_TRUE;
        fallThrough = decode(code, FALL_THROUGH);
        taken = decode(code, FALL_THROUGH + code.readI32(BRANCH + 1));
    }

    public JSNumber evaluate(VirtualMachine virtualMachine, JSBytecodeFunction function, JSNumber argument, int pc,
            int depth, int space) {
        return evaluate(virtualMachine, function, argument, pc == FALL_THROUGH ? fallThrough : taken, depth, space);
    }

    private JSNumber evaluate(VirtualMachine virtualMachine, JSBytecodeFunction function, JSNumber argument,
            Term[] terms, int depth, int space) {
        if (terms == null) {
            return null;
        }
        JSNumber result = null;
        for (Term term : terms) {
            JSNumber operand;
            if (term.opcode == OpcodeCodes.GET_LOC) {
                operand = argument;
            } else if (term.opcode == OpcodeCodes.PUSH_I32) {
                operand = JSNumber.of(term.literal);
            } else {
                // Leave room for the callee, receiver and two operands. Reserve the outer call's charge too.
                int available = result == null ? space : space - 1;
                if (depth <= 1 || available < 4 || virtualMachine.interruptCounter <= 2 * charge) {
                    return null;
                }
                VarRef[] varRefs = function.getVarRefs();
                int index = term.capture;
                if (varRefs == null || index >= varRefs.length || varRefs[index] == null
                        || varRefs[index].get() != function) {
                    return null;
                }
                JSNumber next = Interpreter.binaryNumber(term.argumentOpcode, argument.value(), term.literal);
                if (next == null) {
                    return null;
                }
                virtualMachine.interruptCounter -= charge;
                boolean jump = Interpreter.compare(comparison, next.value(), limit) == jumpIfTrue;
                operand = evaluate(virtualMachine, function, next, jump ? taken : fallThrough, depth - 1, available);
                if (operand == null) {
                    return null;
                }
            }
            result = result == null ? operand : Interpreter.binaryNumber(term.combine, result.value(), operand.value());
            if (result == null) {
                return null;
            }
        }
        return result;
    }

    private static Term[] decode(Bytecode code, int pc) {
        ArrayList<Term> terms = new ArrayList<>();
        int end = code.getLength();
        while (pc >= 0 && pc < end) {
            int opcode = code.readOpcode(pc);
            if (opcode == OpcodeCodes.GOTO && pc <= end - OpcodeCodes.SIZE_I32) {
                int target = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                if (target <= pc || target >= end || code.readOpcode(target) != OpcodeCodes.RETURN) {
                    return null;
                }
                opcode = OpcodeCodes.RETURN;
            }
            if (opcode == OpcodeCodes.RETURN) {
                return terms.isEmpty() ? null : terms.toArray(Term[]::new);
            }
            int capture = -1;
            int argumentOpcode = 0;
            int literal = 0;
            if (opcode == OpcodeCodes.GET_LOC && pc <= end - OpcodeCodes.SIZE_U16 && code.readU16(pc + 1) == 0) {
                pc += OpcodeCodes.SIZE_U16;
            } else if (opcode == OpcodeCodes.PUSH_I32 && pc <= end - OpcodeCodes.SIZE_I32) {
                literal = code.readI32(pc + 1);
                pc += OpcodeCodes.SIZE_I32;
            } else if (opcode == OpcodeCodes.GET_VAR_REF_CHECK || opcode == OpcodeCodes.GET_VAR_REF) {
                int parameter = pc + OpcodeCodes.SIZE_U16 + 1;
                int value = parameter + OpcodeCodes.SIZE_U16;
                int call = value + OpcodeCodes.SIZE_I32 + 1;
                if (pc > end - SELF_CALL_BYTES || code.readOpcode(parameter - 1) != OpcodeCodes.UNDEFINED
                        || code.readOpcode(parameter) != OpcodeCodes.GET_LOC || code.readU16(parameter + 1) != 0
                        || code.readOpcode(value) != OpcodeCodes.PUSH_I32 || code.readOpcode(call) != OpcodeCodes.CALL
                        || code.readU16(call + 1) != 1) {
                    return null;
                }
                capture = code.readU16(pc + 1);
                argumentOpcode = code.readOpcode(call - 1);
                if (!isBinary(argumentOpcode)) {
                    return null;
                }
                literal = code.readI32(value + 1);
                pc += SELF_CALL_BYTES;
            } else {
                return null;
            }
            if (pc >= end) {
                return null;
            }
            int combine = 0;
            if (!terms.isEmpty()) {
                combine = code.readOpcode(pc++);
                if (!isBinary(combine)) {
                    return null;
                }
            }
            terms.add(new Term(opcode, capture, argumentOpcode, literal, combine));
        }
        return null;
    }

    /** Reject unsupported operations once, before following any recursive calls. */
    private static boolean isBinary(int opcode) {
        return switch (opcode) {
            case OpcodeCodes.ADD, OpcodeCodes.SUB, OpcodeCodes.MUL, OpcodeCodes.AND, OpcodeCodes.OR, OpcodeCodes.XOR,
                    OpcodeCodes.SHL, OpcodeCodes.SAR ->
                true;
            default -> false;
        };
    }

    private record Term(int opcode, int capture, int argumentOpcode, int literal, int combine) {
    }
}
