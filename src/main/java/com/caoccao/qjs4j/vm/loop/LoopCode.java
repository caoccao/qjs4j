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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.TreeMap;

/** What the instructions of a function tell about its loops and locals before {@link ValueLoopDecoder} follows them. */
public final class LoopCode {
    /** In place of a local: the instruction can use any of them. */
    private static final int UNKNOWN = -2;

    /** The locals that closures share. */
    private final BitSet captured = new BitSet();
    private final Bytecode code;
    /** The first instruction that names each local, and the end of the last one, or 0 for a local without any. */
    private final int[] first;
    /** Whether an instruction can use locals without naming them. */
    private boolean hidden;
    private final List<Jump> jumps = new ArrayList<>();
    private final int[] last;
    /** The locals whose first instruction does more than to give them a value. */
    private final BitSet used = new BitSet();

    LoopCode(Bytecode code) {
        this.code = code;
        first = new int[code.getLocalCount()];
        last = new int[first.length];
        for (int pc = 0; pc < code.getLength();) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            int next = pc + opcode.getSize();
            int target = targetOf(code, opcode, pc);
            if (target >= 0) {
                jumps.add(new Jump(pc, next, target));
            }
            int local = localOf(code, opcode, pc);
            hidden |= local == UNKNOWN;
            if (local >= 0) {
                if (last[local] == 0) {
                    first[local] = pc;
                    used.set(local, opcode != Opcode.PUT_LOC);
                }
                last[local] = next;
            }
            if (opcode == Opcode.FCLOSURE
                    && code.getConstants()[code.readI32(pc + 1)] instanceof JSBytecodeFunction function
                    && function.getCaptureSourceInfos() != null) {
                for (int source : function.getCaptureSourceInfos()) {
                    if (source >= 0) {
                        captured.set(source);
                    }
                }
            }
            pc = next;
        }
    }

    /** The arguments that a part of the code assigns. */
    BitSet findAssignedArguments(int start, int end) {
        BitSet arguments = new BitSet();
        for (int pc = start; pc < end;) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            if (opcode == Opcode.PUT_ARG) {
                arguments.set(code.readU16(pc + 1));
            }
            pc += opcode.getSize();
        }
        return arguments;
    }

    /** The locals that a part of the code assigns. */
    BitSet findAssignedLocals(int start, int end) {
        BitSet locals = new BitSet();
        for (int pc = start; pc < end;) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            switch (opcode) {
                case DEC_LOC, INC_LOC -> locals.set(code.readU8(pc + 1));
                case PUT_LOC, PUT_LOC_CHECK, SET_LOC, SET_LOC_CHECK -> locals.set(code.readU16(pc + 1));
                default -> {
                    // A plan covers no other instruction that assigns a local.
                }
            }
            pc += opcode.getSize();
        }
        return locals;
    }

    /** The locals that a part of the code declares, which then are other variables than before. */
    BitSet findDeclaredLocals(int start, int end) {
        BitSet locals = new BitSet();
        for (int pc = start; pc < end;) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            if (opcode == Opcode.SET_LOC_UNINITIALIZED) {
                locals.set(code.readU16(pc + 1));
            }
            pc += opcode.getSize();
        }
        return locals;
    }

    /**
     * The locals that every run of a part of the code starts again, so that nobody can ask for the value from the last
     * one: those that it declares, and those that belong to it alone and get a value before anything reads them, like
     * the counter of an inner loop.
     */
    BitSet findScopedLocals(int start, int end) {
        BitSet scoped = findDeclaredLocals(start, end);
        for (int local = 0; !hidden && local < first.length; local++) {
            if (last[local] > 0 && first[local] >= start && last[local] <= end && !used.get(local)
                    && !captured.get(local) && isEnteredAtStart(first[local], last[local], end)) {
                scoped.set(local);
            }
        }
        return scoped;
    }

    /**
     * Whether the only way into a part of the code is through its first instruction. The loops that begin in it belong
     * to it as a whole.
     *
     * @param limit
     *            where the part has to end at the latest
     */
    private boolean isEnteredAtStart(int first, int last, int limit) {
        int end = last;
        for (int i = 0; i < jumps.size(); i++) {
            Jump jump = jumps.get(i);
            if (jump.target > first && jump.target < end && (jump.position < first || jump.position >= end)) {
                if (jump.position < first || jump.next > limit) {
                    return false;
                }
                // A longer part can have other ways in.
                end = jump.next;
                i = -1;
            }
        }
        return true;
    }

    /** Whether the code that follows can read a local before it declares it again. */
    boolean isReadLater(int start, int end, int local) {
        for (int pc = start; pc < end;) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            if (opcode == Opcode.FCLOSURE) {
                return true;
            }
            if (localOf(code, opcode, pc) == local) {
                return opcode != Opcode.SET_LOC_UNINITIALIZED;
            }
            pc += opcode.getSize();
        }
        return false;
    }

    /**
     * The loops in a part of the code: the header of each one, and the end of the last jump back there.
     *
     * @param outer
     *            the header of a loop to leave out, or -1
     */
    public static TreeMap<Integer, Integer> findLoops(Bytecode code, int start, int end, int outer) {
        TreeMap<Integer, Integer> loops = new TreeMap<>();
        for (int pc = start; pc < end;) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            int target = targetOf(code, opcode, pc);
            if (target >= start && target <= pc && target != outer) {
                loops.merge(target, pc + opcode.getSize(), Math::max);
            }
            pc += opcode.getSize();
        }
        return loops;
    }

    /** The local that an instruction names, -1 for none, or {@link #UNKNOWN}. */
    private static int localOf(Bytecode code, Opcode opcode, int pc) {
        return switch (opcode) {
            case CLOSE_LOC, GET_LOC, GET_LOC_CHECK, PUT_LOC, PUT_LOC_CHECK, SET_LOC, SET_LOC_CHECK,
                    SET_LOC_UNINITIALIZED ->
                code.readU16(pc + 1);
            case DEC_LOC, GET_LOC8, INC_LOC -> code.readU8(pc + 1);
            default ->
                opcode.name().contains("LOC") || opcode == Opcode.EVAL || opcode == Opcode.APPLY_EVAL ? UNKNOWN : -1;
        };
    }

    /** Where an instruction can go on besides the next one, or -1. */
    private static int targetOf(Bytecode code, Opcode opcode, int pc) {
        int next = pc + opcode.getSize();
        return switch (opcode) {
            case GOSUB, GOTO, IF_FALSE, IF_TRUE -> next + code.readI32(pc + 1);
            case CATCH -> next + (code.readI32(pc + 1) & ~BytecodeOperands.CATCH_FINALLY_FLAG);
            default -> -1;
        };
    }

    private record Jump(int position, int next, int target) {
    }
}
