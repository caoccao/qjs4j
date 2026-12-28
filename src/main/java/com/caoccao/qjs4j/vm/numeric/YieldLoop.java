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
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.YieldResult;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

/**
 * One suspension available to a numeric for-of consumer. Only the instruction layout belongs to the function cache. The
 * counter, limit and yielded local can all be changed through closures between resumptions.
 */
public final class YieldLoop {
    private final Plan plan;
    private final JSGeneratorState state;

    private YieldLoop(Plan plan, JSGeneratorState state) {
        this.plan = plan;
        this.state = state;
    }

    /**
     * Stack: iterator next close -> iterator next close. Each successful test reaches the same yield with an empty
     * generator stack. Commit both frames at the last such yield, before a poll or arbitrary generator exit code.
     */
    int consume(NumericLoop.ForOf loop, StackFrame caller, int sp) {
        VirtualMachine virtualMachine = caller.virtualMachine;
        int cost = plan.charge + loop.handlerCost;
        if (virtualMachine.interruptCounter <= (long) cost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
            return 0;
        }
        StackFrame frame = state.getSuspendedFrame();
        JSValue[] locals = frame.locals;
        if (!(locals[plan.counter] instanceof JSNumber counter) || !(locals[plan.source] instanceof JSNumber source)
                || plan.bound >= 0 && !(locals[plan.bound] instanceof JSNumber)) {
            return -1;
        }
        double[] registers = loop.initial.clone();
        for (int input : loop.inputs) {
            if (!(caller.locals[input] instanceof JSNumber number)) {
                return -1;
            }
            registers[input] = number.value();
        }
        double index = counter.value();
        double limit = plan.bound < 0 ? plan.literal : ((JSNumber) locals[plan.bound]).value();
        int count = 0;
        while (count < Interpreter.BACKWARD_JUMPS_PER_POLL) {
            double next = index + plan.increment;
            if (!plan.continues(next, limit)) {
                break;
            }
            index = next;
            registers[loop.element] = plan.source == plan.counter ? index : source.value();
            registers[loop.destination] = loop.evaluateResult(registers, 0);
            count++;
        }
        if (count != 0) {
            JSValue last = plan.suspend(virtualMachine, frame, sp, index);
            state.setLastYieldValue(last);
            caller.locals[loop.element] = last;
            caller.locals[loop.destination] = JSNumber.of(registers[loop.destination]);
            virtualMachine.interruptCounter -= count * cost;
        }
        return count;
    }

    /** Only an ordinary synchronous yield can drop the next input and resume without running user code. */
    public static YieldLoop prepare(JSGeneratorState state) {
        if (!state.hasSuspendedExecutionState() || state.hasPendingResumeRecord() || state.isAwaitSuspended()
                || state.getLastYieldType() != YieldResult.Type.YIELD || state.getSuspendedStackValues().length != 0
                || state.getFunction().isAsync()) {
            return null;
        }
        Plan plan = state.getSuspendedFrame().caches.getYieldLoop(state.getSuspendedProgramCounter());
        return plan == null ? null : new YieldLoop(plan, state);
    }

    public record Plan(int resume, int counter, int increment, int bound, int literal, int comparison,
            boolean fallThrough, int source, int charge) {
        private boolean continues(double next, double limit) {
            return Interpreter.compare(comparison, next, bound == counter ? next : limit) == fallThrough;
        }

        public JSValue step(VirtualMachine virtualMachine, StackFrame frame, int base) {
            JSValue[] locals = frame.locals;
            if (!(locals[counter] instanceof JSNumber value) || locals[source] == null
                    || bound >= 0 && !(locals[bound] instanceof JSNumber)) {
                return null;
            }
            double next = value.value() + increment;
            double limit = bound < 0 ? literal : ((JSNumber) locals[bound]).value();
            if (!continues(next, limit)) {
                return null;
            }
            virtualMachine.interruptCounter -= charge;
            return suspend(virtualMachine, frame, base, next);
        }

        private JSValue suspend(VirtualMachine virtualMachine, StackFrame frame, int base, double index) {
            frame.locals[counter] = Interpreter.number(index);
            // A different caller can resume the same generator. Keep the saved frame relative to that caller, which a
            // suspended frame does not keep.
            frame.activate(virtualMachine, null, base, base, virtualMachine.context.isStrictMode());
            frame.pc = resume;
            frame.sp = base;
            frame.opcodeRequestedReturn = true;
            frame.returnValue = frame.locals[source];
            return frame.returnValue;
        }

        /** DROP, INC_LOC or DEC_LOC, GOTO test. The numeric test must fall through to GET_LOC and the same YIELD. */
        public static Plan decode(Bytecode code, int resume) {
            int load = resume - 1 - OpcodeCodes.SIZE_U16;
            if (resume < 1 + OpcodeCodes.SIZE_U16 || resume >= code.getLength()
                    || code.readOpcode(load) != OpcodeCodes.GET_LOC || code.readOpcode(resume) != OpcodeCodes.DROP
                    || code.readOpcode(resume - 1) != Opcode.YIELD.getCode()) {
                return null;
            }
            int jump = resume + 1 + OpcodeCodes.SIZE_U8;
            if (jump > code.getLength() - OpcodeCodes.SIZE_I32 || code.readOpcode(jump) != OpcodeCodes.GOTO) {
                return null;
            }
            int step = code.readOpcode(resume + 1);
            if (step != OpcodeCodes.INC_LOC && step != OpcodeCodes.DEC_LOC) {
                return null;
            }
            return decodeTest(code, resume, load, jump, step == OpcodeCodes.INC_LOC ? 1 : -1);
        }

        /** Validate the back edge only after the cheap checks for ordinary yields. */
        private static Plan decodeTest(Bytecode code, int resume, int load, int jump, int increment) {
            int counter = code.readU8(resume + 2);
            int source = code.readU16(load + 1);
            int test = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
            int compare = load - OpcodeCodes.SIZE_I32 - 1;
            if (counter >= code.getLocalCount() || source >= code.getLocalCount() || test < 0
                    || test > compare - 2 * OpcodeCodes.SIZE_U16 || code.readOpcode(test) != OpcodeCodes.GET_LOC
                    || code.readU16(test + 1) != counter) {
                return null;
            }
            int right = test + OpcodeCodes.SIZE_U16;
            int bound = -1;
            int literal = 0;
            if (code.readOpcode(right) == OpcodeCodes.GET_LOC && right == compare - OpcodeCodes.SIZE_U16) {
                bound = code.readU16(right + 1);
                if (bound >= code.getLocalCount()) {
                    return null;
                }
            } else if (code.readOpcode(right) == OpcodeCodes.PUSH_I32 && right == compare - OpcodeCodes.SIZE_I32) {
                literal = code.readI32(right + 1);
            } else {
                return null;
            }
            int opcode = code.readOpcode(compare);
            int branch = code.readOpcode(compare + 1);
            if (opcode < OpcodeCodes.LT || opcode > OpcodeCodes.GTE
                    || (branch != OpcodeCodes.IF_FALSE && branch != OpcodeCodes.IF_TRUE)) {
                return null;
            }
            // Entry and YIELD each poll. One back edge per activation cannot reach the back-edge poll.
            int charge = 2 + (code.getLength() - resume) / Interpreter.CODE_BYTES_PER_COUNT;
            return new Plan(resume, counter, increment, bound, literal, opcode, branch == OpcodeCodes.IF_FALSE, source,
                    charge);
        }
    }
}
