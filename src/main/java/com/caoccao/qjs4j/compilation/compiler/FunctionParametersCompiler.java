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
import com.caoccao.qjs4j.core.JSArguments;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.*;

/** Parameter slots shared by argument declaration, default evaluation, and destructuring. */
final class FunctionParametersCompiler {
    private final int firstPattern;
    private final CompilerContext functionContext;
    private final int[] slots;

    FunctionParametersCompiler(CompilerContext functionContext, List<Pattern> params) {
        this.functionContext = functionContext;
        slots = new int[params.size()];
        int firstPatternIndex = slots.length;
        CompilerScope scope = functionContext.scopeManager.currentScope();
        for (int i = 0; i < slots.length; i++) {
            Pattern param = params.get(i);
            if (param instanceof Identifier id) {
                slots[i] = scope.declareParameter(id.getName());
            } else {
                slots[i] = scope.declareParameter("#param_" + i);
                PatternCompiler.declarePatternVariables(functionContext, param);
                firstPatternIndex = Math.min(firstPatternIndex, i);
            }
        }
        firstPattern = firstPatternIndex;
    }

    private void emitParameterInitializers(FunctionParams functionParams, ASTNode ast) {
        List<Pattern> params = functionParams.params();
        List<Expression> defaults = functionParams.defaults();
        if (defaults != null && slots.length < defaults.size()) {
            throw new JSCompilerException("Parameter slot indexes are not aligned with default parameters", ast);
        }
        if (slots.length == 0 || !functionParams.hasNonSimpleParameters()) {
            return;
        }

        Set<String> originalTdzLocals = new HashSet<>(functionContext.tdzLocals);
        Set<String> pendingParameterTdzNames = new HashSet<>();
        for (Pattern pattern : params) {
            pendingParameterTdzNames.addAll(pattern.getBoundNames());
        }

        for (int i = 0; i < slots.length; i++) {
            int parameterSlotIndex = slots[i];
            functionContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, parameterSlotIndex);
        }

        for (int i = 0; i < slots.length; i++) {
            Expression defaultExpr = defaults != null && i < defaults.size() ? defaults.get(i) : null;
            functionContext.tdzLocals.clear();
            functionContext.tdzLocals.addAll(originalTdzLocals);
            functionContext.tdzLocals.addAll(pendingParameterTdzNames);
            // GET_ARG idx - push the argument value onto the stack
            functionContext.emitter.emitIntOperand(Opcode.GET_ARG, i);
            if (defaultExpr != null) {
                // DUP - duplicate for the comparison
                functionContext.emitter.emitOpcode(Opcode.DUP);
                // UNDEFINED - push undefined for comparison
                functionContext.emitter.emitOpcode(Opcode.UNDEFINED);
                // STRICT_EQ - check if arg === undefined
                functionContext.emitter.emitOpcode(Opcode.STRICT_EQ);
                // IF_FALSE label - if arg !== undefined, skip default
                int skipLabel = functionContext.emitter.emitJump(Opcode.IF_FALSE);
                // DROP - drop the duplicated arg value (it was undefined)
                functionContext.emitter.emitOpcode(Opcode.DROP);
                // Compile the default expression
                functionContext.compileExpression(defaultExpr);
                if (params.get(i) instanceof Identifier parameterIdentifier && defaultExpr.isAnonymousFunction()) {
                    functionContext.emitter.emitOpcodeAtom(Opcode.SET_NAME, parameterIdentifier.getName());
                }
                // DUP - duplicate for PUT_ARG
                functionContext.emitter.emitOpcode(Opcode.DUP);
                // PUT_ARG idx - store back into the argument slot
                functionContext.emitter.emitIntOperand(Opcode.PUT_ARG, i);
                // label: - skip target (value is on stack, either original arg or default)
                functionContext.emitter.patchJumpToHere(skipLabel);
            }
            // PUT_LOCAL idx - store into the local variable slot
            int parameterSlotIndex = slots[i];
            functionContext.emitter.emitPutLocal(parameterSlotIndex);
            pendingParameterTdzNames.removeAll(params.get(i).getBoundNames());
        }
        functionContext.tdzLocals.clear();
        functionContext.tdzLocals.addAll(originalTdzLocals);
    }

    private void emitRestParameterBinding(RestParameter restParameter) {
        if (restParameter.getArgument() instanceof Identifier restId) {
            // Simple rest: ...args → declare local and store
            String restParamName = restId.getName();
            int restLocalIndex = functionContext.scopeManager.currentScope().declareLocal(restParamName);
            functionContext.emitter.emitIntOperand(Opcode.PUT_LOC, restLocalIndex);
        } else {
            // Destructured rest: ...[a, b] or ...{a, b} → compile pattern assignment
            functionContext.compilePattern(restParameter.getArgument());
        }
    }

    <T extends ASTNode & FunctionNode> void initialize(T node, boolean generator) {
        boolean savedInParameterList = functionContext.inParameterList;
        functionContext.inParameterList = true;
        try {
            initializeParameters(node);
        } finally {
            functionContext.inParameterList = savedInParameterList;
        }
        if (generator) {
            functionContext.emitter.emitOpcode(Opcode.INITIAL_YIELD);
        }
    }

    private <T extends ASTNode & FunctionNode> void initializeParameters(T node) {
        emitParameterInitializers(node.getFunctionParams(), node);
        if (node.getRestParameter() != null) {
            functionContext.emitter.emitIntOperand(Opcode.REST, slots.length);
            emitRestParameterBinding(node.getRestParameter());
        }
        for (int i = firstPattern; i < slots.length; i++) {
            Pattern pattern = node.getParams().get(i);
            if (!(pattern instanceof Identifier)) {
                functionContext.emitter.emitSourcePosition(pattern.getLocation());
                functionContext.emitter.emitGetLocal(slots[i]);
                if (pattern instanceof ObjectPattern) {
                    functionContext.objectPatternSource = CompilerContext.PARAMETER_PATTERN_SOURCE;
                }
                functionContext.compilePattern(pattern);
            }
        }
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
}
