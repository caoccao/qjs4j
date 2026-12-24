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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.iterator.AsyncGeneratorExecution;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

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
    /**
     * The prefix of the local, named by the function's own name after it, that a sloppy named function expression which
     * may call eval declares in the slot after {@link #getSelfLocalIndex()}. It holds true once a var of eval code has
     * taken the name over, which makes the name a mutable binding: until then a write to it is ignored, or throws in
     * strict code.
     */
    public static final String FUNCTION_NAME_VAR_LOCAL_PREFIX = "#function_name_var_";

    public static final String NAME = JSFunction.NAME;

    /**
     * The prefix of the local that holds the object of a {@code with} statement, followed by the number of with objects
     * visible where the statement is, in the function and the functions enclosing it.
     */
    public static final String WITH_OBJECT_LOCAL_PREFIX = "#withObject";
    /**
     * The local slot a named function expression sets on entering its body, or -1.
     * <p>
     * See {@link #getParameterScopeFunctionName()} for what it is for.
     */
    private int bodyScopeEnteredLocalIndex = -1;
    private JSFunction capturedActiveFunction;
    private VarRef capturedDerivedThisRef;
    private JSValue capturedNewTarget;
    private JSValue capturedThisArg;
    private String[] capturedVarNames;
    private int[] captureSourceInfos;
    private boolean classConstructor;
    private IdentityHashMap<JSSymbol, JSSymbol> classPrivateSymbolRemap;
    private Set<JSSymbol> classPrivateSymbols;
    private final JSValue[] closureVars;
    private boolean derivedConstructor;
    private boolean directEvalCode;
    private boolean displaysAsArgumentsObjectInToString;
    private StackFrame evalDynamicScopeFrame;
    private boolean evalDynamicScopeLookupEnabled;
    private boolean evalSuperCallAllowed;
    private boolean hasArgumentsParameterBinding;
    private boolean hasParameterExpressions;
    /**
     * The named-function-expression bindings this function captured from enclosing parameter environments. Never null.
     * <p>
     * See {@link #getInheritedParameterScopeFunctionNames()}.
     */
    private Set<String> inheritedParameterScopeFunctionNames = Set.of();
    private final boolean isArrow;
    private final boolean isAsync;
    private final boolean isConstructor;
    private final boolean isGenerator;
    private final int length;
    private final String name;
    private boolean newTargetAllowed;
    /**
     * The name of this named function expression when its body redeclares it, else null.
     * <p>
     * See {@link #getActiveParameterScopeFunctionName(StackFrame)}.
     */
    private String parameterScopeFunctionName;
    /**
     * Whether this is the function a script, module or eval body was compiled into, rather than a function the source
     * declared. A stack trace prints such a frame by its position alone, as V8 does.
     */
    private boolean program;
    private final JSObject prototype;
    private final int selfCaptureIndex;
    private int selfLocalIndex;
    private String sourceCode;
    private final boolean strict;
    private final FunctionTemplate template;
    private VarRef[] varRefs;
    /**
     * Create a bytecode function with full configuration.
     */
    public JSBytecodeFunction(JSContext context, Bytecode bytecode, String name, int length, JSValue[] closureVars,
            JSObject prototype, boolean isConstructor, boolean isAsync, boolean isGenerator, boolean isArrow,
            boolean strict, String sourceCode) {
        this(context, bytecode, name, length, closureVars, prototype, isConstructor, isAsync, isGenerator, isArrow,
                strict, sourceCode, -1);
    }

    /**
     * Create a bytecode function with full configuration and self-capture index.
     */
    public JSBytecodeFunction(JSContext context, Bytecode bytecode, String name, int length, JSValue[] closureVars,
            JSObject prototype, boolean isConstructor, boolean isAsync, boolean isGenerator, boolean isArrow,
            boolean strict, String sourceCode, int selfCaptureIndex) {
        this(context, new FunctionTemplate(bytecode), name, length, closureVars, prototype, isConstructor, isAsync,
                isGenerator, isArrow, strict, sourceCode, selfCaptureIndex);
    }

    private JSBytecodeFunction(JSContext context, FunctionTemplate template, String name, int length,
            JSValue[] closureVars, JSObject prototype, boolean isConstructor, boolean isAsync, boolean isGenerator,
            boolean isArrow, boolean strict, String sourceCode, int selfCaptureIndex) {
        super(context);
        this.template = template;
        this.name = name != null ? name : "";
        this.length = length;
        this.closureVars = closureVars != null ? closureVars : JSValue.NO_ARGS;
        this.prototype = prototype;
        this.isConstructor = isConstructor;
        this.isAsync = isAsync;
        this.isGenerator = isGenerator;
        this.isArrow = isArrow;
        this.strict = strict;
        this.sourceCode = sourceCode;
        this.selfCaptureIndex = selfCaptureIndex;
        selfLocalIndex = -1;

        initializeNameAndLength(this.name, JSNumber.of(length));

        // Every function (except arrow functions) has a prototype property
        if (prototype != null) {
            // Class constructor: prototype is {writable: false, enumerable: false, configurable: false}
            this.defineProperty(JSPropertyKey.PROTOTYPE, prototype, JSPropertyDescriptor.DataState.None);
        } else if (isConstructor) {
            // User-defined function constructor: prototype is {writable: true, enumerable: false, configurable: false}
            initializeConstructorPrototype(JSPropertyDescriptor.DataState.Writable);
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
        if ((isGenerator || isAsync) && args.length != argCount) {
            JSValue[] owned = new JSValue[argCount];
            System.arraycopy(args, 0, owned, 0, argCount);
            return call(context, thisArg, owned);
        }
        return callInternal(context, thisArg, args, argCount);
    }

    /**
     * Run this function's body the way an async function's runs, as the body of a module with a top-level await does:
     * each await suspends it until the awaited promise settles, in a later job, rather than draining the job queue in
     * place.
     *
     * @param context
     *            the context the module is evaluated in
     * @param thisArg
     *            the body's {@code this}
     * @return the promise of the body's completion: fulfilled with its value, or rejected with its error
     */
    public JSPromise callAsyncBody(JSContext context, JSValue thisArg) {
        JSContext functionRealm = getHomeContext() != null ? getHomeContext() : context;
        JSPromise promise = functionRealm.createJSPromise();
        new AsyncFunctionActivation(functionRealm, new JSGeneratorState(this, thisArg, JSValue.NO_ARGS), promise)
                .resume();
        return promise;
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
            JSValue error = functionRealm
                    .throwTypeError("Class constructor " + getName() + " cannot be invoked without 'new'");
            if (context != null && context != functionRealm) {
                functionRealm.clearPendingException();
                context.setPendingException(error);
            }
            return error;
        }

        thisArg = getCallReceiver(functionRealm, thisArg);

        if (isGenerator) {
            return startGenerator(functionRealm, thisArg, args);
        }

        // An async function's promise and body belong to its own realm, as a generator's do.
        if (isAsync) {
            JSPromise promise = functionRealm.createJSPromise();
            new AsyncFunctionActivation(functionRealm, new JSGeneratorState(this, thisArg, args), promise).resume();
            return promise;
        }

        // For non-async functions, execute normally and let exceptions propagate
        return functionRealm.getVirtualMachine().execute(this, thisArg, args, argCount, getCallNewTarget());
    }

    /**
     * A function for another evaluation of the program this one was compiled for. It shares the code and its execution
     * caches and nothing else, so what an evaluation sets on its function stays there.
     *
     * @return the function
     */
    public JSBytecodeFunction copyProgram() {
        JSBytecodeFunction target = copyWithTemplate(template, JSValue.NO_ARGS);
        target.program = true;
        return target;
    }

    public JSBytecodeFunction copyTemplateWithRemappedPrivateSymbols(IdentityHashMap<JSSymbol, JSSymbol> symbolRemap) {
        if (symbolRemap == null || symbolRemap.isEmpty()) {
            return this;
        }
        return internalCopyTemplateWithRemappedPrivateSymbols(symbolRemap, new IdentityHashMap<>());
    }

    public JSBytecodeFunction copyWithClosureVars(JSValue[] capturedClosureVars) {
        return copyWithTemplate(template, capturedClosureVars);
    }

    private JSBytecodeFunction copyWithTemplate(FunctionTemplate functionTemplate, JSValue[] captures) {
        JSBytecodeFunction target = new JSBytecodeFunction(context, functionTemplate, name, length, captures, prototype,
                isConstructor, isAsync, isGenerator, isArrow, strict, sourceCode, selfCaptureIndex);
        target.hasParameterExpressions = hasParameterExpressions;
        target.hasArgumentsParameterBinding = hasArgumentsParameterBinding;
        target.selfLocalIndex = selfLocalIndex;
        target.parameterScopeFunctionName = parameterScopeFunctionName;
        target.bodyScopeEnteredLocalIndex = bodyScopeEnteredLocalIndex;
        target.inheritedParameterScopeFunctionNames = inheritedParameterScopeFunctionNames;
        target.capturedActiveFunction = capturedActiveFunction;
        target.capturedDerivedThisRef = capturedDerivedThisRef;
        target.capturedThisArg = capturedThisArg;
        target.capturedNewTarget = capturedNewTarget;
        target.capturedVarNames = capturedVarNames;
        target.classPrivateSymbols = classPrivateSymbols;
        target.classPrivateSymbolRemap = classPrivateSymbolRemap;
        target.displaysAsArgumentsObjectInToString = displaysAsArgumentsObjectInToString;
        target.evalDynamicScopeFrame = evalDynamicScopeFrame;
        target.evalDynamicScopeLookupEnabled = evalDynamicScopeLookupEnabled;
        return target;
    }

    /**
     * Create a copy of this function with the given VarRef array for closure variables. Used by FCLOSURE when creating
     * closures with reference-based capture.
     */
    public JSBytecodeFunction copyWithVarRefs(VarRef[] capturedVarRefs) {
        JSBytecodeFunction copiedFunction = copyWithTemplate(template, JSValue.NO_ARGS);
        copiedFunction.varRefs = capturedVarRefs;
        return copiedFunction;
    }

    public boolean displaysAsArgumentsObjectInToString() {
        return displaysAsArgumentsObjectInToString;
    }

    /**
     * This function's own named-function-expression binding, when the given frame is still initializing parameters and
     * so resolves the name through the parameter environment.
     * <p>
     * Kept apart from {@link #getInheritedParameterScopeFunctionNames()} because the two answer different questions.
     * This one names a binding of <em>this</em> frame, so it holds whatever the frame's own slots say; an inherited one
     * names a binding of an enclosing frame, which any binding this function declares under the same spelling shadows.
     *
     * @param frame
     *            the frame to answer for
     * @return the name, or null when the frame is not in that phase
     */
    public String getActiveParameterScopeFunctionName(StackFrame frame) {
        return isOwnParameterScopeActive(frame) ? parameterScopeFunctionName : null;
    }

    /**
     * The local slot this function sets to {@code true} the moment it enters its body, or -1 when it has no such slot.
     *
     * @return the slot index, or -1
     * @see #getParameterScopeFunctionName()
     */
    public int getBodyScopeEnteredLocalIndex() {
        return bodyScopeEnteredLocalIndex;
    }

    /**
     * Get the bytecode for this function.
     */
    public Bytecode getBytecode() {
        return template.getBytecode();
    }

    /**
     * The {@code new.target} a call of this function runs with: an arrow function's captured one, or undefined.
     *
     * @return the value
     */
    public JSValue getCallNewTarget() {
        return isArrow && capturedNewTarget != null ? capturedNewTarget : JSUndefined.INSTANCE;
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
        if (isArrow && capturedThisArg != null) {
            thisArg = capturedThisArg;
        }
        // OrdinaryCallBindThis: in non-strict mode, coerce this value
        if (!strict && !(thisArg instanceof JSObject)) {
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
        if (capturedVarNames == null || captureSlot < 0 || captureSlot >= capturedVarNames.length) {
            return null;
        }
        return capturedVarNames[captureSlot];
    }

    public String[] getCapturedVarNames() {
        return capturedVarNames;
    }

    /**
     * Get the capture source info array for template functions. Each entry encodes the source of a closure capture: -
     * {@code value >= 0}: LOCAL capture at that local slot index - {@code value < 0}: VAR_REF capture at
     * {@code -(value + 1)} Returns null for non-template (instantiated) functions.
     */
    public int[] getCaptureSourceInfos() {
        return captureSourceInfos;
    }

    public IdentityHashMap<JSSymbol, JSSymbol> getClassPrivateSymbolRemap() {
        return classPrivateSymbolRemap;
    }

    public Set<JSSymbol> getClassPrivateSymbols() {
        return classPrivateSymbols;
    }

    /**
     * Get the closure variables (captured from outer scopes).
     */
    public JSValue[] getClosureVars() {
        return closureVars;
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

    public StackFrame getEvalDynamicScopeFrame() {
        return evalDynamicScopeFrame;
    }

    /**
     * The named-function-expression bindings this function captured from enclosing parameter environments.
     * <p>
     * A closure written inside two nested initializers is inside both environments, so one name was never enough — the
     * inner one displaced the outer, and the outer binding silently vanished from everything compiled there.
     * <p>
     * These are names, not binding identities, and a name is not a binding: a function nested in an enclosing
     * initializer may declare its own parameter, {@code var}, lexical, class or function of the same spelling, and that
     * nearer binding is a different one — mutable, except for {@code const}. Callers must therefore treat an entry here
     * as authoritative only for a name the frame does not bind itself.
     *
     * @return the inherited bindings; empty when there are none
     */
    public Set<String> getInheritedParameterScopeFunctionNames() {
        return inheritedParameterScopeFunctionNames;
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
        return length;
    }

    @Override
    public String getName() {
        return name;
    }

    /**
     * The name of this named function expression, when the body declares that name again.
     * <p>
     * ES2024 15.2.5 binds the {@code BindingIdentifier} of a named function expression in a function environment that
     * <em>wraps</em> the parameter and variable environments. A default initializer therefore resolves the name to the
     * function itself, while a {@code var}, lexical, class or function declaration of the same name in the body is a
     * different binding that starts as {@code undefined}. Both live in one flattened frame here, in two slots, and
     * compiled code refers to whichever is correct by index.
     * <p>
     * Direct {@code eval} cannot: it resolves by name, at run time, and the answer depends on which of the two
     * environments the frame is currently executing in. {@link #getBodyScopeEnteredLocalIndex()} is what tells the two
     * phases apart — it is false for the whole of parameter initialization and true from the first instruction of the
     * body — so a direct {@code eval} in a default initializer can be given the function, and one in the body the
     * body's own binding.
     *
     * @return the shadowed function-expression name, or null when this function has none
     */
    public String getParameterScopeFunctionName() {
        return parameterScopeFunctionName;
    }

    /**
     * Get the self-capture index for closure self-reference patching. Returns -1 if this function does not capture its
     * own name. Following QuickJS var_refs pattern where a function's closure variable pointing to itself is patched
     * after creation.
     */
    public int getSelfCaptureIndex() {
        return selfCaptureIndex;
    }

    public int getSelfLocalIndex() {
        return selfLocalIndex;
    }

    /**
     * Get the source code for this function.
     */
    public String getSourceCode() {
        return sourceCode;
    }

    /** The compiled template shared by closures created from this function. */
    public FunctionTemplate getTemplate() {
        return template;
    }

    /**
     * Get the VarRef array for closure variables (reference-based capture). Returns null if this function uses
     * value-based closureVars instead.
     */
    public VarRef[] getVarRefs() {
        return varRefs;
    }

    public boolean hasArgumentsParameterBinding() {
        return hasArgumentsParameterBinding;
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
        return hasParameterExpressions;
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
        JSBytecodeFunction copiedFunction = copyWithTemplate(template.withBytecode(remappedBytecode), closureVars);
        functionMemo.put(this, copiedFunction);
        copiedFunction.captureSourceInfos = captureSourceInfos;
        copiedFunction.classConstructor = classConstructor;
        copiedFunction.derivedConstructor = derivedConstructor;
        copiedFunction.varRefs = varRefs;
        return copiedFunction;
    }

    /**
     * Check if this is an arrow function.
     */
    public boolean isArrow() {
        return isArrow;
    }

    /**
     * Check if this is an async function.
     */
    public boolean isAsync() {
        return isAsync;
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
        return isConstructor;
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
        return !classConstructor && !isGenerator && !isAsync && (home == null || home == context)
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
        return isGenerator;
    }

    public boolean isNewTargetAllowed() {
        return newTargetAllowed;
    }

    /**
     * Whether this frame is still initializing the parameters of a named function expression whose body redeclares its
     * own name.
     *
     * @param frame
     *            the frame to answer for
     * @return true while the parameter environment, not the body, is what the name resolves through
     */
    public boolean isOwnParameterScopeActive(StackFrame frame) {
        if (parameterScopeFunctionName == null || bodyScopeEnteredLocalIndex < 0) {
            return false;
        }
        JSValue[] locals = frame == null ? null : frame.getLocals();
        return locals != null && bodyScopeEnteredLocalIndex < locals.length
                && locals[bodyScopeEnteredLocalIndex] != JSBoolean.TRUE;
    }

    public boolean isProgram() {
        return program;
    }

    /**
     * Check if this function is in strict mode. Following QuickJS {@code js_mode & JS_MODE_STRICT}.
     */
    public boolean isStrict() {
        return strict;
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
                StackFrame thisFrame = findInnermostFrameForFunction(propertyAccessContext, this);
                if (thisFrame == null) {
                    return JSNull.INSTANCE;
                }
                JSArguments argumentsObject = thisFrame.getArgumentsObject(false);
                if (argumentsObject == null) {
                    argumentsObject = new JSArguments(propertyAccessContext, thisFrame.getArguments(), true, null);
                    propertyAccessContext.transferPrototype(argumentsObject, JSObject.NAME);
                    thisFrame.setArgumentsObject(false, argumentsObject);
                }
                return argumentsObject;
            }
            if ("caller".equals(propertyName)) {
                JSContext propertyAccessContext = this.context;
                StackFrame thisFrame = findInnermostFrameForFunction(propertyAccessContext, this);
                if (thisFrame == null) {
                    return JSNull.INSTANCE;
                }
                // A function a native one called, [1].map(f) or Reflect.apply(f), has no caller, as in V8: the frame
                // below it belongs to the code that called the native function.
                boolean enteredThroughNative = thisFrame.isEnteredThroughNative();
                StackFrame callerFrame = thisFrame.getCaller();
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
     * it is not direct-eval code, no direct eval gave it a scope to look names up in, and it is not module code, whose
     * imports come first. Each of these is fixed before the function first runs, so a {@link GlobalVariableCache} may
     * answer for such code.
     *
     * @return true when the global scope is the only place a free name can be
     */
    public boolean resolvesFreeNamesGlobally() {
        return !directEvalCode && !evalDynamicScopeLookupEnabled && getModuleEnvironment() == null
                && getEvalEnvironment() == null;
    }

    /**
     * Set the captured active function for arrow functions. Called during FCLOSURE to capture the enclosing non-arrow
     * function reference for super() resolution.
     */
    public void setCapturedActiveFunction(JSFunction capturedActiveFunction) {
        this.capturedActiveFunction = capturedActiveFunction;
    }

    public void setCapturedDerivedThisRef(VarRef ref) {
        this.capturedDerivedThisRef = ref;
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
        this.capturedVarNames = capturedVarNames;
    }

    /**
     * Set the capture source info array for this template function. Called by the compiler to record where each closure
     * variable comes from.
     */
    public void setCaptureSourceInfos(int[] captureSourceInfos) {
        this.captureSourceInfos = captureSourceInfos;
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
            this.classPrivateSymbols = Set.of();
            return;
        }
        Set<JSSymbol> symbolSet = Collections.newSetFromMap(new IdentityHashMap<>());
        symbolSet.addAll(classPrivateSymbols);
        this.classPrivateSymbols = symbolSet;
    }

    /**
     * Mark this function as a derived class constructor. Called during DEFINE_CLASS opcode execution when a superclass
     * is present.
     */
    public void setDerivedConstructor(boolean derivedConstructor) {
        this.derivedConstructor = derivedConstructor;
    }

    public void setDirectEvalCode(boolean directEvalCode) {
        this.directEvalCode = directEvalCode;
    }

    public void setDisplaysAsArgumentsObjectInToString(boolean displaysAsArgumentsObjectInToString) {
        this.displaysAsArgumentsObjectInToString = displaysAsArgumentsObjectInToString;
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

    public void setHasArgumentsParameterBinding(boolean hasArgumentsParameterBinding) {
        this.hasArgumentsParameterBinding = hasArgumentsParameterBinding;
    }

    /**
     * Set whether this function has parameter expressions.
     */
    public void setHasParameterExpressions(boolean hasParameterExpressions) {
        this.hasParameterExpressions = hasParameterExpressions;
    }

    /**
     * Record the named-function-expression bindings this function captured from the parameter environments it was
     * created inside.
     *
     * @param inheritedParameterScopeFunctionNames
     *            the names
     * @see #getInheritedParameterScopeFunctionNames()
     */
    public void setInheritedParameterScopeFunctionNames(Set<String> inheritedParameterScopeFunctionNames) {
        this.inheritedParameterScopeFunctionNames = inheritedParameterScopeFunctionNames == null
                ? Set.of()
                : inheritedParameterScopeFunctionNames;
    }

    public void setNewTargetAllowed(boolean newTargetAllowed) {
        this.newTargetAllowed = newTargetAllowed;
    }

    /**
     * Record the two-environment shape of a named function expression whose body redeclares its name.
     *
     * @param parameterScopeFunctionName
     *            the function-expression name
     * @param bodyScopeEnteredLocalIndex
     *            the slot set to true on entering the body
     * @see #getActiveParameterScopeFunctionName(StackFrame)
     */
    public void setOwnParameterScopeFunctionName(String parameterScopeFunctionName, int bodyScopeEnteredLocalIndex) {
        this.parameterScopeFunctionName = parameterScopeFunctionName;
        this.bodyScopeEnteredLocalIndex = bodyScopeEnteredLocalIndex;
    }

    public void setProgram(boolean program) {
        this.program = program;
    }

    public void setSelfLocalIndex(int selfLocalIndex) {
        this.selfLocalIndex = selfLocalIndex;
    }

    /**
     * Set the source code for this function. Used to override the default toString() representation.
     */
    public void setSourceCode(String sourceCode) {
        this.sourceCode = sourceCode;
    }

    private JSObject startGenerator(JSContext functionRealm, JSValue thisArg, JSValue[] args) {
        // Both kinds execute through INITIAL_YIELD so parameter errors surface at the call site.
        JSGeneratorState state = new JSGeneratorState(this, thisArg, args);
        functionRealm.getVirtualMachine().executeGenerator(state);
        JSGenerator driver = new JSGenerator(functionRealm, state);
        JSObject generator = isAsync ? AsyncGeneratorExecution.create(functionRealm, state, driver) : driver;
        JSValue prototype = get(JSPropertyKey.PROTOTYPE);
        if (prototype instanceof JSObject object) {
            generator.setPrototype(object);
        } else if (isAsync && functionRealm.getAsyncGeneratorPrototype() != null) {
            generator.setPrototype(functionRealm.getAsyncGeneratorPrototype());
        } else {
            JSObject functionPrototype = isAsync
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
        if (sourceCode != null) {
            return sourceCode;
        }

        // QuickJS format: "[prefix]name() {\n [native code]\n}"
        String prefix;
        if (isAsync && isGenerator) {
            prefix = "async function *";
        } else if (isAsync) {
            prefix = "async function ";
        } else if (isGenerator) {
            prefix = "function *";
        } else {
            prefix = "function ";
        }
        String displayName = name != null ? name : "";
        return prefix + displayName + "() {\n    [native code]\n}";
    }

    @Override
    public JSValueType type() {
        return JSValueType.FUNCTION;
    }

    private static StackFrame findInnermostFrameForFunction(JSContext propertyAccessContext,
            JSFunction currentFunction) {
        StackFrame currentFrame = propertyAccessContext.getVirtualMachine().getCurrentFrame();
        while (currentFrame != null) {
            if (currentFrame.getFunction() == currentFunction) {
                return currentFrame;
            }
            currentFrame = currentFrame.getCaller();
        }
        return null;
    }

    private static boolean shouldSkipLegacyCallerFrame(StackFrame stackFrame) {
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
     * One call of an async function: its suspended state, its promise, and the reactions that resume it after an await.
     * The reactions capture only the call, so every await of the call shares the same two.
     */
    private static final class AsyncFunctionActivation {
        private final JSContext context;
        private JSPromise.ReactionRecord onAwaitFulfilled;
        private JSPromise.ReactionRecord onAwaitRejected;
        private final JSPromise outerPromise;
        private final JSGeneratorState state;

        private AsyncFunctionActivation(JSContext context, JSGeneratorState state, JSPromise outerPromise) {
            this.context = context;
            this.state = state;
            this.outerPromise = outerPromise;
        }

        private JSPromise.ReactionRecord continuation(JSGeneratorState.ResumeKind kind) {
            String name = kind == JSGeneratorState.ResumeKind.NEXT ? "onAwaitResolve" : "onAwaitReject";
            JSNativeFunction callback = new JSNativeFunction(context, name, 1, (childContext, receiver, arguments) -> {
                state.setPendingResumeRecord(kind, JSValue.argumentOrUndefined(arguments, 0));
                resume();
                return JSUndefined.INSTANCE;
            });
            return new JSPromise.ReactionRecord(callback, null, context);
        }

        private void resume() {
            try {
                JSValue result = context.getVirtualMachine().executeAsyncFunction(state);
                JSPromise awaitedPromise = context.getVirtualMachine().consumeAwaitSuspensionPromise();
                if (awaitedPromise != null) {
                    if (onAwaitFulfilled == null) {
                        onAwaitFulfilled = continuation(JSGeneratorState.ResumeKind.NEXT);
                        onAwaitRejected = continuation(JSGeneratorState.ResumeKind.THROW);
                    }
                    awaitedPromise.addReactions(onAwaitFulfilled, onAwaitRejected);
                    return;
                }
                state.clearSuspendedExecutionState();
                if (outerPromise.rejectPendingException(context)) {
                    return;
                }
                outerPromise.resolve(context, result);
            } catch (RuntimeException e) {
                // Resolving the outer promise can run a native `then` getter after the body has returned. Only a
                // JavaScript completion rejects it; an engine invariant failure or a host termination propagates.
                outerPromise.reject(context.takeRejectionReason(e));
            }
        }
    }
}
