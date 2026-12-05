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
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.function.JSArguments;
import com.caoccao.qjs4j.core.function.JSBytecodeFunction;
import com.caoccao.qjs4j.vm.Bytecode;
import com.caoccao.qjs4j.vm.Opcode;

import java.util.Objects;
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
        // Arrow functions inherit class field eval context (new.target resolves to undefined,
        // eval('arguments') should throw SyntaxError)
        functionContext.classFieldEvalContext = compilerContext.classFieldEvalContext
                || compilerContext.inClassFieldInitializer;
        // Arrow functions inherit arguments from enclosing non-arrow function.
        // If the parent is a regular function (not arrow, not global program), it has arguments binding.
        // If the parent is also an arrow, inherit whatever it has.
        // The global program is not a function and doesn't provide 'arguments'.
        if (compilerContext.isInArrowFunction) {
            functionContext.hasEnclosingArgumentsBinding = compilerContext.hasEnclosingArgumentsBinding;
        } else {
            functionContext.hasEnclosingArgumentsBinding = !compilerContext.isGlobalProgram;
        }

        // Check for "use strict" directive if body is a block statement
        if (arrowExpr.getBody() instanceof BlockStatement block && block.hasUseStrictDirective()) {
            functionContext.strictMode = true;
        }

        boolean hasNonSimpleParameters = arrowExpr.getFunctionParams().hasNonSimpleParameters();
        // A direct eval in the body, a concise one included, can name any binding the arrow can see.
        Set<String> enclosingParameterScopeFunctionNames = FunctionCompiler.inheritFunctionCaptures(compilerContext,
                functionContext, arrowExpr.getFunctionParams());
        boolean hasArgumentsParameterBinding = arrowExpr.getFunctionParams().bindsName(JSArguments.NAME);
        boolean hasDirectEvalVarArgumentsInDefaults = arrowExpr.getDefaults() != null && arrowExpr.getDefaults()
                .stream().filter(Objects::nonNull).anyMatch(Expression::containsDirectEvalVarArguments);
        boolean needsSyntheticEvalArgumentsBinding = hasDirectEvalVarArgumentsInDefaults
                && arrowExpr.getDefaults() != null && !functionContext.hasEnclosingArgumentsBinding
                && !hasArgumentsParameterBinding;

        FunctionParametersCompiler parameters = new FunctionParametersCompiler(functionContext, arrowExpr.getParams());

        // For top-level arrows with parameter expressions, keep a local slot for dynamically
        // declared `arguments` from direct eval in parameter initializers.
        if (needsSyntheticEvalArgumentsBinding
                && functionContext.scopeManager.findLocalInScopes(JSArguments.NAME) == null) {
            int argumentsLocalIndex = functionContext.scopeManager.currentScope().declareLocal(JSArguments.NAME);
            functionContext.tdzLocals.add(JSArguments.NAME);
            functionContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, argumentsLocalIndex);
        }

        parameters.initialize(arrowExpr, false);

        boolean enteredBodyScope = false;
        CompilerScope savedVarDeclarationScopeOverride = functionContext.varDeclarationScopeOverride;
        if (arrowExpr.getBody() instanceof BlockStatement block) {
            if (needsSyntheticEvalArgumentsBinding) {
                functionContext.scopeManager.enterScope();
                enteredBodyScope = true;
                functionContext.varDeclarationScopeOverride = functionContext.scopeManager.currentScope();
            }

            try {
                FunctionBodyCompiler.ARROW.compile(functionContext, arrowExpr, block, arrowExpr.isAsync());
            } finally {
                if (enteredBodyScope) {
                    functionContext.varDeclarationScopeOverride = savedVarDeclarationScopeOverride;
                }
            }
        } else if (arrowExpr.getBody() instanceof Expression expr) {
            // Expression body - implicitly returns the expression value
            functionContext.compileExpression(expr);
            FunctionBodyCompiler.ARROW.emitReturn(functionContext, arrowExpr.isAsync());
        }

        Bytecode functionBytecode = functionContext.finishFunctionScope();
        if (enteredBodyScope) {
            functionContext.scopeManager.exitScope();
        }
        JSBytecodeFunction function = new JSBytecodeFunction(compilerContext.requireRealm("A function", arrowExpr),
                functionBytecode, "", arrowExpr.getFunctionParams().computeDefinedArgCount(), JSValue.NO_ARGS, null,
                false, arrowExpr.isAsync(), false, true, functionContext.strictMode,
                compilerContext.extractSourceCode(arrowExpr.getLocation()));
        function.setHasParameterExpressions(hasNonSimpleParameters);
        function.setHasArgumentsParameterBinding(hasArgumentsParameterBinding);
        FunctionCompiler.publish(compilerContext, functionContext, function, enclosingParameterScopeFunctionNames);
    }
}
