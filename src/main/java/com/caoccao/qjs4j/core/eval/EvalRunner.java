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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.compilation.ast.Program;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSStackFrame;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSTypeChecking;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.global.GlobalFunctionBindings;
import com.caoccao.qjs4j.core.global.GlobalLexicalScope;
import com.caoccao.qjs4j.core.module.JSDynamicImportModule;
import com.caoccao.qjs4j.core.module.JSModuleEnvironment;
import com.caoccao.qjs4j.core.module.ModuleImportDeclaration;
import com.caoccao.qjs4j.core.module.ModuleSourceTransformer;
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
    private boolean pendingClassFieldEval;
    private int pendingDirectEvalCalls;
    private final ModuleSourceTransformer transformer;

    public EvalRunner(JSContext context, ModuleSourceTransformer transformer, GlobalLexicalScope globalLexicalScope) {
        this.globalLexicalScope = globalLexicalScope;
        this.context = context;
        this.transformer = transformer;
        this.pendingClassFieldEval = false;
        this.pendingDirectEvalCalls = 0;
    }

    public boolean consumeScheduledClassFieldEvalCall() {
        boolean result = pendingClassFieldEval;
        pendingClassFieldEval = false;
        return result;
    }

    public boolean consumeScheduledDirectEvalCall() {
        if (pendingDirectEvalCalls > 0) {
            pendingDirectEvalCalls--;
            return true;
        }
        return false;
    }

    public JSValue eval(String code, String filename, boolean isModule, boolean isDirectEval,
            boolean predeclareProgramLexicalsAsLocals, boolean skipGlobalDeclarationTracking,
            boolean inheritedStrictModeForDirectEval, boolean useDirectEvalCallerFrame) {
        return eval(code, filename, isModule, isDirectEval, predeclareProgramLexicalsAsLocals,
                skipGlobalDeclarationTracking, inheritedStrictModeForDirectEval, useDirectEvalCallerFrame, Set.of(),
                Set.of());
    }

    /**
     * @param blockedAnnexBFunctionNames
     *            for a direct eval, the names of its block-level functions that a binding of the caller's stops from
     *            getting a {@code var} binding
     * @param variableObjectFunctionNames
     *            for a direct eval, the names of its functions whose var bindings a simple catch parameter of the
     *            caller's hides from it, which it puts in its variable object instead
     */
    public JSValue eval(String code, String filename, boolean isModule, boolean isDirectEval,
            boolean predeclareProgramLexicalsAsLocals, boolean skipGlobalDeclarationTracking,
            boolean inheritedStrictModeForDirectEval, boolean useDirectEvalCallerFrame,
            Set<String> blockedAnnexBFunctionNames, Set<String> variableObjectFunctionNames) {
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
        EvalActivation activation = new EvalActivation(code, filename, isModule, isDirectEval,
                predeclareProgramLexicalsAsLocals, skipGlobalDeclarationTracking, inheritedStrictModeForDirectEval,
                useDirectEvalCallerFrame, blockedAnnexBFunctionNames, variableObjectFunctionNames);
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
            activation.evalError = context.throwRangeError("Maximum call stack size exceeded");
            return null;
        } finally {
            evaluationDepth--;
            activation.release();
        }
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
     * Process all module imports in source order, handling side-effect, namespace, and binding imports together. This
     * ensures deferred modules' async dependencies are pre-evaluated in the correct position relative to other imports.
     */
    JSModuleEnvironment evaluateModuleImportsInOrder(String code, String filename) {
        List<ModuleImportDeclaration> imports = ModuleImportDeclaration.scan(transformer, code);
        JSModuleEnvironment environment = new JSModuleEnvironment(context);
        boolean previouslySuppressed = context.isSuppressingEvalMicrotasks();
        context.setSuppressingEvalMicrotasks(true);
        try {
            for (ModuleImportDeclaration declaration : imports) {
                declaration.load(context, transformer, environment.imports(), filename);
            }
        } finally {
            context.setSuppressingEvalMicrotasks(previouslySuppressed);
        }
        for (ModuleImportDeclaration declaration : imports) {
            declaration.validateBindings(context, filename);
        }
        // Settle top-level await before inspecting the loaded modules' evaluation errors.
        if (evaluationDepth == 1 && context.getVirtualMachine().getCurrentFrame() == null
                && !context.isSuppressingEvalMicrotasks()) {
            context.processMicrotasks();
        }
        for (ModuleImportDeclaration declaration : imports) {
            declaration.propagateEvaluationError(context, filename);
        }
        return environment;
    }

    /** Generated locals remain addressable by bytecode slots but are absent from eval's name environment. */
    private void hideGeneratedBindings(JSBytecodeFunction function, String prefix) {
        String[] locals = function.getBytecode().getLocalVarNames();
        if (locals != null) {
            for (int index = 0; index < locals.length; index++) {
                if (locals[index] != null && locals[index].startsWith(prefix)) {
                    locals[index] = "#" + locals[index];
                }
            }
        }
        String[] captures = function.getCapturedVarNames();
        if (captures != null) {
            for (int index = 0; index < captures.length; index++) {
                if (captures[index] != null && captures[index].startsWith(prefix)) {
                    captures[index] = "#" + captures[index];
                }
            }
            function.setCapturedVarNames(captures);
        }
        for (JSValue constant : function.getBytecode().getConstants()) {
            if (constant instanceof JSBytecodeFunction nested) {
                hideGeneratedBindings(nested, prefix);
            }
        }
    }

    public void scheduleClassFieldEvalCall() {
        pendingClassFieldEval = true;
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

    /**
     * One run of the eval pipeline, from source text to completion value.
     * <p>
     * A class rather than one long method because the pipeline is a sequence of phases that share a great deal of
     * state: the source (which module normalisation rewrites), the compiler and its flavour flags, the module records
     * registered on the way in and unwound on the way out, and the error that decides what the context is left holding.
     * Each phase below is one of the stages ECMAScript names — early errors, linking, GlobalDeclarationInstantiation /
     * EvalDeclarationInstantiation, evaluation — in the order they must happen.
     * <p>
     * An activation is used once. It is created after the stack frame is pushed and released in {@code eval}'s
     * {@code finally}, so every record it registered is unwound whether the body completed, threw, or left a pending
     * exception behind.
     */
    private final class EvalActivation {
        private boolean allowNewTargetInEval;
        private boolean allowSuperCallInEval;
        private boolean allowSuperPropertyInEval;
        private final Set<String> blockedAnnexBFunctionNames;
        private String code;
        private Compiler compiler;
        private Compiler.CompileResult compileResult;
        private StackFrame directEvalCallerFrame;
        private JSDynamicImportModule dynamicImportEvalModuleRecord;
        private JSValue evalError;
        private JSValue evalNewTarget;
        private JSValue evalThisArg;
        private boolean evaluatingRawDynamicImportModule;
        private final String filename;
        private JSBytecodeFunction func;
        private Set<String> globalEvalFunctionNames;
        private Set<String> globalScriptFunctionNames;
        private final boolean inheritedStrictModeForDirectEval;
        private final boolean isDirectEval;
        private final boolean isModule;
        /**
         * The completion of a module body with a top-level await, which runs as an async activation; null for any other
         * code.
         */
        private JSPromise moduleBodyPromise;
        private JSModuleEnvironment moduleEnvironment;
        private final boolean predeclareProgramLexicalsAsLocals;
        private boolean removeSelfModuleRecordAfterEval;
        private JSDynamicImportModule.Status selfModulePreviousStatus;
        private JSDynamicImportModule selfModuleRecord;
        private boolean shouldEvaluateRawModuleThroughTransformedSource;
        private boolean shouldEvaluateRawTopLevelAwaitModule;
        private boolean skipEvaluatedDynamicImportModule;
        private final boolean skipGlobalDeclarationTracking;
        private final boolean useDirectEvalCallerFrame;
        private final Set<String> variableObjectFunctionNames;

        private EvalActivation(String code, String filename, boolean isModule, boolean isDirectEval,
                boolean predeclareProgramLexicalsAsLocals, boolean skipGlobalDeclarationTracking,
                boolean inheritedStrictModeForDirectEval, boolean useDirectEvalCallerFrame,
                Set<String> blockedAnnexBFunctionNames, Set<String> variableObjectFunctionNames) {
            this.blockedAnnexBFunctionNames = blockedAnnexBFunctionNames;
            this.variableObjectFunctionNames = variableObjectFunctionNames;
            this.code = code;
            this.filename = filename;
            this.isModule = isModule;
            this.isDirectEval = isDirectEval;
            this.predeclareProgramLexicalsAsLocals = predeclareProgramLexicalsAsLocals;
            this.skipGlobalDeclarationTracking = skipGlobalDeclarationTracking;
            this.inheritedStrictModeForDirectEval = inheritedStrictModeForDirectEval;
            this.useDirectEvalCallerFrame = useDirectEvalCallerFrame;
        }

        /**
         * Build the compiler and resolve which flavour of eval this is.
         * <p>
         * Direct eval inherits a great deal from the frame that called it — strictness, {@code new.target}, the home
         * object {@code super.x} resolves against, whether {@code super()} is allowed, and the private names in scope —
         * and all of it is decided here, from the caller's frame, before a single token is read.
         */
        private void createCompiler() {
            compiler = new Compiler(code, filename).setContext(context);
            // Per QuickJS, eval code has is_eval=true which prevents top-level return.
            // Only syntactic direct eval should inherit caller frame semantics.
            directEvalCallerFrame = isDirectEval && useDirectEvalCallerFrame
                    ? context.getVirtualMachine().getCurrentFrame()
                    : null;
            Map<String, JSSymbol> evalPrivateSymbols = Map.of();
            boolean isClassFieldEval = consumeScheduledClassFieldEvalCall();
            if (isDirectEval) {
                compiler.setEval(true);
                if (directEvalCallerFrame != null
                        && directEvalCallerFrame.getFunction() instanceof JSBytecodeFunction callerBytecodeFunction) {
                    allowNewTargetInEval = callerBytecodeFunction.isNewTargetAllowed();
                    // Arrow functions inherit super binding from their enclosing method.
                    // Following QuickJS: eval inherits super_allowed from the calling function
                    // regardless of whether it is an arrow function or not.
                    allowSuperPropertyInEval = callerBytecodeFunction.getHomeObject() != null;
                    evalPrivateSymbols = collectEvalPrivateSymbols(callerBytecodeFunction);
                    // Per QuickJS: direct eval inherits super_call_allowed from the calling function.
                    // This is true for derived constructors, arrows inside derived constructors,
                    // and nested eval that already has super call allowed.
                    if (callerBytecodeFunction.isDerivedConstructor()) {
                        allowSuperCallInEval = true;
                    } else if (callerBytecodeFunction.isArrow() && directEvalCallerFrame.getDerivedThisRef() != null) {
                        allowSuperCallInEval = true;
                    } else if (callerBytecodeFunction.isEvalSuperCallAllowed()) {
                        allowSuperCallInEval = true;
                    }
                }
                // ES2024: class field initializer eval forbids arguments, new.target resolves to undefined
                // Per spec 16.1.7, eval in class field initializer applies "outside constructor" rules,
                // so super() is a SyntaxError there.
                if (isClassFieldEval) {
                    compiler.setClassFieldEval(true);
                    allowSuperCallInEval = false;
                }
                compiler.setEvalContextFlags(allowSuperPropertyInEval, allowNewTargetInEval, allowSuperCallInEval);
                compiler.setEvalPrivateSymbols(evalPrivateSymbols);
                compiler.setBlockedAnnexBFunctionNames(blockedAnnexBFunctionNames);
                compiler.setVariableObjectFunctionNames(variableObjectFunctionNames);
                // Direct eval creates a fresh lexical environment whose bindings do not leak.
                compiler.setPredeclareProgramLexicalsAsLocals(true);
                if (directEvalCallerFrame != null && (context.isStrictMode() || inheritedStrictModeForDirectEval)) {
                    compiler.setInheritedStrictMode(true);
                }
            }
            if (predeclareProgramLexicalsAsLocals) {
                compiler.setPredeclareProgramLexicalsAsLocals(true);
            }
        }

        /**
         * Define the global function bindings the body created, now that it has run.
         * <p>
         * CreateGlobalFunctionBinding's second half: the property's attributes depend on whether it already existed and
         * on whether this was a script (non-configurable) or a global direct eval (configurable).
         */
        private void defineGlobalFunctionBindingsAfterExecution() {
            if (!isModule && isDirectEval && directEvalCallerFrame != null && directEvalCallerFrame.getCaller() == null
                    && globalEvalFunctionNames != null) {
                GlobalFunctionBindings.finish(context.getGlobalObject(), globalEvalFunctionNames, true);
            }
            if (!isModule && !isDirectEval && globalScriptFunctionNames != null) {
                GlobalFunctionBindings.finish(context.getGlobalObject(), globalScriptFunctionNames, false);
            }
        }

        /**
         * Evaluate a tracked module through its own record rather than as plain source.
         * <p>
         * A module with exports, or one whose imports have to be pulled in first, runs from the transformed source held
         * on its record; the record then carries whether it finished, is still awaiting, or failed.
         *
         * @return the completion value, or null when the module's evaluation failed
         */
        private JSValue evaluateThroughModuleRecord() {
            JSValue evalResult = context.moduleLoader().evaluateDynamicImportModule(dynamicImportEvalModuleRecord);
            if (dynamicImportEvalModuleRecord.hasTLA() && evalResult instanceof JSPromise asyncPromise) {
                context.moduleLoader().awaitModuleEvaluation(dynamicImportEvalModuleRecord, asyncPromise);
            } else {
                if (dynamicImportEvalModuleRecord.hasExportSyntax()) {
                    context.moduleLinker().resolveDynamicImportReExports(dynamicImportEvalModuleRecord,
                            new HashSet<>());
                    dynamicImportEvalModuleRecord.namespace().finalizeNamespace();
                }
                dynamicImportEvalModuleRecord.setStatus(JSDynamicImportModule.Status.EVALUATED);
            }
            if (evaluationDepth == 1 && context.getVirtualMachine().getCurrentFrame() == null
                    && !context.isSuppressingEvalMicrotasks()) {
                context.processMicrotasks();
            }
            if (dynamicImportEvalModuleRecord.status() == JSDynamicImportModule.Status.EVALUATED_ERROR) {
                evalError = dynamicImportEvalModuleRecord.evaluationError();
                return null;
            }
            return JSUndefined.INSTANCE;
        }

        /**
         * Run the compiled body on the virtual machine.
         * <p>
         * The module-body counters move here, and only here: crossing this line is the observable boundary between a
         * graph that failed to link and one that linked and then threw. See
         * {@link JSContext#getModuleBodyEvaluationCount()}.
         *
         * @return the body's completion value, or null when it left a pending exception
         */
        private JSValue executeBody() {
            JSValue result;
            boolean evaluatingModuleBody = isModule && !isDirectEval;
            if (evaluatingModuleBody) {
                // Everything a module needs linked is linked by now — imports were resolved and
                // the modules behind them were pulled in above. Crossing this line is the
                // observable boundary between the two phases a negative module test distinguishes.
                context.recordModuleBodyEvaluation();
            }
            try {
                if (evaluatingModuleBody && compileResult.ast().containsAwait()) {
                    // A top-level await suspends the body until what it awaits settles, which can be after this eval
                    // returns: a timer's promise settles only when the host runs the timer.
                    moduleBodyPromise = func.callAsyncBody(context, evalThisArg);
                    return moduleBodyPromise;
                }
                result = context.getVirtualMachine().execute(func, evalThisArg, JSValue.NO_ARGS, evalNewTarget);
                if (evaluatingModuleBody && result == null) {
                    // A pending exception rather than a thrown one, but the body still did not
                    // finish.
                    context.recordFailedModuleBodyEvaluation();
                }
            } catch (RuntimeException | Error moduleBodyFailure) {
                if (evaluatingModuleBody) {
                    context.recordFailedModuleBodyEvaluation();
                }
                throw moduleBodyFailure;
            } finally {
                context.setGlobalFunctionBindingInitializations(null, false);
            }
            return result;
        }

        /**
         * Mark a tracked module as evaluated once its body has run to completion.
         */
        private void finalizeDynamicImportModuleRecord() {
            if (evaluatingRawDynamicImportModule
                    && dynamicImportEvalModuleRecord.status() == JSDynamicImportModule.Status.LOADING) {
                dynamicImportEvalModuleRecord.namespace().finalizeNamespace();
                dynamicImportEvalModuleRecord.setStatus(JSDynamicImportModule.Status.EVALUATED);
            }
        }

        /**
         * EvalDeclarationInstantiation's CanDeclareGlobalFunction / CanDeclareGlobalVar checks, ES2024 19.2.1.3 step 8.
         * <p>
         * Every check runs before any code does: a function declaration targeting a non-configurable global property
         * that is not both writable and enumerable is a {@code TypeError} raised in front of the eval, not part-way
         * through it. Following QuickJS's {@code js_closure2} first pass with {@code JS_CheckDefineGlobalVar}.
         */
        private void instantiateEvalGlobalDeclarations() {
            if (isModule || !isDirectEval) {
                return;
            }
            Program.GlobalDeclarations globalDeclarations = compileResult.ast().getGlobalDeclarations();
            Set<String> evalVarDeclarations = globalDeclarations.varDeclarations();
            globalEvalFunctionNames = globalDeclarations.functionDeclarations();
            if (!variableObjectFunctionNames.isEmpty()) {
                // The code saw a catch parameter under these names; GlobalEval binds the functions once it has run.
                globalEvalFunctionNames = new HashSet<>(globalEvalFunctionNames);
                globalEvalFunctionNames.removeAll(variableObjectFunctionNames);
            }
            JSObject global = context.getGlobalObject();
            boolean topLevel = directEvalCallerFrame != null && directEvalCallerFrame.getCaller() == null;
            for (String functionName : globalEvalFunctionNames) {
                JSPropertyDescriptor existing = GlobalFunctionBindings.checkFunction(global, functionName);
                if (topLevel) {
                    GlobalFunctionBindings.prepareEvalFunction(global, functionName, existing);
                }
            }
            if (topLevel) {
                GlobalFunctionBindings.checkEvalVars(global, evalVarDeclarations, globalEvalFunctionNames);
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
            if (isModule || isDirectEval || skipGlobalDeclarationTracking) {
                return;
            }
            // Top-level script: check GlobalDeclarationInstantiation per ES2024 16.1.7
            func = compileResult.function();

            // Collect new declarations from this script
            Program.GlobalDeclarations globalDeclarations = compileResult.ast().getGlobalDeclarations();
            Set<String> newConstDecls = globalDeclarations.constDeclarations();
            Set<String> newVarDecls = globalDeclarations.varDeclarations();
            Set<String> newLexDecls = globalDeclarations.lexicalDeclarations();
            globalScriptFunctionNames = globalDeclarations.functionDeclarations();

            // Check: let/const names must not collide with existing lex declarations
            // or restricted global properties (non-configurable or script-level var)
            for (String name : newLexDecls) {
                if (globalLexicalScope.hasLexDeclaration(name)) {
                    throw new JSSyntaxErrorException("Identifier '" + name + "' has already been declared");
                }
                // Check for non-configurable property on global object
                JSPropertyKey key = JSPropertyKey.fromString(name);
                JSPropertyDescriptor desc = context.getGlobalObject().getOwnPropertyDescriptor(key);
                if (desc != null && !desc.isConfigurable()) {
                    throw new JSSyntaxErrorException("Identifier '" + name + "' has already been declared");
                }
                // Check against script-level var declarations (these should be
                // non-configurable per spec, tracked separately)
                if (globalLexicalScope.hasVarDeclaration(name)) {
                    throw new JSSyntaxErrorException("Identifier '" + name + "' has already been declared");
                }
            }

            // Check: var/function names must not collide with existing lex declarations
            for (String name : newVarDecls) {
                if (globalLexicalScope.hasLexDeclaration(name)) {
                    throw new JSSyntaxErrorException("Identifier '" + name + "' has already been declared");
                }
            }

            // Check CreateGlobalFunctionBinding preconditions before execution.
            for (String functionName : globalScriptFunctionNames) {
                GlobalFunctionBindings.checkFunction(context.getGlobalObject(), functionName);
            }

            // Register new declarations for future collision checks
            globalLexicalScope.declareScriptGlobals(newConstDecls, newLexDecls, newVarDecls);

            // CreateGlobalVarDeclaration: define var bindings as non-configurable
            // properties on the global object (per ES2024 9.1.1.4.17 / QuickJS
            // js_closure_define_global_var with is_direct_or_indirect_eval=FALSE).
            // This must happen BEFORE execution so bindings exist at script start.
            // The function bindings are created here too, as undefined until the script defines them, so the global
            // object's properties come in declaration order.
            for (String name : newVarDecls) {
                JSPropertyKey key = JSPropertyKey.fromString(name);
                JSPropertyDescriptor existing = context.getGlobalObject().getOwnPropertyDescriptor(key);
                if (existing == null && !context.getGlobalObject().isExtensible()) {
                    throw new JSException(context.throwTypeError("cannot define variable '" + name + "'"));
                }
                if (existing == null) {
                    // Property doesn't exist: create {writable, enumerable, NOT configurable}
                    context.getGlobalObject().defineProperty(key, JSUndefined.INSTANCE,
                            JSPropertyDescriptor.DataState.EnumerableWritable);
                }
            }
        }

        /**
         * Lexer → Parser → Compiler: turn the source into a bytecode function.
         */
        private void parseAndCompile() {
            compileResult = compiler.compile(isModule);
            func = compileResult.function();
            func.setDirectEvalCode(directEvalCallerFrame != null);
            if (directEvalCallerFrame != null) {
                // The caller's bindings the code sees, which the functions it creates keep seeing after it returns.
                func.getTemplate().setCreationScope(((JSBytecodeFunction) directEvalCallerFrame.getFunction())
                        .getBytecode().getMetadata().getDirectEvalScope(directEvalCallerFrame.getProgramCounter()));
            }
        }

        /**
         * Resolve the {@code this} binding, {@code new.target} and the captured references the body runs with.
         * <p>
         * ES2024 PerformEval: a direct eval sees its caller's {@code this}, and — where the caller allows it — its
         * {@code new.target}, its home object, and the shared {@code this} binding a derived constructor's
         * {@code super()} initialises. A module's top-level {@code this} is {@code undefined} (16.2.1.6.4).
         */
        private void prepareExecutionEnvironment() {
            // For direct eval, inherit the caller's 'this' binding per ES2024 PerformEval.
            // In strict mode functions called without receiver, 'this' is undefined, and
            // eval('this') must see that same undefined value, not the global object.
            // ES2024 16.2.1.6.4: Module top-level 'this' is undefined.
            if (directEvalCallerFrame != null) {
                StackFrame caller = directEvalCallerFrame;
                if (caller != null && caller.getFunction().getModuleEnvironment() != null) {
                    func.setModuleEnvironment(caller.getFunction().getModuleEnvironment().forDirectEval());
                }
            }
            evalThisArg = isModule && !isDirectEval ? JSUndefined.INSTANCE : context.getGlobalObject();
            evalNewTarget = JSUndefined.INSTANCE;
            if (isDirectEval && directEvalCallerFrame != null) {
                evalThisArg = directEvalCallerFrame.getThisArg();
                if (allowNewTargetInEval) {
                    evalNewTarget = directEvalCallerFrame.getNewTarget();
                }
                if (allowSuperPropertyInEval) {
                    func.setHomeObject(directEvalCallerFrame.getFunction().getHomeObject());
                }
                if (allowSuperCallInEval) {
                    func.setEvalSuperCallAllowed(true);
                    // Set up new.target for super() calls: inherit from caller
                    // (including arrows that capture new.target from the constructor)
                    JSFunction callerFunction = directEvalCallerFrame.getFunction();
                    if (callerFunction.getModuleEnvironment() != null) {
                        func.setModuleEnvironment(callerFunction.getModuleEnvironment().forDirectEval());
                    }
                    if (JSTypeChecking.isUndefinedOrMissing(evalNewTarget)) {
                        if (callerFunction instanceof JSBytecodeFunction callerBf && callerBf.isArrow()) {
                            JSValue capturedNewTarget = callerBf.getCapturedNewTarget();
                            if (capturedNewTarget != null) {
                                evalNewTarget = capturedNewTarget;
                            }
                        }
                        if (JSTypeChecking.isUndefinedOrMissing(evalNewTarget)) {
                            evalNewTarget = directEvalCallerFrame.getNewTarget();
                        }
                    }
                    // Set capturedNewTarget so arrows created inside eval can inherit it via FCLOSURE
                    func.setCapturedNewTarget(evalNewTarget);
                    // Set capturedActiveFunction so SPECIAL_OBJECT 2 returns the constructor
                    if (callerFunction instanceof JSBytecodeFunction callerBf) {
                        if (callerBf.isArrow()) {
                            JSFunction activeFunction = callerBf.getCapturedActiveFunction();
                            if (activeFunction != null) {
                                func.setCapturedActiveFunction(activeFunction);
                            }
                        } else if (callerBf.isEvalSuperCallAllowed() && callerBf.getCapturedActiveFunction() != null) {
                            func.setCapturedActiveFunction(callerBf.getCapturedActiveFunction());
                        } else {
                            func.setCapturedActiveFunction(callerFunction);
                        }
                    }
                    // Set capturedDerivedThisRef so INIT_CTOR can find the shared this binding
                    VarRef callerDerivedThisRef = directEvalCallerFrame.getDerivedThisRef();
                    if (callerDerivedThisRef != null) {
                        func.setCapturedDerivedThisRef(callerDerivedThisRef);
                    }
                }
                if (allowNewTargetInEval) {
                    func.setNewTargetAllowed(true);
                }
            }
        }

        /**
         * Give the compiled body its prototype chain and its {@code import.meta} file name.
         */
        private void prepareFunction() {
            // Initialize the function's prototype chain so it inherits from Function.prototype
            func.initializePrototypeChain(context);
            func.setImportMetaFilename(filename);
            if (isDirectEval) {
                // Script-called eval, direct or indirect: its frames read as V8's
                // `eval (eval at caller (file:line:col), <anonymous>:line:col)`.
                func.setEvalOrigin(context.describeEvalOrigin());
                func.setEvalEnvironment(context.takePendingDirectEvalEnvironment());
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
            if (!isModule && !isDirectEval && globalScriptFunctionNames != null) {
                globalFunctionBindingInitializations = new HashSet<>(globalScriptFunctionNames);
            }
            if (!isModule && isDirectEval && directEvalCallerFrame != null && directEvalCallerFrame.getCaller() == null
                    && globalEvalFunctionNames != null) {
                if (globalFunctionBindingInitializations == null) {
                    globalFunctionBindingInitializations = new HashSet<>();
                }
                globalFunctionBindingInitializations.addAll(globalEvalFunctionNames);
                globalFunctionBindingsConfigurable = true;
            }
            context.setGlobalFunctionBindingInitializations(globalFunctionBindingInitializations,
                    globalFunctionBindingsConfigurable);
        }

        /**
         * Raise the source's early errors, link the graph it names, and put its declarations on their own lines — in
         * that order, and all before anything is evaluated.
         */
        private void prepareModuleSource() {
            if (!isModule || isDirectEval) {
                return;
            }
            // Every early error the source has is raised here, against the text the caller
            // passed, before a single character of it is rewritten. Downstream the source is
            // split onto more lines and then wrapped in generated module code, and neither
            // keeps the caller's coordinate system: a duplicate `__proto__` at offset 44 of a
            // 60-character module was reported at offset 119, which names no character of the
            // input at all. See requireModuleSourceCompiles.
            transformer.requireModuleSourceCompiles(code);
            // Link before evaluating: a name this graph imports and nothing exports is a
            // failure of the whole graph, and must be raised before any of it runs. See
            // requireModuleGraphLinks. It runs on the source as written, not on the normalised
            // copy below, because a position it reports has to be a position in the text the
            // caller passed — inserting line breaks first would shift them.
            //
            // Not on a module's own transformed source, though: that text is generated, its
            // `export` declarations have already been rewritten away, and linking it would ask
            // the graph what a module with no exports left provides.
            if (!context.moduleLoader().isTransformedModuleSource(code, filename)) {
                context.moduleLinker().requireModuleGraphLinks(code, filename);
            }
            // Put every top-level import/export declaration on its own lines before anything
            // downstream classifies module source by line. The compile above has already
            // accepted the source as written, so the split cannot silently repair it.
            code = transformer.normalizeModuleDeclarationLines(code, false);
        }

        /**
         * Register this module in the cache as EVALUATING, then evaluate its imports.
         * <p>
         * The record goes in before the imports are processed, because that is what lets a module importing itself —
         * {@code import defer * as self from './thisFile.js'} — see the re-entrancy and fail instead of recursing.
         */
        private void registerSelfModuleAndEvaluateImports() {
            if (!isModule || isDirectEval || filename == null || filename.isEmpty() || filename.startsWith("<")) {
                return;
            }
            // Register the current module as EVALUATING in the cache so that
            // self-imports (import defer * as self from './thisFile.js')
            // can detect re-entrancy and throw TypeError instead of recursing.
            // Loader keys are opaque: a virtual key may use forward slashes on Windows, contain "..", or not be a
            // valid filesystem path at all. Reuse its exact cache entry before normalizing a host-supplied filename.
            String moduleKey = filename;
            JSDynamicImportModule existingRecord = context.moduleLoader().cachedModule(moduleKey);
            if (existingRecord == null) {
                moduleKey = context.moduleLoader().normalizeModuleSpecifier(filename);
                existingRecord = context.moduleLoader().cachedModule(moduleKey);
            }
            if (existingRecord != null) {
                // Module already in cache (e.g. from loadJSDynamicImportModule).
                // Mark it as EVALUATING so self-imports detect the re-entrancy.
                selfModulePreviousStatus = existingRecord.status();
                existingRecord.setStatus(JSDynamicImportModule.Status.EVALUATING);
                selfModuleRecord = existingRecord;
            } else {
                selfModuleRecord = new JSDynamicImportModule(moduleKey,
                        context.moduleLoader().createModuleNamespaceObject());
                selfModuleRecord.setStatus(JSDynamicImportModule.Status.EVALUATING);
                selfModuleRecord.setRawSource(code);
                context.moduleLoader().cacheModule(moduleKey, selfModuleRecord);
                removeSelfModuleRecordAfterEval = true;
            }
            context.importBindingInstaller().initializeHoistedFunctionExportBindings(selfModuleRecord);
            moduleEnvironment = evaluateModuleImportsInOrder(code, filename);
            func.setModuleEnvironment(moduleEnvironment);
            if (selfModuleRecord.exportBindingName() != null) {
                moduleEnvironment.putPrivate(selfModuleRecord.exportBindingName(), selfModuleRecord.namespace());
                hideGeneratedBindings(func, transformer.scan(selfModuleRecord.rawSource()).generatedModuleNamePrefix());
            }
        }

        /**
         * Unwind everything this activation registered, and leave the context in a clean state.
         * <p>
         * Runs whether the body completed, threw, or left a pending exception behind: a module record registered for an
         * evaluation that did not finish is evicted and the stack frame is popped. The pending exception is cleared and
         * then re-set from {@code evalError}, so what the context holds afterwards is exactly the error this eval is
         * reporting and nothing a nested one left over.
         */
        private void release() {
            if (evalError != null && dynamicImportEvalModuleRecord != null
                    && dynamicImportEvalModuleRecord.status() == JSDynamicImportModule.Status.LOADING) {
                context.moduleLoader().removeCachedModule(dynamicImportEvalModuleRecord.resolvedSpecifier());
            }
            if (selfModuleRecord != null) {
                if (removeSelfModuleRecordAfterEval) {
                    if (context.moduleLoader().cachedModule(selfModuleRecord.resolvedSpecifier()) == selfModuleRecord
                            && selfModuleRecord.status() == JSDynamicImportModule.Status.EVALUATING) {
                        context.moduleLoader().removeCachedModule(selfModuleRecord.resolvedSpecifier());
                    }
                } else if (selfModuleRecord.status() == JSDynamicImportModule.Status.EVALUATING
                        && selfModulePreviousStatus != null) {
                    selfModuleRecord.setStatus(selfModulePreviousStatus);
                }
            }
            context.popStackFrame();
            // Clear ALL possible dirty state to ensure clean slate for next eval()
            context.clearTransientEvalState();
            context.clearPendingException();
            context.clearErrorStackTrace();
            if (evalError != null) {
                context.setPendingException(evalError);
            }
        }

        /**
         * Run the pipeline.
         *
         * @return the completion value, or null when the eval failed and {@code evalError} says how
         */
        private JSValue run() {
            prepareModuleSource();
            trackDynamicImportModule();
            createCompiler();
            if (skipEvaluatedDynamicImportModule) {
                context.processMicrotasks();
                return JSUndefined.INSTANCE;
            }
            if (evaluatingRawDynamicImportModule && (dynamicImportEvalModuleRecord.hasExportSyntax()
                    || shouldEvaluateRawModuleThroughTransformedSource || shouldEvaluateRawTopLevelAwaitModule)) {
                return evaluateThroughModuleRecord();
            }

            parseAndCompile();
            instantiateScriptGlobalDeclarations();
            instantiateEvalGlobalDeclarations();
            prepareFunction();
            registerSelfModuleAndEvaluateImports();
            prepareGlobalFunctionBindingInitializations();
            prepareExecutionEnvironment();

            JSValue result = executeBody();

            defineGlobalFunctionBindingsAfterExecution();

            // Check if there's a pending exception
            if (context.hasPendingException()) {
                evalError = context.getPendingException();
                return null;
            }

            // Process all pending microtasks before returning
            if (evaluationDepth == 1 && context.getVirtualMachine().getCurrentFrame() == null
                    && !context.isSuppressingEvalMicrotasks()) {
                context.processMicrotasks();
            }

            if (moduleBodyPromise != null) {
                result = settleModuleBody();
                if (result == null) {
                    return null;
                }
            }

            finalizeDynamicImportModuleRecord();

            return result != null ? result : JSUndefined.INSTANCE;
        }

        /**
         * The result of a module body with a top-level await once the jobs have run: its completion value when it has
         * finished, as for a body without one; its error, as {@code evalError}, when it has failed; or, while it is
         * still waiting, such as on a timer, the promise of its completion, which settles as the host runs its timers
         * and jobs.
         *
         * @return the value to return, or null when the body failed
         */
        private JSValue settleModuleBody() {
            switch (moduleBodyPromise.getState()) {
                case FULFILLED -> {
                    return moduleBodyPromise.getResult();
                }
                case REJECTED -> {
                    // The error is this eval's, so the promise does not report it as an unhandled rejection.
                    moduleBodyPromise.markHandled();
                    context.recordFailedModuleBodyEvaluation();
                    evalError = moduleBodyPromise.getResult();
                    return null;
                }
                default -> {
                    return moduleBodyPromise;
                }
            }
        }

        /**
         * Decide whether this source is a module the realm should track a record for, and register or reuse that
         * record.
         * <p>
         * Only a module loaded under a real file name is tracked: a record is what lets a later {@code import} of the
         * same file find it rather than evaluate it a second time, and source handed straight to {@code eval} has no
         * identity to key one on.
         */
        private void trackDynamicImportModule() {
            boolean shouldTrackDynamicImportModule = isModule && !isDirectEval && filename != null
                    && !filename.isEmpty() && !filename.startsWith("<")
                    && (code.contains("import(") || code.contains("import.defer(")
                            || transformer.hasModuleExportSyntax(code) || transformer.hasModuleStaticImportSyntax(code)
                            || transformer.hasModuleTopLevelAwaitSyntax(code));
            if (shouldTrackDynamicImportModule) {
                String resolvedModuleSpecifier;
                try {
                    resolvedModuleSpecifier = context.moduleLoader().resolveDynamicImportSpecifier(filename, null,
                            filename);
                } catch (JSException jsException) {
                    // A filename that does not resolve to a module on disk is normal here — the
                    // source was handed to eval() directly. Clear the pending exception the
                    // matching throwTypeError left on the context: catching the Java exception
                    // alone leaves the context in an exception state, and the next activation
                    // reports that stale error as its own failure.
                    context.clearPendingException();
                    resolvedModuleSpecifier = context.moduleLoader().normalizeModuleSpecifier(filename);
                }
                JSDynamicImportModule existingRecord = context.moduleLoader().cachedModule(resolvedModuleSpecifier);
                boolean executingTransformedModuleSource = existingRecord != null
                        && !Objects.equals(existingRecord.rawSource(), code)
                        && Objects.equals(existingRecord.transformedSource(), code);
                if (!executingTransformedModuleSource) {
                    dynamicImportEvalModuleRecord = existingRecord;
                    if (dynamicImportEvalModuleRecord == null) {
                        dynamicImportEvalModuleRecord = new JSDynamicImportModule(resolvedModuleSpecifier,
                                context.moduleLoader().createModuleNamespaceObject());
                        dynamicImportEvalModuleRecord.setStatus(JSDynamicImportModule.Status.LOADING);
                        dynamicImportEvalModuleRecord.setRawSource(code);
                        // Early errors were already raised above, against the caller's own text
                        // rather than this normalised copy of it.
                        transformer.parseDynamicImportModuleSource(dynamicImportEvalModuleRecord);
                        context.moduleLoader().cacheModule(resolvedModuleSpecifier, dynamicImportEvalModuleRecord);
                    } else if (dynamicImportEvalModuleRecord.status() == JSDynamicImportModule.Status.EVALUATED) {
                        skipEvaluatedDynamicImportModule = true;
                    }
                }
            }
            evaluatingRawDynamicImportModule = dynamicImportEvalModuleRecord != null
                    && Objects.equals(dynamicImportEvalModuleRecord.rawSource(), code);
            shouldEvaluateRawModuleThroughTransformedSource = evaluatingRawDynamicImportModule
                    && !dynamicImportEvalModuleRecord.hasExportSyntax() && !dynamicImportEvalModuleRecord.hasTLA()
                    && transformer.hasModuleStaticImportSyntax(code) && code.contains("import(");
            shouldEvaluateRawTopLevelAwaitModule = evaluatingRawDynamicImportModule
                    && !dynamicImportEvalModuleRecord.hasExportSyntax() && dynamicImportEvalModuleRecord.hasTLA()
                    && !transformer.hasModuleStaticImportSyntax(code);
        }
    }
}
