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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.compilation.ast.Program;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSStackFrame;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSTypeChecking;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.global.GlobalFunctionBindings;
import com.caoccao.qjs4j.core.global.GlobalLexicalScope;
import com.caoccao.qjs4j.core.module.ModuleLoader;
import com.caoccao.qjs4j.exceptions.*;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;

import java.util.*;

/**
 * Runs source: QuickJS's {@code JS_EvalInternal}, as a class.
 * <p>
 * Every public {@code eval} overload on {@link JSContext} funnels through the one private method here, which is the
 * only place the lifecycle guard, the stack-depth check and the exception translation live. What that method does is
 * laid out phase by phase in {@code EvalActivation}: an activation object rather than a six-hundred-line body, because
 * the phases share a great deal of state and the order they run in is the specification's, not an implementation
 * detail.
 * <p>
 * It also owns the two pieces of state that only mean anything between a call site and the eval it is about to perform
 * — whether the next {@code eval(...)} call is a syntactic direct eval, and whether it sits in a class field
 * initializer — because the compiler emits the call before the VM makes it, and the flag is how the two agree on which
 * it was.
 */
public final class EvalRunner {
    private final JSContext context;
    private int evaluationDepth;
    private final GlobalLexicalScope globalLexicalScope;
    private int pendingDirectEvalCalls;

    public EvalRunner(JSContext context, GlobalLexicalScope globalLexicalScope) {
        this.globalLexicalScope = globalLexicalScope;
        this.context = context;
        this.pendingDirectEvalCalls = 0;
    }

    public boolean consumeScheduledDirectEvalCall() {
        if (pendingDirectEvalCalls > 0) {
            pendingDirectEvalCalls--;
            return true;
        }
        return false;
    }

    private JSValue eval(String code, String filename, Activation activation) {
        // The single gateway every public eval overload funnels through, so the lifecycle check
        // belongs here. Duplicating it in selected overloads left eval(code, filename, isModule,
        // isDirectEval) unguarded: a closed context ran the source, mutated the realm, and only
        // then failed inside the automatic microtask drain — after the side effects had landed.
        context.requireOpen();
        if (code == null || code.isEmpty()) {
            return JSUndefined.INSTANCE;
        }
        // Check for recursion limit
        if (!context.pushStackFrame(new JSStackFrame("<eval>", filename, 1))) {
            return context.throwError("RangeError", "Maximum call stack size exceeded");
        }
        evaluationDepth++;
        try {
            return activation.run();
        } catch (JSException e) {
            activation.evalError = e.getErrorValue();
            return null;
        } catch (JSSyntaxErrorException e) {
            activation.evalError = context.throwSyntaxError(e.getMessage(), e.getSourceLocation());
            return null;
        } catch (JSCompilerException e) {
            activation.evalError = context.throwSyntaxError(e.getMessage(), e.getSourceLocation());
            return null;
        } catch (JSVirtualMachineException e) {
            if (e.getJsError() != null) {
                activation.evalError = e.getJsError();
            } else if (e.getJsValue() != null) {
                activation.evalError = e.getJsValue();
            } else if (context.hasPendingException()) {
                activation.evalError = context.getPendingException();
            } else {
                activation.evalError = context.throwError("VM error: " + e.getMessage());
            }
            return null;
        } catch (JSErrorException e) {
            activation.evalError = context.throwError(e);
            return null;
        } catch (StackOverflowError e) {
            // Backstop for recursion outside a bytecode frame (the VM converts its own): without it
            // the Error escaped every catch (Exception) on the way out and reached the embedder raw.
            // Code around this one has more of the stack for the error than there may be left here.
            activation.evalError = evaluationDepth > 1
                    ? context.throwStackOverflow(e, false)
                    : context.throwRangeError("Maximum call stack size exceeded");
            return null;
        } finally {
            evaluationDepth--;
            context.popStackFrame();
            // Clear ALL possible dirty state to ensure clean slate for next eval(). What the context holds afterwards
            // is exactly the error this eval is reporting and nothing a nested one left over.
            context.clearTransientEvalState();
            context.clearPendingException();
            context.clearErrorStackTrace();
            if (activation.evalError != null) {
                context.setPendingException(activation.evalError);
            }
        }
    }

