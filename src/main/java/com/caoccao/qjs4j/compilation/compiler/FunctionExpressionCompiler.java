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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.Bytecode;
import com.caoccao.qjs4j.vm.Opcode;

import java.util.*;

/**
 * Handles compilation of function expressions.
 */
final class FunctionExpressionCompiler {
    private FunctionExpressionCompiler() {
    }

    /**
     * Returns true when a strict-mode wrapper function can safely be used around a class body expression. Wrapper
     * functions introduce a new function boundary, which breaks yield/await semantics, so they must only be used when
     * the enclosing context is a plain (non-generator, non-async) sloppy-mode function.
     */
    private static boolean canUseStrictWrapper(CompilerContext compilerContext) {
        return !compilerContext.strictMode && !compilerContext.isInGeneratorFunction
                && !compilerContext.isInAsyncFunction;
    }

    static void compile(CompilerContext compilerContext, FunctionExpression functionExpression) {
        OrdinaryFunctionCompiler.compile(compilerContext, functionExpression, false);
    }

    static void compile(CompilerContext compilerContext, FunctionExpression functionExpression,
            boolean forceNonConstructor) {
        OrdinaryFunctionCompiler.compile(compilerContext, functionExpression, forceNonConstructor);
    }

    /**
     * Compile a class body expression ensuring it executes in strict mode. If the enclosing function is sloppy and not
     * a generator/async, wraps the expression in a strict-mode wrapper function called inline. Otherwise, compiles
     * inline with compile-time strict mode set.
     */
    static void emitStrictClassBodyExpression(CompilerContext compilerContext, Expression expression) {
        if (canUseStrictWrapper(compilerContext)) {
            emitStrictExpressionCall(compilerContext, expression);
        } else {
            compilerContext.pushState();
            compilerContext.strictMode = true;
            try {
                compilerContext.compileExpression(expression);
            } finally {
                compilerContext.popState();
            }
        }
    }

    private static void emitStrictExpressionCall(CompilerContext compilerContext, Expression expression) {
        BytecodeEmitter emitter = compilerContext.emitter;
        CompilerContext wrapperContext = compilerContext.newNestedContext(true, compilerContext.privateSymbols);
        FunctionExpressionCompiler.inheritVisibleWithObjectBindings(compilerContext, wrapperContext);
        wrapperContext.scopeManager.enterScope();
        wrapperContext.inGlobalScope = false;

        wrapperContext.compileExpression(expression);
        wrapperContext.emitter.emitOpcode(Opcode.RETURN);

        int localCount = wrapperContext.scopeManager.isEmpty()
                ? wrapperContext.scopeManager.getMaxLocalCount()
                : wrapperContext.scopeManager.currentScope().getLocalCount();
        String[] localVarNames = wrapperContext.scopeManager.getLocalVarNames();
        Bytecode bytecode = wrapperContext.emitter.build(localCount, localVarNames);

        JSBytecodeFunction wrapperFunction = new JSBytecodeFunction(compilerContext.context, bytecode, "", 0,
                JSValue.NO_ARGS, null, false, false, false, false, true, null);
        wrapperContext.captureResolver.initializeTemplate(wrapperFunction);

        emitter.emitOpcodeConstant(Opcode.FCLOSURE, wrapperFunction);
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitIntOperand(Opcode.CALL, 0);
    }

    static void inheritClassInnerNameCapture(CompilerContext compilerContext, CompilerContext targetContext) {
        String classInnerName = compilerContext.classInnerNameToCapture;
        if (classInnerName != null) {
            targetContext.classInnerNameToCapture = classInnerName;
            targetContext.captureResolver.resolveCapturedBindingIndex(classInnerName);
        }
    }

    /**
     * Carry the enclosing parameter environment's function-expression binding into a nested function, and on into
     * anything nested inside that.
     * <p>
     * Compiled references need nothing: they resolve to the enclosing slot by index. A direct {@code eval} does,
     * because it resolves by name on the frame it runs on — the closure's — and from there the enclosing function's
     * slot is reachable only through a capture. The name is captured whether or not the closure mentions it, since
     * whether it does is only knowable by reading a string at run time.
     *
     * @param targetContext
     *            the nested function's compilation context
     * @return the inherited bindings; empty when there are none
     */
    static Set<String> inheritParameterScopeFunctionNameCapture(CompilerContext compilerContext,
            CompilerContext targetContext) {
        Set<String> parameterScopeFunctionNames = compilerContext.parameterScopeFunctionNames;
        if (!parameterScopeFunctionNames.isEmpty()) {
            targetContext.parameterScopeFunctionNames = parameterScopeFunctionNames;
            // Every one of them, not just the innermost: they are all still in scope here.
            for (String parameterScopeFunctionName : parameterScopeFunctionNames) {
                targetContext.captureResolver.resolveCapturedBindingIndex(parameterScopeFunctionName);
            }
        }
        return parameterScopeFunctionNames;
    }

    static void inheritVisibleLexicalCapturesForDirectEvalInBody(CompilerContext compilerContext,
            CompilerContext targetContext, BlockStatement functionBody, boolean hasNonSimpleParameters) {
        if (hasNonSimpleParameters || !mayContainDirectEvalInBody(compilerContext, functionBody)) {
            return;
        }
        Set<String> visibleOuterBindingNames = new LinkedHashSet<>();
        for (CompilerScope compilerScope : compilerContext.scopeManager) {
            for (String localName : compilerScope.getLocals().keySet()) {
                if (localName == null || localName.startsWith("#")) {
                    continue;
                }
                visibleOuterBindingNames.add(localName);
            }
        }
        for (String bindingName : visibleOuterBindingNames) {
            if (targetContext.scopeManager.findLocalInScopes(bindingName) != null) {
                continue;
            }
            targetContext.captureResolver.resolveCapturedBindingIndex(bindingName);
        }
    }

    static void inheritVisibleWithObjectBindings(CompilerContext compilerContext, CompilerContext functionContext) {
        functionContext.withObjectManager.addInheritedBindingNames(compilerContext.withObjectManager
                .getVisibleBindingNamesForNestedFunction(compilerContext.scopeManager));
    }

    private static boolean mayContainDirectEvalInBody(CompilerContext compilerContext, BlockStatement functionBody) {
        if (compilerContext.sourceCode == null || functionBody == null || functionBody.getLocation() == null) {
            return false;
        }
        int sourceLength = compilerContext.sourceCode.length();
        int startOffset = Math.max(0, functionBody.getLocation().offset());
        int endOffset = Math.min(sourceLength, Math.max(startOffset, functionBody.getLocation().endOffset()));
        if (endOffset <= startOffset) {
            return false;
        }
        String functionBodySourceSlice = compilerContext.sourceCode.substring(startOffset, endOffset);
        if (functionBodySourceSlice.contains("eval(")) {
            return true;
        } else {
            return functionBodySourceSlice.contains("eval (");
        }
    }

}
