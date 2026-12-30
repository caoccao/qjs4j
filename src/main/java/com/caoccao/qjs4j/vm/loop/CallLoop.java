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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.numeric.NumericLoopDecoder;
import com.caoccao.qjs4j.vm.opcode.CallOpcodes;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.ArrayList;

/**
 * Counted calls with arbitrary targets and results. Decode operand locations once, but read their values on every
 * iteration. A call may run script, mutate any binding, replace the stack or throw. Keep operands on the real stack and
 * publish the exact call position, so a failed guard resumes at the first unexecuted instruction.
 * <p>
 * A body that a register plan covers runs on registers first. Its {@link ValueLoop} is reached from here, not from the
 * interpreter. C2 inlines the interpreter's own loop helpers into the dispatch loop, where a larger helper uses up the
 * budget that the opcodes after it need.
 */
public final class CallLoop {
    private final Step[] body;
    /** Whether {@link #values} is up to date. The first execution finds out which functions the loop calls. */
    private boolean decoded;
    private final ValueLoop.Doubts doubts;
    private final NumericLoopDecoder.Header loop;
    private final int space;
    private final int stepPc;
    /** The register plan of the body, or null. */
    public ValueLoop values;

    private CallLoop(NumericLoopDecoder.Header loop, Step[] body, int space, int stepPc, ValueLoop.Doubts doubts) {
        this.loop = loop;
        this.body = body;
        this.space = space;
        this.stepPc = stepPc;
        this.doubts = doubts;
    }

