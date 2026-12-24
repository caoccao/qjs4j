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

package com.caoccao.qjs4j.vm.function;

import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeAnalysis;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;

/**
 * A compiled function and the information shared by all closures made from it. The compiler resolves the creation scope
 * once all declarations in the enclosing function are known. Each template has its own execution caches, even when a
 * host reuses the same bytecode in another realm.
 */
public final class FunctionTemplate {
    public static final int MAP_WARMUP_COUNT = 256;
    private BytecodeAnalysis analysis;
    public final Bytecode bytecode;
    public final FunctionCaches caches;
    private DirectEvalScope creationScope = DirectEvalScope.NONE;
    private short mapCalls;
    public boolean numericCallbackProfiled;
    private boolean staticInitializer;

    public FunctionTemplate(Bytecode bytecode) {
        this.bytecode = bytecode;
        caches = new FunctionCaches(bytecode);
    }

    /** Inspect the instructions and nested captures only once, even when many closures share the code. */
    public BytecodeAnalysis getAnalysis() {
        BytecodeAnalysis result = analysis;
        if (result == null) {
            result = BytecodeAnalysis.analyze(bytecode);
            analysis = result;
        }
        return result;
    }

    public Bytecode getBytecode() {
        return bytecode;
    }

    public FunctionCaches getCaches() {
        return caches;
    }

    public DirectEvalScope getCreationScope() {
        return creationScope;
    }

    public boolean isStaticInitializer() {
        return staticInitializer;
    }

    public void markStaticInitializer() {
        staticInitializer = true;
    }

    /**
     * Count long map invocations across closures of this template. Return true after the initial profiling period. A
     * getter may re-enter map, so this counts entries, not completed traversals.
     */
    public boolean recordMapCall() {
        if (mapCalls < MAP_WARMUP_COUNT) {
            mapCalls++;
            return false;
        }
        return true;
    }

    public void setCreationScope(DirectEvalScope scope) {
        creationScope = scope;
    }

    /** Remapping private symbols preserves the lexical scope and the kind of function. */
    public FunctionTemplate withBytecode(Bytecode replacement) {
        if (replacement == bytecode) {
            return this;
        }
        FunctionTemplate copy = new FunctionTemplate(replacement);
        copy.creationScope = creationScope;
        copy.staticInitializer = staticInitializer;
        return copy;
    }
}
