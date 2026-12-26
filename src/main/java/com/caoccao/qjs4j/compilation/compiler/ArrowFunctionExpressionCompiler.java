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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.core.JSArguments;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;

import java.util.Set;

/**
 * Handles compilation of arrow function expressions.
 */
final class ArrowFunctionExpressionCompiler {
    private ArrowFunctionExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, ArrowFunctionExpression arrowExpr) {
        // Create a new compiler for the function body
        // Arrow functions inherit strict mode from parent (QuickJS behavior)
        CompilerContext functionContext = compilerContext.newFunctionContext(arrowExpr.getLocation());

        // Enter function scope and add parameters as locals
        functionContext.enterFunctionScope(arrowExpr.isAsync(), false);
        functionContext.isInArrowFunction = true; // Arrow functions don't have their own arguments
        functionContext.instanceInitializer = compilerContext.instanceInitializer;
        // Arrow functions inherit class field eval context (new.target resolves to undefined,
        // eval('arguments') should throw SyntaxError)
        functionContext.classFieldEvalContext = compilerContext.classFieldEvalContext
                || compilerContext.inClassFieldInitializer;

        // Check for "use strict" directive if body is a block statement
        if (arrowExpr.getBody() instanceof BlockStatement block && block.hasUseStrictDirective()) {
            functionContext.strictMode = true;
        }

        boolean hasNonSimpleParameters = arrowExpr.getFunctionParams().hasNonSimpleParameters();
        // A direct eval in the body, a concise one included, can name any binding the arrow can see.
        Set<String> enclosingParameterScopeFunctionNames = FunctionCompiler.inheritFunctionCaptures(compilerContext,
                functionContext, arrowExpr.getFunctionParams());
        boolean hasArgumentsParameterBinding = arrowExpr.getFunctionParams().bindsName(JSArguments.NAME);

        FunctionParametersCompiler parameters = new FunctionParametersCompiler(functionContext,
                arrowExpr.getFunctionParams());
        functionContext.declareEvalVariables(arrowExpr, arrowExpr.getBody(), false);

        parameters.initialize(false);

        if (arrowExpr.getBody() instanceof BlockStatement block) {
            FunctionBodyCompiler.ARROW.compile(functionContext, arrowExpr, block);
        } else if (arrowExpr.getBody() instanceof Expression expr) {
            FunctionBodyCompiler.compile(functionContext, arrowExpr, expr);
        }

        Bytecode functionBytecode = functionContext.finishFunctionScope();
        JSBytecodeFunction function = new JSBytecodeFunction(compilerContext.requireRealm("A function", arrowExpr),
                functionBytecode, "", arrowExpr.getFunctionParams().computeDefinedArgCount(), JSValue.NO_ARGS, null,
                false, arrowExpr.isAsync(), false, true, functionContext.strictMode,
                compilerContext.extractSourceCode(arrowExpr.getLocation()));
        function.setHasParameterExpressions(hasNonSimpleParameters);
        function.setHasArgumentsParameterBinding(hasArgumentsParameterBinding);
        FunctionCompiler.publish(compilerContext, functionContext, function, enclosingParameterScopeFunctionNames);
    }
}
