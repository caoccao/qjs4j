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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSMap;
import com.caoccao.qjs4j.core.JSNull;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSSet;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Translate a loop body or callback into numeric operations with explicit input and output slots. Only accept branches
 * and writes that the plan can guard before committing effects. A miss must never repeat a call or getter.
 */
final class NumericLoopDecoder {
    /** PUT_FIELD name, DROP and a local increment or decrement. */
    private static final int FIELD_WRITE_TRAILER_SIZE = OpcodeCodes.SIZE_I32 + 1 + OpcodeCodes.SIZE_U8;
    /** FOR_OF_NEXT 0, IF_TRUE, PUT_LOC element. */
    private static final int FOR_OF_HEADER_SIZE = OpcodeCodes.SIZE_U8 + OpcodeCodes.SIZE_I32 + OpcodeCodes.SIZE_U16;
    /** GET_LOC counter, GET_LOC limit, comparison, IF_FALSE. */
    private static final int HEADER_SIZE = 2 * OpcodeCodes.SIZE_U16 + 1 + OpcodeCodes.SIZE_I32;
    private static final int MAX_BYTES = 192;
    private static final int MAX_LOCALS = 256;
    /** A local store and a local increment or decrement, just before the jump. */
    private static final int TRAILER_SIZE = OpcodeCodes.SIZE_U16 + OpcodeCodes.SIZE_U8;
    /** PUT_ARRAY_EL, DROP and a local increment or decrement. */
    private static final int WRITE_TRAILER_SIZE = 2 + OpcodeCodes.SIZE_U8;
    private int accumulatorCapture = -1;
    private NumericLoop.Call call;
    private NumericLoop.ClockRead clock;
    private final Bytecode code;
    private NumericLoop.UnaryMethod discarded;
    private final int end;
    private NumericLoop.Forward forward;
    private NumericLoop.Guard guard;
    private int handlerCost;
    private int indexedMethod = -1;
    private final double[] initial;
    private final BitSet inputs = new BitSet();
    private int literalZero = -1;
    private NumericLoop.MapWrite mapWrite;
    private NumericLoop.Membership membership;
    private NumericLoop.MethodRead methodRead;
    private int next;
    private final ArrayList<NumericLoop.Binary> operations = new ArrayList<>();
    private int pc;
    private int popAtom = -1;
    private int popCost;
    private NumericLoop.IndexedRead read;
    private NumericLoop.UnaryMethod setTest;
    private int sp;
    private int space = 2;
    private final int[] stack;
    private final BitSet targets = new BitSet();
    private ArrayList<NumericLoop.UnaryCall> unaryCalls;

    private NumericLoopDecoder(Bytecode code, int header, int jump, int trailerSize) {
        this.code = code;
        pc = header;
        end = jump - trailerSize;
        stack = new int[jump - header];
        next = code.getLocalCount();
        initial = new double[next + stack.length];
    }

