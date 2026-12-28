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

import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Translate a loop body or callback into numeric operations with explicit input and output slots. Only accept branches
 * and writes that the plan can guard before committing effects. A miss must never repeat a call or getter.
 */
public final class NumericLoopDecoder {
    /** PUT_FIELD name, DROP and a local increment or decrement. */
    private static final int FIELD_WRITE_TRAILER_SIZE = OpcodeCodes.SIZE_I32 + 1 + OpcodeCodes.SIZE_U8;
    /** FOR_OF_NEXT 0, IF_TRUE, PUT_LOC element. */
    private static final int FOR_OF_HEADER_SIZE = OpcodeCodes.SIZE_U8 + OpcodeCodes.SIZE_I32 + OpcodeCodes.SIZE_U16;
    /** GET_LOC counter, GET_LOC limit, comparison, IF_FALSE. */
    public static final int HEADER_SIZE = 2 * OpcodeCodes.SIZE_U16 + 1 + OpcodeCodes.SIZE_I32;
    private static final int MAX_BYTES = 192;
    private static final int MAX_LOCALS = 256;
    /** A sampled counted loop makes its function keep a table with a slot for each byte of its code. */
    private static final int MAX_LONG_LOOP_CODE_BYTES = 2048;
    /** Conditions make a body long without making an iteration long. */
    private static final int MAX_LOOP_BYTES = 1024;
    /** A local store and a local increment or decrement, just before the jump. */
    private static final int TRAILER_SIZE = OpcodeCodes.SIZE_U16 + OpcodeCodes.SIZE_U8;
    /** PUT_ARRAY_EL, DROP and a local increment or decrement. */
    private static final int WRITE_TRAILER_SIZE = 2 + OpcodeCodes.SIZE_U8;
    private int accumulatorCapture = -1;
    private boolean bigIntOnly;
    private NumericCallLinker calls;
    private final Bytecode code;
    private boolean conditional;
    private ArrayList<NumericLoop.IndexedRead> elementReads;
    private final int end;
    private NumericLoop.Guard guard;
    private int handlerCost;
    private final double[] initial;
    private final BitSet inputs = new BitSet();
    private int literalZero = -1;
    private int next;
    private boolean numberOnly;
    private final ArrayList<NumericLoop.Binary> operations = new ArrayList<>();
    private int pc;
    private NumericLoop.IndexedPredicate predicate;
    private NumericLoop.IndexedRead read;
    private int sp;
    private int space = 2;
    private final int[] stack;
    private final BitSet targets = new BitSet();
    private boolean whenTrue;

    private NumericLoopDecoder(Bytecode code, int header, int jump, int trailerSize) {
        this.code = code;
        pc = header;
        end = jump - trailerSize;
        stack = new int[jump - header];
        next = code.getLocalCount();
        initial = new double[next + stack.length];
    }

