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
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.math.BigInteger;
import java.util.*;

/** Compiles a class's methods and initializers against the same private and computed names. */
final class ClassElementCompiler {
    private static final FunctionParams NO_PARAMETERS = new FunctionParams(List.of(), null, null);
    private final IdentityHashMap<PropertyDefinition, JSSymbol> autoAccessorBackingSymbols;
    /** The local that holds the key of each computed field, once the class definition has evaluated it. */
    private final IdentityHashMap<PropertyDefinition, String> computedKeyBindings;
    /** See {@link #declareInstanceInitializer}; null when the constructor has the code itself. */
    private String instanceInitializer;
    private final Map<String, JSSymbol> privateSymbols;

    ClassElementCompiler(Map<String, JSSymbol> privateSymbols,
            IdentityHashMap<PropertyDefinition, String> computedKeyBindings,
            IdentityHashMap<PropertyDefinition, JSSymbol> autoAccessorBackingSymbols) {
        this.privateSymbols = privateSymbols;
        this.computedKeyBindings = computedKeyBindings;
        this.autoAccessorBackingSymbols = autoAccessorBackingSymbols;
    }

    /**
     * Evaluate the key of a computed field, once for the class, and store it in its local. The functions that define
     * the field capture the local.
     * <p>
     * Stack: unchanged
     */
    void compileComputedKey(CompilerContext compilerContext, PropertyDefinition field) {
        compilerContext.compileExpression(field.getKey());
        compilerContext.emitter.emitOpcode(Opcode.TO_PROPKEY);
        compilerContext.emitter
                .emitPutLocal(compilerContext.scopeManager.currentScope().getLocal(computedKeyBindings.get(field)));
    }