    private boolean decodeArithmetic(boolean allowCall, boolean append) {
        int argumentBase = 0;
        PendingMethod pending = null;
        int methodAtom = -1;
        JSValue literal = null;
        int receiverGlobal = -1;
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
                        if (membership != null) {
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
                case PUSH_I32 -> {
                    initial[next] = code.readI32(operand);
                    if (initial[next] == 0) {
                        literalZero = next;
                    }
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
                    if (sp < argumentBase + 2 || !requireNumber(stack[sp - 2]) || !requireNumber(stack[sp - 1])) {
                        return false;
                    }
                    operations.add(new NumericLoop.Binary(op.getCode(), stack[sp - 2], stack[sp - 1], next));
                    stack[sp - 2] = next++;
                    sp--;
                }
                case IN -> {
                    if (!allowCall || append || !decodeMembership()) {
                        return false;
                    }
                }
                case INC, DEC -> {
                    // A checked local increment or decrement ends the conditional assignment.
                    if (membership == null || pc != end || sp != 1 || !requireNumber(stack[0])) {
                        return false;
                    }
                    int delta = next++;
                    initial[delta] = op == Opcode.INC ? 1 : -1;
                    operations.add(new NumericLoop.Binary(OpcodeCodes.ADD, stack[0], delta, next));
                    stack[0] = next++;
                }
                case IF_TRUE, IF_FALSE -> {
                    // A forward branch over an optional block. Leave the entire iteration to the interpreter
                    // whenever the branch would fall through, including any changes to the receiver.
                    int offset = code.readI32(operand);
                    if (!append || guard != null || argumentBase != 0 || sp != 1 || offset <= 0 || offset > end - pc
                            || !requireNumber(stack[0])) {
                        return false;
                    }
                    guard = new NumericLoop.Guard(operations.size(), stack[0], op == Opcode.IF_TRUE);
                    sp = 0;
                    pc += offset;
                }
                case GET_VAR -> {
                    // A global data property followed by a method load. Protect both stack slots while decoding
                    // the argument, which may contain further unary calls.
                    if (!allowCall || (argumentBase != 0 && pending == null) || call != null || clock != null
                            || read != null || discarded != null || methodRead != null || !targets.isEmpty()
                            || pc + OpcodeCodes.SIZE_I32 >= end || code.readOpcode(pc) != OpcodeCodes.GET_FIELD2
                            || code.readOpcode(pc + OpcodeCodes.SIZE_I32) != OpcodeCodes.SWAP) {
                        return false;
                    }
                    int global = code.readI32(operand);
                    int atom = code.readI32(pc + 1);
                    if (global < 0 || global >= code.getAtoms().length || atom < 0 || atom >= code.getAtoms().length) {
                        return false;
                    }
                    if (unaryCalls == null) {
                        unaryCalls = new ArrayList<>();
                    }
                    pending = new PendingMethod(global, atom, argumentBase, pending);
                    pc += OpcodeCodes.SIZE_I32 + 1;
                    sp += 2;
                    argumentBase = sp;
                }
                case UNDEFINED -> {
                    // Stack: function -> function undefined. Protect both slots while decoding the arguments.
                    if (!allowCall || unaryCalls != null || sp == 0 || argumentBase != 0 || call != null || read != null
                            || discarded != null || methodRead != null || !targets.isEmpty()
                            || stack[sp - 1] >= code.getLocalCount()) {
                        return false;
                    }
                    argumentBase = ++sp;
                }
                case CALL -> {
                    if (argumentBase == 0 || pending != null || methodAtom >= 0
                            || !decodeCall(argumentBase - 2, argumentBase, code.readU16(operand))) {
                        return false;
                    }
                    argumentBase = 0;
                }
                case GET_FIELD2 -> {
                    // Stack: receiver -> method receiver. Protect the operands while decoding the arguments.
                    if (unaryCalls != null || sp == 0 || argumentBase != 0 || call != null || read != null
                            || methodRead != null || !targets.isEmpty() || stack[sp - 1] >= code.getLocalCount()
                            || pc >= end || code.readOpcode(pc++) != OpcodeCodes.SWAP) {
                        return false;
                    }
                    methodAtom = code.readI32(operand);
                    if (methodAtom < 0 || methodAtom >= code.getAtoms().length) {
                        return false;
                    }
                    if (discarded != null) {
                        if (popAtom >= 0 || setTest != null || stack[sp - 1] != discarded.source()
                                || pc + OpcodeCodes.SIZE_U16 > end) {
                            return false;
                        }
                        if (code.readOpcode(pc) != OpcodeCodes.CALL_METHOD) {
                            // A Set test consumes the whole stack. Protect both slots while decoding its key.
                            if (sp != 1) {
                                return false;
                            }
                            argumentBase = ++sp;
                            break;
                        }
                        // Stack: array -> method array -> popped number. Forward the pushed register.
                        if (code.readU16(pc + 1) != 0) {
                            return false;
                        }
                        pc += OpcodeCodes.SIZE_U16;
                        space = Math.max(space, sp + 1);
                        popAtom = methodAtom;
                        popCost = ++handlerCost;
                        stack[sp - 1] = discarded.input();
                        // A forwarded zero is still needed to reconstruct an interrupted push.
                        literalZero = -1;
                        break;
                    }
                    sp++;
                    if (allowCall && pc < end) {
                        // A source-level undefined may be a name lookup. Only a live data cache can answer it.
                        int receiver = code.readOpcode(pc);
                        if (receiver == OpcodeCodes.NULL || receiver == OpcodeCodes.UNDEFINED) {
                            literal = receiver == OpcodeCodes.NULL ? JSNull.INSTANCE : JSUndefined.INSTANCE;
                            pc++;
                            sp++;
                        } else if (receiver == OpcodeCodes.GET_VAR && pc + OpcodeCodes.SIZE_I32 <= end) {
                            receiverGlobal = code.readI32(pc + 1);
                            if (receiverGlobal < 0 || receiverGlobal >= code.getAtoms().length) {
                                return false;
                            }
                            pc += OpcodeCodes.SIZE_I32;
                            sp++;
                        }
                    }
                    argumentBase = sp;
                }
                case CALL_METHOD -> {
                    if (literal != null || receiverGlobal >= 0) {
                        // Stack: method target thisArg arg [arg] -> number. The target receives only the trailing args.
                        if (argumentBase == 0
                                || !decodeCall(argumentBase - 3, argumentBase, code.readU16(operand) - 1)) {
                            return false;
                        }
                        forward = new NumericLoop.Forward(methodAtom, literal, receiverGlobal, ++handlerCost);
                        argumentBase = 0;
                        break;
                    }
                    int argumentCount = code.readU16(operand);
                    if (argumentCount == 0) {
                        // Stack: method receiver -> number. Only a single call can supply the numeric expression.
                        if (!allowCall || append || argumentBase == 0 || sp != argumentBase || discarded != null
                                || mapWrite != null) {
                            return false;
                        }
                        sp -= 2;
                        if (pending != null) {
                            // Validate the actual callback at batch entry so aliases and replacements work.
                            if (pending.outer != null || !unaryCalls.isEmpty()) {
                                return false;
                            }
                            clock = new NumericLoop.ClockRead(operations.size(), pending.global, pending.atom, next,
                                    ++handlerCost);
                            pending = null;
                        } else {
                            if (methodAtom < 0) {
                                return false;
                            }
                            // A private prefix update pushes its name above the two call operands.
                            space = Math.max(space, sp + 3);
                            methodRead = new NumericLoop.MethodRead(operations.size(), stack[sp], methodAtom, -1, next,
                                    handlerCost);
                        }
                        stack[sp++] = next++;
                        argumentBase = 0;
                        break;
                    }
                    if (argumentCount == 2) {
                        // Stack: method map key value -> map -> empty. Only a discarded leading write is eligible.
                        if (!allowCall || append || methodAtom < 0 || pending != null || argumentBase != 2 || sp != 4
                                || mapWrite != null || discarded != null || read != null || pc >= end
                                || code.readOpcode(pc++) != OpcodeCodes.DROP || !requireNumber(stack[2])
                                || !requireNumber(stack[3])) {
                            return false;
                        }
                        mapWrite = new NumericLoop.MapWrite(stack[0], methodAtom, stack[2], stack[3], ++handlerCost);
                        sp = 0;
                        argumentBase = 0;
                        methodAtom = -1;
                        break;
                    }
                    // Stack: method receiver argument -> result. The live property cache must confirm the intrinsic.
                    if (argumentBase == 0 || (pending == null && methodAtom < 0) || sp != argumentBase + 1
                            || argumentCount != 1 || !requireNumber(stack[argumentBase])) {
                        return false;
                    }
                    sp = argumentBase - 2;
                    handlerCost++;
                    if (pending != null) {
                        unaryCalls.add(new NumericLoop.UnaryCall(operations.size(), pending.global, pending.atom,
                                stack[argumentBase], next, handlerCost));
                        argumentBase = pending.base;
                        pending = pending.outer;
                    } else if (discarded != null) {
                        // Stack: method set key -> boolean -> empty. Only the local store can be conditional.
                        if (!decodeCondition(stack[sp])) {
                            return false;
                        }
                        setTest = new NumericLoop.UnaryMethod(operations.size(), stack[sp], methodAtom,
                                stack[argumentBase], handlerCost);
                        argumentBase = 0;
                        break;
                    } else if (allowCall && read == null && mapWrite == null && sp == 0 && pc < end
                            && code.readOpcode(pc) == OpcodeCodes.DROP) {
                        // Stack: method receiver number -> result -> empty. Resolve the method at batch entry.
                        discarded = new NumericLoop.UnaryMethod(operations.size(), stack[sp], methodAtom,
                                stack[argumentBase], handlerCost);
                        pc++;
                        if (append) {
                            return pc == end;
                        }
                        argumentBase = 0;
                        break;
                    } else {
                        methodRead = new NumericLoop.MethodRead(operations.size(), stack[sp], methodAtom,
                                stack[argumentBase], next, handlerCost);
                        argumentBase = 0;
                    }
                    stack[sp++] = next++;
                }
                case GET_ARRAY_EL -> {
                    // Stack: method receiver keys index -> method receiver key. Only the call may consume the key.
                    if (argumentBase != 0 && (!allowCall || append || methodAtom < 0 || literal != null
                            || receiverGlobal >= 0 || sp != argumentBase + 2 || pc >= end
                            || code.readOpcode(pc) != OpcodeCodes.CALL_METHOD)) {
                        return false;
                    }
                    if (unaryCalls != null || call != null || methodRead != null || discarded != null
                            || !decodeRead(allowCall)) {
                        return false;
                    }
                }
                default -> {
                    return false;
                }
            }
            space = Math.max(space, sp);
        }
        return argumentBase == 0 && (discarded == null || popAtom >= 0 || setTest != null);
    }

    private boolean decodeBody(boolean allowCall) {
        return decodeArithmetic(allowCall, false) && sp == 1 && requireNumber(stack[0])
                && (targets.isEmpty() || read != null);
    }

    private boolean decodeCall(int base, int first, int count) {
        if (count < 1 || count > 2 || sp != first + count || !requireNumber(stack[first])
                || count == 2 && !requireNumber(stack[first + 1])) {
            return false;
        }
        call = new NumericLoop.Call(operations.size(), base, stack[base], stack[first],
                count == 2 ? stack[first + 1] : -1, next);
        sp = base;
        stack[sp++] = next++;
        return true;
    }

    /** The branch must skip exactly the expression and its store, leaving the loop step unconditional. */
    private boolean decodeCondition(int source) {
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
        membership = new NumericLoop.Membership(source, (branch == OpcodeCodes.IF_FALSE) != negate);
        return true;
    }

    private NumericLoop decodeCounted(int jump, FunctionCaches caches) {
        int counter = code.readU8(jump - 1);
        int limit = code.readU16(pc + OpcodeCodes.SIZE_U16 + 1);
        int comparison = code.readOpcode(pc + 2 * OpcodeCodes.SIZE_U16);
        int step = code.readOpcode(jump - OpcodeCodes.SIZE_U8);
        if (code.readOpcode(pc) != OpcodeCodes.GET_LOC || code.readU16(pc + 1) != counter
                || code.readOpcode(pc + OpcodeCodes.SIZE_U16) != OpcodeCodes.GET_LOC
                || (comparison != OpcodeCodes.LT && comparison != OpcodeCodes.LTE && comparison != OpcodeCodes.GT
                        && comparison != OpcodeCodes.GTE)
                || code.readOpcode(pc + 2 * OpcodeCodes.SIZE_U16 + 1) != OpcodeCodes.IF_FALSE
                || (step != OpcodeCodes.INC_LOC && step != OpcodeCodes.DEC_LOC) || counter >= next || limit >= next
                || counter == limit) {
            return null;
        }
        inputs.set(counter);
        inputs.set(limit);
        pc += HEADER_SIZE;
        int increment = step == OpcodeCodes.INC_LOC ? 1 : -1;
        if (jump - end == OpcodeCodes.SIZE_U8) {
            if (!decodeArithmetic(true, true) || discarded == null) {
                return null;
            }
            if (sawReceiver(caches, discarded.atom(), JSArray.class)) {
                return new NumericLoop.Append(counter, limit, comparison, increment, space, inputs.stream().toArray(),
                        Arrays.copyOf(initial, next), operations.toArray(NumericLoop.Binary[]::new), discarded, guard);
            }
            if (guard == null && sawReceiver(caches, discarded.atom(), JSObject.class)) {
                return new NumericLoop.FieldUpdate(counter, limit, comparison, increment, space,
                        inputs.stream().toArray(), Arrays.copyOf(initial, next),
                        operations.toArray(new NumericLoop.Binary[operations.size()]), discarded);
            }
            return null;
        }
        if (jump - end == WRITE_TRAILER_SIZE) {
            return decodeWrite(counter, limit, comparison, increment);
        }
        if (jump - end == FIELD_WRITE_TRAILER_SIZE) {
            return decodeFieldWrite(counter, limit, comparison, increment, caches);
        }
        int destination = code.readU16(end + 1);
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
        if (!decodeBody(true)) {
            return null;
        }
        // Both keys must be numeric expressions on the same receiver. An indexed key could invoke a getter.
        if (mapWrite != null && (methodRead == null || read != null || methodRead.source() != mapWrite.source())) {
            return null;
        }
        NumericLoop.Result result = decodeResult();
        int[] locals = inputs.stream().toArray();
        double[] registers = Arrays.copyOf(initial, next);
        NumericLoop.Binary[] body = operations.toArray(NumericLoop.Binary[]::new);
        if (setTest != null) {
            if (!sawReceiver(caches, discarded.atom(), JSSet.class)
                    || !sawReceiver(caches, setTest.atom(), JSSet.class)) {
                return null;
            }
            return new NumericLoop.SetUpdate(counter, limit, comparison, increment, destination, result, space,
                    handlerCost, locals, registers, body, discarded, setTest, membership.present());
        }
        if (membership != null) {
            return new NumericLoop.ConditionalStore(counter, limit, comparison, increment, destination, result, space,
                    handlerCost, locals, registers, body, read, membership);
        }
        if (discarded != null) {
            if (!sawReceiver(caches, discarded.atom(), JSArray.class) || !sawReceiver(caches, popAtom, JSArray.class)) {
                return null;
            }
            return new NumericLoop.PushPop(counter, limit, comparison, increment, destination, result, space,
                    handlerCost, locals, registers, body, discarded, popAtom, popCost);
        }
        if (call != null) {
            if (forward != null) {
                return new NumericLoop.ForwardedCall(counter, limit, comparison, increment, destination, result, space,
                        handlerCost, locals, registers, body, call, forward);
            }
            return new NumericLoop.DirectCall(counter, limit, comparison, increment, destination, result, space,
                    handlerCost, locals, registers, body, call);
        }
        if (methodRead != null) {
            if (methodRead.index() < 0) {
                if (!sawReceiver(caches, methodRead.atom(), JSObject.class)) {
                    return null;
                }
                return new NumericLoop.PrivateUpdate(counter, limit, comparison, increment, destination, result, space,
                        handlerCost, locals, registers, body, methodRead);
            }
            if (read == null && mapWrite == null) {
                return new NumericLoop.StringIndex(counter, limit, comparison, increment, destination, result, space,
                        handlerCost, locals, registers, body, methodRead);
            }
            if (!sawReceiver(caches, methodRead.atom(), JSMap.class)) {
                return null;
            }
            if (mapWrite != null) {
                if (!sawReceiver(caches, mapWrite.atom(), JSMap.class)) {
                    return null;
                }
                return new NumericLoop.MapUpdate(counter, limit, comparison, increment, destination, result, space,
                        handlerCost, locals, registers, body, mapWrite, methodRead);
            }
            return new NumericLoop.MapLookup(counter, limit, comparison, increment, destination, result, space,
                    handlerCost, locals, registers, body, read, methodRead);
        }
        if (clock != null) {
            return new NumericLoop.Clock(counter, limit, comparison, increment, destination, result, space, handlerCost,
                    locals, registers, body, clock);
        }
        if (unaryCalls != null) {
            return new NumericLoop.Unary(counter, limit, comparison, increment, destination, result, space, handlerCost,
                    locals, registers, body, unaryCalls.toArray(new NumericLoop.UnaryCall[unaryCalls.size()]));
        }
        if (indexedMethod >= 0) {
            return new NumericLoop.IndexedMethod(counter, limit, comparison, increment, destination, result, space,
                    handlerCost, locals, registers, body, read, indexedMethod);
        }
        NumericLoop.Counted loop = new NumericLoop.Counted(counter, limit, comparison, increment, destination, result,
                space, handlerCost, locals, registers, body, read);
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
        if (field == null || !field.hasReceiverType(JSObject.class) || !decodeArithmetic(false, false)
                || methodRead != null || read == null || read.atom() >= 0 || sp != 2 || stack[1] != read.output()
                || !requireNumber(stack[0])) {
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
        if (!decodeBody(false) || read != null || methodRead != null) {
            return null;
        }
        // The iterator supplies a fresh value before the first use of this binding.
        inputs.clear(element);
        NumericLoop.Result result = decodeResult();
        return new NumericLoop.ForOf(element, destination, result, space, handlerCost, inputs.stream().toArray(),
                Arrays.copyOf(initial, next), operations.toArray(NumericLoop.Binary[]::new));
    }

    /** Stack: indexed key, object -> empty. Only the numeric expression and its local store may be skipped. */
    private boolean decodeMembership() {
        if (membership != null || sp != 2 || read == null || read.atom() >= 0 || indexedMethod >= 0
                || !targets.isEmpty() || stack[0] != read.output() || stack[1] >= code.getLocalCount()) {
            return false;
        }
        handlerCost++; // IN
        sp = 0;
        return decodeCondition(stack[1]);
    }

    private boolean decodeRead(boolean allowCall) {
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
            } else if (allowCall && pc < end && code.readOpcode(pc) == OpcodeCodes.GET_FIELD2) {
                // Stack: element -> method receiver -> result. The call reuses the array and index slots.
                int swap = pc + OpcodeCodes.SIZE_I32;
                int invoke = swap + 1;
                if (invoke + OpcodeCodes.SIZE_U16 > end || code.readOpcode(swap) != OpcodeCodes.SWAP
                        || code.readOpcode(invoke) != OpcodeCodes.CALL_METHOD || code.readU16(invoke + 1) != 0) {
                    return false;
                }
                indexedMethod = code.readI32(pc + 1);
                if (indexedMethod < 0 || indexedMethod >= code.getAtoms().length) {
                    return false;
                }
                pc = invoke + OpcodeCodes.SIZE_U16;
            }
            output = next++;
            stack[sp++] = output;
        }
        read = new NumericLoop.IndexedRead(operations.size(), source, index, output, atom, bindingPc,
                targets.stream().toArray());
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
    private NumericLoop decodeWrite(int counter, int limit, int comparison, int increment) {
        if (!decodeArithmetic(false, false) || read != null || methodRead != null || sp != 3
                || stack[0] >= code.getLocalCount() || !requireNumber(stack[1]) || !requireNumber(stack[2])) {
            return null;
        }
        // A successful dense PUT_ARRAY_EL consumes the following DROP in the same handler.
        return new NumericLoop.IndexedWrite(counter, limit, comparison, increment, stack[0], stack[1], stack[2], space,
                handlerCost + 1, inputs.stream().toArray(), Arrays.copyOf(initial, next),
                operations.toArray(NumericLoop.Binary[]::new));
    }

    /**
     * Negative operands name captures, which can only supply a receiver or callee. A fresh binding is readable after
     * its initializer. All other local inputs need a number guard on entry.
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
    static NumericLoop decode(Bytecode code, int header, int jump, FunctionCaches caches) {
        if (code.readOpcode(header) == Opcode.FOR_OF_NEXT.getCode()) {
            return new NumericLoopDecoder(code, header, jump, OpcodeCodes.SIZE_U16).decodeForOf();
        }
        int drop = jump - OpcodeCodes.SIZE_U8 - 1;
        if (code.readOpcode(drop) == OpcodeCodes.DROP) {
            if (code.readOpcode(drop - 1) == Opcode.PUT_ARRAY_EL.getCode()) {
                return new NumericLoopDecoder(code, header, jump, WRITE_TRAILER_SIZE).decodeCounted(jump, caches);
            }
            int call = drop - OpcodeCodes.SIZE_U16;
            if (code.readOpcode(call) == OpcodeCodes.CALL_METHOD && code.readU16(call + 1) == 1) {
                return new NumericLoopDecoder(code, header, jump, OpcodeCodes.SIZE_U8).decodeCounted(jump, caches);
            }
            int field = drop - OpcodeCodes.SIZE_I32;
            if (code.readOpcode(field) == OpcodeCodes.PUT_FIELD
                    && code.readOpcode(field - 1) == OpcodeCodes.GET_ARRAY_EL) {
                return new NumericLoopDecoder(code, header, jump, FIELD_WRITE_TRAILER_SIZE).decodeCounted(jump, caches);
            }
        }
        return new NumericLoopDecoder(code, header, jump, TRAILER_SIZE).decodeCounted(jump, caches);
    }

    /** Decode one numeric expression followed by a capture store and RETURN_UNDEF. */
    static NumericAccumulator.Plan decodeAccumulator(Bytecode code) {
        int length = code.getLength();
        NumericLoopDecoder decoder = new NumericLoopDecoder(code, 0, length, OpcodeCodes.SIZE_U16 + 1);
        decoder.accumulatorCapture = code.readU16(decoder.end + 1);
        // Reserve the first temporary for the live capture. Other captures cannot be numeric inputs.
        int accumulator = decoder.next++;
        if (!decoder.decodeBody(false) || decoder.read != null || decoder.methodRead != null || decoder.inputs.isEmpty()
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
        if (!decoder.decodeArithmetic(false, false) || decoder.read != null || decoder.methodRead != null
                || decoder.sp != (comparison < 0 ? 1 : 2) || !decoder.requireNumber(decoder.stack[0])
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
    static NumericLoop.FieldReduction decodeFieldReduction(Bytecode code) {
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
        if (!decoder.decodeBody(false) || decoder.read != null || decoder.methodRead != null
                || decoder.inputs.length() != 1) {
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

    static boolean isAccumulatorCandidate(Bytecode code) {
        int length = code.getLength();
        if (length < 2 * OpcodeCodes.SIZE_U16 + 1 || length > MAX_BYTES || code.getLocalCount() > MAX_LOCALS
                || code.readOpcode(length - 1) != OpcodeCodes.RETURN_UNDEF) {
            return false;
        }
        int store = code.readOpcode(length - 1 - OpcodeCodes.SIZE_U16);
        return store == OpcodeCodes.PUT_VAR_REF || store == OpcodeCodes.PUT_VAR_REF_CHECK;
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

    static boolean isFieldReductionCandidate(Bytecode code) {
        int length = code.getLength();
        return length > 0 && length <= MAX_BYTES && code.getLocalCount() <= MAX_LOCALS
                && code.readOpcode(0) == OpcodeCodes.PUSH_THIS;
    }

    // A method name alone cannot identify an intrinsic. Use receiver feedback to choose a plan and validate
    // the actual methods at batch entry, including aliases installed by script.
    private static boolean sawReceiver(FunctionCaches caches, int atom, Class<? extends JSValue> type) {
        JSPropertyCache field = caches.findFieldReadCache(atom);
        return field != null && field.hasReceiverType(type);
    }

    private record PendingMethod(int global, int atom, int base, PendingMethod outer) {
    }
}
