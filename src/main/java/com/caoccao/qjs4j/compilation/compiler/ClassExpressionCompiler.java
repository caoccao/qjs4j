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
import com.caoccao.qjs4j.core.JSKeyword;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.vm.Opcode;

import java.util.*;

/**
 * Handles compilation of class expressions.
 */
final class ClassExpressionCompiler {
    private ClassExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, ClassDeclaration classDecl) {
        BytecodeEmitter emitter = compilerContext.emitter;
        compile(compilerContext, classDecl.asExpression());

        // Store the class constructor in a variable
        if (classDecl.getId() != null) {
            String varName = classDecl.getId().getName();
            if (!compilerContext.inGlobalScope) {
                emitter.emitPutLocal(compilerContext.scopeManager.currentScope().declareLocal(varName));
            } else if (compilerContext.tdzLocals.contains(varName)) {
                // TDZ local: class was pre-declared as a local for TDZ enforcement
                Integer localIndex = compilerContext.scopeManager.findLocalInScopes(varName);
                if (localIndex != null) {
                    emitter.emitPutLocal(localIndex);
                    // Direct eval creates an ephemeral lexical environment. When program
                    // lexicals are predeclared as locals, do not materialize class bindings
                    // on the global object.
                    if (!compilerContext.predeclareProgramLexicalsAsLocals) {
                        // Also store as global variable so class methods (compiled with separate
                        // BytecodeCompiler contexts) can access this class via GET_VAR.
                        emitter.emitGetLocal(localIndex);
                        emitter.emitOpcodeAtom(Opcode.PUT_VAR, varName);
                    }
                }
            } else {
                compilerContext.nonDeletableGlobalBindings.add(varName);
                emitter.emitOpcodeAtom(Opcode.PUT_VAR, varName);
            }
        }
    }

    static void compile(CompilerContext compilerContext, ClassExpression classExpr) {
        String className = classExpr.getId() != null
                ? classExpr.getId().getName()
                : (compilerContext.inferredClassName != null ? compilerContext.inferredClassName : "");

        int classNameLocalIndex = -1;
        boolean hasClassNameScope = classExpr.getId() != null;
        boolean classNameWasTDZ = hasClassNameScope && compilerContext.tdzLocals.contains(className);
        if (hasClassNameScope) {
            compilerContext.scopeManager.enterScope();
            classNameLocalIndex = compilerContext.scopeManager.currentScope().declareConstLocal(className);
            compilerContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, classNameLocalIndex);
            compilerContext.tdzLocals.add(className);
        }

        compilerContext.pushState();
        try {
            compilerContext.inClassBody = true;

            if (classExpr.getSuperClass() != null) {
                FunctionExpressionCompiler.emitStrictClassBodyExpression(compilerContext, classExpr.getSuperClass());
            } else {
                compilerContext.emitter.emitOpcode(Opcode.UNDEFINED);
            }

            List<MethodDefinition> methods = new ArrayList<>();
            List<MethodDefinition> privateInstanceMethods = new ArrayList<>();
            List<MethodDefinition> privateStaticMethods = new ArrayList<>();
            List<PropertyDefinition> instanceFields = new ArrayList<>();
            List<ClassElement> staticInitializers = new ArrayList<>();
            List<PropertyDefinition> computedFieldsInDefinitionOrder = new ArrayList<>();
            IdentityHashMap<PropertyDefinition, JSSymbol> computedFieldSymbols = new IdentityHashMap<>();
            IdentityHashMap<PropertyDefinition, String> autoAccessorBackingNames = new IdentityHashMap<>();
            MethodDefinition constructor = null;
            LinkedHashMap<String, String> privateNameKinds = new LinkedHashMap<>();

            for (ClassElement element : classExpr.getBody()) {
                if (element instanceof MethodDefinition method) {
                    if (method.isConstructor()) {
                        constructor = method;
                    } else if (method.isPrivate()) {
                        if (method.isStatic()) {
                            privateStaticMethods.add(method);
                        } else {
                            privateInstanceMethods.add(method);
                        }
                        if (method.getKey() instanceof PrivateIdentifier privateId) {
                            ClassElementCompiler.registerPrivateName(privateNameKinds, privateId.getName(),
                                    method.getKind(), privateId);
                        }
                    } else {
                        methods.add(method);
                    }
                } else if (element instanceof PropertyDefinition field) {
                    if (field.isStatic()) {
                        staticInitializers.add(field);
                    } else {
                        instanceFields.add(field);
                    }

                    if (field.isPrivate() && field.getKey() instanceof PrivateIdentifier privateId) {
                        ClassElementCompiler.registerPrivateName(privateNameKinds, privateId.getName(), "field",
                                privateId);
                    }

                    if (field.isAutoAccessor() && !field.isPrivate()) {
                        String backingName = PropertyDefinition.createAutoAccessorBackingName(
                                autoAccessorBackingNames.size() + 1, privateNameKinds.keySet());
                        autoAccessorBackingNames.put(field, backingName);
                        ClassElementCompiler.registerPrivateName(privateNameKinds, backingName, "field", field);
                        methods.add(field.toAutoAccessorMethod(JSKeyword.GET, backingName));
                        methods.add(field.toAutoAccessorMethod(JSKeyword.SET, backingName));
                    }

                    if (field.isComputed() && !field.isPrivate()) {
                        computedFieldsInDefinitionOrder.add(field);
                        computedFieldSymbols.put(field,
                                new JSSymbol("__computed_field_" + computedFieldsInDefinitionOrder.size()));
                    }
                } else if (element instanceof StaticBlock block) {
                    staticInitializers.add(block);
                }
            }

            LinkedHashMap<String, JSSymbol> ownPrivateSymbols = new LinkedHashMap<>();
            for (String privateName : privateNameKinds.keySet()) {
                ownPrivateSymbols.put(privateName, new JSSymbol("#" + privateName));
            }
            Map<String, JSSymbol> privateSymbols = new LinkedHashMap<>(compilerContext.privateSymbols);
            privateSymbols.putAll(ownPrivateSymbols);
            IdentityHashMap<PropertyDefinition, JSSymbol> autoAccessorBackingSymbols = new IdentityHashMap<>();
            for (Map.Entry<PropertyDefinition, String> entry : autoAccessorBackingNames.entrySet()) {
                JSSymbol backingSymbol = privateSymbols.get(entry.getValue());
                if (backingSymbol != null) {
                    autoAccessorBackingSymbols.put(entry.getKey(), backingSymbol);
                }
            }
            ClassElementCompiler elements = new ClassElementCompiler(privateSymbols, computedFieldSymbols,
                    autoAccessorBackingSymbols);
            List<ClassElementCompiler.PrivateMethodEntry> privateInstanceMethodFunctions = elements
                    .compilePrivateMethodFunctions(compilerContext, privateInstanceMethods);
            List<ClassElementCompiler.PrivateMethodEntry> privateStaticMethodFunctions = elements
                    .compilePrivateMethodFunctions(compilerContext, privateStaticMethods);

            JSBytecodeFunction constructorFunc;
            if (constructor != null) {
                constructorFunc = elements.compileMethodAsFunction(compilerContext, constructor, className,
                        classExpr.getSuperClass() != null, instanceFields, privateInstanceMethodFunctions, true);
            } else {
                constructorFunc = elements.createDefaultConstructor(compilerContext, className,
                        classExpr.getSuperClass() != null, instanceFields, privateInstanceMethodFunctions,
                        classExpr.getLocation());
            }

            String source = compilerContext.extractSourceCode(classExpr.getLocation());
            if (source != null) {
                constructorFunc.setSourceCode(source);
            }
            constructorFunc.setClassPrivateSymbols(ownPrivateSymbols.values());

            compilerContext.emitter.emitOpcodeConstant(Opcode.FCLOSURE, constructorFunc);
            compilerContext.emitter.emitOpcodeAtom(Opcode.DEFINE_CLASS, className);

            // The constructor now carries this evaluation's private-brand remapping. Close methods
            // while it is on the stack, so they share both that brand and the lexical environment.
            for (ClassElementCompiler.PrivateMethodEntry entry : privateInstanceMethodFunctions) {
                compilerContext.emitter.emitOpcodeConstant(Opcode.FCLOSURE, entry.function());
                compilerContext.emitter
                        .emitPutLocal(compilerContext.scopeManager.currentScope().getLocal(entry.bindingName()));
            }
            // The constructor reads its private methods through references to these slots, which every evaluation
            // of the class in the same frame writes again. Close the slots as soon as they hold this evaluation's
            // methods, as a loop closes its per-iteration bindings, so the constructor keeps them when the next
            // evaluation overwrites the slots — including a constructor a throwing static block let escape.
            for (ClassElementCompiler.PrivateMethodEntry entry : privateInstanceMethodFunctions) {
                compilerContext.emitter.emitIntOperand(Opcode.CLOSE_LOC,
                        compilerContext.scopeManager.currentScope().getLocal(entry.bindingName()));
            }

            compilerContext.emitter.emitOpcode(Opcode.SWAP);

            for (MethodDefinition method : methods) {
                if (method.isStatic()) {
                    compilerContext.emitter.emitOpcode(Opcode.SWAP);
                }
                String methodName = method.getSimpleName();
                JSBytecodeFunction methodFunc = elements.compileMethodAsFunction(compilerContext, method, methodName,
                        false, List.of(), List.of(), false);
                elements.emitClassMethodDefinition(compilerContext, method, methodFunc, methodName);
                if (method.isStatic()) {
                    compilerContext.emitter.emitOpcode(Opcode.SWAP);
                }
            }

            elements.installPrivateStaticMethods(compilerContext, privateStaticMethodFunctions);

            for (PropertyDefinition field : computedFieldsInDefinitionOrder) {
                elements.compileComputedFieldNameCache(compilerContext, field);
            }

            compilerContext.emitter.emitOpcode(Opcode.SWAP);
            compilerContext.emitter.emitOpcode(Opcode.NIP);

            if (hasClassNameScope) {
                compilerContext.emitter.emitOpcode(Opcode.DUP);
                compilerContext.emitter.emitPutLocal(classNameLocalIndex);
            }

            for (ClassElement staticInitializer : staticInitializers) {
                JSBytecodeFunction staticInitializerFunc;
                if (staticInitializer instanceof PropertyDefinition staticField) {
                    staticInitializerFunc = elements.compileStaticFieldInitializer(compilerContext, staticField,
                            className);
                } else if (staticInitializer instanceof StaticBlock staticBlock) {
                    staticInitializerFunc = elements.compileStaticBlock(compilerContext, staticBlock, className);
                } else {
                    continue;
                }

                compilerContext.emitter.emitOpcode(Opcode.DUP);
                compilerContext.emitter.emitOpcodeConstant(Opcode.FCLOSURE, staticInitializerFunc);
                compilerContext.emitter.emitOpcode(Opcode.SWAP);
                compilerContext.emitter.emitIntOperand(Opcode.CALL, 0);
                compilerContext.emitter.emitOpcode(Opcode.DROP);
            }

        } finally {
            if (hasClassNameScope) {
                compilerContext.scopeManager.exitScope();
                if (!classNameWasTDZ) {
                    compilerContext.tdzLocals.remove(className);
                }
            }

            compilerContext.popState();
        }
    }
}
