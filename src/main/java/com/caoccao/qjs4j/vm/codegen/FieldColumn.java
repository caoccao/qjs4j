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
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.loop.BranchingValueLoop;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

/**
 * Promote a numeric field across a dense array of objects. The generated loop can use the element index to address a
 * double directly. Only the last value of each changed field needs a box, even on an early exit. One bit per element
 * records which stores have committed. All references stay local to the batch.
 */
record FieldColumn(int array, int size, JSPropertyKey key, int slot, boolean reads) {
    void flush(JSValue source, double[] numbers, int dirty) {
        while (dirty != 0) {
            int i = Integer.numberOfTrailingZeros(dirty);
            GeneralValueLoop.replace(JSArray.getReference(source, i), slot, JSNumber.of(numbers[i]));
            dirty &= dirty - 1;
        }
    }

    /** Recheck the whole column before the first store. Two indices must never name the same field. */
    double[] load(JSValue source, JSObject global) {
        if (!(source instanceof JSArray objects) || objects.getLength() != size) {
            return null;
        }
        double[] numbers = new double[size];
        for (int i = 0; i < size; i++) {
            if (!(JSArray.getReference(objects, i) instanceof JSObject object) || object == global
                    || PROPERTY_LAYOUT.findWritable(object, key.getValue()) != slot) {
                return null;
            }
            for (int j = 0; j < i; j++) {
                if (JSArray.getReference(objects, j) == object) {
                    return null;
                }
            }
            if (reads) {
                if (!(PROPERTY_LAYOUT.read(object, slot) instanceof JSNumber number)) {
                    return null;
                }
                numbers[i] = number.value();
            }
        }
        return numbers;
    }

    /**
     * Find a single store through a variable index. Its element must dominate the store and any reads of the field.
     * Exclude every other reference operation, since it could expose an intermediate value through an alias.
     */
    static FieldColumn select(ValueLoop plan, LoopCompiler.Flow flow, JSValue[] samples, JSObject global) {
        if (plan.getClass() != GeneralValueLoop.class || plan.loop == null) {
            return null;
        }
        ValueLoop.Step element = null;
        JSPropertyKey storeKey = null;
        JSPropertyKey readKey = null;
        for (int i = 0; i < plan.steps.length; i++) {
            ValueLoop.Step step = plan.steps[i];
            if (element != null && flow.labels[i] != null && storeKey == null) {
                // A jump could have skipped the check of the index.
                return null;
            }
            switch (step.opcode()) {
                case ValueLoop.ELEMENT -> {
                    if (element != null || !step.toValue() || step.toNumber() || step.left() == step.output()) {
                        return null;
                    }
                    element = step;
                }
                case ValueLoop.FIELD, GeneralValueLoop.PUT_VALUE -> {
                    if (element == null || storeKey != null || step.left() != element.output() || step.field() == null
                            || step.intrinsic() != null || readKey != null && !readKey.equals(step.field().getKey())) {
                        return null;
                    }
                    if (step.opcode() == ValueLoop.FIELD) {
                        if (!step.toNumber() || step.toValue()) {
                            return null;
                        }
                        readKey = step.field().getKey();
                    } else {
                        if (!step.unboxed() || !flow.isReached(i) || i + 1 == plan.steps.length || !flow.isAlone(i)) {
                            return null;
                        }
                        storeKey = step.field().getKey();
                    }
                }
                case ValueLoop.ADD, ValueLoop.AND, ValueLoop.DIV, ValueLoop.INT32, ValueLoop.MOD, ValueLoop.MUL,
                        ValueLoop.OR, ValueLoop.SAR, ValueLoop.SHL, ValueLoop.SHR, ValueLoop.SUB, ValueLoop.XOR,
                        BranchingValueLoop.EQUAL, BranchingValueLoop.EXIT, BranchingValueLoop.JUMP,
                        BranchingValueLoop.LESS, BranchingValueLoop.LESS_EQUAL, BranchingValueLoop.MOVE,
                        BranchingValueLoop.NONZERO, GeneralValueLoop.COMMIT -> {
                    // These steps only use numbers or control the flow.
                }
                default -> {
                    return null;
                }
            }
        }
        if (storeKey == null || !storeKey.isString() || storeKey.toArrayIndex() >= 0
                || JSPropertyKey.LENGTH.equals(storeKey) || !(samples[element.left()] instanceof JSArray objects)
                || objects.getLength() > Integer.SIZE
                || !(JSArray.getReference(objects, 0) instanceof JSObject first)) {
            return null;
        }
        for (ValueLoop.Output output : plan.outputs) {
            if (output.register == element.output()) {
                return null;
            }
        }
        int slot = PROPERTY_LAYOUT.findWritable(first, storeKey.getValue());
        if (slot < 0) {
            return null;
        }
        FieldColumn column = new FieldColumn(element.left(), (int) objects.getLength(), storeKey, slot,
                readKey != null);
        return column.load(objects, global) == null ? null : column;
    }
}
