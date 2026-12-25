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

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeAnalysis;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;

import java.util.Set;

/**
 * A compiled function and everything that the closures made from it have in common, as V8's SharedFunctionInfo. A
 * closure only adds what depends on where it was created: its captures, its {@code this} and its own properties. The
 * compiler sets what it finds out about a function before the first closure exists, and resolves the creation scope
 * once all declarations in the enclosing function are known. Each template has its own execution caches, even when a
 * host reuses the same bytecode in another realm.
 */
public final class FunctionTemplate {
    public static final int MAP_WARMUP_COUNT = 256;
    private BytecodeAnalysis analysis;
    public final boolean arrow;
    public final boolean async;
    /** See {@link JSBytecodeFunction#getBodyScopeEnteredLocalIndex()}. */
    public int bodyScopeEnteredLocalIndex = -1;
    public final Bytecode bytecode;
    public final FunctionCaches caches;
    public String[] capturedVarNames;
    /** Where a closure finds its captures; see {@link JSBytecodeFunction#getCaptureSourceInfos()}. */
    public int[] captureSourceInfos;
    /** The private names that the class declares whose constructor this is, or null. */
    public Set<JSSymbol> classPrivateSymbols;
    public final boolean constructor;
    private DirectEvalScope creationScope = DirectEvalScope.NONE;
    public boolean displaysAsArgumentsObjectInToString;
    public final boolean generator;
    public boolean hasArgumentsParameterBinding;
    public boolean hasParameterExpressions;
    /** See {@link JSBytecodeFunction#getInheritedParameterScopeFunctionNames()}. Never null. */
    public Set<String> inheritedParameterScopeFunctionNames = Set.of();
    /** See {@link #isInstanceInitializer()}. */
    private boolean instanceInitializer;
    public final int length;
    /** The value that the {@code length} property of each closure starts with. */
    public final JSNumber lengthValue;
    private short mapCalls;
    public final String name;
    /** The value that the {@code name} property of each closure starts with. */
    public final JSString nameValue;
    public boolean numericCallbackProfiled;
    /** See {@link JSBytecodeFunction#getParameterScopeFunctionName()}. */
    public String parameterScopeFunctionName;
    /** See {@link JSBytecodeFunction#getScriptLexicalNames()}. Never null. */
    public Set<String> scriptLexicalNames = Set.of();
    public final int selfCaptureIndex;
    /** The local that holds the function itself under its own name, or -1. */
    public int selfLocalIndex = -1;
    public String sourceCode;
    private boolean staticInitializer;
    public final boolean strict;

    /** A plain strict function without a name. */
    public FunctionTemplate(Bytecode bytecode) {
        this(bytecode, "", 0, false, false, false, false, true, -1);
    }

    /**
     * @param length
     *            the number of parameters in front of the first one with a default value or a rest parameter
     * @param selfCaptureIndex
     *            the capture of a function declaration that holds the function itself, or -1
     */
    public FunctionTemplate(Bytecode bytecode, String name, int length, boolean constructor, boolean async,
            boolean generator, boolean arrow, boolean strict, int selfCaptureIndex) {
        this.bytecode = bytecode;
        this.name = name;
        this.length = length;
        this.constructor = constructor;
        this.async = async;
        this.generator = generator;
        this.arrow = arrow;
        this.strict = strict;
        this.selfCaptureIndex = selfCaptureIndex;
        caches = new FunctionCaches(bytecode);
        lengthValue = JSNumber.of(length);
        nameValue = new JSString(name);
    }

    /** Copy the description of a function, not what its executions have recorded. */
    private FunctionTemplate(FunctionTemplate original, Bytecode replacement) {
        this(replacement, original.name, original.length, original.constructor, original.async, original.generator,
                original.arrow, original.strict, original.selfCaptureIndex);
        bodyScopeEnteredLocalIndex = original.bodyScopeEnteredLocalIndex;
        capturedVarNames = original.capturedVarNames;
        captureSourceInfos = original.captureSourceInfos;
        classPrivateSymbols = original.classPrivateSymbols;
        creationScope = original.creationScope;
        displaysAsArgumentsObjectInToString = original.displaysAsArgumentsObjectInToString;
        hasArgumentsParameterBinding = original.hasArgumentsParameterBinding;
        hasParameterExpressions = original.hasParameterExpressions;
        scriptLexicalNames = original.scriptLexicalNames;
        inheritedParameterScopeFunctionNames = original.inheritedParameterScopeFunctionNames;
        instanceInitializer = original.instanceInitializer;
        parameterScopeFunctionName = original.parameterScopeFunctionName;
        selfLocalIndex = original.selfLocalIndex;
        sourceCode = original.sourceCode;
        staticInitializer = original.staticInitializer;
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

    /** Whether this adds a class's fields and private methods to an instance that {@code super()} returned. */
    public boolean isInstanceInitializer() {
        return instanceInitializer;
    }

    public boolean isStaticInitializer() {
        return staticInitializer;
    }

    public void markInstanceInitializer() {
        instanceInitializer = true;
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

    /** Remapping private symbols preserves everything but the constants of the code. */
    public FunctionTemplate withBytecode(Bytecode replacement) {
        return replacement == bytecode ? this : new FunctionTemplate(this, replacement);
    }
}
