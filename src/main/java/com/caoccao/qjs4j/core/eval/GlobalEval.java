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
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSStackFrame;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.global.GlobalFunctionBindings;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.vm.StackFrame;

import java.util.*;

/** The global eval function, including direct-eval caller scope and cross-realm execution. */
public final class GlobalEval {
    private GlobalEval() {
    }

    /**
     * The names among those of an eval's vars that the global object does not have yet. The vars of an eval in a
     * function are bindings of the function, so nothing may be left under these names once the eval has ended.
     */
    private static List<String> collectAbsentNames(JSObject global, Set<String> names) {
        List<String> absentNames = List.of();
        for (String name : names) {
            if (global.getOwnPropertyDescriptor(JSPropertyKey.fromString(name)) == null) {
                if (absentNames.isEmpty()) {
                    absentNames = new ArrayList<>();
                }
                absentNames.add(name);
            }
        }
        return absentNames;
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

    /** The {@code SyntaxError} of a declaration that clashes with a lexical binding. */
    private static JSException createRedeclarationException(JSContext context, String name) {
        return new JSException(
                context.throwError("SyntaxError", "Identifier '" + name + "' has already been declared"));
    }

    /** The checks and bindings EvalDeclarationInstantiation makes on the global object for sloppy global eval code. */
    private static void declareGlobals(JSContext context, Set<String> varNames, Set<String> functionNames) {
        JSObject global = context.getGlobalObject();
        for (String name : varNames) {
            if (context.hasGlobalLexDeclaration(name)) {
                throw createRedeclarationException(context, name);
            }
        }
        Map<String, JSPropertyDescriptor> existing = new HashMap<>();
        for (String name : functionNames) {
            existing.put(name, GlobalFunctionBindings.checkFunction(global, name));
        }
        for (String name : functionNames) {
            GlobalFunctionBindings.prepareEvalFunction(global, name, existing.get(name));
        }
        GlobalFunctionBindings.checkEvalVars(global, varNames, functionNames);
    }

    /**
     * Evaluate the argument of a call to {@code eval}.
     *
     * @param realmContext
     *            the realm of the eval function, which the code runs in
     * @param callerContext
     *            the realm of the caller, which gets the exception
     * @param args
     *            the arguments
     * @param direct
     *            whether this is a direct eval, which the VM only makes in the running code's own realm
     * @return the completion value, or the argument when it is not a string
     */
    public static JSValue evaluate(JSContext realmContext, JSContext callerContext, JSValue[] args, boolean direct) {
        JSValue x = JSValue.argumentOrUndefined(args, 0);
        // If x is not a string, return it unchanged
        if (!(x instanceof JSString source)) {
            return x;
        }
        String filename = "<eval>";
        JSStackFrame callerStackFrame = callerContext.getCurrentStackFrame();
        if (callerStackFrame != null && callerStackFrame.filename() != null && !callerStackFrame.filename().isEmpty()) {
            filename = callerStackFrame.filename();
        }
        EvalCode evalCode = realmContext.evalRunner().prepare(source.value(), filename, direct);
        return direct
                ? evaluateDirect(realmContext, evalCode)
                : evaluateIndirect(realmContext, callerContext, evalCode);
    }

    /** PerformEval for a direct eval, whose code sees the bindings of the running function. */
    private static JSValue evaluateDirect(JSContext context, EvalCode evalCode) {
        // Scope overlay: capture enclosing function's local variables onto the global
        // object so that eval code's GET_VAR/PUT_VAR can access them.
        StackFrame callerFrame = evalCode.getCallerFrame();
        JSBytecodeFunction callerFunction = (JSBytecodeFunction) callerFrame.getFunction();
        // Eval is "inside a function" only if the callerFrame is NOT the top-level program.
        boolean isEvalInFunction = callerFrame.getCaller() != null;
        // The frame whose variable environment a var of sloppy eval code is in: the caller's, or the one the caller's
        // own vars are in when the caller is sloppy eval code too (ES2024 PerformEval step 16).
        StackFrame varFrame = isEvalInFunction ? callerFrame.getVariableEnvironmentFrame() : callerFrame;
        // Otherwise the global object is the variable environment: that of a script, or of eval code there.
        boolean varsInFunction = isEvalInFunction && varFrame.getCaller() != null;
        JSObject global = context.getGlobalObject();
        // Null when the source has an early error, which running the code reports.
        Program.GlobalDeclarations declarations = evalCode.getDeclarations();
        // The vars of strict eval code are its own.
        boolean sloppy = declarations != null && !evalCode.isStrict();
        List<String> absentGlobalNames = sloppy && varsInFunction
                ? collectAbsentNames(global, declarations.varDeclarations())
                : List.of();
        EvalCallerBindings bindings = new EvalCallerBindings(global, callerFrame, callerFunction);
        bindings.bindLocals(context, evalCode.getSource(), !isEvalInFunction);
        if (isEvalInFunction) {
            bindings.bindEnclosingScopes();
        }
        // The bindings of the frames from the caller to the variable environment's: a var may not redeclare a lexical
        // binding of any, and takes no catch parameter's name over in any.
        List<EvalCallerBindings> varPathBindings = List.of(bindings);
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
        boolean evalInParameterList = bindings.isInParameterList();

        // This eval's lexical environment, nested in the caller's when the caller is itself eval code. The
        // compiled eval code and every function created inside it carry it; only they may consult the overlay.
        JSEvalEnvironment environment = new JSEvalEnvironment(callerFunction.getEvalEnvironment());
        // Annex B, changes to EvalDeclarationInstantiation: a block-level function that a binding of the caller's
        // stands in the way of gets no var binding, where an explicit var is a SyntaxError.
        Set<String> blockedAnnexBFunctionNames = Set.of();
        // The vars whose bindings a simple catch parameter around the call hides from the eval code (Annex B.3.4):
        // those of eval code between the call and the variable environment's frame, or, in a script, any, the global
        // object being the variable environment. The functions among the vars that any hides go in the eval's variable
        // object.
        Set<String> catchHiddenVarNames = Set.of();
        Set<String> variableObjectFunctionNames = Set.of();
        bindings.push(environment);
        try {
            if (sloppy) {
                Set<String> varNames = declarations.varDeclarations();
                // EvalDeclarationInstantiation: check if eval code in a parameter list declares "var arguments". Per
                // QuickJS add_arguments_arg(), a lexical "arguments" binding exists in the argument scope when the
                // parameter list is not simple (non-strict mode), preventing eval from redeclaring it. An eval in the
                // body declares a var of the body that shadows it.
                if (evalInParameterList && varNames.contains(JSKeyword.ARGUMENTS)
                        && (!callerFunction.isArrow() || callerFunction.hasArgumentsParameterBinding())) {
                    throw createRedeclarationException(context, JSKeyword.ARGUMENTS);
                }
                // EvalDeclarationInstantiation step 3. It is conditioned on the strictness of the *eval code*, not of
                // the caller: a direct eval in strict code is strict by inheritance.
                for (String name : varNames) {
                    if (JSKeyword.ARGUMENTS.equals(name) && (varsInFunction
                            || callerFunction.isArrow() && !callerFunction.hasArgumentsParameterBinding())) {
                        continue;
                    }
                    if (varFrame.getCaller() == null && context.hasGlobalLexDeclaration(name)) {
                        throw createRedeclarationException(context, name);
                    }
                    // A lexical binding of the caller's between the call and the eval's variable environment: in a
                    // parameter list that is not simple, the parameters themselves.
                    if (conflictsWithVar(varPathBindings, name)) {
                        if (!declarations.annexBFunctionDeclarations().contains(name)) {
                            throw createRedeclarationException(context, name);
                        }
                        if (blockedAnnexBFunctionNames.isEmpty()) {
                            blockedAnnexBFunctionNames = new HashSet<>();
                        }
                        blockedAnnexBFunctionNames.add(name);
                    }
                }
                if (!blockedAnnexBFunctionNames.isEmpty()) {
                    varNames = new LinkedHashSet<>(varNames);
                    varNames.removeAll(blockedAnnexBFunctionNames);
                }
                for (EvalCallerBindings pathBindings : varPathBindings) {
                    for (String name : pathBindings.catchParameterVarNames(varNames)) {
                        if (pathBindings != varBindings || !varsInFunction) {
                            if (catchHiddenVarNames.isEmpty()) {
                                catchHiddenVarNames = new HashSet<>();
                            }
                            catchHiddenVarNames.add(name);
                        }
                        if (declarations.functionDeclarations().contains(name)
                                || declarations.annexBFunctionDeclarations().contains(name)) {
                            if (variableObjectFunctionNames.isEmpty()) {
                                variableObjectFunctionNames = new HashSet<>();
                            }
                            variableObjectFunctionNames.add(name);
                        }
                    }
                }
                if (varsInFunction) {
                    varBindings.declareVariables(varNames, false, catchHiddenVarNames);
                }
            } else if (declarations != null && isEvalInFunction) {
                bindings.declareVariables(declarations.varDeclarations(), true, Set.of());
            }

            JSValue result = context.evalRunner().evalPrepared(evalCode, environment, blockedAnnexBFunctionNames,
                    variableObjectFunctionNames);
            if (result == null || context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (varsInFunction) {
                initializeVariableObjectFunctions(variableObjectFunctionNames, environment.peekVariableObject(),
                        varFrame);
                if (sloppy) {
                    for (String name : declarations.varDeclarations()) {
                        if (varBindings.hasVisibleLocal(name) || catchHiddenVarNames.contains(name)) {
                            continue;
                        }
                        JSPropertyKey key = JSPropertyKey.fromString(name);
                        if (global.has(key)) {
                            varFrame.setDynamicVarBinding(name, global.get(key));
                        }
                    }
                }
            }
            return result;
        } catch (JSException e) {
            // The caller's VM sees the exception on the context.
            context.setPendingException(e.getErrorValue());
            return JSUndefined.INSTANCE;
        } finally {
            Set<String> keptGlobalVars = null;
            if (sloppy && varFrame.getCaller() == null) {
                keptGlobalVars = declarations.varDeclarations();
                if (!catchHiddenVarNames.isEmpty()) {
                    // The overlay binds those to a catch parameter, which is no global.
                    keptGlobalVars = new HashSet<>(keptGlobalVars);
                    keptGlobalVars.removeAll(catchHiddenVarNames);
                }
            }
            bindings.overlay.restore(keptGlobalVars, context);
            for (String name : absentGlobalNames) {
                if (!bindings.hasLocal(name)) {
                    global.delete(JSPropertyKey.fromString(name));
                }
            }
            context.popEvalOverlay();
            if (!varsInFunction && !catchHiddenVarNames.isEmpty()) {
                createGlobalCatchParameterVars(context, catchHiddenVarNames, environment.peekVariableObject());
            }
            // For an eval in a parameter list, eval-created vars need to persist on the global object so closures
            // created in parameter defaults can see them. Per spec, these vars go into the parameter scope's var
            // environment, which closures in defaults close over. An eval in the body declares vars of the body, which
            // those closures do not see.
            if (sloppy && evalInParameterList) {
                for (String name : declarations.varDeclarations()) {
                    if (bindings.hasLocal(name)) {
                        continue;
                    }
                    JSValue value = callerFrame.getDynamicVarBinding(name);
                    if (value != null) {
                        global.set(JSPropertyKey.fromString(name), value);
                    }
                }
            }
        }
    }

    /**
     * PerformEval for an indirect eval. Its code is global code of the realm: it sees nothing of the caller, and the
     * global object is its variable environment. No lexical environment of an eval is recorded with it, so the
     * functions it creates resolve their free names as those of a script do.
     */
    private static JSValue evaluateIndirect(JSContext context, JSContext callerContext, EvalCode evalCode) {
        JSObject global = context.getGlobalObject();
        EvalOverlayManager.Suspension suspension = context.suspendEvalOverlays();
        try {
            // Null when the source has an early error, which running the code reports.
            Program.GlobalDeclarations declarations = evalCode.getDeclarations();
            Set<String> functionNames = Set.of();
            // The vars of strict eval code are its own.
            if (declarations != null && !evalCode.isStrict()) {
                functionNames = declarations.functionDeclarations();
                declareGlobals(context, declarations.varDeclarations(), functionNames);
            }
            JSValue result = context.evalRunner().evalPrepared(evalCode, null, Set.of(), Set.of());
            if (result == null || context.hasPendingException()) {
                callerContext.setPendingException(context.takePendingException());
                return JSUndefined.INSTANCE;
            }
            GlobalFunctionBindings.finish(global, functionNames, true);
            return result;
        } catch (JSException e) {
            // Propagate exception to the caller's context so the caller's VM sees it
            context.clearPendingException();
            callerContext.setPendingException(e.getErrorValue());
            return JSUndefined.INSTANCE;
        } finally {
            context.resumeEvalOverlays(suspension);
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
