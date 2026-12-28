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
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.JSArguments;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;

import java.util.*;

/** Compiles the shared function environment, parameter initialization, body and closure. */
final class FunctionCompiler {
    private FunctionCompiler() {
    }

    static <T extends ASTNode & OrdinaryFunctionNode> JSBytecodeFunction compile(CompilerContext compilerContext,
            T node, boolean forceNonConstructor) {
        boolean declaration = node instanceof FunctionDeclaration;
        // Create a new compiler for the function body
        // Nested functions inherit strict mode from parent (QuickJS behavior)
        CompilerContext functionContext = compilerContext.newFunctionContext(node.getLocation());

        // Enter function scope and add parameters as locals
        functionContext.enterFunctionScope(node.isAsync(), node.isGenerator());
        inheritFunctionCaptures(compilerContext, functionContext, node.getFunctionParameters());
        // Check for "use strict" directive early and update strict mode
        // This ensures nested functions inherit the correct strict mode
        if (node.getBody().hasUseStrictDirective()) {
            functionContext.strictMode = true;
        }

        FunctionParametersCompiler parameters = new FunctionParametersCompiler(functionContext,
                node.getFunctionParameters());
        boolean bindsOwnName = !declaration && node.getId() != null
                && isOwnNameVisible(node, functionContext.strictMode);
        functionContext.declareEvalVariables(node, node.getBody(), bindsOwnName);
        if (node.needsArguments()) {
            FunctionParametersCompiler.declareAndInitializeImplicitArgumentsBinding(functionContext);
        }

        // ES2024 15.2.5: the name of a function expression is bound in an environment around the function's parameters
        // and variables. The slot is declared with the parameters, so their initializers see it, and a declaration of
        // the name in the body, whose variables have a scope of their own then, hides it there.
        Integer selfNameLocalIndex = null;
        if (bindsOwnName) {
            String selfName = node.getId().getName();
            CompilerScope functionScope = functionContext.scopeManager.currentScope();
            selfNameLocalIndex = functionScope.declareLocal(selfName);
            // Per ES2024 15.2.5: The BindingIdentifier in a named function expression
            // is an immutable binding. Following QuickJS add_func_var:
            // - In strict mode: mark as const so assignment throws TypeError
            // - In non-strict mode: mark as function name so assignment is silently ignored
            if (functionContext.strictMode) {
                functionScope.markConstLocal(selfName);
            } else {
                // A var that eval code declares in the function hides the name.
                functionScope.markFunctionNameLocal(selfName, functionContext.outerWithLevel);
            }
        }

        parameters.initialize(node.isGenerator());

        FunctionBodyCompiler.ORDINARY.compile(functionContext, node, node.getBody());

        Bytecode functionBytecode = functionContext.finishFunctionScope();

        String functionName = node.getId() == null ? "" : node.getId().getName();
        String functionSource = compilerContext.extractSourceCode(node.getLocation());
        int selfCaptureIndex = -1;
        if (declaration) {
            functionSource = declarationSource(node, functionName, functionSource);
            Integer index = functionContext.captureResolver.findCapturedBindingIndex(functionName);
            if (index != null) {
                selfCaptureIndex = index;
            }
        }
        boolean constructable = !forceNonConstructor && !node.isAsync() && !node.isGenerator();
        JSBytecodeFunction function = new JSBytecodeFunction(compilerContext.requireRealm("A function", node),
                functionBytecode, functionName, node.getFunctionParameters().computeDefinedArgCount(), JSValue.NO_ARGS,
                null, constructable, node.isAsync(), node.isGenerator(), false, functionContext.strictMode,
                functionSource, selfCaptureIndex);
        function.setHasParameterExpressions(node.getFunctionParameters().hasNonSimpleParameters());
        if (selfNameLocalIndex != null) {
            function.setSelfLocalIndex(selfNameLocalIndex);
        }
        publish(compilerContext, functionContext, function);
        return function;
    }

