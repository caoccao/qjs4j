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

/**
 * A numeric array callback with no observable effects. Closures share only the decoded expression. The caller owns the
 * working registers for one traversal, including when a getter or a coercion re-enters the same callback.
 */
public final class NumericCallback {
    /** Collect one interpreter loop interval of inputs before executing the decoded callback. */
    public static final int WARMUP_COUNT = Interpreter.BACKWARD_JUMPS_PER_POLL;
    private final JSBytecodeFunction function;
    private final Plan plan;
    private final double[] registers;
    private final JSValue thisArg;
    private final VirtualMachine vm;

    private NumericCallback(VirtualMachine vm, JSBytecodeFunction function, JSValue thisArg, Plan plan) {
        this.vm = vm;
        this.function = function;
        this.thisArg = thisArg;
        this.plan = plan;
        registers = plan.initial.clone();
    }

    /** Return null before touching the call state if the callback needs its own activation. */
    public JSValue tryCall(JSValue element, long index) {
        if (!(element instanceof JSNumber number)
                || !canInvoke(vm, function, plan.parameters, plan.charge, plan.stackSpace)) {
            return null;
        }
        registers[0] = number.value();
        if (plan.parameters == 2) {
            registers[1] = index;
        }
        vm.lastConstructorThisArg = function.getCallReceiver(vm.context, thisArg);
        vm.interruptCounter -= plan.charge;
        return plan.evaluate(registers);
    }

    /** Reduction supplies an accumulator and a value. The decoder rejects reads of the index and source array. */
    public JSValue tryReduce(JSValue accumulator, JSValue element) {
        if (!(accumulator instanceof JSNumber x) || !(element instanceof JSNumber y)
                || !canInvoke(vm, function, plan.parameters, plan.charge, plan.stackSpace)) {
            return null;
        }
        registers[0] = x.value();
        if (plan.parameters == 2) {
            registers[1] = y.value();
        }
        vm.lastConstructorThisArg = function.getCallReceiver(vm.context, thisArg);
        vm.interruptCounter -= plan.charge;
        return plan.evaluate(registers);
    }

    // A getter or coercion can re-enter host code and change the function before the next element.
    static boolean canCall(JSContext context, JSBytecodeFunction function, int parameters) {
        return function.isDirectlyCallable(context) && function.getSelfLocalIndex() < 0
                && !function.isDerivedConstructor() && function.getCapturedDerivedThisRef() == null
                && parameters <= StackFrame.positionalParameterCount(function);
    }

    static boolean canInvoke(VirtualMachine vm, JSBytecodeFunction function, int parameters, int charge,
            int stackSpace) {
        return vm.interruptCounter > charge && vm.valueStack.stack.length - vm.valueStack.stackTop >= stackSpace
                && (vm.currentFrame == null || vm.currentFrame.getFrameDepth() < vm.context.getMaxCallDepth())
                && vm.pendingException == null && !vm.context.hasPendingException()
                && canCall(vm.context, function, parameters);
    }

    /** Resolve the callback once, after species construction, without invoking it or binding its receiver. */
    public static NumericCallback prepare(JSContext context, JSValue callback, JSValue thisArg) {
        if (!(callback instanceof JSBytecodeFunction function) || !function.isDirectlyCallable(context)) {
            return null;
        }
        Plan plan = function.getTemplate().caches.getNumericCallback();
        if (plan == null || !canCall(context, function, plan.parameters)) {
            return null;
        }
        return new NumericCallback(context.getVirtualMachine(), function, thisArg, plan);
    }

    /** A sort only needs the sign of a numeric difference. Leave the final subtraction out of the arithmetic loop. */
    public static Difference prepareComparator(JSContext context, JSValue callback, int length) {
        // Binary insertion needs at most three comparisons for three elements, all within the sample budget.
        if (length < 4 || !(callback instanceof JSBytecodeFunction function) || !canCall(context, function, 2)) {
            return null;
        }
        Plan plan = function.getTemplate().caches.getNumericCallback();
        if (plan == null || plan.parameters != 2 || plan.comparison >= 0 || plan.operations.length == 0) {
            return null;
        }
        NumericLoop.Binary last = plan.operations[plan.operations.length - 1];
        if (last.opcode() != OpcodeCodes.SUB || last.output() != plan.left) {
            return null;
        }
        return new Difference(context.getVirtualMachine(), function, plan, last, length);
    }

    /** Keep ordinary calls and result definitions together until C2 has profiled the shared VM paths. */
    public static NumericCallback prepareMap(JSContext context, JSValue callback, JSValue thisArg) {
        if (!(callback instanceof JSBytecodeFunction function) || !function.isDirectlyCallable(context)
                || !function.getTemplate().recordMapCall()) {
            return null;
        }
        return prepare(context, function, thisArg);
    }

    /** Per-sort registers and feedback. The function template retains only the decoded arithmetic. */
    public static final class Difference {
        private final NumericLoop.Binary difference;
        private final JSBytecodeFunction function;
        private final Plan plan;
        private final double[] registers;
        private int samples;
        private final VirtualMachine vm;

        private Difference(VirtualMachine vm, JSBytecodeFunction function, Plan plan, NumericLoop.Binary difference,
                int length) {
            this.vm = vm;
            this.function = function;
            this.plan = plan;
            this.difference = difference;
            registers = plan.initial.clone();
            // Give C2 ordinary callback samples, capped at one comparison per element for small arrays.
            samples = Math.min(length, 1024);
        }

        /** Return the sign or null when the sort must make the ordinary call. */
        public Integer tryCompare(JSValue left, JSValue right) {
            if (samples > 0) {
                samples--;
                return null;
            }
            // Coercion can run script and change the function before the next comparison.
            if (!(left instanceof JSNumber x) || !(right instanceof JSNumber y)
                    || !canInvoke(vm, function, 2, plan.charge, plan.stackSpace)) {
                return null;
            }
            vm.lastConstructorThisArg = function.getCallReceiver(vm.context, JSUndefined.INSTANCE);
            vm.interruptCounter -= plan.charge;
            registers[0] = x.value();
            registers[1] = y.value();
            for (int i = 0; i < plan.operations.length - 1; i++) {
                NumericLoop.Binary op = plan.operations[i];
                registers[op.output()] = op.apply(registers[op.left()], registers[op.right()]);
            }
            // CompareArrayElements treats NaN and both signed zeros as equal.
            double a = registers[difference.left()];
            double b = registers[difference.right()];
            return a < b ? -1 : a > b ? 1 : 0;
        }
    }

    record Plan(int parameters, int stackSpace, int charge, double[] initial, NumericLoop.Binary[] operations, int left,
            int comparison, int right) {
        JSValue evaluate(double[] registers) {
            NumericLoop.Binary.execute(operations, registers);
            double x = registers[left];
            if (comparison < 0) {
                return JSNumber.of(x);
            }
            double y = registers[right];
            boolean result = switch (comparison) {
                case OpcodeCodes.STRICT_EQ -> x == y;
                case OpcodeCodes.STRICT_NEQ -> x != y;
                default -> Interpreter.compare(comparison, x, y);
            };
            return result ? JSBoolean.TRUE : JSBoolean.FALSE;
        }
    }
}
