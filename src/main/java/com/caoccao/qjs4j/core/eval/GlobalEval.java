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

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.compiler.Compiler;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSGlobalObject;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSStackFrame;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.global.GlobalFunctionBindings;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.vm.StackFrame;

import java.util.*;

/** The global eval function, including direct-eval caller scope and cross-realm execution. */
public final class GlobalEval {
    private GlobalEval() {
    }

    /**
     * Whether a var of the eval code would redeclare a lexical binding of one of the frames from the caller to the
     * variable environment's (ES2024 EvalDeclarationInstantiation step 3.d).
     */
    private static boolean conflictsWithVar(List<EvalCallerBindings> varPathBindings, String name) {
        for (EvalCallerBindings bindings : varPathBindings) {
            if (bindings.conflictsWithVar(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Create the global bindings of the vars of a direct eval in a script whose names a simple catch parameter around
     * the call has, which the eval code saw as the catch parameter (Annex B.3.4): CreateGlobalFunctionBinding for those
     * it declared as functions, which it put in its variable object, and CreateGlobalVarBinding for the others. An
     * overlay of an eval still running holds the global property of a name for its own code, so the binding goes
     * beneath it.
     *
     * @param context
     *            the realm
     * @param names
     *            the names of the vars
     * @param variableObject
     *            the eval's variable object, or null when the eval code put nothing in it
     */
    private static void createGlobalCatchParameterVars(JSContext context, Set<String> names, JSObject variableObject) {
        JSObject global = context.getGlobalObject();
        for (String name : names) {
            JSPropertyKey key = JSPropertyKey.fromString(name);
            JSValue function = variableObject != null && variableObject.getOwnPropertyDescriptor(key) != null
                    ? variableObject.get(key)
                    : null;
            if (context.hasEvalOverlayBinding(name)) {
                if (function != null || context.getGlobalHiddenByEvalOverlay(name) == null) {
                    context.setGlobalHiddenByEvalOverlay(name, function != null ? function : JSUndefined.INSTANCE);
                }
            } else if (function != null) {
                JSPropertyDescriptor existing = global.getOwnPropertyDescriptor(key);
                if (existing == null || existing.isConfigurable()) {
                    global.defineProperty(key, function, JSPropertyDescriptor.DataState.All);
                } else {
                    global.set(key, function);
                }
            } else if (!global.has(key)) {
                global.defineProperty(key, JSUndefined.INSTANCE, JSPropertyDescriptor.DataState.All);
            }
        }
    }

    public static JSValue evaluate(JSContext realmContext, JSContext callerContext, JSValue[] args,
            boolean forceDirectEvalCall) {
        JSValue x = JSValue.argumentOrUndefined(args, 0);

        // If x is not a string, return it unchanged
        if (!(x instanceof JSString)) {
            return x;
        }

        String code = ((JSString) x).value();
        boolean isDirectEvalCall = forceDirectEvalCall;
        boolean isSameRealm = (realmContext == callerContext);
        boolean shouldUseCallerFrameSemantics = isDirectEvalCall && isSameRealm;

        // Scope overlay: capture enclosing function's local variables onto the global
        // object so that eval code's GET_VAR/PUT_VAR can access them.
        StackFrame callerFrame = callerContext.getVirtualMachine().getCurrentFrame();
        boolean hasSameRealmCallerFrame = isSameRealm && callerFrame != null;
        // Eval is "inside a function" only if same-realm and the callerFrame is NOT the top-level program.
        boolean isEvalInFunction = shouldUseCallerFrameSemantics && hasSameRealmCallerFrame
                && callerFrame.getFunction() instanceof JSBytecodeFunction && callerFrame.getCaller() != null;
        boolean shouldOverlayLocals = isEvalInFunction;
        boolean shouldOverlayTopLevelLexicals = shouldUseCallerFrameSemantics && hasSameRealmCallerFrame
                && !isEvalInFunction && callerFrame.getFunction() instanceof JSBytecodeFunction;
        boolean inheritedStrictMode = shouldUseCallerFrameSemantics && callerFrame != null
                && callerFrame.getFunction() instanceof JSBytecodeFunction bytecodeFunction
                && bytecodeFunction.isStrict();
        EvalCallerBindings bindings = null;
        Set<String> evalVarDeclarations = null;
        Set<String> evalLexDeclarations = null;
        Set<String> evalFunctionDeclarations = null;
        Set<String> evalAnnexBFunctionDeclarations = Set.of();
        // Annex B, changes to EvalDeclarationInstantiation: a block-level function that a binding of the caller's
        // stands in the way of gets no var binding, where an explicit var is a SyntaxError.
        Set<String> blockedAnnexBFunctionNames = Set.of();
        boolean parsedEvalDeclarations = false;
        boolean evalCodeStrict = inheritedStrictMode;
        boolean overlayStatePushed = false;
        JSObject global = realmContext.getGlobalObject();
        JSBytecodeFunction callerBytecodeFunction = callerFrame != null
                && callerFrame.getFunction() instanceof JSBytecodeFunction bytecodeFunction ? bytecodeFunction : null;
        // When eval runs inside a function, snapshot global property names so we can
        // clean up var/function bindings that should be function-scoped (not global).
        Set<String> globalKeysBefore = null;
        if (hasSameRealmCallerFrame) {
            globalKeysBefore = new HashSet<>();
            for (JSPropertyKey propertyKey : global.ownPropertyKeys()) {
                if (propertyKey.isString()) {
                    globalKeysBefore.add(propertyKey.asString());
                }
            }
        }
        // The frame whose variable environment a var of sloppy eval code is in: the caller's, or the one the caller's
        // own vars are in when the caller is sloppy eval code too (ES2024 PerformEval step 16).
        StackFrame varFrame = isEvalInFunction ? callerFrame.getVariableEnvironmentFrame() : callerFrame;
        boolean varsInFunction = isEvalInFunction && varFrame.getCaller() != null;
        if (shouldOverlayLocals || shouldOverlayTopLevelLexicals) {
            bindings = new EvalCallerBindings(global, callerFrame, callerBytecodeFunction);
            bindings.bindLocals(callerContext, code, shouldOverlayTopLevelLexicals);
            if (shouldOverlayLocals) {
                bindings.bindEnclosingScopes();
            }
        }
        // The bindings of the frames from the caller to the variable environment's: a var may not redeclare a lexical
        // binding of any, and takes no catch parameter's name over in any. Eval code, whose frame a sloppy eval's var
        // passes, always has locals, so its caller's bindings are there.
        List<EvalCallerBindings> varPathBindings = bindings != null ? List.of(bindings) : List.of();
        EvalCallerBindings varBindings = bindings;
        if (varFrame != callerFrame) {
            varPathBindings = new ArrayList<>(varPathBindings);
            for (StackFrame frame = callerFrame.getCaller(); frame != varFrame; frame = frame.getCaller()) {
                varPathBindings
                        .add(new EvalCallerBindings(frame, (JSBytecodeFunction) frame.getFunction(), bindings.overlay));
            }
            varBindings = new EvalCallerBindings(varFrame, (JSBytecodeFunction) varFrame.getFunction(),
                    bindings.overlay);
            varPathBindings.add(varBindings);
        }
        // A call in the parameter list of a function whose parameter list is not simple, whose vars are not the body's.
        boolean evalInParameterList = bindings != null && bindings.isInParameterList();

        // This eval's lexical environment, nested in the caller's when the caller is itself eval code. The
        // compiled eval code and every function created inside it carry it; only they may consult the overlay.
        JSEvalEnvironment evalEnvironment = new JSEvalEnvironment(
                callerFrame != null && callerFrame.getFunction() != null
                        ? callerFrame.getFunction().getEvalEnvironment()
                        : null);
        realmContext.setPendingDirectEvalEnvironment(evalEnvironment);
        // The vars whose bindings a simple catch parameter around the call hides from the eval code (Annex B.3.4):
        // those of eval code between the call and the variable environment's frame, or, in a script, any, the global
        // object being the variable environment. The functions among the vars that any hides go in the eval's variable
        // object.
        Set<String> catchHiddenVarNames = Set.of();
        Set<String> variableObjectFunctionNames = Set.of();
        if (bindings != null) {
            bindings.push(evalEnvironment);
            overlayStatePushed = true;
        }

        try {
            if (hasSameRealmCallerFrame) {
                try {
                    Compiler evalCompiler = new Compiler(code, "<eval>").setContext(realmContext);
                    Program evalAst = evalCompiler.parse(false);
                    Program.GlobalDeclarations globalDeclarations = evalAst.getGlobalDeclarations();
                    evalVarDeclarations = globalDeclarations.varDeclarations();
                    evalLexDeclarations = globalDeclarations.lexicalDeclarations();
                    evalFunctionDeclarations = globalDeclarations.functionDeclarations();
                    evalAnnexBFunctionDeclarations = globalDeclarations.annexBFunctionDeclarations();
                    parsedEvalDeclarations = true;
                    evalCodeStrict = evalCodeStrict || evalAst.isStrict();
                } catch (JSCompilerException | JSErrorException ignored) {
                    // Parse error in eval code - let the normal eval path report it.
                }
            }

            // EvalDeclarationInstantiation: check if eval code in a parameter list declares "var arguments". Per
            // QuickJS
            // add_arguments_arg(), a lexical "arguments" binding exists in the argument scope when the parameter list
            // is not simple (non-strict mode), preventing eval from redeclaring it. An eval in the body declares a var
            // of the body that shadows it.
            if (evalInParameterList && !evalCodeStrict && parsedEvalDeclarations
                    && evalVarDeclarations.contains("arguments")) {
                if (!callerBytecodeFunction.isArrow() || callerBytecodeFunction.hasArgumentsParameterBinding()) {
                    throw new JSException(
                            realmContext.throwError("SyntaxError", "Identifier 'arguments' has already been declared"));
                }
            }
            // EvalDeclarationInstantiation step 5 is conditioned on the strictness of the
            // *eval code*, not of the caller. A direct eval in a strict function is strict by
            // inheritance and is already excluded by !evalCodeStrict; an indirect eval is
            // never strict by inheritance, so testing the caller's strictness here silently
            // dropped the global-lexical collision check for `(0,eval)('var x')` written
            // inside a strict script.
            if (hasSameRealmCallerFrame && !evalCodeStrict && parsedEvalDeclarations && evalVarDeclarations != null) {
                for (String declarationName : evalVarDeclarations) {
                    if (varsInFunction && JSKeyword.ARGUMENTS.equals(declarationName)) {
                        continue;
                    }
                    if (callerBytecodeFunction != null && callerBytecodeFunction.isArrow()
                            && JSKeyword.ARGUMENTS.equals(declarationName)
                            && !callerBytecodeFunction.hasArgumentsParameterBinding()) {
                        continue;
                    }
                    // An indirect eval's variable environment is the global environment
                    // wherever the call appears, so the global-lexical collision check applies
                    // even when the calling frame is a function. Only a direct eval has to be
                    // at top level for that to be true.
                    if ((!isDirectEvalCall || varFrame.getCaller() == null)
                            && callerContext.hasGlobalLexDeclaration(declarationName)) {
                        throw new JSException(realmContext.throwError("SyntaxError",
                                "Identifier '" + declarationName + "' has already been declared"));
                    }
                    // A lexical binding of the caller's between the call and the eval's variable environment: in a
                    // parameter list that is not simple, the parameters themselves.
                    if (conflictsWithVar(varPathBindings, declarationName)) {
                        if (evalAnnexBFunctionDeclarations.contains(declarationName)) {
                            if (blockedAnnexBFunctionNames.isEmpty()) {
                                blockedAnnexBFunctionNames = new HashSet<>();
                            }
                            blockedAnnexBFunctionNames.add(declarationName);
                            continue;
                        }
                        throw new JSException(realmContext.throwError("SyntaxError",
                                "Identifier '" + declarationName + "' has already been declared"));
                    }
                }
            }

            if (parsedEvalDeclarations) {
                // The global object is the variable environment of a direct eval in a script, or in eval code there.
                boolean varsInScript = isDirectEvalCall && !varsInFunction;
                if (evalCodeStrict) {
                    if (isEvalInFunction) {
                        bindings.declareVariables(evalVarDeclarations, true, Set.of());
                    }
                } else if (varsInFunction || varsInScript) {
                    Set<String> declaredVarNames = evalVarDeclarations;
                    if (!blockedAnnexBFunctionNames.isEmpty()) {
                        declaredVarNames = new LinkedHashSet<>(evalVarDeclarations);
                        declaredVarNames.removeAll(blockedAnnexBFunctionNames);
                    }
                    for (EvalCallerBindings pathBindings : varPathBindings) {
                        for (String name : pathBindings.catchParameterVarNames(declaredVarNames)) {
                            if (pathBindings != varBindings || varsInScript) {
                                if (catchHiddenVarNames.isEmpty()) {
                                    catchHiddenVarNames = new HashSet<>();
                                }
                                catchHiddenVarNames.add(name);
                            }
                            if (evalFunctionDeclarations.contains(name)
                                    || evalAnnexBFunctionDeclarations.contains(name)) {
                                if (variableObjectFunctionNames.isEmpty()) {
                                    variableObjectFunctionNames = new HashSet<>();
                                }
                                variableObjectFunctionNames.add(name);
                            }
                        }
                    }
                    if (varsInFunction) {
                        varBindings.declareVariables(declaredVarNames, false, catchHiddenVarNames);
                    }
                }
            }

            if (!isDirectEvalCall && !evalCodeStrict && parsedEvalDeclarations) {
                if (evalFunctionDeclarations != null) {
                    Map<String, JSPropertyDescriptor> existingFunctionDescriptors = new HashMap<>();
                    for (String functionDeclarationName : evalFunctionDeclarations) {
                        existingFunctionDescriptors.put(functionDeclarationName,
                                GlobalFunctionBindings.checkFunction(global, functionDeclarationName));
                    }
                    for (String functionDeclarationName : evalFunctionDeclarations) {
                        GlobalFunctionBindings.prepareEvalFunction(global, functionDeclarationName,
                                existingFunctionDescriptors.get(functionDeclarationName));
                    }
                }
                if (evalVarDeclarations != null) {
                    GlobalFunctionBindings.checkEvalVars(global, evalVarDeclarations, evalFunctionDeclarations);
                }
            }

            JSGlobalObject.EvalOverlaySnapshot suspendedOverlaySnapshot = null;
            if (!isDirectEvalCall) {
                suspendedOverlaySnapshot = realmContext.suspendEvalOverlays();
                realmContext.pushEvalOverlayLookupSuppression();
            }
            String evalFilename = "<eval>";
            JSStackFrame callerStackFrame = callerContext.getCurrentStackFrame();
            if (callerStackFrame != null && callerStackFrame.filename() != null
                    && !callerStackFrame.filename().isEmpty()) {
                evalFilename = callerStackFrame.filename();
            }
            JSValue result = isDirectEvalCall
                    ? realmContext.evalDirectInternal(code, evalFilename, inheritedStrictMode,
                            blockedAnnexBFunctionNames, variableObjectFunctionNames)
                    : realmContext.evalIndirectInternal(code, evalFilename);
            if (!isDirectEvalCall) {
                realmContext.popEvalOverlayLookupSuppression();
            }
            if (suspendedOverlaySnapshot != null) {
                realmContext.resumeEvalOverlays(suspendedOverlaySnapshot);
            }
            if (result == null) {
                JSValue error = realmContext.getPendingException();
                if (error != null) {
                    realmContext.clearPendingException();
                    callerContext.setPendingException(error);
                }
                return JSUndefined.INSTANCE;
            }

            if (varsInFunction) {
                initializeVariableObjectFunctions(variableObjectFunctionNames, evalEnvironment.peekVariableObject(),
                        varFrame);
            }
            if (varsInFunction && !evalCodeStrict && parsedEvalDeclarations) {
                for (String declarationName : evalVarDeclarations) {
                    if (varBindings.hasVisibleLocal(declarationName) || catchHiddenVarNames.contains(declarationName)) {
                        continue;
                    }
                    JSPropertyKey key = JSPropertyKey.fromString(declarationName);
                    if (global.has(key)) {
                        varFrame.setDynamicVarBinding(declarationName, global.get(key));
                    }
                }
            }

            if (!isDirectEvalCall && !evalCodeStrict && evalFunctionDeclarations != null) {
                GlobalFunctionBindings.finish(global, evalFunctionDeclarations, true);
            }

            return result;
        } catch (JSException e) {
            // Propagate exception to the caller's context so the caller's VM sees it
            callerContext.setPendingException(e.getErrorValue());
            return JSUndefined.INSTANCE;
        } finally {
            if (bindings != null) {
                Set<String> keptGlobalVars = null;
                if (varFrame.getCaller() == null && !evalCodeStrict && parsedEvalDeclarations) {
                    keptGlobalVars = evalVarDeclarations;
                    if (!catchHiddenVarNames.isEmpty()) {
                        // The overlay binds those to a catch parameter, which is no global.
                        keptGlobalVars = new HashSet<>(evalVarDeclarations);
                        keptGlobalVars.removeAll(catchHiddenVarNames);
                    }
                }
                bindings.overlay.restore(keptGlobalVars, callerContext);
            }
            // Clean up eval-created bindings that should be function-scoped (not global).
            // Per ES2024 B.3.3.3, var/function declarations in eval inside a function
            // go to the function's variable environment, not the global.
            if (hasSameRealmCallerFrame && globalKeysBefore != null && parsedEvalDeclarations
                    && evalVarDeclarations != null && (varsInFunction || evalCodeStrict)) {
                for (String declarationName : evalVarDeclarations) {
                    if (globalKeysBefore.contains(declarationName)) {
                        continue;
                    }
                    if (bindings != null && bindings.hasLocal(declarationName)) {
                        continue;
                    }
                    global.delete(JSPropertyKey.fromString(declarationName));
                }
            }
            if (globalKeysBefore != null && parsedEvalDeclarations && evalLexDeclarations != null) {
                for (String declarationName : evalLexDeclarations) {
                    if (globalKeysBefore.contains(declarationName)) {
                        continue;
                    }
                    global.delete(JSPropertyKey.fromString(declarationName));
                }
            }
            if (overlayStatePushed) {
                realmContext.popEvalOverlay();
            }
            if (!varsInFunction && !catchHiddenVarNames.isEmpty()) {
                createGlobalCatchParameterVars(realmContext, catchHiddenVarNames, evalEnvironment.peekVariableObject());
            }
            // For an eval in a parameter list, eval-created vars need to persist on the global object so closures
            // created in parameter defaults can see them. Per spec, these vars go into the parameter scope's var
            // environment, which closures in defaults close over. An eval in the body declares vars of the body, which
            // those closures do not see.
            if (evalInParameterList && !evalCodeStrict && parsedEvalDeclarations) {
                for (String declarationName : evalVarDeclarations) {
                    if (bindings.hasLocal(declarationName)) {
                        continue;
                    }
                    JSValue dynValue = callerFrame.getDynamicVarBinding(declarationName);
                    if (dynValue != null) {
                        global.set(JSPropertyKey.fromString(declarationName), dynValue);
                    }
                }
            }
        }
    }

    /**
     * Give the functions the eval code put in its variable object, as a simple catch parameter around the call hid
     * their var bindings from it, to those bindings, which the eval created in the frame's variable environment.
     *
     * @param names
     *            the names of the functions
     * @param variableObject
     *            the eval's variable object, or null when the eval code put nothing in it
     * @param varFrame
     *            the frame whose variable environment the bindings are in
     */
    private static void initializeVariableObjectFunctions(Set<String> names, JSObject variableObject,
            StackFrame varFrame) {
        if (variableObject == null) {
            return;
        }
        for (String name : names) {
            JSPropertyKey key = JSPropertyKey.fromString(name);
            if (variableObject.getOwnPropertyDescriptor(key) != null) {
                varFrame.setDynamicVarBinding(name, variableObject.get(key));
            }
        }
    }
}
