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
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;

/**
 * A decoded, side-effect-free expression followed by a local store and a back edge. The first registers are locals.
 * Constants and intermediate results have their own registers, so a load is just an operand index. Only the decoder
 * writes the plan. Working registers belong to the current invocation.
 */
abstract sealed class NumericLoop {
    final int destination;
    final int handlerCost;
    final double[] initial;
    final int[] inputs;
    final Binary[] operations;
    final Result result;
    final int stackSpace;

    private NumericLoop(int destination, Result result, int stackSpace, int handlerCost, int[] inputs, double[] initial,
            Binary[] operations) {
        this.destination = destination;
        this.result = result;
        this.stackSpace = stackSpace;
        this.handlerCost = handlerCost;
        this.inputs = inputs;
        this.initial = initial;
        this.operations = operations;
    }

    final void evaluate(double[] registers, int start, int end) {
        for (int i = start; i < end; i++) {
            Binary operation = operations[i];
            registers[operation.output] = operation.apply(registers[operation.left], registers[operation.right]);
        }
    }

    /**
     * Execute at most one poll interval. Return the number of completed iterations, or -1 on a failed guard before any
     * visible change. The interpreter resumes at the loop header with the corresponding interrupt budget.
     */
    final int execute(StackFrame frame, int sp) {
        if (frame.stack().length - sp < stackSpace
                || frame.virtualMachine.interruptCounter <= handlerCost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
            return 0;
        }
        return executeBatch(frame, sp);
    }

    abstract int executeBatch(StackFrame frame, int sp);

    /** A negative operand names a capture. Resolve it in this closure, never in the shared template. */
    private static JSValue receiver(StackFrame frame, int source) {
        if (source >= 0) {
            return frame.locals[source];
        }
        int capture = ~source;
        if (frame.hasDynamicVarBindings() || capture >= frame.varRefs.length || frame.varRefs[capture] == null) {
            return null;
        }
        return frame.varRefs[capture].get();
    }

    record Binary(int opcode, int left, int right, int output) {
        static void execute(Binary[] operations, double[] registers) {
            for (Binary operation : operations) {
                registers[operation.output] = operation.apply(registers[operation.left], registers[operation.right]);
            }
        }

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

    /** A miss on a speculative indexed read discards the private registers for the entire batch. */
    static final class Counted extends NumericLoop {
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private final IndexedRead read;

        Counted(int counter, int limit, int comparison, int increment, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, IndexedRead read) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.read = read;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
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
                registers[destination] = result.value(registers);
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
    }

    /**
     * The record keeps the next method captured by GetIterator. Only the intrinsic array values step can consume a
     * dense number directly. Once consumed, the decoded arithmetic cannot fail, so a later miss commits the completed
     * prefix and leaves the first unconsumed element for the handler.
     */
    static final class ForOf extends NumericLoop {
        private final int element;

        ForOf(int element, int destination, Result result, int stackSpace, int handlerCost, int[] inputs,
                double[] initial, Binary[] operations) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.element = element;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            JSStackValue[] stack = frame.stack();
            if (sp < frame.frameStackBase + 3 || stack[sp - 1] != JSCatchOffset.ITERATOR_CLOSE_MARKER
                    || !(stack[sp - 3] instanceof JSIterator iterator) || !(stack[sp - 2] instanceof JSValue next)
                    || !frame.virtualMachine.context.isIteratorNextIntrinsicFor(next, iterator)) {
                return -1;
            }
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber)) {
                    return -1;
                }
            }
            JSStackValue first = iterator.tryStepDenseNumber();
            if (!(first instanceof JSNumber number)) {
                // Back off on a failed guard. Normal completion at a poll boundary keeps the plan warm.
                return first == IteratorOpcodes.ITERATOR_DONE ? 0 : -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                registers[input] = ((JSNumber) frame.locals[input]).value();
            }
            int count = 0;
            while (true) {
                registers[element] = number.value();
                evaluate(registers, 0, operations.length);
                registers[destination] = result.value(registers);
                if (++count == Interpreter.BACKWARD_JUMPS_PER_POLL
                        || !(iterator.tryStepDenseNumber() instanceof JSNumber following)) {
                    break;
                }
                number = following;
            }
            frame.locals[element] = number;
            frame.locals[destination] = JSNumber.of(registers[destination]);
            frame.virtualMachine.interruptCounter -= count * handlerCost;
            return count;
        }
    }

    /** A local or captured array, optionally followed by a cached field read or a group of named bindings. */
    record IndexedRead(int position, int source, int index, int output, int atom, int bindingPc, int[] targets) {
        JSArray array(StackFrame frame) {
            JSValue value = receiver(frame, source);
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

    /** A trailing bitwise OR with zero converts the stored value without a separate operation or temporary. */
    record Result(int register, boolean truncate) {
        double value(double[] registers) {
            double number = registers[register];
            return truncate ? Interpreter.int32(number) : number;
        }
    }

    /**
     * A primitive string and its cached data property cannot change between calls in straight-line numeric code.
     * Resolve both on every batch so neither the receiver nor the intrinsic is retained in the plan.
     */
    static final class StringIndex extends NumericLoop {
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private final StringRead read;

        StringIndex(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations, StringRead read) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.read = read;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine vm = frame.virtualMachine;
            JSPropertyCache field = frame.caches.findFieldReadCache(read.atom);
            if (field == null || !(receiver(frame, read.source) instanceof JSString string)
                    || !(field.get(vm.context, string) instanceof JSNativeFunction function)
                    || !function.isCharCodeAt(vm.context)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            String text = null;
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    evaluate(registers, 0, read.position);
                    // The native entry checks the deadline and host interrupt on every call.
                    vm.checkExecutionInterrupt();
                    if (text == null) {
                        text = string.value();
                    }
                    // Truncate toward zero, map NaN to zero and leave saturated indices out of range.
                    int index = (int) registers[read.index];
                    registers[read.output] = index >= 0 && index < text.length() ? text.charAt(index) : Double.NaN;
                    evaluate(registers, read.position, operations.length);
                    registers[destination] = result.value(registers);
                    registers[counter] += increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                // The current iteration has dispatched the call but has not reached the local store.
                vm.interruptCounter -= read.callCost;
                throw e;
            } finally {
                // An interrupt can leave the completed prefix visible through escaped local bindings.
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    frame.locals[counter] = JSNumber.of(registers[counter]);
                    vm.interruptCounter -= count * handlerCost;
                }
            }
            return count;
        }
    }

    record StringRead(int position, int source, int atom, int index, int output, int callCost) {
    }
}
