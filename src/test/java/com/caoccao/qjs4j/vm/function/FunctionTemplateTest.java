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

package com.caoccao.qjs4j.vm.function;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import java.util.IdentityHashMap;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

public class FunctionTemplateTest extends BaseTest {
    private JSBytecodeFunction function(Bytecode bytecode) {
        return new JSBytecodeFunction(context, bytecode, "f", 0, JSValue.NO_ARGS, null, false, false, false, false,
                true, "function f() { [bytecode] }");
    }

    @Test
    public void testAnalysisTracksOperandsAndNestedCaptures() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, Opcode.EVAL.getCode());
        emitter.emitOpcode(Opcode.RETURN);
        FunctionTemplate template = new FunctionTemplate(emitter.build(0));
        assertThat(template.getAnalysis().hasDirectEvalCall()).isFalse();
        assertThat(template.getAnalysis().varRefOperandLimit()).isZero();

        JSBytecodeFunction child = function(template.getBytecode());
        child.setCaptureSourceInfos(new int[]{-4});
        Bytecode changed = template.getBytecode().withConstants(new JSValue[]{child});
        FunctionTemplate other = template.withBytecode(changed);
        assertThat(other.getAnalysis().varRefOperandLimit()).isEqualTo(4);
        assertThat(template.getAnalysis().varRefOperandLimit()).isZero();
        assertThat(template.withBytecode(template.getBytecode())).isSameAs(template);
    }

    @Test
    public void testClosuresShareTemplateCaches() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcodeAtom(Opcode.GET_FIELD, "x");
        emitter.emitOpcode(Opcode.RETURN);
        Bytecode code = emitter.build(0);
        JSBytecodeFunction originalFunction = function(code);
        JSBytecodeFunction independent = function(code);
        FunctionTemplate template = originalFunction.getTemplate();
        FunctionCaches caches = template.getCaches();
        assertThat(caches.findFieldReadCache(0)).isNull();
        assertThat(caches.findFieldWriteCache(0)).isNull();
        assertThat(originalFunction.copyProgram(null).getTemplate()).isSameAs(template);
        assertThat(originalFunction.createClosure(context, independent, JSUndefined.INSTANCE, JSUndefined.INSTANCE,
                null, JSValue.NO_ARGS, new VarRef[0]).getTemplate()).isSameAs(template);
        assertThat(template.getAnalysis()).isSameAs(template.getAnalysis());
        assertThat(caches.getFieldReadCache(0)).isSameAs(caches.findFieldReadCache(0));
        assertThat(caches.getFieldWriteCache(0)).isNotSameAs(caches.getFieldReadCache(0))
                .isNotSameAs(caches.getFieldDefinitionCache(0));
        assertThat(caches.findFieldWriteCache(0)).isSameAs(caches.getFieldWriteCache(0));
        assertThat(independent.getTemplate().getCaches().findFieldReadCache(0)).isNull();
    }

    @Test
    public void testClosuresShareTheDescriptionButNoProperties() {
        JSArray functions = (JSArray) context.eval("""
                const make = (k) => function named(a, b = 1) { return k; };
                [make(1), make(2)]
                """);
        JSBytecodeFunction first = (JSBytecodeFunction) functions.get(0);
        JSBytecodeFunction second = (JSBytecodeFunction) functions.get(1);
        assertThat(first.getTemplate()).isSameAs(second.getTemplate());
        assertThat(first.getSourceCode()).isEqualTo("function named(a, b = 1) { return k; }");
        assertThat(first.get(JSPropertyKey.PROTOTYPE)).isNotSameAs(second.get(JSPropertyKey.PROTOTYPE));
        first.defineProperty(JSPropertyKey.NAME, new JSString("other"), JSPropertyDescriptor.DataState.Configurable);
        first.set("extra", JSNumber.of(1));
        assertThat(first.get(JSPropertyKey.NAME).toString()).isEqualTo("other");
        assertThat(second.get(JSPropertyKey.NAME).toString()).isEqualTo("named");
        assertThat(second.get(JSPropertyKey.LENGTH).toString()).isEqualTo("1");
        assertThat(second.get("extra")).isSameAs(JSUndefined.INSTANCE);
        assertThat(second.getName()).isEqualTo("named");
    }

    @Test
    public void testDescriptionSurvivesOtherBytecode() {
        Bytecode code = new BytecodeEmitter().build(0);
        FunctionTemplate template = new FunctionTemplate(code, "f", 2, true, false, true, false, false, 3);
        template.bodyScopeEnteredLocalIndex = 4;
        template.capturedVarNames = new String[]{"a"};
        template.captureSourceInfos = new int[]{-1};
        template.classPrivateSymbols = Set.of(new JSSymbol("#x"));
        template.displaysAsArgumentsObjectInToString = true;
        template.hasArgumentsParameterBinding = true;
        template.hasParameterExpressions = true;
        template.inheritedParameterScopeFunctionNames = Set.of("g");
        template.numericCallbackProfiled = true;
        template.parameterScopeFunctionName = "h";
        template.selfLocalIndex = 5;
        template.sourceCode = "source";
        template.setCreationScope(DirectEvalScope.allLocals(1));
        template.markStaticInitializer();
        FunctionTemplate copy = template.withBytecode(code.withConstants(new JSValue[]{JSNull.INSTANCE}));
        assertThat(copy).usingRecursiveComparison()
                .ignoringFields("analysis", "bytecode", "caches", "mapCalls", "numericCallbackProfiled")
                .isEqualTo(template);
        // The executions of the other code have shown nothing about this one.
        assertThat(copy.numericCallbackProfiled).isFalse();
    }

    @Test
    public void testPrivateSymbolRemapPreservesMetadataAndFunctionFlags() {
        JSSymbol original = new JSSymbol("#x");
        JSSymbol replacement = new JSSymbol("#x");
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitSourcePosition(new SourceLocation(2, 3, 0));
        emitter.emitOpcodeConstant(Opcode.PUSH_CONST, original);
        emitter.emitOpcode(Opcode.RETURN);
        JSBytecodeFunction originalFunction = function(emitter.build(1, new String[]{"x"}));
        originalFunction.getTemplate().markStaticInitializer();
        DirectEvalScope scope = DirectEvalScope.allLocals(1);
        originalFunction.getTemplate().setCreationScope(scope);
        IdentityHashMap<JSSymbol, JSSymbol> symbols = new IdentityHashMap<>();
        symbols.put(original, replacement);
        JSBytecodeFunction copy = originalFunction.copyTemplateWithRemappedPrivateSymbols(symbols);
        assertThat(copy.getBytecode().getConstants()[0]).isSameAs(replacement);
        assertThat(originalFunction.getBytecode().getConstants()[0]).isSameAs(original);
        assertThat(copy.getBytecode().getInstructions()).isSameAs(originalFunction.getBytecode().getInstructions());
        assertThat(copy.getBytecode().getMetadata()).isSameAs(originalFunction.getBytecode().getMetadata());
        assertThat(copy.getBytecode().getMetadata().getSourcePosition(0)).containsExactly(2, 3);
        assertThat(copy.getBytecode().getLocalVarNames()).containsExactly("x");
        assertThat(copy.getTemplate().getCaches()).isNotSameAs(originalFunction.getTemplate().getCaches());
        assertThat(copy.getEvalDynamicScope()).isSameAs(scope);
        assertThat(copy.getTemplate().isStaticInitializer()).isTrue();
        assertThat(copy.isDirectlyCallable(context)).isFalse();
        JSBytecodeFunction independent = function(originalFunction.getBytecode());
        assertThat(independent.getEvalDynamicScope()).isSameAs(DirectEvalScope.NONE);
        assertThat(independent.getTemplate().isStaticInitializer()).isFalse();
    }

    @Test
    public void testSiteMarkersAreReusedByInstruction() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.CATCH, 0);
        int gosub = emitter.currentOffset();
        emitter.emitIntOperand(Opcode.GOSUB, 0);
        int end = emitter.currentOffset();
        emitter.emitOpcode(Opcode.RETURN_UNDEF);
        FunctionCaches caches = function(emitter.build(0)).getTemplate().getCaches();
        assertThat(caches.getCatchOffsetMarker(0)).isSameAs(caches.getCatchOffsetMarker(0));
        assertThat(caches.getReturnAddressMarker(gosub, end)).isSameAs(caches.getReturnAddressMarker(gosub, end));
    }
}
