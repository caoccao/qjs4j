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
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.bytecode.CallSites;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.List;

/**
 * Declares the parameters of a function and initializes them one after another, as ES2024 IteratorBindingInitialization
 * does: the default value of a parameter, and its pattern, see the parameters before it, the names of their patterns
 * included. Reading one that is not initialized yet is a ReferenceError.
 */
final class FunctionParametersCompiler {
    private final CompilerContext functionContext;
    private final FunctionParameters parameters;

    FunctionParametersCompiler(CompilerContext functionContext, FunctionParameters parameters) {
        this.functionContext = functionContext;
        this.parameters = parameters;
        CompilerScope scope = functionContext.scopeManager.currentScope();
        for (Pattern parameter : parameters.parameters()) {
            if (parameter instanceof Identifier identifier) {
                scope.declareParameter(identifier.getName());
            } else {
                PatternCompiler.declarePatternVariables(functionContext, parameter);
            }
        }
        if (parameters.restParameter() != null) {
            PatternCompiler.declarePatternVariables(functionContext, parameters.restParameter().getArgument());
        }
    }

    /**
     * Give a parameter the value at the top of the stack, taking it apart for a pattern.
     * <p>
     * Stack: value ->
     *
     * @param defaultValue
     *            the parameter's default value, or null
     */
    private void emitBinding(Pattern parameter, Expression defaultValue) {
        if (parameter instanceof Identifier identifier) {
            functionContext.emitter
                    .emitPutLocal(functionContext.scopeManager.currentScope().getLocal(identifier.getName()));
        } else {
            functionContext.emitter.emitSourcePosition(parameter.getLocation());
            if (parameter instanceof ObjectPattern) {
                functionContext.objectPatternSource = new CallSiteNames.PatternSource(
                        defaultValue == null ? CallSites.DESCRIPTION : CallPrinter.describeDefaultedParameter(), null,
                        false);
            } else {
                functionContext.arrayPatternSite = CallSiteNames.describeLeftover(defaultValue);
            }
            functionContext.compilePattern(parameter);
        }
        parameter.getBoundNames().forEach(functionContext.tdzLocals::remove);
    }

    /** Stack: (empty) -> the argument, or the parameter's default value when that is undefined */
    private void emitValue(int index, Pattern parameter, Expression defaultValue) {
        BytecodeEmitter emitter = functionContext.emitter;
        emitter.emitIntOperand(Opcode.GET_ARG, index);
        if (defaultValue != null) {
            emitter.emitOpcode(Opcode.DUP);
            emitter.emitOpcode(Opcode.UNDEFINED);
            emitter.emitOpcode(Opcode.STRICT_EQ);
            int skip = emitter.emitJump(Opcode.IF_FALSE);
            emitter.emitOpcode(Opcode.DROP);
            ExpressionCompiler.compileInitializer(functionContext, parameter, defaultValue);
            // Store it back into the argument slot too.
            emitter.emitOpcode(Opcode.DUP);
            emitter.emitIntOperand(Opcode.PUT_ARG, index);
            emitter.patchJumpToHere(skip);
        }
    }

    void initialize(boolean generator) {
        // The virtual machine binds the parameters of a simple list.
        if (parameters.hasNonSimpleParameters()) {
            boolean savedInParameterList = functionContext.inParameterList;
            functionContext.inParameterList = true;
            try {
                initializeParameters();
            } finally {
                functionContext.inParameterList = savedInParameterList;
            }
        }
        if (generator) {
            functionContext.emitter.emitOpcode(Opcode.INITIAL_YIELD);
        }
    }

    private void initializeParameters() {
        if (needsTemporalDeadZone()) {
            CompilerScope scope = functionContext.scopeManager.currentScope();
            parameters.forEachBoundName(name -> {
                functionContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, scope.getLocal(name));
                functionContext.tdzLocals.add(name);
            });
        }
        List<Pattern> patterns = parameters.parameters();
        List<Expression> defaults = parameters.defaults();
        for (int i = 0; i < patterns.size(); i++) {
            Expression defaultValue = defaults != null && i < defaults.size() ? defaults.get(i) : null;
            emitValue(i, patterns.get(i), defaultValue);
            emitBinding(patterns.get(i), defaultValue);
        }
        if (parameters.restParameter() != null) {
            functionContext.emitter.emitIntOperand(Opcode.REST, patterns.size());
            emitBinding(parameters.restParameter().getArgument(), null);
        }
    }

    /**
     * Whether an expression in the parameter list could read a parameter before it is initialized. A list that only
     * takes values apart has none that could, and neither has one whose expressions are constants.
     */
    private boolean needsTemporalDeadZone() {
        List<Expression> defaults = parameters.defaults();
        return defaults != null && defaults.stream().anyMatch(value -> value != null && !isConstant(value))
                || parameters.parameters().stream().anyMatch(FunctionParametersCompiler::evaluatesExpression)
                || parameters.restParameter() != null && evaluatesExpression(parameters.restParameter().getArgument());
    }

    static void declareAndInitializeImplicitArgumentsBinding(CompilerContext functionContext) {
        if (functionContext.inGlobalScope || functionContext.isInArrowFunction) {
            return;
        }
        if (functionContext.scopeManager.currentScope().getLocal(JSArguments.NAME) != null) {
            return;
        }

        int argumentsLocalIndex = functionContext.scopeManager.currentScope().declareLocal(JSArguments.NAME);
        functionContext.emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_ARGUMENTS);
        functionContext.emitter.emitIntOperand(Opcode.PUT_LOC, argumentsLocalIndex);
    }

    /** Whether a parameter's pattern has a default value or a computed key that is not constant. */
    private static boolean evaluatesExpression(Pattern pattern) {
        if (pattern instanceof AssignmentPattern assignment) {
            return !isConstant(assignment.getRight()) || evaluatesExpression(assignment.getLeft());
        }
        if (pattern instanceof ArrayPattern arrayPattern) {
            return arrayPattern.getElements().stream().anyMatch(FunctionParametersCompiler::evaluatesExpression);
        }
        if (pattern instanceof RestElement restElement) {
            return evaluatesExpression(restElement.getArgument());
        }
        // The rest of an object pattern can only be a name.
        return pattern instanceof ObjectPattern objectPattern && objectPattern.getProperties().stream()
                .anyMatch(property -> property.isComputed() && !isConstant(property.getKey())
                        || evaluatesExpression(property.getValue()));
    }

    private static boolean isConstant(Expression expression) {
        return expression instanceof Literal
                || expression instanceof ArrayExpression array && array.getElements().isEmpty()
                || expression instanceof ObjectExpression object && object.getProperties().isEmpty()
                || expression instanceof UnaryExpression unary && unary.getOperand() instanceof Literal;
    }
}
