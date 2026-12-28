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
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.value.PrivateMethodOwner;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.*;

/**
 * Handles compilation of class expressions.
 */
final class ClassExpressionCompiler {
    private ClassExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, ClassDeclaration classDeclaration) {
        BytecodeEmitter emitter = compilerContext.emitter;
        compile(compilerContext, classDeclaration.asExpression());

        // Store the class constructor in a variable
        if (classDeclaration.getId() != null) {
            String varName = classDeclaration.getId().getName();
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
                emitter.emitOpcodeAtom(Opcode.PUT_VAR, varName);
            }
        }
    }

    static void compile(CompilerContext compilerContext, ClassExpression classExpression) {
        compile(compilerContext, classExpression,
                classExpression.getId() != null ? classExpression.getId().getName() : "", Opcode.DEFINE_CLASS);
    }

    /**
     * @param className
     *            the name of the class
     * @param definition
     *            {@link Opcode#DEFINE_CLASS}, or {@link Opcode#DEFINE_CLASS_COMPUTED} to name it by the property key
     *            that is on the stack
     */
    private static void compile(CompilerContext compilerContext, ClassExpression classExpression, String className,
            Opcode definition) {
        int classNameLocalIndex = -1;
        boolean hasClassNameScope = classExpression.getId() != null;
        boolean classNameWasTDZ = hasClassNameScope && compilerContext.tdzLocals.contains(className);
        if (hasClassNameScope) {
            compilerContext.scopeManager.enterScope();
            classNameLocalIndex = compilerContext.scopeManager.currentScope().declareConstLocal(className);
            compilerContext.emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, classNameLocalIndex);
            compilerContext.tdzLocals.add(className);
        }

        // Every part of a class is strict mode code, and its heritage and computed keys are part of this function.
        boolean beginsStrictCode = !compilerContext.strictMode && evaluatesExpressions(classExpression);
        compilerContext.pushState();
        try {
            if (beginsStrictCode) {
                compilerContext.emitStrictCode(true);
            }
            compilerContext.strictMode = true;

            boolean derived = classExpression.getSuperClass() != null;
            if (derived) {
                compilerContext.compileExpression(classExpression.getSuperClass());
            } else {
                compilerContext.emitter.emitOpcode(Opcode.UNDEFINED);
            }

            // The public methods, and the fields whose keys are computed, in the order that their keys are evaluated.
            List<ClassMember<?>> keyedMembers = new ArrayList<>();
            List<MethodDefinition> privateInstanceMethods = new ArrayList<>();
            List<MethodDefinition> privateStaticMethods = new ArrayList<>();
            List<PropertyDefinition> instanceFields = new ArrayList<>();
            List<ClassElement> staticInitializers = new ArrayList<>();
            IdentityHashMap<PropertyDefinition, String> computedKeyBindings = new IdentityHashMap<>();
            IdentityHashMap<PropertyDefinition, String> autoAccessorBackingNames = new IdentityHashMap<>();
            MethodDefinition constructor = null;
            LinkedHashMap<String, String> privateNameKinds = new LinkedHashMap<>();

            for (ClassElement element : classExpression.getBody()) {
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
                        keyedMembers.add(method);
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
                        keyedMembers.add(field.toAutoAccessorMethod(JSKeyword.GET, backingName));
                        keyedMembers.add(field.toAutoAccessorMethod(JSKeyword.SET, backingName));
                    }

                    if (field.isComputed() && !field.isPrivate()) {
                        keyedMembers.add(field);
                        String binding = "#computed_key_" + field.getKey().getLocation().offset();
                        compilerContext.scopeManager.currentScope().declareConstLocal(binding);
                        computedKeyBindings.put(field, binding);
                    }
                } else if (element instanceof StaticBlock block) {
                    staticInitializers.add(block);
                }
            }

            LinkedHashMap<String, JSSymbol> ownPrivateSymbols = new LinkedHashMap<>();
            for (String privateName : privateNameKinds.keySet()) {
                ownPrivateSymbols.put(privateName, JSSymbol.privateName("#" + privateName));
            }
            // V8 calls a class without a name by the one of its own binding where it compares the object with it.
            putMethodSymbols(ownPrivateSymbols, privateInstanceMethods,
                    new PrivateMethodOwner(hasClassNameScope ? className : "anonymous", false));
            putMethodSymbols(ownPrivateSymbols, privateStaticMethods,
                    new PrivateMethodOwner(hasClassNameScope ? className : ".", true));
            Map<String, JSSymbol> privateSymbols = new LinkedHashMap<>(compilerContext.privateSymbols);
            privateSymbols.putAll(ownPrivateSymbols);
            IdentityHashMap<PropertyDefinition, JSSymbol> autoAccessorBackingSymbols = new IdentityHashMap<>();
            for (Map.Entry<PropertyDefinition, String> entry : autoAccessorBackingNames.entrySet()) {
                JSSymbol backingSymbol = privateSymbols.get(entry.getValue());
                if (backingSymbol != null) {
                    autoAccessorBackingSymbols.put(entry.getKey(), backingSymbol);
                }
            }
            ClassElementCompiler elements = new ClassElementCompiler(privateSymbols, computedKeyBindings,
                    autoAccessorBackingSymbols);
            List<ClassElementCompiler.PrivateMethodEntry> privateInstanceMethodFunctions = elements
                    .compilePrivateMethodFunctions(compilerContext, privateInstanceMethods);
            List<ClassElementCompiler.PrivateMethodEntry> privateStaticMethodFunctions = elements
                    .compilePrivateMethodFunctions(compilerContext, privateStaticMethods);

            boolean hasInstanceElements = !instanceFields.isEmpty() || !privateInstanceMethodFunctions.isEmpty();
            String instanceInitializer = constructor != null && hasInstanceElements
                    ? elements.declareInstanceInitializer(compilerContext, constructor, derived,
                            classExpression.getLocation())
                    : null;

            JSBytecodeFunction constructorFunction;
            if (constructor != null) {
                constructorFunction = elements.compileMethodAsFunction(compilerContext, constructor, className, derived,
                        instanceFields, privateInstanceMethodFunctions, true);
            } else {
                constructorFunction = elements.createDefaultConstructor(compilerContext, className, derived,
                        instanceFields, privateInstanceMethodFunctions, classExpression.getLocation());
            }

            String source = compilerContext.extractSourceCode(classExpression.getLocation());
            if (source != null) {
                constructorFunction.setSourceCode(source);
            }
            constructorFunction.setClassPrivateSymbols(ownPrivateSymbols.values());

            compilerContext.emitClosure(constructorFunction);
            if (derived && keyedMembers.isEmpty()) {
                compilerContext.emitter.emitCallSite(CallSiteNames.describeLeftover(classExpression.getSuperClass()));
            }
            compilerContext.emitter.emitOpcodeAtom(definition, className);
            compilerContext.emitter.emitU8(derived ? BytecodeOperands.DEFINE_CLASS_HAS_HERITAGE : 0);

            // Stack: prototype constructor -> constructor prototype.
            compilerContext.emitter.emitOpcode(Opcode.SWAP);
            compilerContext.privateSymbols = privateSymbols;

            if (instanceInitializer != null) {
                compilerContext.emitClosure(elements.compileInstanceInitializer(compilerContext,
                        privateInstanceMethodFunctions, instanceFields, className, classExpression.getLocation()));
                compilerContext.emitter.emitOpcode(Opcode.SET_HOME_OBJECT);
                int local = compilerContext.scopeManager.currentScope().getLocal(instanceInitializer);
                compilerContext.emitter.emitPutLocal(local);
                // The constructor keeps it when the class is evaluated again.
                compilerContext.emitter.emitIntOperand(Opcode.CLOSE_LOC, local);
            }

            // The constructor now carries this evaluation's private-brand remapping. Close methods
            // while it is on the stack, so they share both that brand and the lexical environment.
            // Their home object is the prototype, whatever object the constructor adds them to.
            for (ClassElementCompiler.PrivateMethodEntry entry : privateInstanceMethodFunctions) {
                compilerContext.emitClosure(entry.function());
                compilerContext.emitter.emitOpcode(Opcode.SET_HOME_OBJECT);
                compilerContext.emitter.emitOpcodeAtom(Opcode.SET_NAME, entry.functionName());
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

            for (ClassMember<?> member : keyedMembers) {
                if (member instanceof PropertyDefinition field) {
                    elements.compileComputedKey(compilerContext, field);
                    continue;
                }
                MethodDefinition method = (MethodDefinition) member;
                if (method.isStatic()) {
                    compilerContext.emitter.emitOpcode(Opcode.SWAP);
                }
                String methodName = method.getSimpleName();
                JSBytecodeFunction methodFunction = elements.compileMethod(compilerContext, method, methodName);
                elements.emitClassMethodDefinition(compilerContext, method, methodFunction, methodName);
                if (method.isStatic()) {
                    compilerContext.emitter.emitOpcode(Opcode.SWAP);
                }
            }

            elements.installPrivateStaticMethods(compilerContext, privateStaticMethodFunctions);

            // The constructor keeps its keys as it keeps its private methods.
            for (String binding : computedKeyBindings.values()) {
                compilerContext.emitter.emitIntOperand(Opcode.CLOSE_LOC,
                        compilerContext.scopeManager.currentScope().getLocal(binding));
            }

            compilerContext.emitter.emitOpcode(Opcode.SWAP);
            compilerContext.emitter.emitOpcode(Opcode.NIP);

            if (hasClassNameScope) {
                compilerContext.emitter.emitOpcode(Opcode.DUP);
                compilerContext.emitter.emitPutLocal(classNameLocalIndex);
            }

            for (ClassElement staticInitializer : staticInitializers) {
                JSBytecodeFunction staticInitializerFunction;
                if (staticInitializer instanceof PropertyDefinition staticField) {
                    staticInitializerFunction = elements.compileStaticFieldInitializer(compilerContext, staticField,
                            className, classExpression.getLocation());
                } else if (staticInitializer instanceof StaticBlock staticBlock) {
                    staticInitializerFunction = elements.compileStaticBlock(compilerContext, staticBlock, className,
                            classExpression.getLocation());
                } else {
                    continue;
                }

                compilerContext.emitter.emitOpcode(Opcode.DUP);
                compilerContext.emitClosure(staticInitializerFunction);
                compilerContext.emitter.emitOpcode(Opcode.SWAP);
                compilerContext.emitter.emitIntOperand(Opcode.CALL, 0);
                compilerContext.emitter.emitOpcode(Opcode.DROP);
            }

            if (beginsStrictCode) {
                compilerContext.emitStrictCode(false);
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

    /** Compile an anonymous class that gets a name from where it is, which it has while its static parts run. */
    static void compileNamed(CompilerContext compilerContext, ClassExpression classExpression, String name) {
        compile(compilerContext, classExpression, name, Opcode.DEFINE_CLASS);
    }

    /** Compile an anonymous class that is named by a property key. Stack: key -> key class */
    static void compileNamedByKey(CompilerContext compilerContext, ClassExpression classExpression) {
        compile(compilerContext, classExpression, "", Opcode.DEFINE_CLASS_COMPUTED);
    }

    /** Whether the definition of a class evaluates its heritage or a computed key in the code around it. */
    private static boolean evaluatesExpressions(ClassExpression classExpression) {
        return classExpression.getSuperClass() != null || classExpression.getBody().stream().anyMatch(
                element -> element instanceof ClassMember<?> member && member.isComputed() && !member.isPrivate());
    }

    /** Create the names of private methods and accessors, which know their class for the errors about them. */
    private static void putMethodSymbols(Map<String, JSSymbol> symbols, List<MethodDefinition> methods,
            PrivateMethodOwner owner) {
        for (MethodDefinition method : methods) {
            symbols.put(method.getSimpleName(), JSSymbol.privateName("#" + method.getSimpleName(), owner));
        }
    }
}