    public JSValue eval(String code, String filename, boolean isModule, boolean isDirectEval,
            boolean predeclareProgramLexicalsAsLocals, boolean skipGlobalDeclarationTracking) {
        if (isModule) {
            return eval(code, filename, new ModuleActivation(code, filename));
        }
        EvalCode.Kind kind = isDirectEval
                ? EvalCode.Kind.INDIRECT_EVAL
                : predeclareProgramLexicalsAsLocals ? EvalCode.Kind.LOCAL_SCRIPT : EvalCode.Kind.PROGRAM;
        return eval(code, filename, new EvalActivation(code, filename, kind, skipGlobalDeclarationTracking));
    }

    /**
     * Convert a null return from the private eval() into a JSException throw. Used by all public eval methods to
     * maintain the throwing API contract.
     */
    public JSValue evalOrThrow(JSValue result) {
        if (result == null) {
            JSValue error = context.takePendingException();
            throw new JSException(error);
        }
        return result;
    }

    /**
     * Run eval code for {@link GlobalEval}, which has asked it what it declares.
     *
     * @param evalCode
     *            the code
     * @param environment
     *            a direct eval's lexical environment, or null for an indirect one
     * @param blockedAnnexBFunctionNames
     *            for a direct eval, the names of its block-level functions that a binding of the caller's stops from
     *            getting a {@code var} binding
     * @param variableObjectFunctionNames
     *            for a direct eval, the names of its functions whose var bindings a simple catch parameter of the
     *            caller's hides from it, which it puts in its variable object instead
     * @return the completion value, or null when the eval failed and left a pending exception
     */
    JSValue evalPrepared(EvalCode evalCode, JSEvalEnvironment environment, Set<String> blockedAnnexBFunctionNames,
            Set<String> variableObjectFunctionNames) {
        return eval(evalCode.getSource(), evalCode.getFilename(),
                new EvalActivation(evalCode, environment, blockedAnnexBFunctionNames, variableObjectFunctionNames));
    }

    /**
     * Take the source of an eval call to {@link #evalPrepared}, for {@link GlobalEval}.
     *
     * @param direct
     *            whether the eval is a direct one, called by the running frame
     */
    EvalCode prepare(String code, String filename, boolean direct) {
        return new EvalCode(context, code, filename, direct ? EvalCode.Kind.DIRECT_EVAL : EvalCode.Kind.INDIRECT_EVAL,
                false);
    }

    /** Process all pending microtasks, unless code that is running will. */
    private void processMicrotasks() {
        if (evaluationDepth == 1 && context.getVirtualMachine().getCurrentFrame() == null) {
            context.processMicrotasks();
        }
    }

    public void scheduleDirectEvalCall() {
        pendingDirectEvalCalls++;
    }

    private static void addPrivateSymbol(Map<String, JSSymbol> symbols, JSSymbol template, JSSymbol active) {
        String name = template == null ? null : template.getDescription();
        if (name != null && name.length() > 1 && name.charAt(0) == '#') {
            symbols.putIfAbsent(name.substring(1), active == null ? template : active);
        }
    }

    static Map<String, JSSymbol> collectEvalPrivateSymbols(JSBytecodeFunction callerFunction) {
        if (callerFunction == null) {
            return Map.of();
        }
        LinkedHashMap<String, JSSymbol> privateSymbolsByName = new LinkedHashMap<>();
        IdentityHashMap<JSSymbol, JSSymbol> symbolRemap = callerFunction.getClassPrivateSymbolRemap();
        if (symbolRemap != null && !symbolRemap.isEmpty()) {
            for (Map.Entry<JSSymbol, JSSymbol> entry : symbolRemap.entrySet()) {
                addPrivateSymbol(privateSymbolsByName, entry.getKey(), entry.getValue());
            }
        }
        if (!privateSymbolsByName.isEmpty()) {
            return privateSymbolsByName;
        }
        Set<JSSymbol> classPrivateSymbols = callerFunction.getClassPrivateSymbols();
        if (classPrivateSymbols == null || classPrivateSymbols.isEmpty()) {
            return Map.of();
        }
        for (JSSymbol symbol : classPrivateSymbols) {
            addPrivateSymbol(privateSymbolsByName, symbol, symbol);
        }
        return privateSymbolsByName;
    }

