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
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;

/**
 * A forEach callback whose only effect is a single write to a captured number. The template owns the expression, the
 * traversal owns its registers and the closure owns the live binding.
 */
public final class NumericAccumulator {
    private final JSBytecodeFunction function;
    private final Plan plan;
    private final NumericLoop.Binary reduction;
    private final double[] registers;
    private final JSValue thisArg;
    private final VirtualMachine virtualMachine;

    private NumericAccumulator(VirtualMachine virtualMachine, JSBytecodeFunction function, JSValue thisArg, Plan plan) {
        this.virtualMachine = virtualMachine;
        this.function = function;
        this.thisArg = thisArg;
        this.plan = plan;
        reduction = NumericLoop.Binary.reduction(plan.operations, plan.result, plan.accumulator, 0);
        registers = reduction == null ? plan.initial.clone() : null;
    }

    /** A miss leaves all call state and the binding untouched, so the caller can invoke the original callback. */
    public boolean tryUpdate(JSValue element, long index) {
        if (!(element instanceof JSNumber number) || !NumericCallback.canInvoke(virtualMachine, function,
                plan.parameters, plan.charge, plan.stackSpace)) {
            return false;
        }
        // A getter or a previous fallback may have replaced the value or re-entered this closure.
        VarRef[] varRefs = function.getVarRefs();
        if (varRefs == null || plan.capture >= varRefs.length || varRefs[plan.capture] == null) {
            return false;
        }
        VarRef varRef = varRefs[plan.capture];
        if (!(varRef.get() instanceof JSNumber current)) {
            return false;
        }
        virtualMachine.lastConstructorThisArg = function.getCallReceiver(virtualMachine.context, thisArg);
        virtualMachine.interruptCounter -= plan.charge;
        if (reduction != null) {
            double value = reduction.apply(current.value(), number.value());
            varRef.set(JSNumber.of(plan.result.truncate() ? Interpreter.int32(value) : value));
            return true;
        }
        registers[0] = number.value();
        if (plan.parameters == 2) {
            registers[1] = index;
        }
        registers[plan.accumulator] = current.value();
        NumericLoop.Binary.execute(plan.operations, registers);
        varRef.set(JSNumber.of(plan.result.value(registers)));
        return true;
    }

    public static NumericAccumulator prepare(JSContext context, JSValue callback, JSValue thisArg) {
        if (!(callback instanceof JSBytecodeFunction function) || !function.isDirectlyCallable(context)) {
            return null;
        }
        Plan plan = function.getTemplate().caches.getNumericAccumulator();
        if (plan == null || !NumericCallback.canCall(context, function, plan.parameters)) {
            return null;
        }
        return new NumericAccumulator(context.getVirtualMachine(), function, thisArg, plan);
    }

    public record Plan(int parameters, int stackSpace, int charge, double[] initial, NumericLoop.Binary[] operations,
            int capture, int accumulator, NumericLoop.Result result) {
    }
}
