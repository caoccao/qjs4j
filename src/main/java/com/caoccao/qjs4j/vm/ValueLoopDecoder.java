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

import com.caoccao.qjs4j.core.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Translate a straight-line loop body into the registers and steps of a {@link ValueLoop}. The first registers are the
 * locals as an iteration finds them. Each literal, capture, global and result has a register of its own, so a store to
 * a local only renames a register, and a failed iteration never loses the value it started from.
 * <p>
 * A first pass over the bytecode builds the operations. What reads a register then decides whether the register needs
 * an unboxed number, a reference or both.
 */
final class ValueLoopDecoder {
    private static final int MAX_ARGUMENTS = 2;
    private static final int UNASSIGNED = -1;

    /** The register that holds each local at this point. A binding in its temporal dead zone has none. */
    private final int[] bindings;
    private int callCount;
    private final Bytecode code;
    private int cost;
    private final int end;
    /** Locals the body declares. Each iteration starts them again, so none is read before it is assigned. */
    private final BitSet fresh = new BitSet();
    private final ArrayList<ValueLoop.Input> inputs = new ArrayList<>();
    private final int locals;
    private final NumericLoopDecoder.Header loop;
    private final ArrayList<Method> methods = new ArrayList<>();
    private final ArrayList<Operation> operations = new ArrayList<>();
    private int pc;
    private final ArrayList<Register> registers = new ArrayList<>();
    private int sp;
    private int space = 2;
    private final int[] stack;

    private ValueLoopDecoder(Bytecode code, NumericLoopDecoder.Header loop, int end) {
        this.code = code;
        this.loop = loop;
        this.end = end;
        pc = loop.body();
        locals = code.getLocalCount();
        // An increment pushes its literal above the operand.
        stack = new int[end - pc + 2];
        bindings = new int[locals];
        for (int i = 0; i < locals; i++) {
            bindings[i] = add(new Register(null, isHeaderLocal(i)));
        }
        input(ValueLoop.Source.LOCAL, loop.counter(), loop.counter());
        input(ValueLoop.Source.LOCAL, loop.limit(), loop.limit());
        registers.get(loop.counter()).number = true;
        registers.get(loop.limit()).number = true;
    }

    private int add(Register register) {
        registers.add(register);
        return registers.size() - 1;
    }

    /** Stack: left right -> result. An operand that is not a number fails its guard as the loop runs. */
    private boolean arithmetic(int op) {
        if (!hasValues(2)) {
            return false;
        }
        int right = stack[--sp];
        int left = stack[--sp];
        if (op == ValueLoop.OR && registers.get(right).literal instanceof JSNumber number && number.value() == 0) {
            op = ValueLoop.INT32;
            right = left;
        }
        emit(op, left, right, true);
        return true;
    }

    private boolean decodeBody() {
        while (pc < end) {
            int operand = pc + 1;
            Opcode op = Opcode.decode(code.getInstructions()[pc]);
            pc += op.getSize();
            if (pc > end || !decodeInstruction(op, operand)) {
                return false;
            }
            space = Math.max(space, sp);
        }
        return sp == 0 && !operations.isEmpty();
    }

    /** Stack: callee receiver argument... -> result. */
    private boolean decodeCall(int count) {
        int base = sp - count - 2;
        if (count > MAX_ARGUMENTS || base < 0 || !hasValues(count + 1)) {
            return false;
        }
        int receiver = stack[base + 1];
        int target = stack[base];
        Method method = target < 0 ? methods.get(~target) : null;
        // A plain call has an undefined receiver. The plan relies on it: only a method can depend on its receiver.
        if (method != null ? method.receiver != receiver : registers.get(receiver).literal != JSUndefined.INSTANCE) {
            return false;
        }
        cost++;
        int[] arguments = Arrays.copyOfRange(stack, base + 2, sp);
        sp = base;
        Operation call = emit(ValueLoop.CALL, receiver, UNASSIGNED, false);
        call.atom = method != null ? method.atom : UNASSIGNED;
        call.callee = method != null ? UNASSIGNED : target;
        call.arguments = arguments;
        call.site = callCount++;
        return true;
    }

