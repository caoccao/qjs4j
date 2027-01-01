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

import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.utils.DtoaConverter;
import com.caoccao.qjs4j.vm.loop.Addition;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.BitSet;

/**
 * Scalar replacement of temporary concatenations. One string operand proves that an addition cannot be arithmetic. Work
 * forwards to find such additions, then backwards to keep the strings whose characters someone can observe. Each
 * remaining result lives in an integer local until its last use in the iteration.
 */
final class StringLengths implements StepOperands {
    /** The first value that needs one more digit. Zero itself needs one. */
    private static final int[] THRESHOLDS = {0, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000, 100_000_000,
            1_000_000_000};
    private final BitSet lengths = new BitSet();

    private StringLengths(ValueLoop plan) {
        // Only a temporary with a single definition can change its representation.
        BitSet excluded = new BitSet();
        for (ValueLoop.Input input : plan.inputs) {
            excluded.set(input.register());
        }
        for (ValueLoop.Output output : plan.outputs) {
            excluded.set(output.register);
        }
        BitSet written = new BitSet();
        for (ValueLoop.Step step : plan.steps) {
            if (LoopCompiler.writesValue(step)) {
                if (written.get(step.output())) {
                    excluded.set(step.output());
                }
                written.set(step.output());
            }
        }
        for (ValueLoop.Step step : plan.steps) {
            if (step.intrinsic() instanceof Addition && step.toValue() && !step.toNumber()
                    && !excluded.get(step.output())
                    && (isString(plan, step.left()) || !step.unboxed() && isString(plan, step.right()))) {
                lengths.set(step.output());
            }
        }
        // Without inner loops all uses of a temporary follow its definition, even across a branch.
        for (int i = plan.steps.length - 1; i >= 0; i--) {
            ValueLoop.Step step = plan.steps[i];
            if (step.intrinsic() instanceof Addition && lengths.get(step.output())
                    || step.opcode() == ValueLoop.LENGTH && step.toNumber() && !step.toValue()) {
                continue;
            }
            StepOperands.visit(plan, step, this);
        }
    }

    private boolean isString(ValueLoop plan, int register) {
        return lengths.get(register) || plan.literals[register] instanceof JSString;
    }

    @Override
    public void readNumber(int register) {
        // Numbers have their own locals.
    }

    @Override
    public void readValue(int register) {
        lengths.clear(register);
    }

    /** The bit length gives either the decimal digit count or one less. Zero has one digit as well. */
    private static int digits(int magnitude) {
        // floor(bits * log10(2)) for every bit length from 0 to 31.
        int digits = (32 - Integer.numberOfLeadingZeros(magnitude)) * 1233 >>> 12;
        return magnitude < THRESHOLDS[digits] ? digits : digits + 1;
    }

    static int integer(int value) {
        if (value >= 0) {
            return digits(value);
        }
        return value == Integer.MIN_VALUE ? 11 : 1 + digits(-value);
    }

    static int number(double value) {
        int whole = (int) value;
        return whole == value ? integer(whole) : DtoaConverter.convert(value).length();
    }

    static BitSet select(ValueLoop plan) {
        for (ValueLoop.Step step : plan.steps) {
            if (step.intrinsic() instanceof Addition) {
                return new StringLengths(plan).lengths;
            }
        }
        return null;
    }

    /** Use the same primitive conversions as addition. An unsupported operand fails the sum's length guard. */
    static int value(JSValue value) {
        if (value instanceof JSNumber number) {
            return number(number.value());
        }
        return StringRun.size(value instanceof JSString ? value : JSString.tryConcat(JSString.EMPTY, value));
    }
}