    /** One evaluation of a source. An activation is used once. */
    private abstract static class Activation {
        /** The error that decides what the context is left holding, or null. */
        JSValue evalError;

        /**
         * Run the pipeline.
         *
         * @return the completion value, or null when the eval failed and {@code evalError} says how
         */
        abstract JSValue run();
    }

    /**
     * One run of the eval pipeline, from source text to completion value.
     * <p>
     * A class rather than one long method because the pipeline is a sequence of phases that share a great deal of
     * state: the source and the code it becomes, and what is around it. Each phase below is one of the stages
     * ECMAScript names — early errors, GlobalDeclarationInstantiation / EvalDeclarationInstantiation, evaluation — in
     * the order they must happen. A module's are different ones: see {@link ModuleActivation}.
     */
    private final class EvalActivation extends Activation {
        private final Set<String> blockedAnnexBFunctionNames;
        private final String code;
        private CompiledCode compiledCode;
        private StackFrame directEvalCallerFrame;
        private final JSEvalEnvironment environment;
        private EvalCode evalCode;
        private JSValue evalNewTarget;
        private JSValue evalThisArg;
        private final String filename;
        private JSBytecodeFunction function;
        private Set<String> globalEvalFunctionNames;
        private Set<String> globalScriptFunctionNames;
        private final boolean isDirectEval;
        private final EvalCode.Kind kind;
        private final boolean skipGlobalDeclarationTracking;
        private final Set<String> variableObjectFunctionNames;

        private EvalActivation(EvalCode evalCode, JSEvalEnvironment environment, Set<String> blockedAnnexBFunctionNames,
                Set<String> variableObjectFunctionNames) {
            this.blockedAnnexBFunctionNames = blockedAnnexBFunctionNames;
            this.variableObjectFunctionNames = variableObjectFunctionNames;
            this.environment = environment;
            this.evalCode = evalCode;
            code = evalCode.getSource();
            filename = evalCode.getFilename();
            kind = evalCode.getKind();
            isDirectEval = true;
            skipGlobalDeclarationTracking = false;
        }

        private EvalActivation(String code, String filename, EvalCode.Kind kind,
                boolean skipGlobalDeclarationTracking) {
            blockedAnnexBFunctionNames = Set.of();
            variableObjectFunctionNames = Set.of();
            environment = null;
            this.code = code;
            this.filename = filename;
            this.kind = kind;
            isDirectEval = kind == EvalCode.Kind.DIRECT_EVAL || kind == EvalCode.Kind.INDIRECT_EVAL;
            this.skipGlobalDeclarationTracking = skipGlobalDeclarationTracking;
        }

        /**
         * Whether this is sloppy eval code whose vars are global variables: that of an indirect eval, of a direct eval
         * whose caller's vars are global too, or of a ShadowRealm.
         */
        private boolean declaresEvalGlobals() {
            return (isDirectEval || kind == EvalCode.Kind.LOCAL_SCRIPT) && !evalCode.isStrict()
                    && (directEvalCallerFrame == null
                            || directEvalCallerFrame.getVariableEnvironmentFrame().isProgram());
        }

        /** Run the compiled body on the virtual machine. */
        private JSValue executeBody() {
            try {
                return context.getVirtualMachine().execute(function, evalThisArg, JSValue.NO_ARGS, evalNewTarget);
            } finally {
                context.setGlobalFunctionBindingInitializations(null, false);
            }
        }

