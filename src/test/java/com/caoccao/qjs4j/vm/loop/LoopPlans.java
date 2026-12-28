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
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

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
        Bytecode code = function.getBytecode();
        for (int pc = 0; pc < code.getLength(); pc += Opcode.decode(code.getInstructions()[pc]).getSize()) {
            if (code.readOpcode(pc) == OpcodeCodes.GOTO && code.readI32(pc + 1) < 0) {
                int header = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                FunctionCaches caches = function.getTemplate().getCaches();
                CallLoop calls = caches.getCallLoop(header, pc);
                if (calls != null && calls.values != null) {
                    return calls.values;
                }
                NumericLoop loop = caches.sampleLoop(header, pc);
                return loop instanceof NumericLoop.General general
                        ? general.values
                        : loop == null ? null : loop.getPromoted();
            }
        }
        throw new AssertionError("No loop");
    }
}