    /** Execute through the next back-edge poll, or leave the frame at the exact instruction where dispatch resumes. */
    public int execute(StackFrame frame, int base) {
        int remaining = Interpreter.BACKWARD_JUMPS_PER_POLL;
        boolean early = frame.caches.takeClimb();
        int header = loop.body() - NumericLoopDecoder.HEADER_SIZE;
        if (!decoded && body == null && LoopNest.waits(frame, header, stepPc + OpcodeCodes.SIZE_U8, doubts, early)) {
            return early ? resumeEarly(frame, header, base) : resume(frame, header, base, remaining);
        }
        if (!decoded) {
            values = LoopNest.decode(frame, header, stepPc + OpcodeCodes.SIZE_U8, doubts, false, null,
                    () -> ValueLoopDecoder.decode(frame, loop, stepPc, doubts));
            decoded = true;
        }
        ValueLoop values = this.values;
        doubts.waitsForNest(frame, early);
        if (values instanceof LoopNest nest) {
            return nest.run(frame, base, header, doubts, early);
        }
        if (values != null) {
            values.pollEarly(frame.virtualMachine);
            boolean waits = values.skip > 0;
            int count = values.execute(frame, base);
            remaining -= count;
            doubts.observe(!waits && values.skip == 0);
            // A plan that does well starts earlier in the next activation, like the numeric ones.
            frame.caches.observeLoop(count, values.compiled != null);
            if (remaining == 0) {
                return 0;
            }
            if (count == 0 && early && body == null) {
                return resumeEarly(frame, header, base);
            }
            if (values.returnsSoon()) {
                // One iteration needs the interpreter. Poll again right after it and refund the jumps not made.
                frame.virtualMachine.interruptCounter += remaining - 1;
                remaining = 1;
                return resume(frame, header, base, remaining);
            }
        } else {
            doubts.observe(false);
            if (early && body == null) {
                return resumeEarly(frame, header, base);
            }
        }
        // The rest of the interval starts at the loop header, where a register plan leaves an unfinished iteration.
        if (body == null || frame.stack().length - base < space || frame.caches.hasCode(frame.virtualMachine)) {
            // The generated code of the function does better than the decoded one below.
            return resume(frame, header, base, remaining);
        }
        JSValue[] locals = frame.locals;
        VirtualMachine virtualMachine = frame.virtualMachine;
        while (true) {
            if (!(locals[loop.counter()] instanceof JSNumber counter)
                    || !(locals[loop.limit()] instanceof JSNumber limit)
                    || !Interpreter.compare(loop.comparison(), counter.value(), limit.value())) {
                return resume(frame, header, base, remaining);
            }
            JSStackValue[] stack = frame.stack();
            for (int i = 0; i < body.length; i++) {
                Step step = body[i];
                int sp = base + step.depth;
                switch (step.opcode) {
                    case PUSH_CONST -> stack[sp] = step.literal;
                    case GET_LOC, GET_LOC_CHECK -> {
                        JSValue value = locals[step.index];
                        if (value == VirtualMachine.UNINITIALIZED_MARKER) {
                            return resume(frame, step.pc, sp, remaining);
                        }
                        stack[sp] = value;
                    }
                    case GET_VAR, GET_VAR_REF, GET_VAR_REF_CHECK -> {
                        JSValue value = step.loadBinding(frame);
                        if (value == null || value == VirtualMachine.UNINITIALIZED_MARKER) {
                            return resume(frame, step.pc, sp, remaining);
                        }
                        stack[sp] = value;
                    }
                    case GET_FIELD2, GET_FIELD -> {
                        JSValue receiver = (JSValue) stack[sp - 1];
                        JSValue value = step.field.get(virtualMachine.context, receiver);
                        if (value == null) {
                            value = step.field.recordGet(virtualMachine.context, receiver);
                            if (value == null) {
                                frame.pc = step.pc;
                                virtualMachine.valueStack.stackTop = frame.sp = sp;
                                step.handler(frame);
                                if (virtualMachine.pendingException != null) {
                                    return remaining;
                                }
                                stack = frame.stack();
                                value = (JSValue) stack[frame.sp - 1];
                            }
                        }
                        if (step.opcode == Opcode.GET_FIELD2) {
                            stack[sp] = receiver;
                        }
                        stack[sp - 1] = value;
                    }
                    case GET_ARRAY_EL -> {
                        if (virtualMachine.interruptCounter <= 1 || !(stack[sp - 2] instanceof JSArray array)
                                || !(stack[sp - 1] instanceof JSNumber key)) {
                            return resume(frame, step.pc, sp, remaining);
                        }
                        int index = (int) key.value();
                        JSValue value = index >= 0 && index == key.value() ? array.getDenseElement(index) : null;
                        if (value == null) {
                            return resume(frame, step.pc, sp, remaining);
                        }
                        virtualMachine.interruptCounter--;
                        stack[sp - 2] = value;
                    }
                    case CALL, CALL_METHOD, CALL_CONSTRUCTOR -> {
                        frame.pc = step.pc;
                        virtualMachine.valueStack.stackTop = frame.sp = sp;
                        step.invoke(frame);
                        if (virtualMachine.pendingException != null) {
                            return remaining;
                        }
                        stack = frame.stack();
                        // Direct calls may also consume a store, an arithmetic chain or a following call.
                        if (frame.pc != step.pc + OpcodeCodes.SIZE_U16) {
                            while (i + 1 < body.length && body[i + 1].pc < frame.pc) {
                                i++;
                            }
                            if (frame.pc != (i + 1 < body.length ? body[i + 1].pc : stepPc)) {
                                return remaining;
                            }
                        }
                    }
                    case ADD, SUB, MUL, AND, OR, XOR, SHL, SAR -> {
                        int slot = step.literal == null ? sp - 2 : sp - 1;
                        JSStackValue operand = step.literal == null ? stack[sp - 1] : step.literal;
                        if (!(stack[slot] instanceof JSNumber left) || !(operand instanceof JSNumber right)) {
                            return resume(frame, step.pc, sp, remaining);
                        }
                        stack[slot] = Interpreter.binaryNumber(step.opcode.getCode(), left.value(), right.value());
                    }
                    case INC, DEC -> {
                        if (!(stack[sp - 1] instanceof JSNumber value)) {
                            return resume(frame, step.pc, sp, remaining);
                        }
                        stack[sp - 1] = JSNumber.of(value.value() + (step.opcode == Opcode.INC ? 1 : -1));
                    }
                    case IF_FALSE, IF_TRUE -> {
                        if (Interpreter.truthy(stack[sp - 1]) == (step.opcode == Opcode.IF_TRUE)) {
                            i = body.length;
                        }
                    }
                    case PUT_VAR_REF, PUT_VAR_REF_CHECK -> {
                        VarRef varRef = step.binding(frame);
                        if (varRef == null || step.opcode == Opcode.PUT_VAR_REF_CHECK
                                && varRef.get() == VirtualMachine.UNINITIALIZED_MARKER) {
                            return resume(frame, step.pc, sp, remaining);
                        }
                        varRef.set((JSValue) stack[sp - 1]);
                    }
                    case PUT_LOC, PUT_LOC_CHECK -> {
                        if (step.opcode == Opcode.PUT_LOC_CHECK
                                && locals[step.index] == VirtualMachine.UNINITIALIZED_MARKER) {
                            return resume(frame, step.pc, sp, remaining);
                        }
                        locals[step.index] = (JSValue) stack[sp - 1];
                    }
                    default -> throw new AssertionError(step.opcode);
                }
            }
            if (!(locals[loop.counter()] instanceof JSNumber current)) {
                return resume(frame, stepPc, base, remaining);
            }
            locals[loop.counter()] = JSNumber.of(current.value() + loop.increment());
            if (--remaining == 0) {
                return 0;
            }
        }
    }