        /**
         * EvalDeclarationInstantiation for sloppy eval code whose vars are global variables, ES2024 19.2.1.3.
         * <p>
         * Every check runs before any binding is created or any code does: a function declaration targeting a
         * non-configurable global property that is not both writable and enumerable is a {@code TypeError} raised in
         * front of the eval, not part-way through it. Following QuickJS's {@code js_closure2} first pass with
         * {@code JS_CheckDefineGlobalVar}.
         */
        private void instantiateEvalGlobalDeclarations() {
            if (!declaresEvalGlobals()) {
                return;
            }
            Program.GlobalDeclarations declarations = compiledCode.getDeclarations();
            for (String name : declarations.varDeclarations()) {
                if (globalLexicalScope.hasLexicalDeclaration(name) && !blockedAnnexBFunctionNames.contains(name)) {
                    throw new JSException(
                            context.throwError("SyntaxError", "Identifier '" + name + "' has already been declared"));
                }
            }
            JSObject global = context.getGlobalObject();
            Set<String> functionNames = declarations.functionDeclarations();
            for (String functionName : functionNames) {
                GlobalFunctionBindings.checkFunction(global, functionName);
            }
            GlobalFunctionBindings.checkEvalVariables(global, declarations.varDeclarations(), functionNames);
            for (String name : declarations.varDeclarations()) {
                if (functionNames.contains(name)) {
                    GlobalFunctionBindings.prepareEvalFunction(global, name);
                } else if (!blockedAnnexBFunctionNames.contains(name)) {
                    GlobalFunctionBindings.createEvalVar(global, name);
                }
            }
            globalEvalFunctionNames = functionNames;
            if (!variableObjectFunctionNames.isEmpty()) {
                // The code saw a catch parameter under these names; GlobalEval binds the functions once it has run.
                globalEvalFunctionNames = new HashSet<>(functionNames);
                globalEvalFunctionNames.removeAll(variableObjectFunctionNames);
            }
        }

        /**
         * GlobalDeclarationInstantiation for a top-level script, ES2024 16.1.7.
         * <p>
         * Every redeclaration conflict is decided before anything runs — against the names previous scripts declared as
         * well as against the global object's own properties — and the {@code var} bindings are created as
         * non-configurable properties, so they exist from the first statement onwards.
         */
        private void instantiateScriptGlobalDeclarations() {
            if (isDirectEval || skipGlobalDeclarationTracking) {
                return;
            }
            // Top-level script: check GlobalDeclarationInstantiation per ES2024 16.1.7
            // Collect new declarations from this script
            Program.GlobalDeclarations globalDeclarations = compiledCode.getDeclarations();
            Set<String> newConstDeclarations = globalDeclarations.constDeclarations();
            Set<String> newVarDeclarations = globalDeclarations.varDeclarations();
            Set<String> newLexicalDeclarations = globalDeclarations.lexicalDeclarations();
            globalScriptFunctionNames = globalDeclarations.functionDeclarations();

            // Check: let/const names must not collide with existing lex declarations
            // or restricted global properties (non-configurable or script-level var)
            for (String name : newLexicalDeclarations) {
                if (globalLexicalScope.hasLexicalDeclaration(name)) {
                    throw new JSSyntaxErrorException("Identifier '" + name + "' has already been declared");
                }
                // Check for non-configurable property on global object
                JSPropertyKey key = JSPropertyKey.fromString(name);
                JSPropertyDescriptor descriptor = context.getGlobalObject().getOwnPropertyDescriptor(key);
                if (descriptor != null && !descriptor.isConfigurable()) {
                    throw new JSSyntaxErrorException("Identifier '" + name + "' has already been declared");
                }
                // Check against script-level var declarations (these should be
                // non-configurable per spec, tracked separately)
                if (globalLexicalScope.hasVarDeclaration(name)) {
                    throw new JSSyntaxErrorException("Identifier '" + name + "' has already been declared");
                }
            }

            // Check: var/function names must not collide with existing lex declarations
            for (String name : newVarDeclarations) {
                if (globalLexicalScope.hasLexicalDeclaration(name)) {
                    throw new JSSyntaxErrorException("Identifier '" + name + "' has already been declared");
                }
            }

            // Check CreateGlobalFunctionBinding preconditions before execution.
            for (String functionName : globalScriptFunctionNames) {
                GlobalFunctionBindings.checkFunction(context.getGlobalObject(), functionName);
            }

            // Register new declarations for future collision checks
            globalLexicalScope.declareScriptGlobals(newConstDeclarations, newLexicalDeclarations, newVarDeclarations);

            // CreateGlobalVarDeclaration: define var bindings as non-configurable
            // properties on the global object (per ES2024 9.1.1.4.17 / QuickJS
            // js_closure_define_global_var with is_direct_or_indirect_eval=FALSE).
            // This must happen BEFORE execution so bindings exist at script start.
            // The function bindings are created here too, as undefined until the script defines them, so the global
            // object's properties come in declaration order.
            for (String name : newVarDeclarations) {
                GlobalFunctionBindings.checkVar(context.getGlobalObject(), name);
                JSPropertyKey key = JSPropertyKey.fromString(name);
                JSPropertyDescriptor existing = context.getGlobalObject().getOwnPropertyDescriptor(key);
                if (existing == null) {
                    // Property doesn't exist: create {writable, enumerable, NOT configurable}
                    context.getGlobalObject().defineProperty(key, JSUndefined.INSTANCE,
                            JSPropertyDescriptor.DataState.EnumerableWritable);
                }
            }
        }

