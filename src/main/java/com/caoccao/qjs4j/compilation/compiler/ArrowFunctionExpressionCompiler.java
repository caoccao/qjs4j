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
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;

/**
 * Handles compilation of arrow function expressions.
 */
final class ArrowFunctionExpressionCompiler {
    private ArrowFunctionExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, ArrowFunctionExpression arrowExpression) {
        // Create a new compiler for the function body
        // Arrow functions inherit strict mode from parent (QuickJS behavior)
        CompilerContext functionContext = compilerContext.newFunctionContext(arrowExpression.getLocation());

        // Enter function scope and add parameters as locals
        functionContext.enterFunctionScope(arrowExpression.isAsync(), false);
        functionContext.isInArrowFunction = true; // Arrow functions don't have their own arguments
        functionContext.instanceInitializer = compilerContext.instanceInitializer;
        // Arrow functions inherit class field eval context (new.target resolves to undefined,
        // eval('arguments') should throw SyntaxError)
        functionContext.classFieldEvalContext = compilerContext.classFieldEvalContext
                || compilerContext.inClassFieldInitializer;

        // Check for "use strict" directive if body is a block statement
        if (arrowExpression.getBody() instanceof BlockStatement block && block.hasUseStrictDirective()) {
            functionContext.strictMode = true;
        }

        boolean hasNonSimpleParameters = arrowExpression.getFunctionParameters().hasNonSimpleParameters();
        // A direct eval in the body, a concise one included, can name any binding the arrow can see.
        FunctionCompiler.inheritFunctionCaptures(compilerContext, functionContext,
                arrowExpression.getFunctionParameters());

        FunctionParametersCompiler parameters = new FunctionParametersCompiler(functionContext,
                arrowExpression.getFunctionParameters());
        functionContext.declareEvalVariables(arrowExpression, arrowExpression.getBody(), false);

        parameters.initialize(false);

        if (arrowExpression.getBody() instanceof BlockStatement block) {
            FunctionBodyCompiler.ARROW.compile(functionContext, arrowExpression, block);
        } else if (arrowExpression.getBody() instanceof Expression expression) {
            FunctionBodyCompiler.compile(functionContext, arrowExpression, expression);
        }

        Bytecode functionBytecode = functionContext.finishFunctionScope();
        JSBytecodeFunction function = new JSBytecodeFunction(
                compilerContext.requireRealm("A function", arrowExpression), functionBytecode, "",
                arrowExpression.getFunctionParameters().computeDefinedArgCount(), JSValue.NO_ARGS, null, false,
                arrowExpression.isAsync(), false, true, functionContext.strictMode,
                compilerContext.extractSourceCode(arrowExpression.getLocation()));
        function.setHasParameterExpressions(hasNonSimpleParameters);
        FunctionCompiler.publish(compilerContext, functionContext, function);
    }
}
