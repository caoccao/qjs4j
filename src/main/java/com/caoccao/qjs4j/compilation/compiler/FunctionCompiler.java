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
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.Opcode;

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
        Set<String> enclosingParameterScopeFunctionNames = inheritFunctionCaptures(compilerContext, functionContext,
                node.getFunctionParams());
        // Check for "use strict" directive early and update strict mode
        // This ensures nested functions inherit the correct strict mode
        if (node.getBody().hasUseStrictDirective()) {
            functionContext.strictMode = true;
        }

        FunctionParametersCompiler parameters = new FunctionParametersCompiler(functionContext, node.getParams());
        boolean bindsOwnName = !declaration && node.getId() != null
                && !node.getFunctionParams().bindsName(node.getId().getName());
        functionContext.declareEvalVariables(node, node.getBody(), bindsOwnName);
        if (node.needsArguments()) {
            FunctionParametersCompiler.declareAndInitializeImplicitArgumentsBinding(functionContext);
        }

        // ES2024 15.2.5: the BindingIdentifier of a named function expression is bound in a
        // function environment that *wraps* the function's parameter and variable environments.
        // Default-parameter initializers resolve through the parameter environment into it, so the
        // name is visible there; a `var`, lexical, class or function declaration of the same name
        // in the body creates a different binding that shadows it from the body onwards, and that
        // binding starts as undefined rather than holding the function object.
        //
        // Both halves are modelled with two local slots: the self-name slot is declared first so
        // defaults see it, and the body declaration then takes over the name in a fresh slot.
        Integer selfNameLocalIndex = null;
        boolean selfNameShadowedByBodyDeclaration = false;
        if (bindsOwnName) {
            String selfName = node.getId().getName();
            selfNameShadowedByBodyDeclaration = CompilerAnalysis.bodyDeclaresBinding(node.getBody(), selfName,
                    functionContext.strictMode);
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

        // Everything compiled from here to the end of parameter initialization sits in the
        // parameter environment, so a closure created there has to carry the function-expression
        // bindings with it — see CompilerContext.parameterScopeFunctionNames. This function's own
        // name goes in front of whatever it inherited rather than replacing it, because a closure
        // here is inside both environments. The inherited list is restored afterwards rather than
        // cleared: a function nested in an *enclosing* function's default initializer is still
        // inside that initializer, body and all.
        Set<String> inheritedParameterScopeFunctionNames = functionContext.parameterScopeFunctionNames;
        if (selfNameShadowedByBodyDeclaration) {
            functionContext.parameterScopeFunctionNames = withParameterScopeName(inheritedParameterScopeFunctionNames,
                    node.getId().getName());
        }

        parameters.initialize(node, node.isGenerator());

        // The parameter environment is fully built by now, so anything the body declares under the
        // function's own name takes over that name in a slot of its own. Bytecode emitted above for
        // the default initializers keeps referring to the self-name slot by index.
        functionContext.parameterScopeFunctionNames = inheritedParameterScopeFunctionNames;
        int bodyScopeEnteredLocalIndex = -1;
        if (selfNameShadowedByBodyDeclaration) {
            String selfName = node.getId().getName();
            // The one thing an index cannot express: which of the two environments the frame is
            // executing in. Direct eval resolves by name at run time and needs to know, so the
            // transition is recorded in a slot of its own — false for the whole of parameter
            // initialization, true from the first instruction of the body.
            bodyScopeEnteredLocalIndex = functionContext.scopeManager.currentScope()
                    .declareLocal("#function_expression_body_entered_" + selfName);
            functionContext.emitter.emitOpcode(Opcode.PUSH_TRUE);
            functionContext.emitter.emitPutLocal(bodyScopeEnteredLocalIndex);
            functionContext.scopeManager.currentScope().shadowLocalWithFreshSlot(selfName,
                    "#function_expression_name_" + selfName);
        }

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
            if (functionName.equals(compilerContext.defaultExportFunctionName)) {
                // The generated name and the space before it are no part of the source.
                int nameIndex = node.getId().getLocation().offset() - node.getLocation().offset();
                functionSource = functionSource.substring(0, nameIndex - 1)
                        + functionSource.substring(nameIndex + functionName.length());
                functionName = JSKeyword.DEFAULT;
            }
        }
        boolean constructable = !forceNonConstructor && !node.isAsync() && !node.isGenerator();
        JSBytecodeFunction function = new JSBytecodeFunction(compilerContext.requireRealm("A function", node),
                functionBytecode, functionName, node.getFunctionParams().computeDefinedArgCount(), JSValue.NO_ARGS,
                null, constructable, node.isAsync(), node.isGenerator(), false, functionContext.strictMode,
                functionSource, selfCaptureIndex);
        function.setHasParameterExpressions(node.getFunctionParams().hasNonSimpleParameters());
        if (selfNameLocalIndex != null) {
            function.setSelfLocalIndex(selfNameLocalIndex);
        }
        if (bodyScopeEnteredLocalIndex >= 0) {
            function.setOwnParameterScopeFunctionName(node.getId().getName(), bodyScopeEnteredLocalIndex);
        }
        publish(compilerContext, functionContext, function, enclosingParameterScopeFunctionNames);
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
            StringBuilder funcSource = new StringBuilder();
            if (node.isAsync()) {
                funcSource.append("async ");
            }
            funcSource.append(JSKeyword.FUNCTION);
            if (node.isGenerator()) {
                funcSource.append("*");
            }
            funcSource.append(" ").append(functionName).append("(");
            for (int i = 0; i < node.getParams().size(); i++) {
                if (i > 0) {
                    funcSource.append(", ");
                }
                funcSource.append(node.getParams().get(i).toPatternString());
            }
            if (node.getRestParameter() != null) {
                if (!node.getParams().isEmpty()) {
                    funcSource.append(", ");
                }
                funcSource.append("...").append(node.getRestParameter().getArgument().toPatternString());
            }
            funcSource.append(") { [function body] }");
            functionSource = funcSource.toString();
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

    static Set<String> inheritFunctionCaptures(CompilerContext parent, CompilerContext child, FunctionParams params) {
        inheritClassInnerNameCapture(parent, child);
        Set<String> parameterNames = inheritParameterScopeFunctionNameCapture(parent, child);
        inheritVisibleLexicalCapturesForDirectEvalInBody(parent, child, child.mayContainDirectEval, params);
        return parameterNames;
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
            CompilerContext targetContext, boolean mayContainDirectEval, FunctionParams parameters) {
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

    static void publish(CompilerContext parent, CompilerContext child, JSBytecodeFunction function,
            Set<String> inheritedParameterNames) {
        function.setInheritedParameterScopeFunctionNames(inheritedParameterNames);
        child.captureResolver.initializeTemplate(function);
        parent.emitClosure(function);
    }

    /**
     * Add a name to the set of named-function-expression bindings the enclosing parameter environments make visible.
     * <p>
     * A set that already carries the name is already the answer, and is returned as it stands: an inner function
     * expression reusing an outer one's name shadows it, and the entry says all the consumers ask — whether the name
     * resolves through a parameter environment.
     *
     * @param enclosingNames
     *            the enclosing environments' names
     * @param name
     *            the name to add
     * @return the set including that name
     */
    private static Set<String> withParameterScopeName(Set<String> enclosingNames, String name) {
        if (enclosingNames.isEmpty()) {
            return Set.of(name);
        }
        if (enclosingNames.contains(name)) {
            return enclosingNames;
        }
        Set<String> names = new HashSet<>(enclosingNames);
        names.add(name);
        return Collections.unmodifiableSet(names);
    }
}
