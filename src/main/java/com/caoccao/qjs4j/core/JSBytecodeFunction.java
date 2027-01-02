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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.iterator.AsyncGeneratorExecution;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.core.promise.AwaitReaction;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.vm.CallFrame;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Represents a JavaScript function compiled to bytecode. Based on QuickJS JSFunctionBytecode structure.
 * <p>
 * Bytecode functions are created by: - Function declarations - Function expressions - Arrow functions - Method
 * definitions
 * <p>
 * They contain: - Compiled bytecode for execution - Closure variables (captured from outer scopes) - Prototype object
 * (for constructors) - Function metadata (name, length)
 */
public final class JSBytecodeFunction extends JSFunction {
    public static final String NAME = JSFunction.NAME;

    private JSFunction capturedActiveFunction;
    private VarRef capturedDerivedThisRef;
    private JSValue capturedNewTarget;
    private JSValue capturedThisArg;
    private boolean classConstructor;
    private IdentityHashMap<JSSymbol, JSSymbol> classPrivateSymbolRemap;
    private final JSValue[] closureVariables;
    /** The realm in which generated code can run the function, or null as long as that is not known. */
    private JSContext compiledRealm;
    private boolean derivedConstructor;
    private boolean directEvalCode;
    private StackFrame evalDynamicScopeFrame;
    private boolean evalDynamicScopeLookupEnabled;
    private boolean evalSuperCallAllowed;
    private boolean newTargetAllowed;
    /**
     * Whether this is the function a script, module or eval body was compiled into, rather than a function the source
     * declared. A stack trace prints such a frame by its position alone, as V8 does.
     */
    private boolean program;
    /** The code and everything else that all closures of it have in common. */
    private final FunctionTemplate template;
    private VarRef[] varRefs;

    /** Copy the model's state before allocating the prototype that points back to the new function. */
    private JSBytecodeFunction(JSBytecodeFunction model, VarRef[] variables, JSValue thisArg, JSShape shape,
            JSValue[] properties) {
        super(model, shape, properties);
        template = model.template;
        closureVariables = model.closureVariables;
        varRefs = variables;
        newTargetAllowed = model.newTargetAllowed;
        capturedActiveFunction = model.capturedActiveFunction;
        capturedDerivedThisRef = model.capturedDerivedThisRef;
        capturedNewTarget = model.capturedNewTarget;
        capturedThisArg = thisArg;
        if (template.constructor) {
            propertyValues[2] = new JSObject(context, model.getInstancePrototype().getPrototype(),
                    context.getFunctionPrototypeShape(), new JSValue[]{this});
        }
        belongToRunningEvaluation();
    }

    /**
     * Create a bytecode function with full configuration.
     */
    public JSBytecodeFunction(JSContext context, Bytecode bytecode, String name, int length, JSValue[] closureVariables,
            JSObject prototype, boolean isConstructor, boolean isAsync, boolean isGenerator, boolean isArrow,
            boolean strict, String sourceCode) {
        this(context, bytecode, name, length, closureVariables, prototype, isConstructor, isAsync, isGenerator, isArrow,
                strict, sourceCode, -1);
    }

    /**
     * Create a bytecode function with full configuration and self-capture index.
     */
    public JSBytecodeFunction(JSContext context, Bytecode bytecode, String name, int length, JSValue[] closureVariables,
            JSObject prototype, boolean isConstructor, boolean isAsync, boolean isGenerator, boolean isArrow,
            boolean strict, String sourceCode, int selfCaptureIndex) {
        super(context);
        template = new FunctionTemplate(bytecode, name != null ? name : "", length, isConstructor, isAsync, isGenerator,
                isArrow, strict, selfCaptureIndex);
        template.sourceCode = sourceCode;
        this.closureVariables = closureVariables != null ? closureVariables : JSValue.NO_ARGS;

        initializeNameAndLength(template.nameValue, template.lengthValue);

        // Every function (except arrow functions) has a prototype property
        if (prototype != null) {
            // Class constructor: prototype is {writable: false, enumerable: false, configurable: false}
            this.defineProperty(JSPropertyKey.PROTOTYPE, prototype, JSPropertyDescriptor.DataState.None);
        } else if (isConstructor) {
            // User-defined function constructor: prototype is {writable: true, enumerable: false, configurable: false}
            initializeConstructorPrototype(JSPropertyDescriptor.DataState.Writable);
        }
    }

