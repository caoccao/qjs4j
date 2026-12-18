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

import com.caoccao.qjs4j.core.JSNumber;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Translate a loop body or callback expression into numeric operations with explicit input and output slots. Reject
 * control flow and visible writes within the expression. A miss must never repeat a call or a getter.
 */
final class NumericLoopDecoder {
    /** FOR_OF_NEXT 0, IF_TRUE, PUT_LOC element. */
    private static final int FOR_OF_HEADER_SIZE = OpcodeCodes.SIZE_U8 + OpcodeCodes.SIZE_I32 + OpcodeCodes.SIZE_U16;
    /** GET_LOC counter, GET_LOC limit, comparison, IF_FALSE. */
    private static final int HEADER_SIZE = 2 * OpcodeCodes.SIZE_U16 + 1 + OpcodeCodes.SIZE_I32;
    private static final int MAX_BYTES = 192;
    private static final int MAX_LOCALS = 256;
    /** A local store and a local increment or decrement, just before the jump. */
    private static final int TRAILER_SIZE = OpcodeCodes.SIZE_U16 + OpcodeCodes.SIZE_U8;
    private final Bytecode code;
    private final int end;
    private int handlerCost;
    private final double[] initial;
    private final BitSet inputs = new BitSet();
    private int next;
    private final ArrayList<NumericLoop.Binary> operations = new ArrayList<>();
    private int pc;
    private NumericLoop.IndexedRead read;
    private int sp;
    private int space = 2;
    private final int[] stack;
    private final BitSet targets = new BitSet();

    private NumericLoopDecoder(Bytecode code, int header, int jump, int trailerSize) {
        this.code = code;
        pc = header;
        end = jump - trailerSize;
        stack = new int[jump - header];
        next = code.getLocalCount();
        initial = new double[next + stack.length];
    }

    private boolean decodeArithmetic() {
        while (pc < end) {
            Opcode op = Opcode.decode(code.getInstructions()[pc]);
            int operand = pc + 1;
            pc += op.getSize();
            if (pc > end) {
                return false;
            }
            switch (op) {
                case GET_LOC, GET_LOC_CHECK, GET_LOC8 -> {
                    int local = op == Opcode.GET_LOC8 ? code.readU8(operand) : code.readU16(operand);
                    if (local >= code.getLocalCount()) {
                        return false;
                    }
                    if (op == Opcode.GET_LOC8) {
                        handlerCost++;
                    }
                    stack[sp++] = local;
                }
                case GET_VAR_REF, GET_VAR_REF_CHECK -> stack[sp++] = ~code.readU16(operand);
                case PUSH_I32 -> {
                    initial[next] = code.readI32(operand);
                    stack[sp++] = next++;
                }
                case PUSH_CONST -> {
                    int index = code.readI32(operand);
                    if (index < 0 || index >= code.getConstants().length
                            || !(code.getConstants()[index] instanceof JSNumber n)) {
                        return false;
                    }
                    initial[next] = n.value();
                    stack[sp++] = next++;
                }
                case ADD, SUB, MUL, AND, OR, XOR, SHL, SAR -> {
                    if (sp < 2 || !requireNumber(stack[sp - 2]) || !requireNumber(stack[sp - 1])) {
                        return false;
                    }
                    operations.add(new NumericLoop.Binary(op.getCode(), stack[sp - 2], stack[sp - 1], next));
                    stack[sp - 2] = next++;
                    sp--;
                }
                case GET_ARRAY_EL -> {
                    if (!decodeRead()) {
                        return false;
                    }
                }
                default -> {
                    return false;
                }
            }
            space = Math.max(space, sp);
        }
        return true;
    }

    private boolean decodeBody() {
        return decodeArithmetic() && sp == 1 && requireNumber(stack[0]) && (targets.isEmpty() || read != null);
    }