    /**
     * Whether this interval runs in the interpreter alone, because no plan covers the loop or because one that failed
     * waits for its next attempt.
     *
     * @param caches
     *            the caches of the function with the loop
     */
    public boolean waits(FunctionCaches caches) {
        if (doubts.addFrom(values)) {
            decoded = false;
        }
        if (body != null || !decoded || caches.isClimbing() || doubts.awaitsNest()) {
            return false;
        }
        if (values != null) {
            if (values.skip == 0) {
                return false;
            }
            values.skip--;
        }
        doubts.observe(false);
        return true;
    }

    /** Plans make no assumption about the variables in {@code doubts}, which have stopped one before. */
    public static CallLoop decode(Bytecode code, int header, int jump, FunctionCaches caches, ValueLoop.Doubts doubts) {
        NumericLoopDecoder.Header loop = NumericLoopDecoder.decodeHeader(code, header, jump);
        if (loop == null) {
            return null;
        }
        int end = jump - OpcodeCodes.SIZE_U8;
        CallLoop calls = decodeCalls(code, loop, end, caches, doubts);
        return calls != null ? calls : new CallLoop(loop, null, 0, end, doubts);
    }

    /** Decode a body for the operand stack. Return null when an instruction needs ordinary dispatch. */
    private static CallLoop decodeCalls(Bytecode code, NumericLoopDecoder.Header loop, int end, FunctionCaches caches,
            ValueLoop.Doubts doubts) {
        int depth = 0;
        int space = 2;
        boolean called = false;
        ArrayList<Step> body = new ArrayList<>();
        for (int pc = loop.body(); pc < end;) {
            int start = pc;
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            pc += opcode.getSize();
            if (pc > end) {
                return null;
            }
            int top = depth;
            int index = 0;
            JSValue literal = null;
            GlobalVariableCache global = null;
            JSPropertyCache field = null;
            switch (opcode) {
                case PUT_VAR_REF, PUT_VAR_REF_CHECK -> {
                    index = code.readU16(start + 1);
                    depth--;
                }
                case GET_LOC, GET_LOC_CHECK, GET_VAR_REF, GET_VAR_REF_CHECK, PUT_LOC, PUT_LOC_CHECK -> {
                    index = code.readU16(start + 1);
                    if (index >= code.getLocalCount() && opcode != Opcode.GET_VAR_REF
                            && opcode != Opcode.GET_VAR_REF_CHECK) {
                        return null;
                    }
                    depth += opcode == Opcode.PUT_LOC || opcode == Opcode.PUT_LOC_CHECK ? -1 : 1;
                }
                case GET_VAR, GET_FIELD, GET_FIELD2 -> {
                    index = code.readI32(start + 1);
                    if (index < 0 || index >= code.getAtoms().length) {
                        return null;
                    }
                    if (opcode == Opcode.GET_VAR) {
                        global = caches.getGlobalVariableCache(index);
                        depth++;
                    } else {
                        field = caches.getFieldReadCache(index);
                        if (depth < 1) {
                            return null;
                        }
                        if (opcode == Opcode.GET_FIELD2) {
                            if (pc >= end || code.readOpcode(pc++) != OpcodeCodes.SWAP) {
                                return null;
                            }
                            depth++;
                        }
                    }
                }
                case PUSH_CONST, PUSH_I32, UNDEFINED, NULL, PUSH_TRUE, PUSH_FALSE -> {
                    if (opcode == Opcode.PUSH_CONST) {
                        index = code.readI32(start + 1);
                        if (index < 0 || index >= code.getConstants().length) {
                            return null;
                        }
                        literal = code.getConstants()[index];
                        if (!(literal instanceof JSNumber || literal instanceof JSString)) {
                            return null;
                        }
                    } else {
                        literal = switch (opcode) {
                            case PUSH_I32 -> JSNumber.of(code.readI32(start + 1));
                            case UNDEFINED -> JSUndefined.INSTANCE;
                            case NULL -> JSNull.INSTANCE;
                            default -> JSBoolean.valueOf(opcode == Opcode.PUSH_TRUE);
                        };
                    }
                    opcode = Opcode.PUSH_CONST;
                    depth++;
                }
                case CALL, CALL_METHOD, CALL_CONSTRUCTOR -> {
                    index = code.readU16(start + 1);
                    depth -= index + (opcode == Opcode.CALL_CONSTRUCTOR ? 0 : 1);
                    if (depth < 1) {
                        return null;
                    }
                    called = true;
                }
                case DROP -> {
                    if (--depth < 0) {
                        return null;
                    }
                    continue;
                }
                case IF_TRUE, IF_FALSE -> {
                    if (depth != 1 || pc + code.readI32(start + 1) != end) {
                        return null;
                    }
                    depth--;
                }
                case INC, DEC -> {
                    if (depth < 1) {
                        return null;
                    }
                }
                case GET_ARRAY_EL, ADD, SUB, MUL, AND, OR, XOR, SHL, SAR -> {
                    if (--depth < 1) {
                        return null;
                    }
                    // Fuse an immediate right operand. A coercion miss resumes at its original push.
                    Step previous = body.get(body.size() - 1);
                    if (opcode != Opcode.GET_ARRAY_EL && previous.opcode == Opcode.PUSH_CONST
                            && previous.literal instanceof JSNumber && previous.depth == depth) {
                        body.remove(body.size() - 1);
                        start = previous.pc;
                        top = previous.depth;
                        literal = previous.literal;
                    }
                }
                default -> {
                    return null;
                }
            }
            if (depth < 0) {
                return null;
            }
            space = Math.max(space, depth);
            body.add(new Step(start, top, opcode, index, literal, global, field));
        }
        return called && depth == 0 ? new CallLoop(loop, body.toArray(Step[]::new), space, end, doubts) : null;
    }