    /** Handlers run most calls, indexed reads, divisions and uncached names. Each of them owes one interrupt count. */
    private boolean decodeInstruction(Opcode op, int operand) {
        switch (op) {
            case SET_LOC_UNINITIALIZED -> {
                int local = code.readU16(operand);
                // A slot the body has already used belongs to an outer binding.
                if (local >= locals || isHeaderLocal(local)
                        || !fresh.get(local) && (bindings[local] != local || isInput(local))) {
                    return false;
                }
                fresh.set(local);
                bindings[local] = UNASSIGNED;
                return true;
            }
            case GET_LOC, GET_LOC_CHECK -> {
                int local = code.readU16(operand);
                if (local >= locals || bindings[local] == UNASSIGNED) {
                    return false;
                }
                return push(bindings[local] == local ? input(ValueLoop.Source.LOCAL, local, local) : bindings[local]);
            }
            case PUT_LOC, PUT_LOC_CHECK -> {
                int local = code.readU16(operand);
                if (local >= locals || isHeaderLocal(local) || !hasValues(1)) {
                    return false;
                }
                if (op == Opcode.PUT_LOC_CHECK) {
                    if (bindings[local] == UNASSIGNED) {
                        return false;
                    }
                    if (bindings[local] == local) {
                        // The store tests the binding even where nothing reads it.
                        input(ValueLoop.Source.LOCAL, local, local);
                    }
                }
                bindings[local] = stack[--sp];
                return true;
            }
            case GET_VAR_REF, GET_VAR_REF_CHECK -> {
                return push(input(ValueLoop.Source.CAPTURE, code.readU16(operand), UNASSIGNED));
            }
            case GET_VAR -> {
                return push(input(ValueLoop.Source.GLOBAL, code.readI32(operand), UNASSIGNED));
            }
            case PUSH_I32 -> {
                return push(literal(JSNumber.of(code.readI32(operand))));
            }
            case PUSH_CONST -> {
                JSValue constant = code.getConstants()[code.readI32(operand)];
                return (constant instanceof JSNumber || constant instanceof JSString) && push(literal(constant));
            }
            case UNDEFINED -> {
                return push(literal(JSUndefined.INSTANCE));
            }
            case NULL -> {
                return push(literal(JSNull.INSTANCE));
            }
            case PUSH_FALSE, PUSH_TRUE -> {
                return push(literal(JSBoolean.valueOf(op == Opcode.PUSH_TRUE)));
            }
            case ADD -> {
                return arithmetic(ValueLoop.ADD);
            }
            case SUB -> {
                return arithmetic(ValueLoop.SUB);
            }
            case MUL -> {
                return arithmetic(ValueLoop.MUL);
            }
            case DIV, MOD -> {
                cost++;
                return arithmetic(op == Opcode.DIV ? ValueLoop.DIV : ValueLoop.MOD);
            }
            case AND -> {
                return arithmetic(ValueLoop.AND);
            }
            case OR -> {
                return arithmetic(ValueLoop.OR);
            }
            case XOR -> {
                return arithmetic(ValueLoop.XOR);
            }
            case SHL -> {
                return arithmetic(ValueLoop.SHL);
            }
            case SAR -> {
                return arithmetic(ValueLoop.SAR);
            }
            case INC_LOC, DEC_LOC -> {
                int local = code.readU8(operand);
                if (local >= locals || isHeaderLocal(local) || bindings[local] == UNASSIGNED) {
                    return false;
                }
                if (bindings[local] == local) {
                    input(ValueLoop.Source.LOCAL, local, local);
                }
                push(bindings[local]);
                push(literal(JSNumber.of(op == Opcode.INC_LOC ? 1 : -1)));
                space = Math.max(space, sp);
                arithmetic(ValueLoop.ADD);
                bindings[local] = stack[--sp];
                return true;
            }
            case INC, DEC -> {
                return push(literal(JSNumber.of(op == Opcode.INC ? 1 : -1))) && arithmetic(ValueLoop.ADD);
            }
            case GET_FIELD -> {
                if (!hasValues(1)) {
                    return false;
                }
                int atom = code.readI32(operand);
                int receiver = stack[--sp];
                if ("length".equals(code.getAtom(atom))) {
                    cost++;
                    emit(ValueLoop.LENGTH, receiver, UNASSIGNED, false);
                } else {
                    emit(ValueLoop.FIELD, receiver, UNASSIGNED, false).atom = atom;
                }
                return true;
            }
            case GET_FIELD2 -> {
                // SWAP leaves the method below its receiver. Look it up at the call. No step can change it before then.
                if (!hasValues(1) || pc >= end || code.readOpcode(pc++) != OpcodeCodes.SWAP) {
                    return false;
                }
                int receiver = stack[--sp];
                methods.add(new Method(receiver, code.readI32(operand)));
                return push(~(methods.size() - 1)) && push(receiver);
            }
            case GET_ARRAY_EL -> {
                if (!hasValues(2)) {
                    return false;
                }
                cost++;
                int key = stack[--sp];
                int receiver = stack[--sp];
                emit(registers.get(key).unboxed ? ValueLoop.ELEMENT : ValueLoop.COMPUTED, receiver, key, false);
                return true;
            }
            case CALL, CALL_METHOD -> {
                return decodeCall(code.readU16(operand));
            }
            case DUP -> {
                return hasValues(1) && push(stack[sp - 1]);
            }
            case DROP -> {
                return hasValues(1) && --sp >= 0;
            }
            default -> {
                return false;
            }
        }
    }