    private static String declarationSource(OrdinaryFunctionNode node, String functionName, String functionSource) {
        // Trim trailing whitespace from the extracted source
        // This is needed because the parser's end offset may include whitespace after the closing brace
        if (functionSource != null) {
            functionSource = functionSource.stripTrailing();
        }

        // If extraction failed, build a simplified representation
        if (functionSource == null || functionSource.isEmpty()) {
            StringBuilder simplified = new StringBuilder();
            if (node.isAsync()) {
                simplified.append("async ");
            }
            simplified.append(JSKeyword.FUNCTION);
            if (node.isGenerator()) {
                simplified.append("*");
            }
            simplified.append(" ").append(functionName).append("(");
            for (int i = 0; i < node.getParameters().size(); i++) {
                if (i > 0) {
                    simplified.append(", ");
                }
                simplified.append(node.getParameters().get(i).toPatternString());
            }
            if (node.getRestParameter() != null) {
                if (!node.getParameters().isEmpty()) {
                    simplified.append(", ");
                }
                simplified.append("...").append(node.getRestParameter().getArgument().toPatternString());
            }
            simplified.append(") { [function body] }");
            functionSource = simplified.toString();
        }
        return functionSource;
    }

    static void inheritClassInnerNameCapture(CompilerContext compilerContext, CompilerContext targetContext) {
        String classInnerName = compilerContext.classInnerNameToCapture;
        if (classInnerName != null) {
            targetContext.classInnerNameToCapture = classInnerName;
            targetContext.captureResolver.resolveCapturedBindingIndex(classInnerName);
        }
    }

    static void inheritFunctionCaptures(CompilerContext parent, CompilerContext child, FunctionParameters parameters) {
        inheritClassInnerNameCapture(parent, child);
        inheritVisibleLexicalCapturesForDirectEvalInBody(parent, child, child.mayContainDirectEval, parameters);
    }

    static void inheritScopeObjects(CompilerContext compilerContext, CompilerContext functionContext) {
        functionContext.scopeObjectManager.inherit(compilerContext.scopeObjectManager.getObjects());
        functionContext.scopeManager.withLevel = compilerContext.scopeManager.withLevel;
        functionContext.outerWithLevel = compilerContext.scopeManager.withLevel;
    }

    /**
     * Capture every binding the enclosing code can see, for a function that may contain a direct eval, in its own body
     * or in a function nested in it: the eval can name any of them, read or write it, and only a captured binding is
     * the enclosing one, live. The enclosing function's own captures are included, so a binding several functions out
     * is captured through each one between.
     * <p>
     * Whether the function may contain an eval is decided from the function's whole extent, as
     * {@link CompilerContext#newFunctionContext} decides it: a body's own location has no end.
     */
    static void inheritVisibleLexicalCapturesForDirectEvalInBody(CompilerContext compilerContext,
            CompilerContext targetContext, boolean mayContainDirectEval, FunctionParameters parameters) {
        if (!mayContainDirectEval) {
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
        String[] enclosingCaptures = compilerContext.captureResolver.getCapturedBindingNamesBySlot();
        if (enclosingCaptures != null) {
            for (String capturedName : enclosingCaptures) {
                if (!capturedName.startsWith("#")) {
                    visibleOuterBindingNames.add(capturedName);
                }
            }
        }
        for (String bindingName : visibleOuterBindingNames) {
            // A parameter shadows the enclosing binding; it is declared after this runs, before any other local.
            if (!parameters.bindsName(bindingName)) {
                targetContext.captureResolver.resolveCapturedBindingIndex(bindingName);
            }
        }
        targetContext.captureForDirectEval();
    }

    /**
     * Whether code of a function expression can see the expression's name: no parameter and no implicit
     * {@code arguments} object hides it, and with a simple parameter list, which contains no code, no declaration of
     * the body does.
     */
    private static boolean isOwnNameVisible(OrdinaryFunctionNode node, boolean strict) {
        String name = node.getId().getName();
        FunctionParameters parameters = node.getFunctionParameters();
        return !parameters.bindsName(name) && !(node.needsArguments() && name.equals(JSArguments.NAME))
                && (parameters.hasNonSimpleParameters()
                        || !CompilerAnalysis.bodyDeclaresBinding(node.getBody(), name, strict));
    }

    static void publish(CompilerContext parent, CompilerContext child, JSBytecodeFunction function) {
        child.captureResolver.initializeTemplate(function);
        parent.emitClosure(function);
    }
}
