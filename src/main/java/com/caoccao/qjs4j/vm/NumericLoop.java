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
import com.caoccao.qjs4j.core.property.JSPropertyCache;

/**
 * A decoded, side-effect-free expression followed by a local store and a counted back edge. The first registers are
 * locals. Constants and intermediate results have their own registers, so a load is just an operand index. Only the
 * decoder writes the plan. Working registers belong to the current invocation.
 */
final class NumericLoop {
    private final int comparison;
    private final int counter;
    private final int destination;
    private final int handlerCost;
    private final int increment;
    private final double[] initial;
    private final int[] inputs;
    private final int limit;
    private final Binary[] operations;
    private final IndexedRead read;
    private final int result;
    private final int stackSpace;

    NumericLoop(int counter, int limit, int comparison, int increment, int destination, int result, int stackSpace,
            int handlerCost, int[] inputs, double[] initial, Binary[] operations, IndexedRead read) {
        this.counter = counter;
        this.limit = limit;
        this.comparison = comparison;
        this.increment = increment;
        this.destination = destination;
        this.result = result;
        this.stackSpace = stackSpace;
        this.handlerCost = handlerCost;
        this.inputs = inputs;
        this.initial = initial;
        this.operations = operations;
        this.read = read;
    }

    private void evaluate(double[] registers, int start, int end) {
        for (int i = start; i < end; i++) {
            Binary operation = operations[i];
            registers[operation.output] = operation.apply(registers[operation.left], registers[operation.right]);
        }
    }

    /**
     * Execute at most one poll interval. No speculative read can run script. On a miss discard the private registers
     * and restart this interval at its original header, with its original interrupt budget.
     */
    int execute(StackFrame frame, int space) {
        if (space < stackSpace
                || frame.virtualMachine.interruptCounter <= handlerCost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
            return 0;
        }
        JSArray array = read == null ? null : read.array(frame);
        if (read != null && array == null) {
            return -1;
        }
        double[] registers = initial.clone();
        for (int input : inputs) {
            if (!(frame.locals[input] instanceof JSNumber number)) {
                return -1;
            }
            registers[input] = number.value();
        }
        // The template may have been decoded before any object reached the property caches. Link them at
        // execution time so that a later activation can specialize after a primitive or an empty array.
        JSPropertyCache field = null;
        JSPropertyCache.Bindings bindings = null;
        if (read != null && read.atom >= 0) {
            field = frame.caches.findFieldReadCache(read.atom);
            if (field == null) {
                return -1;
            }
        }
        if (read != null && read.bindingPc >= 0) {
            bindings = frame.caches.findObjectBindings(read.bindingPc);
            if (bindings == null) {
                return -1;
            }
        }
        JSValue[] values = bindings == null ? null : new JSValue[frame.locals.length];
        int count = 0;
        while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                && Interpreter.compare(comparison, registers[counter], registers[limit])) {
            int start = 0;
            if (read != null) {
                evaluate(registers, 0, read.position);
                if (!read.load(frame.virtualMachine.context, array, registers, field, bindings, values)) {
                    return -1;
                }
                start = read.position;
            }
            evaluate(registers, start, operations.length);
            registers[destination] = registers[result];
            registers[counter] += increment;
            count++;
        }
        if (count != 0) {
            if (bindings != null) {
                for (int local : read.targets) {
                    frame.detachLocalVarRef(local);
                    frame.locals[local] = values[local];
                }
            }
            frame.locals[destination] = JSNumber.of(registers[destination]);
            frame.locals[counter] = JSNumber.of(registers[counter]);
            frame.virtualMachine.interruptCounter -= count * handlerCost;
        }
        return count;
    }

    record Binary(int opcode, int left, int right, int output) {
        double apply(double x, double y) {
            return switch (opcode) {
                case OpcodeCodes.ADD -> x + y;
                case OpcodeCodes.SUB -> x - y;
                case OpcodeCodes.MUL -> x * y;
                case OpcodeCodes.AND -> Interpreter.int32(x) & Interpreter.int32(y);
                case OpcodeCodes.OR -> Interpreter.int32(x) | Interpreter.int32(y);
                case OpcodeCodes.XOR -> Interpreter.int32(x) ^ Interpreter.int32(y);
                case OpcodeCodes.SHL -> Interpreter.int32(x) << Interpreter.int32(y);
                case OpcodeCodes.SAR -> Interpreter.int32(x) >> Interpreter.int32(y);
                default -> throw new AssertionError(opcode);
            };
        }
    }

    /** A local or captured array, optionally followed by a cached field read or a group of named bindings. */
    record IndexedRead(int position, int source, int index, int output, int atom, int bindingPc, int[] targets) {
        JSArray array(StackFrame frame) {
            JSValue value;
            if (source < 0) {
                int capture = ~source;
                if (frame.hasDynamicVarBindings() || capture >= frame.varRefs.length
                        || frame.varRefs[capture] == null) {
                    return null;
                }
                value = frame.varRefs[capture].get();
            } else {
                value = frame.locals[source];
            }
            return value instanceof JSArray array ? array : null;
        }

        boolean load(JSContext context, JSArray array, double[] registers, JSPropertyCache field,
                JSPropertyCache.Bindings bindings, JSValue[] values) {
            double key = registers[index];
            int i = (int) key;
            if (i < 0 || i != key) {
                return false;
            }
            JSValue value = array.getDenseElement(i);
            if (value == null) {
                return false;
            }
            if (bindings != null) {
                if (!(value instanceof JSObject object)
                        || bindings.initialize(context, object, values) != targets.length) {
                    return false;
                }
                for (int target : targets) {
                    if (!(values[target] instanceof JSNumber number)) {
                        return false;
                    }
                    registers[target] = number.value();
                }
                return true;
            }
            if (field != null) {
                value = field.get(context, value);
            }
            if (!(value instanceof JSNumber number)) {
                return false;
            }
            registers[output] = number.value();
            return true;
        }
    }
}