    /** Push the result of a new operation. Arithmetic computes an unboxed number, everything else a reference. */
    private Operation emit(int op, int left, int right, boolean unboxed) {
        Operation operation = new Operation(op, left, right, add(new Register(null, unboxed)), cost);
        operations.add(operation);
        push(operation.output);
        return operation;
    }

    /**
     * The local that the last operation can write itself. It has no guard left to fail once it writes, but the starting
     * value must not be needed by another local.
     */
    private int findDirectOutput(BitSet carried) {
        int result = operations.get(operations.size() - 1).output;
        int direct = UNASSIGNED;
        for (int local = carried.nextSetBit(0); local >= 0; local = carried.nextSetBit(local + 1)) {
            if (bindings[local] == result) {
                if (direct != UNASSIGNED) {
                    return UNASSIGNED;
                }
                direct = local;
            }
        }
        return direct == UNASSIGNED || isSource(direct, carried) ? UNASSIGNED : direct;
    }

    /** Whether the top of the stack holds registers rather than methods that wait for their call. */
    private boolean hasValues(int count) {
        if (sp < count) {
            return false;
        }
        for (int i = sp - count; i < sp; i++) {
            if (stack[i] < 0) {
                return false;
            }
        }
        return true;
    }

    /** One register for each capture and global, however often the body reads it. A local already has its own. */
    private int input(ValueLoop.Source source, int index, int register) {
        for (ValueLoop.Input input : inputs) {
            if (input.source() == source && input.index() == index) {
                return input.register();
            }
        }
        int target = register != UNASSIGNED ? register : add(new Register(null, false));
        inputs.add(new ValueLoop.Input(source, index, target, false, false));
        return target;
    }

    private boolean isHeaderLocal(int local) {
        return local == loop.counter() || local == loop.limit();
    }

    private boolean isInput(int register) {
        for (ValueLoop.Input input : inputs) {
            if (input.register() == register) {
                return true;
            }
        }
        return false;
    }

    /** Whether a local in the set ends the iteration with the value that another local started it with. */
    private boolean isSource(int register, BitSet targets) {
        for (int local = targets.nextSetBit(0); local >= 0; local = targets.nextSetBit(local + 1)) {
            if (local != register && bindings[local] == register) {
                return true;
            }
        }
        return false;
    }

