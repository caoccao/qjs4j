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
    /** The same for a nest of loops. The interpreter gains little by running a part of them. */
    private static final int C1_PASSES = 32;
    /** The calls after which C2 has. */
    private static final int C2_CALLS = 1024;
    private static final int C2_ITERATIONS = 32;
    private static final int C2_PASSES = 128;
    /** The calls after which the code has run enough batches of full length to be worth longer ones. */
    private static final int LONG_CALLS = C2_CALLS + 256;

    /** The balance of {@link #mismatches} at which the code has to do without integers. */
    private static final int MAX_MISMATCHES = 128;
    /** The batches that make up for one with other numbers than integers. It loses more than each of them gains. */
    private static final int MISMATCH_COST = 8;

    private int calls;
    /** Grows with each batch that finds other numbers than the code expects. The others reduce it. */
    private int mismatches;

    /** Whether a batch may be longer than a poll interval. */
    public final boolean isSettled() {
        return calls == LONG_CALLS;
    }

    /**
     * Note whether a batch has found the integers that the code expects. Return whether the plan needs code that does
     * not expect any.
     */
    public final boolean isUnsuitable(boolean suitable) {
        mismatches = suitable ? Math.max(mismatches - 1, 0) : mismatches + MISMATCH_COST;
        return mismatches >= MAX_MISMATCHES;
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
            calls = Math.min(calls + 1, LONG_CALLS);
            return limit;
        }
        return Math.min(limit, calls++ < C1_CALLS ? C1_ITERATIONS : C2_ITERATIONS);
    }

    /** The passes up to the limit of a batch that the next call runs through a nest of loops. */
    public final int sharePasses(int limit) {
        if (calls >= C2_CALLS) {
            return limit;
        }
        return Math.min(limit, calls++ < C1_CALLS ? C1_PASSES : C2_PASSES);
    }

    /**
     * Generate the code of a plan. It is never worth an error: a host may not be able to define classes or may have no
     * room for them, and a script can be near the end of its stack. The steps of the plan do the same.
     *
     * @param batch
     *            the registers of the plan as they are now. Its VM generates no more code if the host has turned out
     *            not to support it.
     * @param integers
     *            whether to expect an integer in a variable that the loop only assigns integers to
     * @return null when the plan has to do without generated code
     */
    public static CompiledLoop of(ValueLoop plan, ValueLoop.Batch batch, boolean integers) {
        return of(plan, batch, batch.values, integers);
    }

    /**
     * Generate the code of a plan before the batch has run.
     *
     * @param samples
     *            what the registers can hold in an iteration, as far as it is known
     */
    public static CompiledLoop of(ValueLoop plan, ValueLoop.Batch batch, JSValue[] samples, boolean integers) {
        VirtualMachine virtualMachine = batch.virtualMachine;
        CompiledLoop loop;
        try {
            JavaStack.reserve();
            loop = LoopCompiler.compile(plan, batch, samples, integers);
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
