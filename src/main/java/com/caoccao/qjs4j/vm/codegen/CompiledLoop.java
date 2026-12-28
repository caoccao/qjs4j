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

import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.utils.JavaStack;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

/**
 * The steps of a {@link ValueLoop} as one JVM method, which {@link LoopCompiler} generates. The JVM runs it in its
 * interpreter at first, and compiles it when it has been called often enough. Until then, a batch only starts with a
 * few iterations here, and the plan runs the others.
 */
public abstract class CompiledLoop {
    /** The calls after which C1 has probably compiled the method. */
    private static final int C1_CALLS = 256;
    /** The iterations of these calls. HotSpot counts both the calls and the jumps back. */
    private static final int C1_ITERATIONS = 4;
    /** The calls after which C2 has. */
    private static final int C2_CALLS = 1024;
    private static final int C2_ITERATIONS = 32;

    /** The batches in a row that find other numbers than integers before the code has to do without them. */
    private static final int MAX_MISMATCHES = 16;

    private int calls;
    private int mismatches;

    /** Note whether a batch could start here. Return whether the plan needs code that does not expect integers. */
    public final boolean isUnsuitable(boolean started) {
        mismatches = started ? 0 : mismatches + 1;
        return mismatches == MAX_MISMATCHES;
    }

    /**
     * Run iterations of a batch like {@link ValueLoop#interpret}, up to its limit or a guard that fails. The registers
     * that a later iteration reads are up to date afterwards. The caller has made sure that the test of a counted loop
     * holds up to the limit.
     *
     * @return false when a variable does not hold an integer as the code expects. Nothing has run then.
     */
    public abstract boolean run(ValueLoop.Batch batch);

    /** The iterations up to the limit of a batch that the next call runs. */
    public final int share(int limit) {
        if (calls >= C2_CALLS) {
            return limit;
        }
        return Math.min(limit, calls++ < C1_CALLS ? C1_ITERATIONS : C2_ITERATIONS);
    }

    /**
     * Generate the code of a plan. It is never worth an error: a host may not be able to define classes or may have no
     * room for them, and a script can be near the end of its stack. The steps of the plan do the same.
     *
     * @param virtualMachine
     *            the VM that runs the plan. It generates no more code if the host has turned out not to support it.
     * @param samples
     *            what the registers of the plan hold now, as far as it is known
     * @param integers
     *            whether to expect an integer in a variable that the loop only assigns integers to
     * @return null when the plan has to do without generated code
     */
    public static CompiledLoop of(ValueLoop plan, VirtualMachine virtualMachine, JSValue[] samples, boolean integers) {
        CompiledLoop loop;
        try {
            JavaStack.reserve();
            loop = LoopCompiler.compile(plan, samples, integers);
        } catch (IllegalAccessException | Error e) {
            // Tests have to notice a mistake in the compiler and code that the JVM rejects.
            assert !(e instanceof AssertionError || e instanceof ClassFormatError || e instanceof VerifyError) : e;
            if (!(e instanceof StackOverflowError)) {
                virtualMachine.loopCompilationThreshold = Long.MAX_VALUE;
            }
            return null;
        }
        if (loop != null && virtualMachine.loopCompilationThreshold == 0) {
            // The host wants all iterations to run there from the start.
            loop.calls = C2_CALLS;
        }
        return loop;
    }
}