    private NumericLoop decodeCounted() {
        int counter = code.readU8(end + OpcodeCodes.SIZE_U16 + 1);
        int limit = code.readU16(pc + OpcodeCodes.SIZE_U16 + 1);
        int comparison = code.readOpcode(pc + 2 * OpcodeCodes.SIZE_U16);
        int destination = code.readU16(end + 1);
        int step = code.readOpcode(end + OpcodeCodes.SIZE_U16);
        if (code.readOpcode(pc) != OpcodeCodes.GET_LOC || code.readU16(pc + 1) != counter
                || code.readOpcode(pc + OpcodeCodes.SIZE_U16) != OpcodeCodes.GET_LOC
                || (comparison != OpcodeCodes.LT && comparison != OpcodeCodes.LTE && comparison != OpcodeCodes.GT
                        && comparison != OpcodeCodes.GTE)
                || code.readOpcode(pc + 2 * OpcodeCodes.SIZE_U16 + 1) != OpcodeCodes.IF_FALSE
                || (code.readOpcode(end) != OpcodeCodes.PUT_LOC_CHECK && code.readOpcode(end) != OpcodeCodes.PUT_LOC)
                || (step != OpcodeCodes.INC_LOC && step != OpcodeCodes.DEC_LOC) || counter >= next || limit >= next
                || destination >= next || counter == limit || counter == destination || limit == destination) {
            return null;
        }
        inputs.set(counter);
        inputs.set(limit);
        inputs.set(destination);
        pc += HEADER_SIZE;
        while (pc + OpcodeCodes.SIZE_U16 <= end && code.readOpcode(pc) == OpcodeCodes.SET_LOC_UNINITIALIZED) {
            int local = code.readU16(pc + 1);
            if (local >= next || targets.get(local) || inputs.get(local)) {
                return null;
            }
            targets.set(local);
            pc += OpcodeCodes.SIZE_U16;
        }
        if (!decodeBody()) {
            return null;
        }
        return new NumericLoop.Counted(counter, limit, comparison, step == OpcodeCodes.INC_LOC ? 1 : -1, destination,
                stack[0], space, handlerCost, inputs.stream().toArray(), Arrays.copyOf(initial, next),
                operations.toArray(NumericLoop.Binary[]::new), read);
    }

    /**
     * Stack: iterator next close -> iterator next close. Only a successful step falls through the branch. Leave
     * completion to FOR_OF_NEXT and reject any body that could fail after consuming a number.
     */
    private NumericLoop decodeForOf() {
        int branch = pc + OpcodeCodes.SIZE_U8;
        int store = branch + OpcodeCodes.SIZE_I32;
        int element = code.readU16(store + 1);
        int destination = code.readU16(end + 1);
        if (code.readU8(pc + 1) != 0 || code.readOpcode(branch) != OpcodeCodes.IF_TRUE
                || code.readOpcode(store) != OpcodeCodes.PUT_LOC || element >= next || destination >= next
                || element == destination
                || (code.readOpcode(end) != OpcodeCodes.PUT_LOC_CHECK && code.readOpcode(end) != OpcodeCodes.PUT_LOC)) {
            return null;
        }
        handlerCost = 1; // FOR_OF_NEXT
        inputs.set(destination);
        pc += FOR_OF_HEADER_SIZE;
        if (!decodeBody() || read != null) {
            return null;
        }
        // The iterator supplies a fresh value before the first use of this binding.
        inputs.clear(element);
        return new NumericLoop.ForOf(element, destination, stack[0], space, handlerCost, inputs.stream().toArray(),
                Arrays.copyOf(initial, next), operations.toArray(NumericLoop.Binary[]::new));
    }

    private boolean decodeRead() {
        if (read != null || sp < 2) {
            return false;
        }
        int index = stack[--sp];
        int source = stack[--sp];
        if (!requireNumber(index) || source >= code.getLocalCount() || source >= 0 && targets.get(source)) {
            return false;
        }
        handlerCost++;
        int atom = -1;
        int bindingPc = -1;
        int output = -1;
        if (!targets.isEmpty()) {
            // All fresh bindings must be supplied by this read. No use of a local in its temporal dead zone,
            // no default expression and no additional write may be skipped when the plan succeeds.
            if (sp != 0 || pc + 3 > end || code.readOpcode(pc) != OpcodeCodes.DUP
                    || code.readOpcode(pc + 1) != Opcode.TO_OBJECT.getCode()
                    || code.readOpcode(pc + 2) != OpcodeCodes.DROP) {
                return false;
            }
            bindingPc = pc + 1;
            pc += 3;
            BitSet pending = (BitSet) targets.clone();
            while (!pending.isEmpty()) {
                if (pc + FunctionCaches.OBJECT_BINDING_SIZE > end || code.readOpcode(pc) != OpcodeCodes.DUP
                        || code.readOpcode(pc + 1) != OpcodeCodes.GET_FIELD
                        || code.readOpcode(pc + 1 + OpcodeCodes.SIZE_I32) != OpcodeCodes.PUT_LOC) {
                    return false;
                }
                int local = code.readU16(pc + 2 + OpcodeCodes.SIZE_I32);
                if (!pending.get(local)) {
                    return false;
                }
                pending.clear(local);
                pc += FunctionCaches.OBJECT_BINDING_SIZE;
            }
            if (pc >= end || code.readOpcode(pc++) != OpcodeCodes.DROP) {
                return false;
            }
            handlerCost++;
        } else {
            if (pc < end && code.readOpcode(pc) == OpcodeCodes.GET_FIELD) {
                if (pc + OpcodeCodes.SIZE_I32 > end) {
                    return false;
                }
                atom = code.readI32(pc + 1);
                if (atom < 0 || atom >= code.getAtoms().length) {
                    return false;
                }
                pc += OpcodeCodes.SIZE_I32;
            }
            output = next++;
            stack[sp++] = output;
        }
        read = new NumericLoop.IndexedRead(operations.size(), source, index, output, atom, bindingPc,
                targets.stream().toArray());
        return true;
    }