    /**
     * Create a closure of the code, in one step with the first properties that each of them has.
     *
     * @param context
     *            the realm of the object
     * @param homeContext
     *            the realm that the function runs in, or null when it is not known yet
     * @param prototype
     *            the function's own prototype, or null
     * @param instancePrototype
     *            what the first {@code prototype} object of a constructor inherits from, or null
     */
    private JSBytecodeFunction(JSContext context, FunctionTemplate template, JSContext homeContext, JSObject prototype,
            JSObject instancePrototype, JSValue[] closureVariables, VarRef[] varRefs) {
        super(context, homeContext, prototype, context.getFunctionShape(template.constructor),
                new JSValue[template.constructor ? 3 : 2]);
        this.template = template;
        this.closureVariables = closureVariables;
        this.varRefs = varRefs;
        JSValue[] values = propertyValues;
        values[0] = template.lengthValue;
        values[1] = template.nameValue;
        if (template.constructor) {
            values[2] = new JSObject(context, instancePrototype, context.getFunctionPrototypeShape(),
                    new JSValue[]{this});
        }
    }

    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return callInternal(context, thisArg, args, args.length);
    }

    /**
     * Call with an explicit argument count. When {@code args} comes from a reusable buffer, {@code argCount} may be
     * less than {@code args.length}. For generators/async the buffer is copied to a right-sized array before being
     * stored in the long-lived {@link JSGeneratorState}.
     */
    public JSValue call(JSContext context, JSValue thisArg, JSValue[] args, int argCount) {
        // For generators and async functions that persist args in JSGeneratorState,
        // ensure we own a right-sized copy so the shared buffer can be reused.
        if ((template.generator || template.async) && args.length != argCount) {
            JSValue[] owned = new JSValue[argCount];
            System.arraycopy(args, 0, owned, 0, argCount);
            return call(context, thisArg, owned);
        }
        return callInternal(context, thisArg, args, argCount);
    }

    /**
     * Run the rest of this function's body the way an async function's runs, as the statements of a module with a
     * top-level await do: each await suspends it until the awaited promise settles, in a later job. No promise has the
     * outcome.
     *
     * @param state
     *            where the function is suspended
     * @param onCompleted
     *            takes the value the body completes with
     * @param onFailed
     *            takes the body's error
     */
    public void callAsyncBody(JSGeneratorState state, Consumer<JSValue> onCompleted, Consumer<JSValue> onFailed) {
        state.setPendingResumeRecord(JSGeneratorState.ResumeKind.NEXT, JSUndefined.INSTANCE);
        new AsyncFunctionActivation(getHomeContext(), state, onCompleted, onFailed).resume();
    }

    /** What script calls while a native constructor calls it is not being constructed. */
    private JSValue callInsideNativeConstructor(JSContext functionRealm, JSContext context, JSValue thisArg,
            JSValue[] args, int argCount) {
        JSValue newTarget = functionRealm.getConstructorNewTarget();
        JSValue nativeNewTarget = functionRealm.getNativeConstructorNewTarget();
        functionRealm.setConstructorNewTarget(null);
        functionRealm.setNativeConstructorNewTarget(null);
        try {
            return callInternal(context, thisArg, args, argCount);
        } finally {
            functionRealm.setConstructorNewTarget(newTarget);
            functionRealm.setNativeConstructorNewTarget(nativeNewTarget);
        }
    }

    private JSValue callInternal(JSContext context, JSValue thisArg, JSValue[] args, int argCount) {
        // Per ES spec, each function has a [[Realm]] internal slot. When called cross-realm,
        // the function should execute in its own realm, not the caller's realm.
        JSContext functionRealm = getHomeContext();
        if (functionRealm == null) {
            functionRealm = context != null ? context : getContext();
        }
        if (functionRealm.getConstructorNewTarget() != null) {
            return callInsideNativeConstructor(functionRealm, context, thisArg, args, argCount);
        }

        if (classConstructor) {
            // The TypeError is created in the function's realm, and is pending in the caller's context, where a caller
            // of another realm looks for it.
            JSValue error = functionRealm.throwTypeError(describeMissingNew());
            if (context != null && context != functionRealm) {
                functionRealm.clearPendingException();
                context.setPendingException(error);
            }
            return error;
        }

        thisArg = getCallReceiver(functionRealm, thisArg);

        if (template.generator) {
            return startGenerator(functionRealm, thisArg, args);
        }

        // An async function's promise and body belong to its own realm, as a generator's do.
        if (template.async) {
            JSPromise promise = functionRealm.createJSPromise();
            new AsyncFunctionActivation(functionRealm, new JSGeneratorState(this, thisArg, args), promise).resume();
            return promise;
        }

        // For non-async functions, execute normally and let exceptions propagate
        return functionRealm.getVirtualMachine().execute(this, thisArg, args, argCount, getCallNewTarget());
    }

    /**
     * Whether generated code for the function can run a call of it. That code knows nothing about a binding of
     * {@code this} that a derived constructor shares, or about names that eval code can have declared.
     *
     * @param context
     *            the realm of the calling code
     */
    public boolean canRunCompiled(JSContext context) {
        return compiledRealm == context || compiledRealm == null && findCompiledRealm(context);
    }

    /** Create a function that belongs to no realm yet; see {@link #initializePrototypeChain}. */
    private JSBytecodeFunction copy(FunctionTemplate template, JSValue[] captures, VarRef[] variables) {
        return new JSBytecodeFunction(context, template, null, null, null, captures, variables);
    }

    /**
     * Create a closure like this one, which has not run yet, with variables of its own.
     *
     * @param variables
     *            the variables that the closure captures, or null
     * @param thisArg
     *            what an arrow function captures as {@code this}
     * @return the closure
     */
    public JSBytecodeFunction copyClosure(VarRef[] variables, JSValue thisArg) {
        // Resolve the shape and the inferred name before allocating either object. With no intervening branch
        // or allocation, C2 can fold the initial stores into the allocation of each object and omit G1 barriers.
        JSShape shape = context.getFunctionShape(template.constructor);
        JSValue length = template.lengthValue;
        JSValue name = propertyValues[1];
        JSValue[] properties = new JSValue[template.constructor ? 3 : 2];
        properties[0] = length;
        properties[1] = name;
        return new JSBytecodeFunction(this, variables, thisArg, shape, properties);
    }

    /**
     * A function for another evaluation of the program this one was compiled for. It shares the code and its execution
     * caches and nothing else, so what an evaluation sets on its function stays there.
     *
     * @param variables
     *            the variables that eval code captures, or null
     * @return the function
     */
    public JSBytecodeFunction copyProgram(VarRef[] variables) {
        JSBytecodeFunction target = copy(template, JSValue.NO_ARGS, variables);
        target.program = true;
        return target;
    }

    public JSBytecodeFunction copyTemplateWithRemappedPrivateSymbols(IdentityHashMap<JSSymbol, JSSymbol> symbolRemap) {
        if (symbolRemap == null || symbolRemap.isEmpty()) {
            return this;
        }
        return internalCopyTemplateWithRemappedPrivateSymbols(symbolRemap, new IdentityHashMap<>());
    }

    /**
     * Create the closure that the code of another function makes from this one, which it has as a constant.
     *
     * @param realm
     *            the realm of the running code
     * @param creator
     *            the function whose code is running
     * @param thisArg
     *            the {@code this} of that function, which an arrow function shares
     * @param newTarget
     *            the {@code new.target} of that function
     * @param derivedThis
     *            the binding of {@code this} in a derived constructor, or null
     * @param captures
     *            the values that the closure captures, none for compiled code
     * @param variables
     *            the variables that the closure captures, or null
     * @return the closure
     */
    public JSBytecodeFunction createClosure(JSContext realm, JSFunction creator, JSValue thisArg, JSValue newTarget,
            VarRef derivedThis, JSValue[] captures, VarRef[] variables) {
        JSObject functionPrototype = template.async || template.generator ? null : realm.getFunctionPrototype();
        JSBytecodeFunction closure = new JSBytecodeFunction(context, template, realm, functionPrototype,
                realm.getObjectPrototype(), captures, variables);
        if (functionPrototype == null) {
            closure.initializePrototypeChain(realm);
        }
        // A function defined by eval code is located in that eval in a stack trace, and it belongs to the eval's
        // lexical environment.
        closure.setCreator(creator);
        // A regular function always allows new.target. An arrow function has what the function around it has, for eval
        // to check.
        closure.newTargetAllowed = true;
        if (template.arrow) {
            JSBytecodeFunction outer = creator instanceof JSBytecodeFunction function ? function : null;
            closure.capturedThisArg = thisArg;
            closure.capturedDerivedThisRef = derivedThis;
            if (outer != null && (outer.template.arrow || outer.evalSuperCallAllowed)) {
                // Pass on what the arrow function or the eval code around it has captured.
                closure.capturedNewTarget = outer.capturedNewTarget;
                closure.capturedActiveFunction = outer.capturedActiveFunction;
            } else {
                closure.capturedNewTarget = newTarget;
                closure.capturedActiveFunction = creator;
            }
            if (creator.getHomeObject() != null) {
                closure.setHomeObject(creator.getHomeObject());
            }
            closure.newTargetAllowed = outer != null && outer.newTargetAllowed;
        }
        return closure;
    }

    /**
     * The {@code arguments} of this function while it runs: as in V8, a new object each time, with the values that the
     * parameters have now. One that a closure or an arguments object shares has the value that the caller passed.
     */
    private JSArguments createLegacyArguments(CallFrame frame) {
        JSArguments legacyArguments = new JSArguments(context, frame.copyLegacyArguments(), false, this);
        context.transferPrototype(legacyArguments, JSObject.NAME);
        return legacyArguments;
    }

    /** V8's TypeError for a class that is called without {@code new}. */
    public String describeMissingNew() {
        String name = getName();
        return name == null || name.isEmpty()
                ? "Class constructors cannot be invoked without 'new'"
                : "Class constructor " + name + " cannot be invoked without 'new'";
    }

    public boolean displaysAsArgumentsObjectInToString() {
        return template.displaysAsArgumentsObjectInToString;
    }

    private boolean findCompiledRealm(JSContext context) {
        JSContext home = getHomeContext();
        if (home != null && home != context || template.generator || template.async || template.isStaticInitializer()
                || capturedDerivedThisRef != null || !resolvesFreeNamesGlobally()) {
            return false;
        }
        compiledRealm = home;
        return true;
    }

    /**
     * Get the bytecode for this function.
     */
    public Bytecode getBytecode() {
        return template.bytecode;
    }

    /**
     * The {@code new.target} a call of this function runs with: an arrow function's captured one, or undefined.
     *
     * @return the value
     */
    public JSValue getCallNewTarget() {
        return template.arrow && capturedNewTarget != null ? capturedNewTarget : JSUndefined.INSTANCE;
    }

    /**
     * The {@code this} a call of this function runs with, OrdinaryCallBindThis: an arrow function's captured one, or
     * the caller's receiver, which sloppy code sees as the global object when it is null or undefined and as its
     * wrapper object when it is a primitive.
     *
     * @param functionRealm
     *            the realm the function runs in
     * @param thisArg
     *            the receiver the caller passed
     * @return the value
     */
    public JSValue getCallReceiver(JSContext functionRealm, JSValue thisArg) {
        // Arrow functions use the lexically captured this, ignoring the provided thisArg
        if (template.arrow && capturedThisArg != null) {
            thisArg = capturedThisArg;
        }
        // OrdinaryCallBindThis: in non-strict mode, coerce this value
        if (!template.strict && !(thisArg instanceof JSObject)) {
            if (JSTypeChecking.isNullish(thisArg)) {
                return functionRealm.getGlobalObject();
            }
            // Auto-box primitives to wrapper objects (String, Number, Boolean, etc.)
            return JSTypeConversions.toObject(functionRealm, thisArg);
        }
        return thisArg;
    }

    /**
     * Get the captured active function for arrow functions. Used by SPECIAL_OBJECT 2 (THIS_FUNC) to resolve the
     * enclosing constructor for super() calls inside arrow functions.
     */
    public JSFunction getCapturedActiveFunction() {
        return capturedActiveFunction;
    }

    public VarRef getCapturedDerivedThisRef() {
        return capturedDerivedThisRef;
    }

    /**
     * Get the captured new.target value for arrow functions. Arrow functions lexically inherit new.target from the
     * enclosing function.
     */
    public JSValue getCapturedNewTarget() {
        return capturedNewTarget;
    }

    /**
     * Get the captured this value for arrow functions.
     */
    public JSValue getCapturedThisArg() {
        return capturedThisArg;
    }

    public String getCapturedVarName(int captureSlot) {
        String[] names = template.capturedVarNames;
        if (names == null || captureSlot < 0 || captureSlot >= names.length) {
            return null;
        }
        return names[captureSlot];
    }

    public String[] getCapturedVarNames() {
        return template.capturedVarNames;
    }

    /**
     * Where a closure finds its captures in the frame that creates it: in the local of that number, or, for a negative
     * number, in the capture {@code -(value + 1)} of the function that runs there. Null when the function captures
     * nothing.
     */
    public int[] getCaptureSourceInfos() {
        return template.captureSourceInfos;
    }

    public IdentityHashMap<JSSymbol, JSSymbol> getClassPrivateSymbolRemap() {
        return classPrivateSymbolRemap;
    }

    public Set<JSSymbol> getClassPrivateSymbols() {
        return template.classPrivateSymbols;
    }

    /**
     * Get the closure variables (captured from outer scopes).
     */
    public JSValue[] getClosureVariables() {
        return closureVariables;
    }

    /**
     * What this function sees by name of the locals of {@link #getEvalDynamicScopeFrame()}, the frame that created it.
     * A function that calls eval, that eval code creates or that a parameter list creates sees those in scope where it
     * was created: the frame goes on to leave the blocks it was in. Direct-eval code sees those of its caller in scope
     * at the call. Any other function sees none, because every binding of the code creating it that it can see was
     * resolved when it was compiled.
     *
     * @return the locals in scope
     */
    public DirectEvalScope getEvalDynamicScope() {
        return template.getCreationScope();
    }

    /**
     * The frame of the code around this function, where it looks up by name what it did not capture; see
     * {@link #getEvalDynamicScope()}.
     *
     * @return the frame that created the function, or called eval, or null when the function sees none by name
     */
    public StackFrame getEvalDynamicScopeFrame() {
        return evalDynamicScopeFrame;
    }

    /**
     * The object that instances of this function inherit from.
     *
     * @return the prototype, or null when it takes the general lookup to find it
     */
    public JSObject getInstancePrototype() {
        int offset = shape.getPropertyOffset(JSPropertyKey.PROTOTYPE);
        return offset >= 0 && propertyValues[offset] instanceof JSObject object ? object : null;
    }

    @Override
    public int getLength() {
        return template.length;
    }

    @Override
    public String getName() {
        return template.name;
    }

    /** The names that a script declares with {@code let}, {@code const} or {@code class} at its top level. */
    public Set<String> getScriptLexicalNames() {
        return template.scriptLexicalNames;
    }

    /**
     * Get the self-capture index for closure self-reference patching. Returns -1 if this function does not capture its
     * own name. Following QuickJS var_refs pattern where a function's closure variable pointing to itself is patched
     * after creation.
     */
    public int getSelfCaptureIndex() {
        return template.selfCaptureIndex;
    }

    public int getSelfLocalIndex() {
        return template.selfLocalIndex;
    }

    /**
     * Get the source code for this function.
     */
    public String getSourceCode() {
        return template.sourceCode;
    }

    /** The compiled template shared by closures created from this function. */
    public FunctionTemplate getTemplate() {
        return template;
    }

    /**
     * Get the VarRef array for closure variables (reference-based capture). Returns null if this function uses
     * value-based closureVariables instead.
     */
    public VarRef[] getVarRefs() {
        return varRefs;
    }

    /** Whether the function has captured variables from the code around it. */
    boolean hasCaptures() {
        return varRefs != null && varRefs.length > 0 || closureVariables.length > 0;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /**
     * Check if this function has parameter expressions (default values, rest, or destructuring). Following QuickJS
     * has_parameter_expressions flag. Used by eval() to detect when var declarations would conflict with implicit
     * arguments binding.
     */
    public boolean hasParameterExpressions() {
        return template.hasParameterExpressions;
    }

    private Bytecode internalCopyBytecodeWithRemappedPrivateSymbols(IdentityHashMap<JSSymbol, JSSymbol> symbolRemap,
            IdentityHashMap<JSBytecodeFunction, JSBytecodeFunction> functionMemo) {
        Bytecode bytecode = getBytecode();
        JSValue[] originalConstants = bytecode.getConstants();
        if (originalConstants.length == 0) {
            return bytecode;
        }
        JSValue[] copiedConstants = new JSValue[originalConstants.length];
        boolean changed = false;
        for (int i = 0; i < originalConstants.length; i++) {
            JSValue originalConstant = originalConstants[i];
            JSValue copiedConstant = originalConstant;
            if (originalConstant instanceof JSSymbol originalSymbol) {
                JSSymbol remappedSymbol = symbolRemap.get(originalSymbol);
                if (remappedSymbol != null) {
                    copiedConstant = remappedSymbol;
                }
            } else if (originalConstant instanceof JSBytecodeFunction bytecodeFunction) {
                copiedConstant = bytecodeFunction.internalCopyTemplateWithRemappedPrivateSymbols(symbolRemap,
                        functionMemo);
            }
            copiedConstants[i] = copiedConstant;
            if (copiedConstant != originalConstant) {
                changed = true;
            }
        }
        if (!changed) {
            return bytecode;
        }
        return bytecode.withConstants(copiedConstants);
    }

    private JSBytecodeFunction internalCopyTemplateWithRemappedPrivateSymbols(
            IdentityHashMap<JSSymbol, JSSymbol> symbolRemap,
            IdentityHashMap<JSBytecodeFunction, JSBytecodeFunction> functionMemo) {
        JSBytecodeFunction memoizedFunction = functionMemo.get(this);
        if (memoizedFunction != null) {
            return memoizedFunction;
        }
        Bytecode remappedBytecode = internalCopyBytecodeWithRemappedPrivateSymbols(symbolRemap, functionMemo);
        JSBytecodeFunction copiedFunction = copy(template.withBytecode(remappedBytecode), closureVariables, varRefs);
        functionMemo.put(this, copiedFunction);
        copiedFunction.classConstructor = classConstructor;
        copiedFunction.derivedConstructor = derivedConstructor;
        return copiedFunction;
    }

    /**
     * Check if this is an arrow function.
     */
    public boolean isArrow() {
        return template.arrow;
    }

    /**
     * Check if this is an async function.
     */
    public boolean isAsync() {
        return template.async;
    }

    /**
     * Check if this is a class constructor. Class constructors throw TypeError when called without 'new'.
     */
    public boolean isClassConstructor() {
        return classConstructor;
    }

    /**
     * Check if this function can be used as a constructor.
     */
    public boolean isConstructor() {
        return template.constructor;
    }

    /**
     * Check if this is a derived class constructor (extends a parent class).
     */
    public boolean isDerivedConstructor() {
        return derivedConstructor;
    }

    /**
     * Whether this is the code of a direct {@code eval}, whose frame's caller is the frame that called eval: its
     * lexically enclosing scope.
     *
     * @return true for direct-eval code
     */
    public boolean isDirectEvalCode() {
        return directEvalCode;
    }

    /**
     * Whether a call from code of a realm runs this function's body at once in that realm's VM: the function is that
     * realm's, and is not a class constructor, a generator, an async function or a class's static initializer, each of
     * which a call does more for.
     *
     * @param context
     *            the realm of the calling code
     * @return true when the call can go straight to the VM
     */
    public boolean isDirectlyCallable(JSContext context) {
        JSContext home = getHomeContext();
        return !classConstructor && !template.generator && !template.async && (home == null || home == context)
                && !template.isStaticInitializer();
    }

    public boolean isEvalDynamicScopeLookupEnabled() {
        return evalDynamicScopeLookupEnabled;
    }

    public boolean isEvalSuperCallAllowed() {
        return evalSuperCallAllowed;
    }

    /**
     * Check if this is a generator function.
     */
    public boolean isGenerator() {
        return template.generator;
    }

    public boolean isNewTargetAllowed() {
        return newTargetAllowed;
    }

    public boolean isProgram() {
        return program;
    }

    /**
     * Check if this function is in strict mode. Following QuickJS {@code js_mode & JS_MODE_STRICT}.
     */
    public boolean isStrict() {
        return template.strict;
    }

    /**
     * Own-property lookup with the legacy {@code function.caller} and {@code function.arguments} extension: a sloppy
     * ordinary function with no own property of either name reports, while it runs, its caller and its arguments.
     * {@code Function.prototype} itself exposes {@code %ThrowTypeError%} accessors for both. Kept here rather than in
     * {@link JSObject}, whose lookup every object runs.
     */
    @Override
    protected JSValue lookupOwnForGet(JSPropertyKey key, JSValue receiver) {
        JSValue own = super.lookupOwnForGet(key, receiver);
        if (own != null) {
            return own;
        }
        if (key.isString() && isLegacyFunctionPropertyAccessible(this)) {
            String propertyName = key.asString();
            if (JSKeyword.ARGUMENTS.equals(propertyName)) {
                JSContext propertyAccessContext = this.context;
                CallFrame thisFrame = findInnermostFrameForFunction(propertyAccessContext, this);
                return thisFrame == null ? JSNull.INSTANCE : createLegacyArguments(thisFrame);
            }
            if ("caller".equals(propertyName)) {
                JSContext propertyAccessContext = this.context;
                CallFrame thisFrame = findInnermostFrameForFunction(propertyAccessContext, this);
                if (thisFrame == null) {
                    return JSNull.INSTANCE;
                }
                // A function a native one called, [1].map(f) or Reflect.apply(f), has no caller, as in V8: the frame
                // below it belongs to the code that called the native function.
                boolean enteredThroughNative = thisFrame.isEnteredThroughNative();
                CallFrame callerFrame = thisFrame.getCaller();
                while (callerFrame != null && shouldSkipLegacyCallerFrame(callerFrame)) {
                    enteredThroughNative |= callerFrame.isEnteredThroughNative();
                    callerFrame = callerFrame.getCaller();
                }
                // Script and eval code were skipped above, so the frame left is a function's, one the host may have
                // called itself: V8 reports it all the same.
                if (enteredThroughNative || callerFrame == null) {
                    return JSNull.INSTANCE;
                }
                // A sloppy function, arrow or method is reported, as in V8; a strict function never is, and neither is
                // a generator or an async function: Test262's staging/sm/Function/function-caller-restrictions.js
                // requires null there, where V8 reports the generator or the async function.
                JSBytecodeFunction callerFunction = (JSBytecodeFunction) callerFrame.getFunction();
                if (callerFunction.isStrict() || callerFunction.isGenerator() || callerFunction.isAsync()) {
                    return JSNull.INSTANCE;
                }
                return callerFunction;
            }
        }

        return null;
    }

    /**
     * Whether this function's code resolves a name it neither declares nor captures in the realm's global scope alone:
     * it is not direct-eval code, and no direct eval gave it a scope to look names up in. Both are fixed before the
     * function first runs, so a {@link GlobalVariableCache} may answer for such code.
     *
     * @return true when the global scope is the only place a free name can be
     */
    public boolean resolvesFreeNamesGlobally() {
        return !directEvalCode && !evalDynamicScopeLookupEnabled && getEvalEnvironment() == null;
    }

    /**
     * Set the captured active function for arrow functions. Called during FCLOSURE to capture the enclosing non-arrow
     * function reference for super() resolution.
     */
    public void setCapturedActiveFunction(JSFunction capturedActiveFunction) {
        this.capturedActiveFunction = capturedActiveFunction;
    }

    public void setCapturedDerivedThisRef(VarRef varRef) {
        this.capturedDerivedThisRef = varRef;
    }

    /**
     * Set the captured new.target value for arrow functions. Called during FCLOSURE to capture the enclosing function's
     * new.target.
     */
    public void setCapturedNewTarget(JSValue capturedNewTarget) {
        this.capturedNewTarget = capturedNewTarget;
    }

    /**
     * Set the captured this value for arrow functions. Called during FCLOSURE to capture the enclosing scope's this.
     */
    public void setCapturedThisArg(JSValue thisArg) {
        this.capturedThisArg = thisArg;
    }

    public void setCapturedVarNames(String[] capturedVarNames) {
        template.capturedVarNames = capturedVarNames;
    }

    /**
     * Set the capture source info array for this template function. Called by the compiler to record where each closure
     * variable comes from.
     */
    public void setCaptureSourceInfos(int[] captureSourceInfos) {
        template.captureSourceInfos = captureSourceInfos;
    }

    /**
     * Mark this function as a class constructor. Called during DEFINE_CLASS opcode execution.
     */
    public void setClassConstructor(boolean classConstructor) {
        this.classConstructor = classConstructor;
    }

    public void setClassPrivateSymbolRemap(IdentityHashMap<JSSymbol, JSSymbol> classPrivateSymbolRemap) {
        this.classPrivateSymbolRemap = classPrivateSymbolRemap;
    }

    public void setClassPrivateSymbols(Collection<JSSymbol> classPrivateSymbols) {
        if (classPrivateSymbols == null || classPrivateSymbols.isEmpty()) {
            template.classPrivateSymbols = Set.of();
            return;
        }
        Set<JSSymbol> symbolSet = Collections.newSetFromMap(new IdentityHashMap<>());
        symbolSet.addAll(classPrivateSymbols);
        template.classPrivateSymbols = symbolSet;
    }

    /**
     * Mark this function as a derived class constructor. Called during DEFINE_CLASS opcode execution when a superclass
     * is present.
     */
    public void setDerivedConstructor(boolean derivedConstructor) {
        this.derivedConstructor = derivedConstructor;
    }

    /**
     * Set the frame that called eval, whose bindings direct-eval code sees.
     *
     * @param callerFrame
     *            the frame, or null when this function is not direct-eval code
     */
    public void setDirectEvalCaller(StackFrame callerFrame) {
        directEvalCode = callerFrame != null;
        evalDynamicScopeFrame = callerFrame;
    }

    public void setDisplaysAsArgumentsObjectInToString(boolean displaysAsArgumentsObjectInToString) {
        template.displaysAsArgumentsObjectInToString = displaysAsArgumentsObjectInToString;
    }

    public void setEvalDynamicScopeFrame(StackFrame evalDynamicScopeFrame) {
        this.evalDynamicScopeFrame = evalDynamicScopeFrame;
    }

    public void setEvalDynamicScopeLookupEnabled(boolean evalDynamicScopeLookupEnabled) {
        this.evalDynamicScopeLookupEnabled = evalDynamicScopeLookupEnabled;
    }

    public void setEvalSuperCallAllowed(boolean evalSuperCallAllowed) {
        this.evalSuperCallAllowed = evalSuperCallAllowed;
    }

    /**
     * Set whether this function has parameter expressions.
     */
    public void setHasParameterExpressions(boolean hasParameterExpressions) {
        template.hasParameterExpressions = hasParameterExpressions;
    }

    public void setNewTargetAllowed(boolean newTargetAllowed) {
        this.newTargetAllowed = newTargetAllowed;
    }

    public void setProgram(boolean program) {
        this.program = program;
    }

    public void setScriptLexicalNames(Set<String> scriptLexicalNames) {
        template.scriptLexicalNames = scriptLexicalNames;
    }

    /**
     * Set the source code for this function. Used to override the default toString() representation.
     */
    public void setSelfLocalIndex(int selfLocalIndex) {
        template.selfLocalIndex = selfLocalIndex;
    }

    public void setSourceCode(String sourceCode) {
        template.sourceCode = sourceCode;
    }

    private JSObject startGenerator(JSContext functionRealm, JSValue thisArg, JSValue[] args) {
        // Both kinds execute through INITIAL_YIELD so parameter errors surface at the call site.
        JSGeneratorState state = new JSGeneratorState(this, thisArg, args);
        functionRealm.getVirtualMachine().executeGenerator(state);
        JSGenerator driver = new JSGenerator(functionRealm, state);
        JSObject generator = template.async ? AsyncGeneratorExecution.create(functionRealm, state, driver) : driver;
        JSValue prototype = get(JSPropertyKey.PROTOTYPE);
        if (prototype instanceof JSObject object) {
            generator.setPrototype(object);
        } else if (template.async && functionRealm.getAsyncGeneratorPrototype() != null) {
            generator.setPrototype(functionRealm.getAsyncGeneratorPrototype());
        } else {
            JSObject functionPrototype = template.async
                    ? functionRealm.getAsyncGeneratorFunctionPrototype()
                    : functionRealm.getGeneratorFunctionPrototype();
            if (functionPrototype != null
                    && functionPrototype.get(JSPropertyKey.PROTOTYPE) instanceof JSObject fallback) {
                generator.setPrototype(fallback);
            }
        }
        return generator;
    }

    @Override
    public Object toJavaObject() {
        return toString();
    }

    @Override
    public String toString() {
        // If source code is available, return it (QuickJS: b->debug.source)
        if (template.sourceCode != null) {
            return template.sourceCode;
        }

        // QuickJS format: "[prefix]name() {\n [native code]\n}"
        String prefix;
        if (template.async && template.generator) {
            prefix = "async function *";
        } else if (template.async) {
            prefix = "async function ";
        } else if (template.generator) {
            prefix = "function *";
        } else {
            prefix = "function ";
        }
        return prefix + template.name + "() {\n    [native code]\n}";
    }

    @Override
    public JSValueType type() {
        return JSValueType.FUNCTION;
    }

    private static CallFrame findInnermostFrameForFunction(JSContext propertyAccessContext,
            JSFunction currentFunction) {
        CallFrame currentFrame = propertyAccessContext.getVirtualMachine().getCurrentFrame();
        while (currentFrame != null) {
            if (currentFrame.getFunction() == currentFunction) {
                return currentFrame;
            }
            currentFrame = currentFrame.getCaller();
        }
        return null;
    }

    private static boolean shouldSkipLegacyCallerFrame(CallFrame stackFrame) {
        JSFunction stackFunction = stackFrame.getFunction();
        if (stackFunction instanceof JSNativeFunction nativeFunction) {
            String functionName = nativeFunction.getName();
            return JSKeyword.EVAL.equals(functionName);
        }
        if (stackFunction instanceof JSBytecodeFunction bytecodeFunction) {
            String functionName = bytecodeFunction.getName();
            if ("<eval>".equals(functionName)) {
                return true;
            } else {
                String importMetaFilename = bytecodeFunction.getImportMetaFilename();
                return importMetaFilename != null && !importMetaFilename.isEmpty()
                        && importMetaFilename.equals(functionName);
            }
        }
        return false;
    }

    /**
     * One call of an async function, or the body of a module: its suspended state and the promise or the callbacks that
     * take its outcome. It is also the reaction that resumes the code after an await, of which there is one at a time.
     */
    private static final class AsyncFunctionActivation extends AwaitReaction {
        /** Take the outcome of a module's body; null for a function. */
        private final Consumer<JSValue> onCompleted;
        private final Consumer<JSValue> onFailed;
        /** The promise of a function; null for a module's body. */
        private final JSPromise outerPromise;
        private final JSGeneratorState state;

        private AsyncFunctionActivation(JSContext context, JSGeneratorState state, Consumer<JSValue> onCompleted,
                Consumer<JSValue> onFailed) {
            this(context, state, null, onCompleted, onFailed);
        }

        private AsyncFunctionActivation(JSContext context, JSGeneratorState state, JSPromise outerPromise) {
            this(context, state, outerPromise, null, null);
        }

        private AsyncFunctionActivation(JSContext context, JSGeneratorState state, JSPromise outerPromise,
                Consumer<JSValue> onCompleted, Consumer<JSValue> onFailed) {
            super(context, findEvaluation(context, state));
            this.onCompleted = onCompleted;
            this.onFailed = onFailed;
            this.state = state;
            this.outerPromise = outerPromise;
        }

        private void fail(JSValue error) {
            if (outerPromise != null) {
                outerPromise.reject(error);
            } else {
                onFailed.accept(error);
            }
        }

        private void resume() {
            try {
                JSValue result = context.getVirtualMachine().executeAsyncFunction(state);
                if (context.getVirtualMachine().attachAwaitReaction(this)) {
                    return;
                }
                state.clearSuspendedExecutionState();
                if (context.hasPendingException()) {
                    fail(context.takeExecutionException());
                } else if (outerPromise != null) {
                    outerPromise.resolve(context, result);
                } else {
                    onCompleted.accept(result);
                }
            } catch (RuntimeException e) {
                // Resolving the outer promise can run a native `then` getter after the body has returned. Only a
                // JavaScript completion rejects it; an engine invariant failure or a host termination propagates.
                fail(context.takeRejectionReason(e));
            }
        }

        @Override
        protected void resume(boolean rejected, JSValue argument) {
            state.resumeAwait(rejected, argument);
            resume();
        }

        private static PendingEvaluation findEvaluation(JSContext context, JSGeneratorState state) {
            PendingEvaluation evaluation = context.getRuntime().getPendingEvaluation();
            // Without one, the host or a script has called the function.
            return evaluation != null ? evaluation : state.getFunction().getPendingEvaluation();
        }
    }
}