    private boolean decodeArithmetic(boolean allowCall, boolean statement) {
        while (pc < end) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            int operand = pc + 1;
            pc += opcode.getSize();
            if (pc > end) {
                return false;
            }
            switch (opcode) {
                case GET_LOC, GET_LOC_CHECK, GET_LOC8 -> {
                    int local = opcode == Opcode.GET_LOC8 ? code.readU8(operand) : code.readU16(operand);
                    if (local >= code.getLocalCount()) {
                        return false;
                    }
                    if (opcode == Opcode.GET_LOC8) {
                        if (conditional) {
                            // A conditional handler would make the interrupt cost depend on the key.
                            return false;
                        }
                        handlerCost++;
                    }
                    stack[sp++] = local;
                }
                case GET_VAR_REF, GET_VAR_REF_CHECK -> {
                    int capture = code.readU16(operand);
                    stack[sp++] = capture == accumulatorCapture ? code.getLocalCount() : ~capture;
                }
                case PUSH_BIGINT_I32 -> {
                    bigIntOnly = true;
                    handlerCost++;
                    initial[next] = code.readI32(operand);
                    stack[sp++] = next++;
                }
                case PUSH_I8, PUSH_I32 -> {
                    numberOnly = true;
                    if (opcode == Opcode.PUSH_I8) {
                        // This literal enters a handler even when it consumes an offset index and its read.
                        if (conditional) {
                            return false;
                        }
                        handlerCost++;
                        initial[next] = code.getInstructions()[operand];
                    } else {
                        initial[next] = code.readI32(operand);
                    }
                    if (initial[next] == 0) {
                        literalZero = next;
                    }
                    stack[sp++] = next++;
                }
                case PUSH_CONST -> {
                    numberOnly = true;
                    int index = code.readI32(operand);
                    if (index < 0 || index >= code.getConstants().length
                            || !(code.getConstants()[index] instanceof JSNumber number)) {
                        return false;
                    }
                    initial[next] = number.value();
                    stack[sp++] = next++;
                }
                case ADD, SUB, MUL, DIV, MOD, AND, OR, XOR, SHL, SAR -> {
                    if (opcode == Opcode.DIV || opcode == Opcode.MOD) {
                        // Keep the shared Number evaluator and its C2 profiles independent of BigInt operators.
                        bigIntOnly = true;
                    } else if (opcode == Opcode.SHL || opcode == Opcode.SAR) {
                        // BigInt shifts reverse direction for negative counts and never mask the shift distance.
                        numberOnly = true;
                    }
                    if (sp < 2 || !requireNumber(stack[sp - 2]) || !requireNumber(stack[sp - 1])) {
                        return false;
                    }
                    operations.add(new NumericLoop.Binary(opcode.getCode(), stack[sp - 2], stack[sp - 1], next));
                    stack[sp - 2] = next++;
                    sp--;
                }
                case IN, INSTANCEOF, STRICT_EQ, STRICT_NEQ, LT, LTE, GT, GTE -> {
                    if (!allowCall || statement || !decodePredicate(opcode, operand - 1)) {
                        return false;
                    }
                }
                case INC, DEC -> {
                    // A checked local increment or decrement ends the conditional assignment.
                    if (!conditional || pc != end || sp != 1 || !requireNumber(stack[0])) {
                        return false;
                    }
                    int delta = next++;
                    initial[delta] = opcode == Opcode.INC ? 1 : -1;
                    operations.add(new NumericLoop.Binary(OpcodeCodes.ADD, stack[0], delta, next));
                    stack[0] = next++;
                }
                case IF_TRUE, IF_FALSE, LNOT -> {
                    if (!statement) {
                        pc = operand - 1;
                        if (calls == null || sp != 1 || !decodeCondition() || !calls.condition(stack[0], whenTrue)) {
                            return false;
                        }
                        sp = 0;
                        break;
                    }
                    // A forward branch over an optional block. Leave the entire iteration to the interpreter
                    // whenever the branch would fall through, including any changes to the receiver.
                    if (opcode == Opcode.LNOT) {
                        return false;
                    }
                    int offset = code.readI32(operand);
                    if (guard != null || calls != null || sp != 1 || offset <= 0 || offset > end - pc
                            || !requireNumber(stack[0])) {
                        return false;
                    }
                    guard = new NumericLoop.Guard(operations.size(), stack[0], opcode == Opcode.IF_TRUE);
                    sp = 0;
                    pc += offset;
                }
                case GET_VAR, GET_FIELD2, NULL, UNDEFINED -> {
                    if (!allowCall || conditional || !targets.isEmpty()) {
                        return false;
                    }
                    if (calls == null) {
                        calls = new NumericCallLinker(initial.length, code.getLocalCount());
                    }
                    int atom = opcode == Opcode.GET_VAR || opcode == Opcode.GET_FIELD2 ? code.readI32(operand) : -1;
                    if ((opcode == Opcode.GET_VAR || opcode == Opcode.GET_FIELD2)
                            && (atom < 0 || atom >= code.getAtoms().length)) {
                        return false;
                    }
                    // GET_FIELD2 followed by SWAP leaves the method below its receiver.
                    if (opcode == Opcode.GET_FIELD2) {
                        if (sp < 1 || pc >= end || code.readOpcode(pc++) != OpcodeCodes.SWAP) {
                            return false;
                        }
                        stack[sp] = stack[sp - 1];
                        stack[sp - 1] = next;
                    } else {
                        stack[sp] = next;
                    }
                    calls.load(next++, opcode, atom, stack[sp]);
                    sp++;
                }
                case CALL, CALL_METHOD -> {
                    // Stack: callee receiver args... -> result. The linker resolves the target and argument types.
                    int base = sp - code.readU16(operand) - 2;
                    if (calls == null || base < 0
                            || !calls.record(stack, base, sp, operations.size(), next, ++handlerCost)) {
                        return false;
                    }
                    sp = base;
                    stack[sp++] = next++;
                }
                case DROP -> {
                    if (calls == null || sp != 1 || !calls.drop(stack[0])) {
                        return false;
                    }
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
        // Only an unconditional local assignment can leave a failed BigInt expression to ordinary dispatch.
        if (bigIntOnly && (numberOnly || !allowCall || statement || calls != null || read != null || conditional
                || !targets.isEmpty())) {
            return false;
        }
        // Only a pure numeric expression can consume several loads. Calls, field caches and conditional
        // stores each have their own single receiver and must never silently discard an earlier read.
        return elementReads == null || elementReads.size() < 2 || calls == null && !conditional && read.atom() < 0;
    }

    private boolean decodeBody(boolean allowCall) {
        return decodeArithmetic(allowCall, false) && sp == 1 && requireNumber(stack[0])
                && (targets.isEmpty() || read != null);
    }

    /** The branch must skip exactly the expression and its store, leaving the loop step unconditional. */
    private boolean decodeCondition() {
        if (pc + OpcodeCodes.SIZE_I32 >= end) {
            return false;
        }
        boolean negate = code.readOpcode(pc) == OpcodeCodes.LNOT;
        if (negate) {
            pc++;
        }
        int branch = code.readOpcode(pc);
        if ((branch != OpcodeCodes.IF_FALSE && branch != OpcodeCodes.IF_TRUE)
                || code.readI32(pc + 1) != end + OpcodeCodes.SIZE_U16 - (pc + OpcodeCodes.SIZE_I32)) {
            return false;
        }
        pc += OpcodeCodes.SIZE_I32;
        conditional = true;
        whenTrue = (branch == OpcodeCodes.IF_FALSE) != negate;
        return true;
    }

    private NumericLoop decodeCounted(int jump, FunctionCaches caches) {
        Header header = decodeHeader(code, pc, jump);
        if (header == null) {
            return null;
        }
        int counter = header.counter();
        int limit = header.limit();
        int comparison = header.comparison();
        int increment = header.increment();
        inputs.set(counter);
        inputs.set(limit);
        pc = header.body();
        if (jump - end == OpcodeCodes.SIZE_U8) {
            if (!decodeArithmetic(true, true) || sp != 0 || calls == null || read != null) {
                return null;
            }
            return linkCalls(header, caches, -1, null);
        }
        if (jump - end == WRITE_TRAILER_SIZE) {
            return decodeWrite(header);
        }
        if (jump - end == FIELD_WRITE_TRAILER_SIZE) {
            return decodeFieldWrite(counter, limit, comparison, increment, caches);
        }
        int destination = code.readU16(end + 1);
        if (code.readOpcode(end) == OpcodeCodes.PUT_VAR_REF || code.readOpcode(end) == OpcodeCodes.PUT_VAR_REF_CHECK) {
            // Reserve a register for the same live binding used by numeric accumulator callbacks. Only pure
            // arithmetic may delay publishing the write. A call needs the cell updated on every iteration.
            accumulatorCapture = destination;
            int accumulator = next++;
            if (!decodeBody(false) || read != null) {
                return null;
            }
            NumericLoop.Result result = decodeResult();
            return new NumericLoop.Captured(header, accumulatorCapture, accumulator, result, space, handlerCost,
                    inputs.stream().toArray(), Arrays.copyOf(initial, next),
                    operations.toArray(NumericLoop.Binary[]::new));
        }
        if ((code.readOpcode(end) != OpcodeCodes.PUT_LOC_CHECK && code.readOpcode(end) != OpcodeCodes.PUT_LOC)
                || destination >= next || counter == destination || limit == destination) {
            return null;
        }
        inputs.set(destination);
        while (pc + OpcodeCodes.SIZE_U16 <= end && code.readOpcode(pc) == OpcodeCodes.SET_LOC_UNINITIALIZED) {
            int local = code.readU16(pc + 1);
            if (local >= next || targets.get(local) || inputs.get(local)) {
                return null;
            }
            targets.set(local);
            pc += OpcodeCodes.SIZE_U16;
        }
        if (targets.isEmpty()) {
            elementReads = new ArrayList<>();
        }
        if (!decodeBody(true)) {
            return null;
        }
        NumericLoop.Result result = decodeResult();
        if (calls != null) {
            return linkCalls(header, caches, destination, result);
        }
        int[] locals = inputs.stream().toArray();
        double[] registers = Arrays.copyOf(initial, next);
        NumericLoop.Binary[] body = operations.toArray(NumericLoop.Binary[]::new);
        if (predicate != null) {
            // The right operand must remain invariant while the counter and destination live in registers.
            if (predicate.source() == counter || predicate.source() == destination) {
                return null;
            }
            if (predicate.opcode() == Opcode.IN) {
                NumericLoop.Membership membership = new NumericLoop.Membership(predicate.source(), whenTrue);
                return new NumericLoop.ConditionalStore(counter, limit, comparison, increment, destination, result,
                        space, handlerCost, locals, registers, body, read, membership);
            }
            return new NumericLoop.ComparisonStore(header, destination, result, space, handlerCost, locals, registers,
                    body, read, predicate, whenTrue);
        }
        NumericLoop alternate = null;
        if (supportsBigInt(header)) {
            // All BigInt operators enter a handler, even when a literal push folds several of them together.
            alternate = new NumericLoop.CompactBigInt(header, destination, result, space, handlerCost + body.length,
                    locals, registers, body);
        }
        if (bigIntOnly) {
            return alternate;
        }
        // Keep single dense loads and stores in their own C2 profiles. A different backing store can
        // use the same expression via the general indexed plan without changing the dense inner loops.
        if (read != null && read.atom() < 0 && read.bindingPc() < 0) {
            alternate = new NumericLoop.Indexed(header, destination, result, space, handlerCost, locals, registers,
                    body, elementReads.toArray(NumericLoop.IndexedRead[]::new), null);
            if (elementReads.size() > 1) {
                return alternate;
            }
        }
        NumericLoop.Counted loop = new NumericLoop.Counted(counter, limit, comparison, increment, destination, result,
                space, handlerCost, locals, registers, body, read, alternate);
        if (read != null && read.atom() >= 0) {
            JSPropertyCache field = caches.findFieldReadCache(read.atom());
            if (field != null && field.hasOnlyMisses()) {
                return new NumericLoop.Forwarding(loop);
            }
        }
        return loop;
    }

    /** Stack: value array index -> value object -> empty. Only the indexed receiver may be non-numeric. */
    private NumericLoop decodeFieldWrite(int counter, int limit, int comparison, int increment, FunctionCaches caches) {
        int start = pc;
        int atom = code.readI32(end + 1);
        JSPropertyCache field = caches.findFieldWriteCache(atom);
        if (field == null || !field.hasReceiverType(JSObject.class) || !decodeArithmetic(false, false) || read == null
                || read.atom() >= 0 || sp != 2 || stack[1] != read.output() || !requireNumber(stack[0])) {
            return null;
        }
        // A leading literal is the entire value only if its original temporary survives as the first operand.
        JSNumber literal = null;
        if (stack[0] == code.getLocalCount()) {
            if (code.readOpcode(start) == OpcodeCodes.PUSH_CONST) {
                literal = (JSNumber) code.getConstants()[code.readI32(start + 1)];
            } else if (code.readOpcode(start) == OpcodeCodes.PUSH_I32) {
                literal = JSNumber.of(code.readI32(start + 1));
            }
        }
        // GET_ARRAY_EL is charged by decodeRead. A cache hit for PUT_FIELD runs inline without a handler.
        return new NumericLoop.IndexedFieldWrite(counter, limit, comparison, increment, stack[0], space, handlerCost,
                inputs.stream().toArray(), Arrays.copyOf(initial, next),
                operations.toArray(new NumericLoop.Binary[operations.size()]), read, atom, literal);
    }

    /**
     * Stack: iterator next close -> iterator next close. Only a successful step falls through the branch. Leave
     * completion to FOR_OF_NEXT and reject any body that could fail after consuming a number.
     *
     * @param alternate
     *            what runs the loop when the values are not numbers, and instead of a body with more than arithmetic
     */
    private NumericLoop decodeForOf(NumericLoop alternate) {
        int branch = pc + OpcodeCodes.SIZE_U8;
        int store = branch + OpcodeCodes.SIZE_I32;
        int element = code.readU16(store + 1);
        int destination = code.readU16(end + 1);
        if (code.readU8(pc + 1) != 0 || code.readOpcode(branch) != OpcodeCodes.IF_TRUE
                || code.readOpcode(store) != OpcodeCodes.PUT_LOC || element >= next || destination >= next
                || element == destination
                || (code.readOpcode(end) != OpcodeCodes.PUT_LOC_CHECK && code.readOpcode(end) != OpcodeCodes.PUT_LOC)) {
            return alternate;
        }
        handlerCost = 1; // FOR_OF_NEXT
        inputs.set(destination);
        pc += FOR_OF_HEADER_SIZE;
        if (!decodeBody(false) || read != null) {
            return alternate;
        }
        // The iterator supplies a fresh value before the first use of this binding.
        inputs.clear(element);
        NumericLoop.Result result = decodeResult();
        return new NumericLoop.ForOf(element, destination, result, space, handlerCost, inputs.stream().toArray(),
                Arrays.copyOf(initial, next), operations.toArray(NumericLoop.Binary[]::new), alternate);
    }

    /** Stack: element operand -> empty. Only the numeric expression and its local store may be skipped. */
    private boolean decodePredicate(Opcode opcode, int start) {
        if (conditional || sp != 2 || read == null || read.atom() >= 0 || calls != null || !targets.isEmpty()
                || stack[0] != read.output() || operations.size() != read.position() || !decodeCondition()) {
            return false;
        }
        // With no intervening operations the right operand is a local, a capture or a numeric literal.
        int source = stack[1];
        JSNumber literal = source >= code.getLocalCount() ? JSNumber.of(initial[source]) : null;
        if (opcode == Opcode.IN || opcode == Opcode.INSTANCEOF) {
            if (literal != null) {
                return false;
            }
            handlerCost++;
        }
        predicate = new NumericLoop.IndexedPredicate(opcode, start, source, literal);
        sp = 0;
        return true;
    }

    private boolean decodeRead() {
        if (sp < 2 || read != null && (elementReads == null || read.atom() >= 0)) {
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
        if (elementReads != null) {
            elementReads.add(read);
        }
        return true;
    }

    private NumericLoop.Result decodeResult() {
        if (!operations.isEmpty()) {
            int last = operations.size() - 1;
            NumericLoop.Binary operation = operations.get(last);
            if (operation.opcode() == OpcodeCodes.OR && operation.output() == stack[0]
                    && operation.right() == literalZero && literalZero == next - 2) {
                // Both the literal and the OR result have a single use in this stack expression.
                operations.remove(last);
                next = literalZero;
                return new NumericLoop.Result(operation.left(), true);
            }
        }
        return new NumericLoop.Result(stack[0], false);
    }

    /** Stack: array index value -> empty. Only the final store may have an effect. */
    private NumericLoop decodeWrite(Header header) {
        elementReads = new ArrayList<>();
        if (!decodeArithmetic(false, false) || read != null && read.atom() >= 0 || sp != 3
                || stack[0] >= code.getLocalCount() || !requireNumber(stack[1]) || !requireNumber(stack[2])) {
            return null;
        }
        handlerCost++; // PUT_ARRAY_EL. DROP runs inline.
        NumericLoop.Indexed indexed = new NumericLoop.Indexed(header, header.counter(),
                new NumericLoop.Result(stack[2], false), space, handlerCost, inputs.stream().toArray(),
                Arrays.copyOf(initial, next), operations.toArray(NumericLoop.Binary[]::new),
                elementReads.toArray(NumericLoop.IndexedRead[]::new), new NumericLoop.IndexedStore(stack[0], stack[1]));
        return read == null ? new NumericLoop.IndexedWrite(indexed) : indexed;
    }

    private NumericLoop linkCalls(Header header, FunctionCaches caches, int destination, NumericLoop.Result result) {
        return calls.link(new NumericCallLinker.Body(header, caches, destination, result, space, handlerCost, inputs,
                Arrays.copyOf(initial, next), operations.toArray(NumericLoop.Binary[]::new), read, guard));
    }

    /**
     * Negative operands name captures, which can only supply a receiver or callee. A fresh binding is readable after
     * its initializer. All other local inputs need a number guard on entry.
     */
    private boolean requireNumber(int register) {
        if (register < 0 || calls != null && calls.isReference(register)) {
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

    /** The loop counter and bound must be Numbers, so neither can supply a BigInt operand. */
    private boolean supportsBigInt(Header header) {
        if (numberOnly || read != null || operations.isEmpty()) {
            return false;
        }
        for (NumericLoop.Binary operation : operations) {
            if (operation.left() == header.counter() || operation.left() == header.limit()
                    || operation.right() == header.counter() || operation.right() == header.limit()) {
                return false;
            }
        }
        return true;
    }

    /** Called only for a sampled backward jump that passed isCandidate. */
    public static NumericLoop decode(Bytecode code, int header, int jump, FunctionCaches caches) {
        NumericLoop plan = decodeLoop(code, header, jump, caches);
        if (plan != null && !(plan instanceof NumericLoop.General)) {
            plan.promotion = LoopPromotion.of(code, header, jump);
        }
        return plan;
    }

    /** Decode one numeric expression followed by a capture store and RETURN_UNDEF. */
    public static NumericAccumulator.Plan decodeAccumulator(Bytecode code) {
        int length = code.getLength();
        NumericLoopDecoder decoder = new NumericLoopDecoder(code, 0, length, OpcodeCodes.SIZE_U16 + 1);
        decoder.accumulatorCapture = code.readU16(decoder.end + 1);
        // Reserve the first temporary for the live capture. Other captures cannot be numeric inputs.
        int accumulator = decoder.next++;
        if (!decoder.decodeBody(false) || decoder.read != null || decoder.inputs.isEmpty()
                || decoder.inputs.length() > 2) {
            return null;
        }
        NumericLoop.Result result = decoder.decodeResult();
        int charge = 1 + length / Interpreter.CODE_BYTES_PER_COUNT + decoder.handlerCost;
        return new NumericAccumulator.Plan(decoder.inputs.length(), decoder.space, charge,
                Arrays.copyOf(decoder.initial, decoder.next), decoder.operations.toArray(NumericLoop.Binary[]::new),
                decoder.accumulatorCapture, accumulator, result);
    }

    /**
     * Stack: empty -> number [number] before the optional comparison and RETURN. Only element and index are numeric.
     */
    public static NumericCallback.Plan decodeCallback(Bytecode code) {
        int length = code.getLength();
        int last = code.readOpcode(length - 2);
        int comparison = switch (last) {
            case OpcodeCodes.LT, OpcodeCodes.LTE, OpcodeCodes.GT, OpcodeCodes.GTE, OpcodeCodes.STRICT_EQ,
                    OpcodeCodes.STRICT_NEQ ->
                last;
            default -> -1;
        };
        NumericLoopDecoder decoder = new NumericLoopDecoder(code, 0, length, comparison < 0 ? 1 : 2);
        if (!decoder.decodeArithmetic(false, false) || decoder.read != null || decoder.sp != (comparison < 0 ? 1 : 2)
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

    /** Stack: this -> field -> field argument -> number -> number this -> number -> empty. */
    public static NumericLoop.FieldReduction decodeFieldReduction(Bytecode code) {
        int length = code.getLength();
        int start = 1 + OpcodeCodes.SIZE_I32;
        int store = length - (1 + OpcodeCodes.SIZE_I32 + 2);
        if (store <= start || code.readOpcode(1) != OpcodeCodes.GET_FIELD
                || code.readOpcode(store) != OpcodeCodes.PUSH_THIS
                || code.readOpcode(store + 1) != OpcodeCodes.PUT_FIELD
                || code.readOpcode(length - 2) != OpcodeCodes.DROP
                || code.readOpcode(length - 1) != OpcodeCodes.RETURN_UNDEF) {
            return null;
        }
        int atom = code.readI32(2);
        if (atom < 0 || atom >= code.getAtoms().length || code.readI32(store + 2) != atom) {
            return null;
        }
        NumericLoopDecoder decoder = new NumericLoopDecoder(code, start, length, length - store);
        int field = decoder.next++;
        decoder.stack[decoder.sp++] = field;
        if (!decoder.decodeBody(false) || decoder.read != null || decoder.inputs.length() != 1) {
            return null;
        }
        NumericLoop.Result result = decoder.decodeResult();
        if (decoder.operations.size() != 1) {
            return null;
        }
        NumericLoop.Binary operation = decoder.operations.get(0);
        int charge = 1 + length / Interpreter.CODE_BYTES_PER_COUNT + decoder.handlerCost;
        return operation.left() == field && operation.right() == 0
                ? new NumericLoop.FieldReduction(atom, operation, result.truncate(), charge)
                : null;
    }

    /**
     * Both the unboxed and general call plans must agree on the loop test and the back edge.
     *
     * @return null for a loop with another test or step
     */
    public static Header decodeHeader(Bytecode code, int header, int jump) {
        if (jump - header < HEADER_SIZE + TRAILER_SIZE) {
            return null;
        }
        int counter = code.readU8(jump - 1);
        int limit = code.readU16(header + OpcodeCodes.SIZE_U16 + 1);
        int comparison = code.readOpcode(header + 2 * OpcodeCodes.SIZE_U16);
        int step = code.readOpcode(jump - OpcodeCodes.SIZE_U8);
        if (code.readOpcode(header) != OpcodeCodes.GET_LOC || code.readU16(header + 1) != counter
                || code.readOpcode(header + OpcodeCodes.SIZE_U16) != OpcodeCodes.GET_LOC
                || (comparison != OpcodeCodes.LT && comparison != OpcodeCodes.LTE && comparison != OpcodeCodes.GT
                        && comparison != OpcodeCodes.GTE)
                || code.readOpcode(header + 2 * OpcodeCodes.SIZE_U16 + 1) != OpcodeCodes.IF_FALSE
                || (step != OpcodeCodes.INC_LOC && step != OpcodeCodes.DEC_LOC) || counter >= code.getLocalCount()
                || limit >= code.getLocalCount() || counter == limit) {
            return null;
        }
        return new Header(header + HEADER_SIZE, counter, limit, comparison, step == OpcodeCodes.INC_LOC ? 1 : -1);
    }

    private static NumericLoop decodeLoop(Bytecode code, int header, int jump, FunctionCaches caches) {
        if (code.readOpcode(header) == Opcode.FOR_OF_NEXT.getCode()) {
            return new NumericLoopDecoder(code, header, jump, OpcodeCodes.SIZE_U16)
                    .decodeForOf(NumericLoop.Iteration.of(code, header, jump));
        }
        int drop = jump - OpcodeCodes.SIZE_U8 - 1;
        if (code.readOpcode(drop) == OpcodeCodes.DROP) {
            if (code.readOpcode(drop - 1) == Opcode.PUT_ARRAY_EL.getCode()) {
                return new NumericLoopDecoder(code, header, jump, WRITE_TRAILER_SIZE).decodeCounted(jump, caches);
            }
            int field = drop - OpcodeCodes.SIZE_I32;
            if (code.readOpcode(field) == OpcodeCodes.PUT_FIELD
                    && code.readOpcode(field - 1) == OpcodeCodes.GET_ARRAY_EL) {
                return new NumericLoopDecoder(code, header, jump, FIELD_WRITE_TRAILER_SIZE).decodeCounted(jump, caches);
            }
            return new NumericLoopDecoder(code, header, jump, OpcodeCodes.SIZE_U8).decodeCounted(jump, caches);
        }
        return new NumericLoopDecoder(code, header, jump, TRAILER_SIZE).decodeCounted(jump, caches);
    }

    /**
     * The last jump back to the same header. A {@code continue} in a {@code while} loop jumps back from the middle of
     * the body.
     */
    static int findLastJump(Bytecode code, int header, int jump) {
        int last = jump;
        int limit = Math.min(code.getLength() - OpcodeCodes.SIZE_I32, header + MAX_LOOP_BYTES);
        for (int pc = jump; pc <= limit;) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            int next = pc + opcode.getSize();
            if (opcode == Opcode.GOTO && next + code.readI32(pc + 1) == header) {
                last = pc;
            }
            pc = next;
        }
        return last;
    }

    public static boolean isAccumulatorCandidate(Bytecode code) {
        int length = code.getLength();
        if (length < 2 * OpcodeCodes.SIZE_U16 + 1 || length > MAX_BYTES || code.getLocalCount() > MAX_LOCALS
                || code.readOpcode(length - 1) != OpcodeCodes.RETURN_UNDEF) {
            return false;
        }
        int store = code.readOpcode(length - 1 - OpcodeCodes.SIZE_U16);
        return store == OpcodeCodes.PUT_VAR_REF || store == OpcodeCodes.PUT_VAR_REF_CHECK;
    }

    public static boolean isCallbackCandidate(Bytecode code) {
        int length = code.getLength();
        return length >= OpcodeCodes.SIZE_U16 + 1 && length <= MAX_BYTES && code.getLocalCount() <= MAX_LOCALS
                && code.readOpcode(length - 1) == OpcodeCodes.RETURN;
    }

    /** Screen before allocating any site data, in particular on large functions with large loops. */
    public static boolean isCandidate(Bytecode code, int header, int jump) {
        int length = jump - header;
        if (header < 0 || length <= 0 || length > MAX_LOOP_BYTES || code.getLocalCount() > MAX_LOCALS
                || length > MAX_BYTES && code.getLength() > MAX_LONG_LOOP_CODE_BYTES) {
            return false;
        }
        int first = code.readOpcode(header);
        return (first == OpcodeCodes.GET_LOC && length >= HEADER_SIZE + TRAILER_SIZE)
                || (first == Opcode.FOR_OF_NEXT.getCode() && length >= FOR_OF_HEADER_SIZE + OpcodeCodes.SIZE_U16);
    }

    /** Whether a candidate has the form of the loops that numeric plans and call plans are made for. */
    public static boolean isCountedOrForOf(Bytecode code, int header, int jump) {
        return code.readOpcode(header) == Opcode.FOR_OF_NEXT.getCode() || decodeHeader(code, header, jump) != null;
    }

    public static boolean isFieldReductionCandidate(Bytecode code) {
        int length = code.getLength();
        return length > 0 && length <= MAX_BYTES && code.getLocalCount() <= MAX_LOCALS
                && code.readOpcode(0) == OpcodeCodes.PUSH_THIS;
    }

    /** Whether a loop of any form is short enough for a {@link GeneralValueLoop}. */
    public static boolean isGeneralCandidate(Bytecode code, int header, int jump) {
        int length = jump - header;
        return header >= 0 && length > 0 && length <= MAX_LOOP_BYTES && code.getLocalCount() <= MAX_LOCALS;
    }

    /** The loop test and the step of {@code for (...; counter < limit; counter++)} on two locals. */
    public record Header(int body, int counter, int limit, int comparison, int increment) {
        /** The magnitude of a counter that a batch cannot take out of the range of an int. */
        private static final double MAX_COUNTER = 1 << 30;

        /**
         * Count the iterations until the loop test fails.
         *
         * @param numbers
         *            the registers of a plan
         * @param most
         *            the most iterations to count
         * @return -1 when the counter is not a small integer
         */
        public int countIterations(double[] numbers, int most) {
            double index = numbers[counter];
            double bound = numbers[limit];
            if (!(Math.abs(index) <= MAX_COUNTER) || !ValueLoop.isInt32(index)) {
                return -1;
            }
            if (!Interpreter.compare(comparison, index, bound)) {
                return 0;
            }
            boolean inclusive = comparison == OpcodeCodes.LTE || comparison == OpcodeCodes.GTE;
            double distance;
            if (increment > 0 && (comparison == OpcodeCodes.LT || comparison == OpcodeCodes.LTE)) {
                distance = (inclusive ? Math.floor(bound) + 1 : Math.ceil(bound)) - index;
            } else if (increment < 0 && (comparison == OpcodeCodes.GT || comparison == OpcodeCodes.GTE)) {
                distance = index - (inclusive ? Math.ceil(bound) - 1 : Math.floor(bound));
            } else {
                // The counter moves away from the limit.
                return most;
            }
            return distance < most ? (int) distance : most;
        }
    }
}
