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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.compilation.ast.Program;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSRegExp;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;

/**
 * The code of a script, of eval code or of a function built from strings. Once a {@link CompilationCache} keeps it,
 * every evaluation runs a function of its own that shares the instructions and their execution caches, as the closures
 * of a function declaration do.
 */
public final class CompiledCode {
    private final Program.GlobalDeclarations declarations;
    private final JSBytecodeFunction function;
    private boolean shared;

    public CompiledCode(Compiler.CompileResult result) {
        declarations = result.ast().getGlobalDeclarations();
        function = result.function();
    }

    /**
     * The function that runs the code once. What an evaluation sets on it, such as the {@code this} of a direct eval's
     * caller, is not seen by another evaluation.
     *
     * @return the compiled function, or a copy of it when others may evaluate the code too
     */
    public JSBytecodeFunction createFunction() {
        return shared ? function.copyProgram(null) : function;
    }

    /**
     * The function that runs the code of a direct eval once.
     *
     * @param variables
     *            the variables of the caller that the code captures, in the order of {@link #getCapturedNames()}
     * @return a copy of the compiled function
     */
    JSBytecodeFunction createFunction(VarRef[] variables) {
        return function.copyProgram(variables);
    }

    /** The hidden locals around the call of a direct eval that the code captures, or null when it captures none. */
    String[] getCapturedNames() {
        return function.getCapturedVarNames();
    }

    Program.GlobalDeclarations getDeclarations() {
        return declarations;
    }

    boolean isStrict() {
        return function.isStrict();
    }

    /** Set the caller's bindings that direct-eval code sees. */
    void setCreationScope(DirectEvalScope scope) {
        function.getTemplate().setCreationScope(scope);
    }

    /**
     * Let several evaluations use this code, unless it holds an object that each evaluation must have for itself.
     * <p>
     * Function, regular expression and class constants are templates, from which running code makes its own objects.
     * The strings array of a tagged template is the object the tag function receives, one for each evaluation of the
     * source (ES2024 13.2.8.4 GetTemplateObject), so such code is compiled each time, as V8 does.
     *
     * @return true when {@link #createFunction()} returns functions that share the code from now on
     */
    boolean share() {
        shared = isShareable(function);
        return shared;
    }

    private static boolean isShareable(JSBytecodeFunction function) {
        for (JSValue constant : function.getBytecode().getConstants()) {
            if (constant instanceof JSBytecodeFunction nested
                    ? !isShareable(nested)
                    : constant instanceof JSObject && !(constant instanceof JSRegExp)) {
                return false;
            }
        }
        return true;
    }
}
