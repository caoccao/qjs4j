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

import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoopDecoder;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

/**
 * Takes a hot loop from its {@link NumericLoop} to generated code. A numeric plan is ready at once and knows a few
 * forms of loops well, but it reads its operations from a list in every iteration. A register plan of the same loop
 * costs more to make, and has JVM bytecode of its own. So a loop begins with the first and moves on when it has done
 * enough work, as V8 moves a function from one compiler to the next.
 * <p>
 * The numeric plan stays. It runs what the generated code leaves over: most of each batch until HotSpot has compiled
 * that code, the iterations after a guard that fails, and the whole loop if no register plan covers it.
 */
final class LoopPromotion {
    /**
     * How often a numeric plan does the work after which another plan gets generated code. It takes less time for the
     * same work, so generated code has to run longer until it has paid for itself.
     */
    private static final int HEAD_START = 4;
    /** The intervals after which it is worth trying another register plan. The numeric one does well meanwhile. */
    private static final int PATIENCE = 1024;

    /** Whether {@link #values} is up to date. */
    private boolean decoded;
    private final ValueLoop.Doubts doubts = new ValueLoop.Doubts(PATIENCE);
    /** The last jump back to the header. */
    private final int end;
    private final int header;
    /** The test and the step of a counted loop, or null for a {@code for...of} loop. */
    private final NumericLoopDecoder.Header loop;
    /** What the previous batch completed. A loop can end right where a batch does. */
    private int previous;
    /** The register plan, or null as long as there is none. */
    ValueLoop values;
    /** The operations that the numeric plan has run so far. */
    private long work;

    private LoopPromotion(NumericLoopDecoder.Header loop, int header, int end) {
        this.loop = loop;
        this.header = header;
        this.end = end;
    }

    private ValueLoop decode(StackFrame frame, int sp) {
        return loop == null
                ? NumericLoop.Iteration.decodeSingle(frame, sp, header, end, doubts)
                : ValueLoopDecoder.decode(frame, loop, end - OpcodeCodes.SIZE_U8, doubts);
    }

    /**
     * Execute at least one iteration like {@link NumericLoop#execute}. The generated code runs up to four poll
     * intervals at a time, because everything around a short loop costs as much as many of its iterations.
     */
    int execute(NumericLoop plan, StackFrame frame, int sp) {
        if (work / HEAD_START < frame.virtualMachine.loopCompilationThreshold) {
            int count = plan.executeNumbers(frame, sp);
            if (count > 0) {
                work += (long) count * (plan.operations.length + 1);
            }
            return count;
        }
        frame.refundJumps();
        if (loop == null && !NumericLoop.Iteration.appliesTo(frame, sp, false)) {
            previous = 0;
            return plan.executeNumbers(frame, sp);
        }
        ValueLoop values = this.values;
        if (!decoded || doubts.addFrom(values)) {
            values = decode(frame, sp);
            this.values = values;
            decoded = true;
        }
        if (values == null) {
            previous = 0;
            doubts.observe(false);
            return plan.executeNumbers(frame, sp);
        }
        int limit = values.limitBatch(ValueLoop.MAX_BATCH);
        values.pollEarly(frame.virtualMachine, limit);
        boolean waits = values.skip > 0;
        int count = values.executeCompiled(frame, sp, limit);
        doubts.observe(!waits && values.skip == 0);
        int recent = previous + count;
        previous = count;
        if (count >= Interpreter.BACKWARD_JUMPS_PER_POLL) {
            return chargeRest(frame, count);
        }
        if (values.isFinished()) {
            // An outer loop is likely to start this one again, right after a jump of its own.
            return recent >= ValueLoop.MIN_PROGRESS ? frame.pollAfter(2, count) : count;
        }
        int rest = plan.executeNumbers(frame, sp);
        if (rest < 0) {
            return count == 0 ? rest : values.returnsSoon() ? frame.pollAfter(1, count) : count;
        }
        int completed = count + rest;
        return completed > Interpreter.BACKWARD_JUMPS_PER_POLL ? chargeRest(frame, completed) : completed;
    }

    /** Whether the register plan has completed iterations of the last batch. */
    boolean hasRun() {
        return previous > 0;
    }

    /**
     * End an interval that has been longer than one of the interpreter. Charge the jumps that it does not know about.
     */
    private static int chargeRest(StackFrame frame, int completed) {
        frame.virtualMachine.interruptCounter -= completed - Interpreter.BACKWARD_JUMPS_PER_POLL;
        return Interpreter.BACKWARD_JUMPS_PER_POLL;
    }

    /** What promotes the loop that a jump leads back to, or null for a form that only the numeric plan knows. */
    static LoopPromotion of(Bytecode code, int header, int jump) {
        if (code.readOpcode(header) == OpcodeCodes.FOR_OF_NEXT) {
            return new LoopPromotion(null, header, NumericLoopDecoder.findLastJump(code, header, jump));
        }
        NumericLoopDecoder.Header loop = NumericLoopDecoder.decodeHeader(code, header, jump);
        return loop == null ? null : new LoopPromotion(loop, header, jump);
    }
}