    /** Whether a register keeps one value for a whole batch. The body assigns neither a capture nor a global. */
    private boolean isStable(int register) {
        return registers.get(register).literal != null || isInput(register)
                && (register >= locals || bindings[register] == register) && register != loop.counter();
    }

    private ValueLoop link(FunctionCaches caches) {
        for (Operation operation : operations) {
            markOperands(operation);
        }
        BitSet carried = new BitSet();
        for (int i = 0; i < locals; i++) {
            if (bindings[i] != i && !fresh.get(i)) {
                carried.set(i);
            }
        }
        markCarried(carried);
        for (Register register : registers) {
            if (register.number && register.literal != null && !register.unboxed) {
                // An operand such as 'a' or undefined needs a conversion. No guard would catch it as the loop runs.
                return null;
            }
        }
        ArrayList<ValueLoop.Output> outputs = new ArrayList<>();
        for (int local = carried.nextSetBit(0); local >= 0; local = carried.nextSetBit(local + 1)) {
            outputs.add(new ValueLoop.Output(local, registers.get(local).number));
        }
        int direct = findDirectOutput(carried);
        if (direct != UNASSIGNED) {
            carried.clear(direct);
        }
        ArrayList<ValueLoop.Move> moves = orderMoves(carried);
        if (moves == null) {
            return null;
        }
        inputs.replaceAll(input -> {
            Register register = registers.get(input.register());
            return new ValueLoop.Input(input.source(), input.index(), input.register(), register.number,
                    register.value);
        });
        int undefined = literal(JSUndefined.INSTANCE);
        ArrayList<ValueLoop.Step> steps = new ArrayList<>();
        for (Operation operation : operations) {
            boolean last = operation == operations.get(operations.size() - 1);
            linkOperation(operation, last && direct != UNASSIGNED ? direct : operation.output, undefined, caches,
                    steps);
        }
        double[] numbers = new double[registers.size()];
        JSValue[] literals = new JSValue[numbers.length];
        for (int i = 0; i < numbers.length; i++) {
            literals[i] = registers.get(i).literal;
            if (literals[i] instanceof JSNumber number) {
                numbers[i] = number.value();
            }
        }
        return new ValueLoop(loop, space, cost, callCount, registers.get(loop.counter()).value, numbers, literals,
                inputs.toArray(ValueLoop.Input[]::new), steps.toArray(ValueLoop.Step[]::new),
                moves.toArray(ValueLoop.Move[]::new), outputs.toArray(ValueLoop.Output[]::new));
    }

    /** Box the result of arithmetic in a step of its own, and only where something needs the reference. */
    private void linkOperation(Operation operation, int output, int undefined, FunctionCaches caches,
            ArrayList<ValueLoop.Step> steps) {
        Register result = registers.get(operation.output);
        int right = operation.right;
        int second = undefined;
        int arity = 0;
        boolean stable = false;
        if (operation.op == ValueLoop.CALL) {
            arity = operation.arguments.length;
            right = arity > 0 ? operation.arguments[0] : undefined;
            second = arity > 1 ? operation.arguments[1] : undefined;
            // Every number reaches the same method through the realm's prototype.
            stable = operation.callee == UNASSIGNED
                    ? isStable(operation.left) || registers.get(operation.left).unboxed
                    : isStable(operation.callee);
        }
        steps.add(new ValueLoop.Step(operation.op, operation.left, right, second, output, operation.callee, arity,
                operation.site, stable, operation.unboxed, result.number, result.value,
                operation.atom == UNASSIGNED ? null : caches.getFieldReadCache(operation.atom), operation.cost));
        if (result.unboxed && result.value) {
            steps.add(new ValueLoop.Step(ValueLoop.BOX, output, output, undefined, output, UNASSIGNED, 0, 0, false,
                    false, false, true, null, operation.cost));
        }
    }

    private int literal(JSValue value) {
        return add(new Register(value, value instanceof JSNumber));
    }