    /**
     * Compile field initialization code for instance fields. Emits code to set each field on 'this' with its
     * initializer value. For private fields, uses the symbol from privateSymbols map.
     */
    private void compileFieldInitialization(CompilerContext compilerContext, List<PropertyDefinition> fields) {
        BytecodeEmitter emitter = compilerContext.emitter;
        for (PropertyDefinition field : fields) {
            emitter.emitOpcode(Opcode.PUSH_THIS);
            compilerContext.pushState();
            compilerContext.inClassFieldInitializer = true;
            emitFieldDefinition(compilerContext, field);
            compilerContext.popState();
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    /**
     * Compile the function that {@link #declareInstanceInitializer} declared a local for. It is called with the
     * instance as {@code this}.
     */
    JSBytecodeFunction compileInstanceInitializer(CompilerContext compilerContext,
            List<PrivateMethodEntry> privateInstanceMethodFunctions, List<PropertyDefinition> instanceFields,
            String className, SourceLocation classLocation) {
        CompilerContext initCtx = newInitializerContext(compilerContext, classLocation);
        // Direct eval in a field initializer can reference the class's inner binding.
        captureClassName(initCtx, className);
        initializeInstanceElements(initCtx, privateInstanceMethodFunctions, instanceFields);
        initCtx.emitter.emitOpcode(Opcode.UNDEFINED);
        initCtx.emitter.emitOpcode(Opcode.RETURN);
        JSBytecodeFunction initializer = finishInitializer(compilerContext, initCtx, initCtx.finishFunctionScope(),
                "<instance members initializer>", "class { [initializer] }");
        initializer.getTemplate().markInstanceInitializer();
        return initializer;
    }

    JSBytecodeFunction compileMethod(CompilerContext compilerContext, MethodDefinition method, String methodName) {
        return compileMethodAsFunction(compilerContext, method, methodName, false, List.of(), List.of(), false);
    }

    /**
     * Compile a method or a constructor.
     *
     * @param instanceFields
     *            the fields that a constructor initializes
     */
    JSBytecodeFunction compileMethodAsFunction(CompilerContext compilerContext, MethodDefinition method,
            String methodName, boolean isDerivedConstructor, List<PropertyDefinition> instanceFields,
            List<PrivateMethodEntry> privateInstanceMethodFunctions, boolean isConstructor) {
        // Pass parent captureResolver so class methods can capture outer scope variables (closures)
        CompilerContext functionContext = newFunctionContext(compilerContext);
        if (isConstructor) {
            functionContext.instanceInitializer = instanceInitializer;
        }

        FunctionExpression functionExpression = method.getValue();

        // Enter function scope and add parameters as locals
        functionContext.enterFunctionScope(functionExpression.isAsync(), functionExpression.isGenerator());
        // A method, as a function does, captures what a direct eval in it can name.
        FunctionCompiler.inheritVisibleLexicalCapturesForDirectEvalInBody(compilerContext, functionContext,
                compilerContext.mayContainDirectEval
                        && compilerContext.mayContainDirectEvalCall(functionExpression.getLocation()),
                functionExpression.getFunctionParams());

        // Force-capture the class inner name binding so eval() inside
        // constructor/method body can resolve it at runtime.
        if (isConstructor) {
            captureClassName(functionContext, methodName);
        }

        FunctionParametersCompiler parameters = new FunctionParametersCompiler(functionContext,
                functionExpression.getParams());
        if (method.getValue().needsArguments()) {
            FunctionParametersCompiler.declareAndInitializeImplicitArgumentsBinding(functionContext);
        }

        // The instance of a derived class gets its private methods and fields when super() returns (ES2024 13.3.7.1),
        // that of a base class before the parameters are initialized, whose default values can use them.
        if (isConstructor && isDerivedConstructor && instanceInitializer == null) {
            functionContext.instanceInitialization = () -> initializeInstanceElements(functionContext,
                    privateInstanceMethodFunctions, instanceFields);
        } else if (isConstructor && !isDerivedConstructor && instanceInitializer == null) {
            initializeInstanceElements(functionContext, privateInstanceMethodFunctions, instanceFields);
        } else if (isConstructor && !isDerivedConstructor) {
            functionContext.emitter.emitOpcode(Opcode.PUSH_THIS);
            InvocationCompiler.emitInstanceInitialization(functionContext);
            functionContext.emitter.emitOpcode(Opcode.DROP);
        }

        parameters.initialize(functionExpression, functionExpression.isGenerator());

        FunctionBodyCompiler.METHOD.compile(functionContext, functionExpression, functionExpression.getBody());

        Bytecode methodBytecode = functionContext.finishFunctionScope();

        // Create JSBytecodeFunction for the method
        // Private symbols are accessed via PUSH_CONST (bytecode constants), not closureVars
        int definedArgCount = functionExpression.getFunctionParams().computeDefinedArgCount();

        // Extract method source code from original source for Function.prototype.toString
        String methodSource = compilerContext.extractSourceCode(functionExpression.getLocation());

        String functionName = isConstructor ? methodName : "";
        JSBytecodeFunction methodFunc = new JSBytecodeFunction(
                compilerContext.requireRealm("A method", functionExpression), methodBytecode, functionName,
                definedArgCount, JSValue.NO_ARGS, // closureVars empty; private symbols use PUSH_CONST, captures use
                                                  // VarRefs
                null, // prototype
                isConstructor, // isConstructor - true for class constructors, false for methods
                functionExpression.isAsync(), functionExpression.isGenerator(), false, // isArrow - methods are not
                                                                                       // arrow functions
                true, // strict - classes are always strict mode
                methodSource // source code for toString()
        );
        methodFunc.setHasParameterExpressions(functionExpression.getFunctionParams().hasNonSimpleParameters());

        // Set up capture source infos for outer variable closure capture
        functionContext.captureResolver.initializeTemplate(methodFunc);

        return methodFunc;
    }

    List<PrivateMethodEntry> compilePrivateMethodFunctions(CompilerContext compilerContext,
            List<MethodDefinition> privateMethods) {
        List<PrivateMethodEntry> privateMethodEntries = new ArrayList<>();
        for (MethodDefinition method : privateMethods) {
            String methodName = method.getSimpleName();
            JSBytecodeFunction methodFunc = compileMethod(compilerContext, method, methodName);
            String bindingName = "#private_method_" + method.getLocation().offset();
            if (!method.isStatic()) {
                compilerContext.scopeManager.currentScope().declareConstLocal(bindingName);
            }
            privateMethodEntries
                    .add(new PrivateMethodEntry(methodName, methodFunc, method.getKind(), method, bindingName));
        }
        return privateMethodEntries;
    }

    void compilePrivateMethodInitialization(CompilerContext compilerContext,
            List<PrivateMethodEntry> privateMethodEntries) {
        BytecodeEmitter emitter = compilerContext.emitter;
        for (PrivateMethodEntry entry : privateMethodEntries) {
            JSSymbol symbol = privateSymbols.get(entry.name());
            if (symbol == null) {
                throw new JSCompilerException("Private method symbol not found: #" + entry.name(), entry.ast());
            }
            emitter.emitOpcode(Opcode.PUSH_THIS);
            emitter.emitPushConstant(symbol);
            int capture = compilerContext.captureResolver.resolveCapturedBindingIndex(entry.bindingName());
            emitter.emitIntOperand(Opcode.GET_VAR_REF, capture);
            emitter.emitIntOperand(Opcode.DEFINE_METHOD_COMPUTED,
                    entry.definitionFlags() | BytecodeOperands.DEFINE_KEEPS_FUNCTION);
            emitter.emitOpcode(Opcode.DROP);
        }
    }

    /**
     * Compile a static block as a function. Static blocks are executed immediately after class definition with the
     * class constructor as 'this'.
     * <p>
     * The block is a variable scope of its own, like a function body: its {@code var}, function and top-level lexical
     * declarations are bound before its first statement runs, so a closure or a {@code var} read ahead of a declaration
     * sees the block's binding rather than an outer one.
     */
    JSBytecodeFunction compileStaticBlock(CompilerContext compilerContext, StaticBlock staticBlock, String className,
            SourceLocation classLocation) {
        CompilerContext blockCtx = newStaticInitializer(compilerContext, className, classLocation);

        List<Statement> statements = staticBlock.getBody();
        CompilerAnalysis.hoistAllDeclarationsAsLocals(blockCtx, statements, staticBlock.getHoistedDeclarations());
        for (Statement stmt : statements) {
            if (stmt instanceof FunctionDeclaration declaration) {
                FunctionDeclarationCompiler.compile(blockCtx, declaration);
            }
        }
        int usingCatch = UsingScopeCompiler.beginUsingScope(blockCtx,
                UsingScopeCompiler.hasUsingDeclarations(statements));
        for (Statement stmt : statements) {
            if (!(stmt instanceof FunctionDeclaration)) {
                blockCtx.compileStatement(stmt);
            }
        }
        // The end of the block is its only exit: it cannot return, and no break or continue leaves it.
        UsingScopeCompiler.finishUsingScope(blockCtx, usingCatch, false);

        // Static blocks always return undefined
        blockCtx.emitter.emitOpcode(Opcode.UNDEFINED);
        blockCtx.emitter.emitOpcode(Opcode.RETURN);

        // The local names let a direct eval in the block see its bindings.
        return finishStaticInitializer(compilerContext, blockCtx, blockCtx.finishFunctionScope(),
                "<static initializer>", "static { [initializer] }");
    }

    /**
     * Compile a static field initializer as a function and return it. The function is called with class constructor as
     * `this`.
     */
    JSBytecodeFunction compileStaticFieldInitializer(CompilerContext compilerContext, PropertyDefinition field,
            String className, SourceLocation classLocation) {
        CompilerContext initCtx = newStaticInitializer(compilerContext, className, classLocation);

        // Stack: this
        initCtx.emitter.emitOpcode(Opcode.PUSH_THIS);

        emitFieldDefinition(initCtx, field);
        if (!field.isPrivate() && !field.isAutoAccessor()) {
            initCtx.emitter.emitOpcode(Opcode.DROP);
        }
        initCtx.emitter.emitOpcode(Opcode.UNDEFINED);
        initCtx.emitter.emitOpcode(Opcode.RETURN);

        return finishStaticInitializer(compilerContext, initCtx, initCtx.finishFunctionScope(),
                "<static field initializer>", "static field initializer for " + className);
    }

    /**
     * Create a default constructor for a class.
     */
    JSBytecodeFunction createDefaultConstructor(CompilerContext compilerContext, String className, boolean hasSuper,
            List<PropertyDefinition> instanceFields, List<PrivateMethodEntry> privateInstanceMethodFunctions,
            SourceLocation classLocation) {
        // Pass parent captureResolver so default constructors can capture outer scope variables
        CompilerContext ctorCtx = newInitializerContext(compilerContext, classLocation);

        // Force-capture the class inner name binding so eval() inside the
        // default constructor can resolve it at runtime.
        captureClassName(ctorCtx, className);

        // A frame in the implicit constructor reports the position of its class, as V8 does.
        ctorCtx.emitter.emitSourcePosition(classLocation);

        // Default derived constructor semantics:
        // constructor(...args) { super(...args); }
        // OP_init_ctor performs the super constructor call using current args/new.target.
        if (hasSuper) {
            ctorCtx.emitter.emitOpcode(Opcode.INIT_CTOR);
            ctorCtx.emitter.emitOpcode(Opcode.DROP);
        }

        // Initialize private methods and instance fields.
        // For derived constructors this runs after super() returns.
        initializeInstanceElements(ctorCtx, privateInstanceMethodFunctions, instanceFields);

        ctorCtx.emitter.emitOpcode(hasSuper ? Opcode.PUSH_THIS : Opcode.UNDEFINED);
        ctorCtx.emitter.emitOpcode(Opcode.RETURN);

        Bytecode constructorBytecode = ctorCtx.finishFunctionScope();

        JSBytecodeFunction ctorFunc = new JSBytecodeFunction(compilerContext.requireRealm("A class", null),
                constructorBytecode, className, 0, // no
                // parameters
                JSValue.NO_ARGS, // no closure vars
                null, // prototype will be set by VM
                true, // isConstructor
                false, // not async
                false, // not generator
                false, // isArrow - constructors are not arrows
                true, // strict mode
                "constructor() { [default] }");

        // Set up capture source infos for outer variable closure capture
        ctorCtx.captureResolver.initializeTemplate(ctorFunc);

        return ctorFunc;
    }

    /**
     * Decide where the code is that adds the fields and private methods to an instance. Usually the constructor
     * contains it. It is a function of its own, which the constructor calls, when an arrow function or eval code in the
     * constructor may call {@code super()}, as each of those calls needs it too, and when eval code in a field's
     * initializer could see the constructor's variables. A local of the class scope holds the function, and the
     * constructor and the arrow functions capture it.
     *
     * @param constructor
     *            the declared constructor of a class with fields or private methods
     * @param derived
     *            whether the class has a parent class
     * @param classLocation
     *            the source range of the class
     * @return the name of the local, or null when there is no such function
     */
    String declareInstanceInitializer(CompilerContext compilerContext, MethodDefinition constructor, boolean derived,
            SourceLocation classLocation) {
        FunctionExpression function = constructor.getValue();
        int evalCalls = compilerContext.countDirectEvalCalls(function.getLocation());
        boolean callsSuperElsewhere = derived
                && (evalCalls > 0 || function.getFunctionParams().contains(ASTNode::containsSuperCallInArrowFunction)
                        || function.getBody().containsSuperCallInArrowFunction());
        // The fields have no source ranges of their own.
        if (callsSuperElsewhere || compilerContext.countDirectEvalCalls(classLocation) > evalCalls) {
            instanceInitializer = "#instance_initializer_" + classLocation.offset();
            compilerContext.scopeManager.currentScope().declareConstLocal(instanceInitializer);
        }
        return instanceInitializer;
    }

    /**
     * Emit the correct opcode sequence for a class method definition. Class methods always use DEFINE_METHOD_COMPUTED
     * so attributes and DefinePropertyOrThrow semantics match ECMAScript class semantics. Stack before: ... obj Stack
     * after: ... obj (method added to obj)
     */
    void emitClassMethodDefinition(CompilerContext compilerContext, MethodDefinition method,
            JSBytecodeFunction methodFunc, String methodName) {
        BytecodeEmitter emitter = compilerContext.emitter;
        String kind = method.getKind();
        boolean isComputedKey = method.isComputed() && !(method.getKey() instanceof Literal);
        // Class definitions must create fresh function objects per evaluation.

        if (isComputedKey) {
            compilerContext.compileExpression(method.getKey());
        } else if (method.getKey() instanceof Identifier) {
            emitter.emitPushConstant(new JSString(methodName));
        } else {
            // For Literal keys (numeric, null, string), compile the expression directly
            // to preserve the correct type (e.g., JSNumber for numeric property names)
            compilerContext.compileExpression(method.getKey());
        }

        compilerContext.emitClosure(methodFunc);

        int methodKind;
        if (JSKeyword.GET.equals(kind)) {
            methodKind = 1;
        } else if (JSKeyword.SET.equals(kind)) {
            methodKind = 2;
        } else {
            methodKind = 0;
        }
        // Class methods are non-enumerable, so enumerable bit is not set.
        emitter.emitIntOperand(Opcode.DEFINE_METHOD_COMPUTED, methodKind);
    }

    private void emitFieldDefinition(CompilerContext ctx, PropertyDefinition field) {
        if (field.isPrivate() || field.isAutoAccessor()) {
            JSSymbol symbol;
            if (field.isPrivate()) {
                if (!(field.getKey() instanceof PrivateIdentifier id)) {
                    throw new JSCompilerException(
                            field.isStatic() ? "Invalid static private field key" : "Invalid private field key", field);
                }
                symbol = privateSymbols.get(id.getName());
                if (symbol == null && field.isStatic()) {
                    throw new JSCompilerException("Static private field symbol not found: #" + id.getName(), id);
                }
            } else {
                symbol = autoAccessorBackingSymbols.get(field);
                if (symbol == null) {
                    throw new JSCompilerException(field.isStatic()
                            ? "Auto-accessor static backing symbol not found"
                            : "Auto-accessor backing symbol not found", field);
                }
            }
            emitFieldValue(ctx, field);
            if (symbol == null) {
                ctx.emitter.emitOpcode(Opcode.DROP);
                return;
            }
            ctx.emitter.emitPushConstant(symbol);
            ctx.emitter.emitOpcode(Opcode.SWAP);
            if (field.getValue() != null && field.getValue().isAnonymousFunction()) {
                ctx.emitter.emitOpcode(Opcode.SET_NAME_COMPUTED);
            }
            ctx.emitter.emitOpcode(Opcode.DEFINE_PRIVATE_FIELD);
            return;
        }
        if (field.isComputed()) {
            int capture = ctx.captureResolver.resolveCapturedBindingIndex(computedKeyBindings.get(field));
            ctx.emitter.emitIntOperand(Opcode.GET_VAR_REF, capture);
        } else {
            String name = getFieldName(field.getKey());
            if (name != null) {
                // Stack: object value -> object
                emitFieldValue(ctx, field);
                if (field.getValue() != null && field.getValue().isAnonymousFunction()) {
                    ctx.emitter.emitOpcodeAtom(Opcode.SET_NAME, name);
                }
                ctx.emitter.emitOpcodeAtom(Opcode.DEFINE_FIELD, name);
                return;
            }
            emitNonComputedPublicFieldKey(ctx, field.getKey());
        }
        emitFieldValue(ctx, field);
        if (field.getValue() != null && field.getValue().isAnonymousFunction()) {
            ctx.emitter.emitOpcode(Opcode.SET_NAME_COMPUTED);
        }
        ctx.emitter.emitIntOperand(Opcode.DEFINE_METHOD_COMPUTED, BytecodeOperands.DEFINE_VALUE);
    }

    private void initializeInstanceElements(CompilerContext compilerContext, List<PrivateMethodEntry> privateMethods,
            List<PropertyDefinition> fields) {
        if (!privateMethods.isEmpty()) {
            compilePrivateMethodInitialization(compilerContext, privateMethods);
        }
        // The initializers see the bindings around the class, not those of the constructor that has their code.
        int hiddenDepth = compilerContext.scopeManager.hideOpenScopes();
        compileFieldInitialization(compilerContext, fields);
        compilerContext.scopeManager.showScopes(hiddenDepth);
    }

    void installPrivateStaticMethods(CompilerContext compilerContext,
            List<PrivateMethodEntry> privateStaticMethodEntries) {
        BytecodeEmitter emitter = compilerContext.emitter;
        for (PrivateMethodEntry entry : privateStaticMethodEntries) {
            JSSymbol symbol = privateSymbols.get(entry.name());
            if (symbol == null) {
                throw new JSCompilerException("Private static method symbol not found: #" + entry.name(), entry.ast());
            }

            // Keep the constructor and prototype on the stack after installing the method.
            emitter.emitOpcode(Opcode.SWAP);
            emitter.emitOpcode(Opcode.DUP);
            emitter.emitPushConstant(symbol);
            compilerContext.emitClosure(entry.function());
            emitter.emitIntOperand(Opcode.DEFINE_METHOD_COMPUTED, entry.definitionFlags());
            emitter.emitOpcode(Opcode.DROP);
            emitter.emitOpcode(Opcode.SWAP);
        }
    }

    /** The context of a function of the class, which sees the with objects around the class. */
    private CompilerContext newFunctionContext(CompilerContext compilerContext) {
        CompilerContext ctx = compilerContext.newNestedContext(true, privateSymbols);
        FunctionCompiler.inheritScopeObjects(compilerContext, ctx);
        return ctx;
    }

    /**
     * The context of a function without parameters that runs initializers of the class. A direct eval in one can name
     * any binding around the class.
     */
    private CompilerContext newInitializerContext(CompilerContext compilerContext, SourceLocation classLocation) {
        CompilerContext ctx = newFunctionContext(compilerContext);
        ctx.scopeManager.enterScope();
        ctx.inGlobalScope = false;
        FunctionCompiler.inheritVisibleLexicalCapturesForDirectEvalInBody(compilerContext, ctx,
                compilerContext.mayContainDirectEval && compilerContext.mayContainDirectEvalCall(classLocation),
                NO_PARAMETERS);
        return ctx;
    }

    private CompilerContext newStaticInitializer(CompilerContext compilerContext, String className,
            SourceLocation classLocation) {
        CompilerContext ctx = newInitializerContext(compilerContext, classLocation);
        ctx.classFieldEvalContext = true;
        // Direct eval in a static initializer can reference the class's inner binding.
        captureClassName(ctx, className);
        return ctx;
    }

    private static void captureClassName(CompilerContext ctx, String name) {
        if (name != null && !name.isEmpty()) {
            ctx.captureResolver.resolveCapturedBindingIndex(name);
            ctx.classInnerNameToCapture = name;
        }
    }

    private static void emitFieldValue(CompilerContext ctx, PropertyDefinition field) {
        if (field.getValue() == null) {
            ctx.emitter.emitOpcode(Opcode.UNDEFINED);
        } else {
            ctx.compileExpression(field.getValue());
        }
    }

    private static void emitNonComputedPublicFieldKey(CompilerContext compilerContext, Expression key) {
        BytecodeEmitter emitter = compilerContext.emitter;
        if (key instanceof Literal literal) {
            Object value = literal.getValue();
            if (value == null) {
                emitter.emitOpcode(Opcode.NULL);
            } else if (value instanceof Boolean bool) {
                emitter.emitOpcode(bool ? Opcode.PUSH_TRUE : Opcode.PUSH_FALSE);
            } else if (value instanceof BigInteger bigInt) {
                emitter.emitPushConstant(new JSBigInt(bigInt));
            } else if (value instanceof Number num) {
                emitter.emitPushConstant(JSNumber.of(num.doubleValue()));
            } else {
                throw new JSCompilerException("Unsupported field key literal type: " + value.getClass(), key);
            }
            return;
        }
        throw new JSCompilerException("Invalid non-computed field key", key);
    }

    private static JSBytecodeFunction finishInitializer(CompilerContext compilerContext, CompilerContext ctx,
            Bytecode bytecode, String name, String source) {
        JSBytecodeFunction initializer = new JSBytecodeFunction(compilerContext.requireRealm("A class", null), bytecode,
                name, 0, JSValue.NO_ARGS, null, false, false, false, false, true, source);
        ctx.captureResolver.initializeTemplate(initializer);
        return initializer;
    }

    private static JSBytecodeFunction finishStaticInitializer(CompilerContext compilerContext, CompilerContext ctx,
            Bytecode bytecode, String name, String source) {
        JSBytecodeFunction initializer = finishInitializer(compilerContext, ctx, bytecode, name, source);
        initializer.getTemplate().markStaticInitializer();
        return initializer;
    }

    /** The key of a field that is written as a name or a string, or null. */
    private static String getFieldName(Expression key) {
        if (key instanceof Identifier identifier) {
            return identifier.getName();
        }
        return key instanceof Literal literal && literal.getValue() instanceof String name ? name : null;
    }

    static void registerPrivateName(Map<String, String> privateNameKinds, String privateName, String kind,
            ASTNode ast) {
        String existingKind = privateNameKinds.get(privateName);
        if (existingKind == null) {
            privateNameKinds.put(privateName, kind);
            return;
        }
        boolean isGetterSetterPair = (JSKeyword.GET.equals(existingKind) && JSKeyword.SET.equals(kind))
                || (JSKeyword.SET.equals(existingKind) && JSKeyword.GET.equals(kind));
        if (isGetterSetterPair) {
            privateNameKinds.put(privateName, "accessor");
            return;
        }
        throw new JSCompilerException("private class field is already defined", ast);
    }

    record PrivateMethodEntry(String name, JSBytecodeFunction function, String kind, MethodDefinition ast,
            String bindingName) {
        int definitionFlags() {
            if (JSKeyword.GET.equals(kind)) {
                return 1;
            }
            return JSKeyword.SET.equals(kind) ? 2 : 8; // A regular private method is non-writable.
        }

        /** The name property of the function: V8 names an accessor's functions {@code get #x} and {@code set #x}. */
        String functionName() {
            String prefix = JSKeyword.GET.equals(kind) || JSKeyword.SET.equals(kind) ? kind + " " : "";
            return prefix + "#" + name;
        }
    }
}