    private static int resume(StackFrame frame, int pc, int sp, int remaining) {
        frame.pc = pc;
        frame.virtualMachine.valueStack.stackTop = frame.sp = sp;
        return remaining;
    }

    /** Leave a loop to the interpreter up to the next jump, where the loop inside can go on in its plan. */
    private static int resumeEarly(StackFrame frame, int header, int base) {
        frame.refundJumps();
        return resume(frame, header, base, Interpreter.BACKWARD_JUMPS_PER_POLL - frame.pollAfter(1, 0));
    }

    private record Step(int pc, int depth, Opcode opcode, int index, JSValue literal, GlobalVariableCache global,
            JSPropertyCache field) {
        VarRef binding(StackFrame frame) {
            return !frame.hasDynamicVarBindings() && index < frame.varRefs.length ? frame.varRefs[index] : null;
        }

        void invoke(StackFrame frame) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            int slot = frame.sp - index - 2;
            if (opcode != Opcode.CALL_CONSTRUCTOR && frame.stack()[slot] instanceof JSBytecodeFunction function
                    && function.isDirectlyCallable(virtualMachine.context)) {
                JSValue result = CallOpcodes.callBytecode(frame, function, (JSValue) frame.stack()[slot + 1], index,
                        slot);
                frame.stack()[slot] = result;
                frame.sp = slot + 1;
                frame.pc += OpcodeCodes.SIZE_U16;
            } else {
                handler(frame);
            }
        }

        void handler(StackFrame frame) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            virtualMachine.checkExecutionInterruptForExecute();
            frame.opcodeRequestedReturn = false;
            try {
                if (opcode == Opcode.CALL || opcode == Opcode.CALL_METHOD) {
                    CallOpcodes.dispatchByArity(opcode, frame, index);
                } else {
                    opcode.getHandler().call(opcode, frame);
                }
            } catch (RuntimeException | StackOverflowError e) {
                virtualMachine.interpreter.captureHandlerException(frame, e);
            }
        }

        JSValue loadBinding(StackFrame frame) {
            if (global != null) {
                return frame.resolvesFreeNamesGlobally() && !frame.hasDynamicVarBindings()
                        ? global.get(frame.virtualMachine.context)
                        : null;
            }
            VarRef varRef = binding(frame);
            return varRef == null ? null : varRef.get();
        }
    }
}