        /**
         * Lexer → Parser → Compiler: turn the source into a bytecode function, or take the one the realm still has.
         */
        private void parseAndCompile() {
            compiledCode = evalCode.compile(blockedAnnexBFunctionNames, variableObjectFunctionNames);
            function = evalCode.createFunction(compiledCode);
            function.setDirectEvalCaller(directEvalCallerFrame);
        }

        /**
         * Resolve the {@code this} binding, {@code new.target} and the captured references the body runs with.
         * <p>
         * ES2024 PerformEval: a direct eval sees its caller's {@code this}, and — where the caller allows it — its
         * {@code new.target}, its home object, and the shared {@code this} binding a derived constructor's
         * {@code super()} initialises.
         */
        private void prepareExecutionEnvironment() {
            // For direct eval, inherit the caller's 'this' binding per ES2024 PerformEval.
            // In strict mode functions called without receiver, 'this' is undefined, and
            // eval('this') must see that same undefined value, not the global object.
            evalThisArg = context.getGlobalObject();
            evalNewTarget = JSUndefined.INSTANCE;
            if (isDirectEval && directEvalCallerFrame != null) {
                evalThisArg = directEvalCallerFrame.getThisArg();
                if (evalCode.isNewTargetAllowed()) {
                    evalNewTarget = directEvalCallerFrame.getNewTarget();
                }
                if (evalCode.isSuperPropertyAllowed()) {
                    function.setHomeObject(directEvalCallerFrame.getFunction().getHomeObject());
                }
                if (evalCode.isSuperCallAllowed()) {
                    function.setEvalSuperCallAllowed(true);
                    // Set up new.target for super() calls: inherit from caller
                    // (including arrows that capture new.target from the constructor)
                    JSFunction callerFunction = directEvalCallerFrame.getFunction();
                    if (JSTypeChecking.isUndefinedOrMissing(evalNewTarget)) {
                        if (callerFunction instanceof JSBytecodeFunction bytecodeCaller && bytecodeCaller.isArrow()) {
                            JSValue capturedNewTarget = bytecodeCaller.getCapturedNewTarget();
                            if (capturedNewTarget != null) {
                                evalNewTarget = capturedNewTarget;
                            }
                        }
                        if (JSTypeChecking.isUndefinedOrMissing(evalNewTarget)) {
                            evalNewTarget = directEvalCallerFrame.getNewTarget();
                        }
                    }
                    // Set capturedNewTarget so arrows created inside eval can inherit it via FCLOSURE
                    function.setCapturedNewTarget(evalNewTarget);
                    // Set capturedActiveFunction so SPECIAL_OBJECT 2 returns the constructor
                    if (callerFunction instanceof JSBytecodeFunction bytecodeCaller) {
                        if (bytecodeCaller.isArrow()) {
                            JSFunction activeFunction = bytecodeCaller.getCapturedActiveFunction();
                            if (activeFunction != null) {
                                function.setCapturedActiveFunction(activeFunction);
                            }
                        } else if (bytecodeCaller.isEvalSuperCallAllowed()
                                && bytecodeCaller.getCapturedActiveFunction() != null) {
                            function.setCapturedActiveFunction(bytecodeCaller.getCapturedActiveFunction());
                        } else {
                            function.setCapturedActiveFunction(callerFunction);
                        }
                    }
                    // Set capturedDerivedThisRef so INIT_CTOR can find the shared this binding
                    VarRef callerDerivedThisRef = directEvalCallerFrame.getDerivedThisRef();
                    if (callerDerivedThisRef != null) {
                        function.setCapturedDerivedThisRef(callerDerivedThisRef);
                    }
                }
                if (evalCode.isNewTargetAllowed()) {
                    function.setNewTargetAllowed(true);
                }
            }
        }

