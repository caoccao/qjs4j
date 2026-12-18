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
    /** Collect one interpreter loop interval of numeric inputs before executing the decoded predicate. */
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
