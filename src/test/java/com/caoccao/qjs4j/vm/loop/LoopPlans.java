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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import static org.assertj.core.api.Assertions.assertThat;

/** Finds the plans of loops that have run, for tests that look at them. */
public final class LoopPlans {
    private LoopPlans() {
    }

    /**
     * The register plan of the first loop in a function. Which one it is depends on the form of the loop and on whether
     * a numeric plan came before.
     *
     * @return null when the loop has none
     */
    public static ValueLoop find(JSBytecodeFunction function) {
        return find(function, false);
    }

    private static ValueLoop find(JSBytecodeFunction function, boolean last) {
        Bytecode code = function.getBytecode();
        int jump = -1;
        for (int pc = 0; pc < code.getLength()
                && (last || jump < 0); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                jump = pc;
            }
        }
        if (jump < 0) {
            throw new AssertionError("No loop");
        }
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        FunctionCaches caches = function.getTemplate().getCaches();
        CallLoop calls = caches.getCallLoop(header, jump);
        if (calls != null && calls.values != null) {
            return calls.values;
        }
        NumericLoop loop = caches.sampleLoop(header, jump);
        return loop instanceof NumericLoop.General general ? general.values : loop == null ? null : loop.getPromoted();
    }

    /** The same for the last loop in a function, which can have others inside. */
    public static ValueLoop findLast(JSBytecodeFunction function) {
        return find(function, true);
    }

    /**
     * Run a script, and make sure that the last loop of its function {@code run} has a plan for the loops inside, too,
     * which has completed batches. The function has no generated code of its own, which would leave fewer iterations to
     * the plan.
     */
    static void requireNest(JSRuntime owned, String script) {
        try (JSRuntime runtime = owned; JSContext context = runtime.createContext()) {
            runWithPlans(context, script);
            ValueLoop plan = findLast((JSBytecodeFunction) context.eval("run"));
            assertThat(plan).as(script).isInstanceOf(LoopNest.class);
            assertThat(((LoopNest) plan).isUseful()).as(script).isTrue();
        }
    }

    /**
     * Run a script with functions in the interpreter, which leaves its loops to plans. The result is the same without.
     */
    static void runWithPlans(JSContext context, String script) {
        context.getVirtualMachine().codeRealm = null;
        String result = context.eval(script).toString();
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(-1));
                JSContext plain = runtime.createContext()) {
            assertThat(result).as(script).isEqualTo(plain.eval(script).toString());
        }
    }
}
