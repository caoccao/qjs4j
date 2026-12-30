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

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeAnalysis;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.BitSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the {@link FunctionCompiler} has to know about the code of a function before it starts: where jumps lead, which
 * locals somebody reads later, and which ones other code can see.
 */
final class FunctionFacts {
    /** The longest bytecode whose code HotSpot would still compile. A method can have as many bytes there. */
    private static final int MAX_LENGTH = 8000;
    /**
     * One more than the last argument that the code reads itself, instead of the variable that the argument
     * initializes.
     */
    int arguments;
    /** The instructions that ask for the arguments object. All of them get the same one. */
    int argumentsObjects;
    private final Bytecode code;
    /** The instructions that jumps lead to, and those behind a jump. */
    final BitSet leaders = new BitSet();
    /** The locals that somebody can read later, by the instruction. */
    private final BitSet[] live;
    /** Whether the code refers to locals by name. */
    boolean makesReferences;
    /** Where each {@code finally} block can go on, which is behind the instructions that lead there. */
    final BitSet returns = new BitSet();
    /** The locals that closures and other objects refer to. Their values are in the frame. */
    final BitSet shared = new BitSet();
    /** Whether generated code can run the function. */
    boolean supported = true;
    /** Whether the code uses {@code new.target}, or an arrow function in it. */
    boolean usesNewTarget;
    /** Whether the code can use {@code this}. */
    final boolean usesReceiver;
    /** Whether the code uses rest parameters. */
    boolean usesRest;
    /** Whether the code uses variables that the function has captured. */
    final boolean usesVariables;