        /**
         * Give the compiled body its prototype chain and its {@code import.meta} file name.
         */
        private void prepareFunction() {
            // Initialize the function's prototype chain so it inherits from Function.prototype
            function.initializePrototypeChain(context);
            function.setImportMetaFilename(filename);
            if (isDirectEval) {
                // Script-called eval, direct or indirect: its frames read as V8's
                // `eval (eval at caller (file:line:col), <anonymous>:line:col)`.
                function.setEvalOrigin(context.describeEvalOrigin());
                function.setEvalEnvironment(environment);
            }
        }

        /**
         * Announce which global function bindings the body is about to initialise.
         * <p>
         * The VM's function-declaration handler consumes these as it defines each one, which is how
         * CreateGlobalFunctionBinding's attributes reach a binding created from bytecode.
         */
        private void prepareGlobalFunctionBindingInitializations() {
            Set<String> globalFunctionBindingInitializations = null;
            boolean globalFunctionBindingsConfigurable = false;
            if (!isDirectEval && globalScriptFunctionNames != null) {
                globalFunctionBindingInitializations = new HashSet<>(globalScriptFunctionNames);
            }
            if (globalEvalFunctionNames != null) {
                globalFunctionBindingInitializations = new HashSet<>(globalEvalFunctionNames);
                globalFunctionBindingsConfigurable = true;
            }
            context.setGlobalFunctionBindingInitializations(globalFunctionBindingInitializations,
                    globalFunctionBindingsConfigurable);
        }

        @Override
        JSValue run() {
            if (evalCode == null) {
                evalCode = new EvalCode(context, code, filename, kind, false);
            }
            // Only syntactic direct eval should inherit caller frame semantics.
            directEvalCallerFrame = evalCode.getCallerFrame();

            parseAndCompile();
            instantiateScriptGlobalDeclarations();
            instantiateEvalGlobalDeclarations();
            prepareFunction();
            prepareGlobalFunctionBindingInitializations();
            prepareExecutionEnvironment();

            JSValue result = executeBody();

            // Check if there's a pending exception
            if (context.hasPendingException()) {
                evalError = context.getPendingException();
                return null;
            }

            processMicrotasks();
            return result != null ? result : JSUndefined.INSTANCE;
        }
    }

    /** The evaluation of a module that the host has the source of, which {@link ModuleLoader} does. */
    private final class ModuleActivation extends Activation {
        private final String code;
        private final String filename;

        private ModuleActivation(String code, String filename) {
            this.code = code;
            this.filename = filename;
        }

        @Override
        JSValue run() {
            return context.moduleLoader().evaluate(code, filename, EvalRunner.this::processMicrotasks);
        }
    }
}
