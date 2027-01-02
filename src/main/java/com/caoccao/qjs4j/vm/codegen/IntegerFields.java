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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.vm.loop.BranchingValueLoop;
import com.caoccao.qjs4j.vm.loop.FunctionCheck;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * Read the integer fields of a small array of objects once per batch. A straight-line loop that only reads data
 * properties and does arithmetic can reuse them even if several indices name the same object. The checks of inlined
 * methods move with the reads. Only the index check and primitive array loads remain in the loop.
 */
record IntegerFields(int array, int size, List<JSPropertyCache> fields, List<Guard> guards) {
    /** Bound the work on entry even when a batch ends after a few iterations. */
    private static final int MAX_READS = 64;

    /**
     * Read through the caches only. A hole, an accessor or a change to an inlined method leaves the batch unstarted.
     */
    int[] load(JSValue source, JSContext context) {
        if (!(source instanceof JSArray objects) || objects.getLength() != size) {
            return null;
        }
        int[] values = new int[size * fields.size()];
        for (int i = 0; i < size; i++) {
            if (!(JSArray.getReference(objects, i) instanceof JSObject object)) {
                return null;
            }
            for (int j = 0; j < guards.size(); j++) {
                Guard guard = guards.get(j);
                JSValue function = guard.field.get(context, object);
                if (function == null || guard.check.evaluate(context, function, 0, JSUndefined.INSTANCE,
                        JSUndefined.INSTANCE) == null) {
                    return null;
                }
            }
            for (int j = 0; j < fields.size(); j++) {
                if (!(fields.get(j).get(context, object) instanceof JSNumber number)
                        || !ValueLoop.isInt32(number.value())) {
                    return null;
                }
                values[j * size + i] = (int) number.value();
            }
        }
        return values;
    }

    int offset(ValueLoop.Step step) {
        return fields.indexOf(step.field()) * size;
    }

    static IntegerFields select(ValueLoop plan, JSValue[] samples, JSContext context) {
        if ((plan.getClass() != ValueLoop.class && plan.getClass() != BranchingValueLoop.class)
                || plan.moves.length != 0 || plan.loop == null) {
            return null;
        }
        int start = 0;
        while (start < plan.steps.length && plan.steps[start].opcode() != ValueLoop.ELEMENT) {
            start++;
        }
        if (start == plan.steps.length) {
            return null;
        }
        ValueLoop.Step element = plan.steps[start];
        if (!element.toValue() || element.toNumber() || element.left() == element.output()
                || !(samples[element.left()] instanceof JSArray objects) || objects.getLength() == 0
                || objects.getLength() > MAX_READS) {
            return null;
        }
        BitSet excluded = StepOperands.nonTemporaries(plan);
        if (excluded.get(element.output())) {
            return null;
        }
        List<JSPropertyCache> fields = new ArrayList<>();
        List<Guard> guards = new ArrayList<>();
        for (int i = 0; i < plan.steps.length; i++) {
            ValueLoop.Step step = plan.steps[i];
            switch (step.opcode()) {
                case ValueLoop.ELEMENT -> {
                    if (i != start) {
                        return null;
                    }
                }
                case ValueLoop.FIELD -> {
                    if (i < start || step.left() != element.output() || step.field() == null) {
                        return null;
                    }
                    if (step.toNumber() && !step.toValue()) {
                        if (!fields.contains(step.field())) {
                            fields.add(step.field());
                        }
                        continue;
                    }
                    // A method reference may only feed the check of the inlined call.
                    if (!step.toValue() || step.toNumber() || excluded.get(step.output())
                            || step.output() == element.left() || i + 1 == plan.steps.length) {
                        return null;
                    }
                    ValueLoop.Step next = plan.steps[++i];
                    if (next.opcode() != ValueLoop.CALL || next.left() != step.output()
                            || !(next.intrinsic() instanceof FunctionCheck check) || next.toValue()
                            || next.toNumber()) {
                        return null;
                    }
                    guards.add(new Guard(step.field(), check));
                }
                case ValueLoop.CALL -> {
                    // Destructuring checks the object that load has already checked.
                    if (i < start || !step.checksObject() || step.left() != element.output() || step.toNumber()
                            || step.toValue()) {
                        return null;
                    }
                }
                case ValueLoop.ADD, ValueLoop.AND, ValueLoop.DIV, ValueLoop.INT32, ValueLoop.MOD, ValueLoop.MUL,
                        ValueLoop.OR, ValueLoop.SAR, ValueLoop.SHL, ValueLoop.SHR, ValueLoop.SUB, ValueLoop.XOR -> {
                    // No reference operands or effects.
                }
                default -> {
                    return null;
                }
            }
        }
        if (fields.isEmpty() || objects.getLength() * (fields.size() + guards.size()) > MAX_READS) {
            return null;
        }
        IntegerFields reads = new IntegerFields(element.left(), (int) objects.getLength(), fields, guards);
        return reads.load(objects, context) == null ? null : reads;
    }

    private record Guard(JSPropertyCache field, FunctionCheck check) {
    }
}