    /**
     * Negative operands name captures, which can only supply an array. A fresh binding is readable after its
     * initializer. All other local inputs need a number guard on entry.
     */
    private boolean requireNumber(int register) {
        if (register < 0) {
            return false;
        }
        if (register < code.getLocalCount()) {
            if (targets.get(register)) {
                return read != null;
            }
            inputs.set(register);
        }
        return true;
    }

    /** Called only for a sampled backward jump that passed isCandidate. */
    static NumericLoop decode(Bytecode code, int header, int jump) {
        if (code.readOpcode(header) == Opcode.FOR_OF_NEXT.getCode()) {
            return new NumericLoopDecoder(code, header, jump, OpcodeCodes.SIZE_U16).decodeForOf();
        }
        return new NumericLoopDecoder(code, header, jump, TRAILER_SIZE).decodeCounted();
    }

    /**
     * Stack: empty -> number [number] before the optional comparison and RETURN. Only element and index are numeric.
     */
    static NumericCallback.Plan decodeCallback(Bytecode code) {
        int length = code.getLength();
        int last = code.readOpcode(length - 2);
        int comparison = switch (last) {
            case OpcodeCodes.LT, OpcodeCodes.LTE, OpcodeCodes.GT, OpcodeCodes.GTE, OpcodeCodes.STRICT_EQ,
                    OpcodeCodes.STRICT_NEQ ->
                last;
            default -> -1;
        };
        NumericLoopDecoder decoder = new NumericLoopDecoder(code, 0, length, comparison < 0 ? 1 : 2);
        if (!decoder.decodeArithmetic() || decoder.read != null || decoder.sp != (comparison < 0 ? 1 : 2)
                || !decoder.requireNumber(decoder.stack[0])
                || comparison >= 0 && !decoder.requireNumber(decoder.stack[1]) || decoder.inputs.isEmpty()
                || decoder.inputs.length() > 2) {
            return null;
        }
        int charge = 1 + length / Interpreter.CODE_BYTES_PER_COUNT + decoder.handlerCost;
        return new NumericCallback.Plan(decoder.inputs.length(), decoder.space, charge,
                Arrays.copyOf(decoder.initial, decoder.next), decoder.operations.toArray(NumericLoop.Binary[]::new),
                decoder.stack[0], comparison, decoder.stack[1]);
    }

    static boolean isCallbackCandidate(Bytecode code) {
        int length = code.getLength();
        return length >= OpcodeCodes.SIZE_U16 + 1 && length <= MAX_BYTES && code.getLocalCount() <= MAX_LOCALS
                && code.readOpcode(length - 1) == OpcodeCodes.RETURN;
    }

    /** Screen before allocating any site data, in particular on large functions with large loops. */
    static boolean isCandidate(Bytecode code, int header, int jump) {
        int length = jump - header;
        if (header < 0 || length <= 0 || length > MAX_BYTES || code.getLocalCount() > MAX_LOCALS) {
            return false;
        }
        int first = code.readOpcode(header);
        return (first == OpcodeCodes.GET_LOC && length >= HEADER_SIZE + TRAILER_SIZE)
                || (first == Opcode.FOR_OF_NEXT.getCode() && length >= FOR_OF_HEADER_SIZE + OpcodeCodes.SIZE_U16);
    }
}
