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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

/**
 * A numeric callback with no observable effects. Closures share the decoded expression and profiling feedback. Working
 * registers belong to one traversal, including when a getter or coercion re-enters the same callback.
 */
public final class NumericCallback {
    /** Give C2 one interpreter loop interval of ordinary calls for an unfamiliar callback. */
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
        // At most three comparisons for three elements do not warrant per-sort registers.
        if (length < 4 || !(callback instanceof JSBytecodeFunction function) || !canCall(context, function, 2)) {
            return null;
        }
        Plan plan = function.getTemplate().caches.getNumericCallback();
        if (plan == null || plan.parameters != 2 || plan.result == null || plan.result.opcode() != OpcodeCodes.SUB) {
            return null;
        }
        return new Difference(context.getVirtualMachine(), function, plan, length);
    }

    /** Keep ordinary calls and result definitions together until C2 has profiled the shared VM paths. */
    public static NumericCallback prepareMap(JSContext context, JSValue callback, JSValue thisArg) {
        if (!(callback instanceof JSBytecodeFunction function) || !function.isDirectlyCallable(context)
                || !function.getTemplate().recordMapCall()) {
            return null;
        }
        return prepare(context, function, thisArg);
    }

    /** Publish only after ordinary calls have supplied the samples. A getter can throw or re-enter the traversal. */
    public static void recordWarmup(JSValue callback) {
        if (callback instanceof JSBytecodeFunction function) {
            function.getTemplate().numericCallbackProfiled = true;
        }
    }

    /**
     * The first long traversal supplies the ordinary calls that profile the interpreter. Later traversals, even through
     * another closure, can use the decoded expression from the first element. Only the decision to sample is shared.
     * Each invocation still checks the current function, arguments and VM state.
     */
    public static int warmupCount(JSValue callback) {
        return callback instanceof JSBytecodeFunction function && function.getTemplate().numericCallbackProfiled
                ? 0
                : WARMUP_COUNT;
    }

    /** Per-sort registers and comparison count. */
    public static final class Difference {
        private int comparisons;
        private final JSBytecodeFunction function;
        private final Plan plan;
        private final double[] registers;
        private final VirtualMachine vm;
        private final int warmup;

        private Difference(VirtualMachine vm, JSBytecodeFunction function, Plan plan, int length) {
            this.vm = vm;
            this.function = function;
            this.plan = plan;
            registers = plan.initial.clone();
            // A small sort may run out of work before it supplies an entire sample window.
            warmup = Math.min(length, warmupCount(function));
        }

        /** Return the sign or null when the sort must make the ordinary call. */
        public Integer tryCompare(JSValue left, JSValue right) {
            if (warmup > 0 && comparisons <= warmup) {
                if (comparisons++ < warmup) {
                    return null;
                }
                if (warmup == WARMUP_COUNT) {
                    recordWarmup(function);
                }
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
            plan.evaluatePrefix(registers);
            // CompareArrayElements treats NaN and both signed zeros as equal.
            double a = registers[plan.result.left()];
            double b = registers[plan.result.right()];
            return a < b ? -1 : a > b ? 1 : 0;
        }
    }

    public record Plan(int parameters, int stackSpace, int charge, double[] initial, NumericLoop.Binary[] operations,
            int left, int comparison, int right, NumericLoop.Binary result) {
        // Keep all operations for inlining into a caller. A standalone evaluation can forward the final
        // arithmetic result to the return or the sort comparison without storing and reloading a temporary.
        Plan(int parameters, int stackSpace, int charge, double[] initial, NumericLoop.Binary[] operations, int left,
                int comparison, int right) {
            this(parameters, stackSpace, charge, initial, operations, left, comparison, right,
                    comparison < 0 && operations.length > 0 && operations[operations.length - 1].output() == left
                            ? operations[operations.length - 1]
                            : null);
        }

        JSValue evaluate(double[] registers) {
            if (result != null) {
                evaluatePrefix(registers);
                return JSNumber.of(result.apply(registers[result.left()], registers[result.right()]));
            }
            NumericLoop.Binary.execute(operations, registers);
            double x = registers[left];
            if (comparison < 0) {
                return JSNumber.of(x);
            }
            double y = registers[right];
            boolean matches = switch (comparison) {
                case OpcodeCodes.STRICT_EQ -> x == y;
                case OpcodeCodes.STRICT_NEQ -> x != y;
                default -> Interpreter.compare(comparison, x, y);
            };
            return matches ? JSBoolean.TRUE : JSBoolean.FALSE;
        }

        private void evaluatePrefix(double[] registers) {
            for (int i = 0; i < operations.length - 1; i++) {
                NumericLoop.Binary op = operations[i];
                registers[op.output()] = op.apply(registers[op.left()], registers[op.right()]);
            }
        }
    }
}