    /**
     * What an iteration leaves in a local must have the form the next iteration reads. The source can be the starting
     * value of another local, so repeat until nothing changes.
     */
    private void markCarried(BitSet carried) {
        for (boolean changed = true; changed;) {
            changed = false;
            for (int local = carried.nextSetBit(0); local >= 0; local = carried.nextSetBit(local + 1)) {
                Register target = registers.get(local);
                Register source = registers.get(bindings[local]);
                if (!target.number && !target.value) {
                    // Nothing in the body reads this local. Keep the form its operation produces.
                    target.number = source.unboxed;
                    target.value = !source.unboxed;
                    changed = true;
                }
                if (target.number && !source.number || target.value && !source.value) {
                    source.number |= target.number;
                    source.value |= target.value;
                    changed = true;
                }
            }
        }
    }

    private void markOperands(Operation operation) {
        Register left = registers.get(operation.left);
        Register right = operation.right == UNASSIGNED ? null : registers.get(operation.right);
        switch (operation.op) {
            case ValueLoop.CALL -> {
                left.value = true;
                if (operation.callee != UNASSIGNED) {
                    registers.get(operation.callee).value = true;
                }
                operation.unboxed = operation.arguments.length > 0;
                for (int argument : operation.arguments) {
                    operation.unboxed &= registers.get(argument).unboxed;
                }
                for (int argument : operation.arguments) {
                    registers.get(argument).number |= operation.unboxed;
                    registers.get(argument).value |= !operation.unboxed;
                }
            }
            case ValueLoop.FIELD, ValueLoop.LENGTH -> left.value = true;
            case ValueLoop.COMPUTED -> {
                left.value = true;
                right.value = true;
            }
            case ValueLoop.ELEMENT -> {
                left.value = true;
                right.number = true;
            }
            default -> {
                left.number = true;
                right.number = true;
            }
        }
    }

    /**
     * Order the stores of an iteration so that none reads a local that an earlier one has replaced. Return null when
     * locals trade values, which would need a temporary.
     */
    private ArrayList<ValueLoop.Move> orderMoves(BitSet pending) {
        ArrayList<ValueLoop.Move> moves = new ArrayList<>();
        while (!pending.isEmpty()) {
            int local = pending.nextSetBit(0);
            while (local >= 0 && isSource(local, pending)) {
                local = pending.nextSetBit(local + 1);
            }
            if (local < 0) {
                return null;
            }
            pending.clear(local);
            Register target = registers.get(local);
            moves.add(new ValueLoop.Move(bindings[local], local, target.number, target.value));
        }
        return moves;
    }

    private boolean push(int slot) {
        stack[sp++] = slot;
        return true;
    }

    /** Called once for a loop that no numeric plan covers. The body ends where the loop step begins. */
    static ValueLoop decode(Bytecode code, NumericLoopDecoder.Header loop, int end, FunctionCaches caches) {
        ValueLoopDecoder decoder = new ValueLoopDecoder(code, loop, end);
        return decoder.decodeBody() ? decoder.link(caches) : null;
    }

    /** A method load, which the matching call completes. A negative stack slot names one. */
    private record Method(int receiver, int atom) {
    }

    private static final class Operation {
        private int[] arguments;
        private int atom = UNASSIGNED;
        private int callee = UNASSIGNED;
        private final int cost;
        private final int left;
        private final int op;
        private final int output;
        private final int right;
        private int site;
        private boolean unboxed;

        Operation(int op, int left, int right, int output, int cost) {
            this.op = op;
            this.left = left;
            this.right = right;
            this.output = output;
            this.cost = cost;
        }
    }

    private static final class Register {
        private final JSValue literal;
        /** Whether something reads the unboxed number. */
        private boolean number;
        /** Whether the register is a number by construction rather than by a guard. */
        private final boolean unboxed;
        /** Whether something reads the reference. */
        private boolean value;

        Register(JSValue literal, boolean unboxed) {
            this.literal = literal;
            this.unboxed = unboxed;
        }
    }
}