    FunctionFacts(Bytecode code) {
        this.code = code;
        if (code.getLength() > MAX_LENGTH) {
            supported = false;
            usesReceiver = usesVariables = false;
            live = null;
            return;
        }
        BytecodeAnalysis analysis = BytecodeAnalysis.analyze(code);
        usesReceiver = analysis.usesReceiver();
        usesVariables = analysis.varRefOperandLimit() > 0;
        live = new BitSet[code.getLength() + 1];
        BitSet handlers = new BitSet();
        for (int pc = 0; pc < code.getLength();) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            int next = pc + opcode.getSize();
            switch (opcode) {
                case CATCH -> {
                    handlers.set(targetOf(opcode, pc));
                    leaders.set(targetOf(opcode, pc));
                }
                case GOSUB, IF_FALSE, IF_TRUE, GOTO -> {
                    leaders.set(targetOf(opcode, pc));
                    leaders.set(next);
                    returns.set(next, opcode == Opcode.GOSUB);
                }
                case GET_ARG -> arguments = Math.max(arguments, code.readU16(pc + 1) + 1);
                case FCLOSURE -> {
                    if (code.getConstants()[code.readI32(pc + 1)] instanceof JSBytecodeFunction function) {
                        usesNewTarget |= capturesNewTarget(function);
                        if (function.getCaptureSourceInfos() != null) {
                            for (int source : function.getCaptureSourceInfos()) {
                                if (source >= 0) {
                                    shared.set(source);
                                }
                            }
                        }
                    }
                }
                case MAKE_LOC_REF -> {
                    makesReferences = true;
                    shared.set(code.readU16(pc + 5));
                }
                case REST -> usesRest = true;
                case SPECIAL_OBJECT -> {
                    int type = code.readU8(pc + 1);
                    if (type == BytecodeOperands.SPECIAL_OBJECT_ARGUMENTS
                            || type == BytecodeOperands.SPECIAL_OBJECT_MAPPED_ARGUMENTS) {
                        argumentsObjects++;
                        // The other type shares the parameters under conditions of its own.
                        makesReferences |= type == BytecodeOperands.SPECIAL_OBJECT_MAPPED_ARGUMENTS;
                    }
                    usesNewTarget |= type == BytecodeOperands.SPECIAL_OBJECT_NEW_TARGET;
                    supported &= type != BytecodeOperands.SPECIAL_OBJECT_EVAL_VARIABLES
                            && type != BytecodeOperands.SPECIAL_OBJECT_PARAMETER_EVAL_VARIABLES;
                }
                case APPLY_EVAL, EVAL, INITIAL_YIELD, MAKE_ARG_REF, PUT_ARG, TAIL_CALL, TAIL_CALL_METHOD ->
                    supported = false;
                default -> {
                    // Nothing that matters here.
                }
            }
            pc = next;
        }
        if (supported) {
            findLiveLocals(handlers);
        }
    }

    /** Go backwards through the code until nothing changes. */
    private void findLiveLocals(BitSet handlers) {
        int[] starts = new int[code.getLength()];
        int count = 0;
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            starts[count++] = pc;
        }
        // An exception can come from any place, so what a handler reads has to be there all the time.
        BitSet always = new BitSet();
        live[code.getLength()] = new BitSet();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = count - 1; i >= 0; i--) {
                int pc = starts[i];
                Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
                BitSet result = new BitSet();
                int target = targetOf(opcode, pc);
                if (target >= 0 && live[target] != null) {
                    result.or(live[target]);
                }
                BitSet next = live[pc + opcode.getSize()];
                if (next != null && opcode != Opcode.GOTO && opcode != Opcode.RETURN && opcode != Opcode.RETURN_UNDEF
                        && opcode != Opcode.THROW) {
                    result.or(next);
                }
                if (opcode == Opcode.RET) {
                    // It goes on behind any GOSUB.
                    returns.stream().filter(place -> live[place] != null).forEach(place -> result.or(live[place]));
                }
                switch (opcode) {
                    case PUT_LOC, SET_LOC, SET_LOC_UNINITIALIZED, PUT_LOC_CHECK_INIT ->
                        result.clear(code.readU16(pc + 1));
                    case GET_LOC, GET_LOC_CHECK, GET_LOC_CHECKTHIS, PUT_LOC_CHECK, SET_LOC_CHECK, CLOSE_LOC ->
                        result.set(code.readU16(pc + 1));
                    case INC_LOC, DEC_LOC, ADD_LOC, GET_LOC8 -> result.set(code.readU8(pc + 1));
                    default -> {
                        // No local.
                    }
                }
                result.or(always);
                if (!result.equals(live[pc])) {
                    live[pc] = result;
                    changed = true;
                    if (handlers.get(pc)) {
                        always.or(result);
                    }
                }
            }
        }
    }

    /** Whether somebody can read a local from an instruction on. */
    boolean isLive(int pc, int local) {
        return live[pc].get(local);
    }

    /** Where a {@code finally} block can go on that goes on at a certain place now. */
    Set<Integer> returnsLike(int address) {
        int block = targetOf(Opcode.GOSUB, address - Opcode.GOSUB.getSize());
        return returns.stream().filter(place -> targetOf(Opcode.GOSUB, place - Opcode.GOSUB.getSize()) == block).boxed()
                .collect(Collectors.toSet());
    }

    /** Where an instruction can jump to, or -1. */
    int targetOf(Opcode opcode, int pc) {
        return switch (opcode) {
            case GOTO, GOSUB, IF_FALSE, IF_TRUE -> pc + opcode.getSize() + code.readI32(pc + 1);
            case CATCH -> pc + opcode.getSize() + (code.readI32(pc + 1) & ~BytecodeOperands.CATCH_FINALLY_FLAG);
            default -> -1;
        };
    }

    /** Whether a function shares {@code new.target} with the one around it, and can use it. */
    private static boolean capturesNewTarget(JSBytecodeFunction function) {
        if (!function.isArrow()) {
            return false;
        }
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength();) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            boolean uses = switch (opcode) {
                case APPLY_EVAL, EVAL -> true;
                case FCLOSURE -> code.getConstants()[code.readI32(pc + 1)] instanceof JSBytecodeFunction inner
                        && capturesNewTarget(inner);
                case SPECIAL_OBJECT -> code.readU8(pc + 1) == BytecodeOperands.SPECIAL_OBJECT_NEW_TARGET;
                default -> false;
            };
            if (uses) {
                return true;
            }
            pc += opcode.getSize();
        }
        return false;
    }
}
